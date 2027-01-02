package br.com.dennys.live

import java.io.IOException
import java.net.UnknownHostException

enum class SendPhase { CONNECTING, LIVE, WAITING, ENDED }

data class SendStatus(val phase: SendPhase = SendPhase.CONNECTING, val problem: String? = null, val kbps: Int = 0, val delayMs: Int = 0, val drops: Int = 0)

data class StreamFormat(val width: Int, val height: Int, val fps: Int, val videoBps: Int, val sampleRate: Int, val audioBps: Int)

/**
 * Mantém a live de um destino: conecta, envia e, se cair, tenta de novo até [stop].
 * Cada destino tem a sua fila, para uma plataforma lenta não atrasar as outras.
 */
class Sender(private val url: RtmpUrl, private val format: StreamFormat, private val now: () -> Long, private val askKeyframe: () -> Unit, private val retryMs: List<Long> = listOf(1_000, 2_000, 4_000, 8_000, 15_000)) {
    private class Packet(val video: Boolean, val key: Boolean, val atMs: Long, val tag: ByteArray)
    private val lock = Object()
    private val queue = ArrayDeque<Packet>()
    private var header: ByteArray? = null
    private val sound = Flv.audioHeader(format.sampleRate, 1)
    private var open = false
    private var waitKey = true
    private var running = true
    private var client: RtmpClient? = null
    private var writingSince = 0L
    private var drops = 0
    @Volatile var status = SendStatus()
        private set
    private val thread = Thread({ run() }, "live-envio").apply { isDaemon = true }

    fun start() = thread.start()

    /** SPS e PPS do codificador. */
    fun setHeader(tag: ByteArray) { synchronized(lock) { header = tag; lock.notifyAll() } }

    fun video(tag: ByteArray, key: Boolean, atMs: Long) = offer(Packet(true, key, atMs, tag))
    fun audio(tag: ByteArray, atMs: Long) = offer(Packet(false, false, atMs, tag))

    private fun offer(p: Packet) {
        synchronized(lock) {
            if (!open) return
            if (p.video && waitKey) { if (!p.key) return; waitKey = false }
            // Antes da primeira imagem o som sozinho não ajuda ninguém.
            if (!p.video && waitKey && queue.none { it.video }) return
            val oldest = queue.firstOrNull()
            if (oldest != null && p.atMs - oldest.atMs > MAX_DELAY_MS) {
                // A internet não dá conta: pula para o próximo quadro completo em vez de atrasar cada vez mais.
                queue.clear(); drops++
                askKeyframe()
                if (!(p.video && p.key)) { waitKey = true; return }
            }
            queue.addLast(p)
            lock.notifyAll()
        }
        // Um envio preso por muito tempo é conexão morta que ainda não avisou.
        if (writingSince != 0L && now() - writingSince > STUCK_MS) client?.close()
    }

    /** Atraso da fila, para decidir a qualidade. */
    fun delayMs(): Int = synchronized(lock) { if (queue.size < 2) 0 else (queue.last().atMs - queue.first().atMs).toInt() }

    fun stop() {
        synchronized(lock) { running = false; lock.notifyAll() }
        thread.interrupt()
        // Dá um instante para avisar a plataforma do fim; depois corta.
        Thread({ runCatching { thread.join(1_500) }; client?.close() }, "live-fim").apply { isDaemon = true }.start()
    }

    private fun run() {
        var fails = 0
        while (running) {
            var began = 0L
            try {
                status = status.copy(phase = SendPhase.CONNECTING, kbps = 0)
                val h = synchronized(lock) { while (running && header == null) lock.wait(); header } ?: break
                val c = RtmpClient(url)
                client = c
                c.connect()
                c.metadata(format.width, format.height, format.fps, format.videoBps, format.sampleRate, format.audioBps)
                synchronized(lock) { queue.clear(); waitKey = true; open = true }
                askKeyframe()
                began = now()
                status = status.copy(phase = SendPhase.LIVE, problem = null)
                pump(c, h)
                c.finish()
            } catch (_: InterruptedException) {
                client?.finish()
            } catch (e: Exception) {
                if (running) status = status.copy(phase = SendPhase.WAITING, problem = explain(e), kbps = 0)
            } finally {
                synchronized(lock) { open = false; queue.clear(); writingSince = 0 }
                client?.close()
            }
            if (!running) break
            // Uma live que durou zera a espera; recusas seguidas espaçam as tentativas.
            if (began != 0L && now() - began > 30_000) fails = 0
            try { Thread.sleep(retryMs[fails.coerceAtMost(retryMs.lastIndex)]) } catch (_: InterruptedException) { break }
            fails++
        }
        status = status.copy(phase = SendPhase.ENDED, kbps = 0, delayMs = 0)
    }

    private fun pump(c: RtmpClient, first: ByteArray) {
        var sent: ByteArray? = null
        var base = -1L
        var last = 0L
        var markAt = now(); var markBytes = c.sentBytes
        while (true) {
            val (p, h) = synchronized(lock) { while (running && queue.isEmpty()) lock.wait(1_000); if (!running) return; (queue.removeFirstOrNull()) to (header ?: first) }
            if (p != null) {
                if (base < 0) base = p.atMs
                val at = (p.atMs - base).coerceAtLeast(0)
                last = maxOf(last, at)
                writingSince = now()
                if (sent !== h) { c.video(h, at); c.audio(sound, at); sent = h }
                if (p.video) c.video(p.tag, at) else c.audio(p.tag, at)
                writingSince = 0
            }
            val t = now()
            if (t - markAt >= 1_000) {
                status = status.copy(kbps = ((c.sentBytes - markBytes) * 8 / (t - markAt)).toInt(), delayMs = delayMs(), drops = drops)
                markAt = t; markBytes = c.sentBytes
            }
        }
    }

    /** O servidor pode repetir a chave na resposta; ela nunca vai para a tela nem para o registro. */
    private fun explain(e: Exception) = reason(e).replace(url.key, "•••")

    private fun reason(e: Exception): String = when (e) {
        is RtmpRefused -> "A plataforma recusou: ${e.message}. Confira a chave"
        is UnknownHostException -> "Sem internet ou endereço errado"
        is javax.net.ssl.SSLException -> "Falha na conexão segura"
        is IOException -> if (e.message == "A conexão caiu") "A conexão caiu" else "Não conectou: ${e.message ?: "sem resposta"}"
        else -> e.message ?: "Erro no envio"
    }

    private companion object { const val MAX_DELAY_MS = 4_000L; const val STUCK_MS = 10_000L }
}

/**
 * Ajusta a qualidade à internet: desce rápido quando a fila cresce e sobe devagar quando fica limpa.
 * [delays] são os atrasos dos destinos que estão no ar.
 */
class BitrateControl(private val max: Int, private val min: Int = 500_000) {
    var current = max
        private set
    private var calm = 0
    private var hold = 0

    /** Chamar uma vez por segundo. Devolve a nova taxa quando muda. */
    fun tick(delays: List<Int>, dropped: Boolean): Int? {
        if (hold > 0) hold--
        val worst = delays.maxOrNull() ?: return null
        val next = when {
            (worst > 1_200 || dropped) && hold == 0 -> { calm = 0; hold = 4; (current * 0.7).toInt().coerceAtLeast(min) }
            worst < 300 -> if (++calm >= 10) { calm = 0; (current * 1.15).toInt().coerceAtMost(max) } else current
            else -> { calm = 0; current }
        }
        if (next == current) return null
        current = next
        return next
    }
}
