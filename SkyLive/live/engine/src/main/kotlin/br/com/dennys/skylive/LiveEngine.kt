package br.com.dennys.skylive

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Bundle
import android.os.SystemClock
import android.view.Surface
import br.com.dennys.drone.DroneLink
import br.com.dennys.live.BitrateControl
import br.com.dennys.live.Flv
import br.com.dennys.live.Pacer
import br.com.dennys.live.Quality
import br.com.dennys.live.RtmpUrl
import br.com.dennys.live.SendPhase
import br.com.dennys.live.SendStatus
import br.com.dennys.live.Sender
import br.com.dennys.live.StreamFormat
import br.com.dennys.live.Target
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class TargetStatus(val target: Target, val status: SendStatus)

data class LiveState(
    val active: Boolean = false,
    val startedAt: Long = 0,
    val targets: List<TargetStatus> = emptyList(),
    /** Qualidade do momento, que baixa sozinha quando a internet não dá conta. */
    val videoBps: Int = 0,
    val quality: Quality = Quality.GOOD,
    /** Som do microfone na live. */
    val micOn: Boolean = true,
    /** O microfone não abriu; a live segue sem som. */
    val micProblem: String? = null,
    /** Por que a live parou sozinha. */
    val ended: String? = null,
) {
    val onAir get() = targets.any { it.status.phase == SendPhase.LIVE }
}

/**
 * A live: recebe a imagem da câmera do drone direto no codificador de vídeo, sem passar pela tela, junta o som do
 * microfone e entrega a cada destino. Por isso quem assiste nunca vê telemetria, botões ou comentários.
 */
class LiveEngine(private val drone: DroneLink, private val log: (String, String) -> Unit) {
    private val _state = MutableStateFlow(LiveState())
    val state = _state.asStateFlow()
    private var session: Session? = null
    /** O piloto autorizou o Android a usar o microfone. */
    @Volatile var micAllowed = false
    @Volatile private var micFailed = false

    private fun now() = SystemClock.elapsedRealtime()

    @Synchronized
    fun start(targets: List<Target>, quality: Quality) {
        if (session != null || targets.isEmpty()) return
        val s = Session(targets.map { it to RtmpUrl.parse(it.server, it.key) }, quality)
        micFailed = false
        _state.update { LiveState(active = true, startedAt = now(), targets = s.status(), videoBps = quality.bps, quality = quality, micOn = it.micOn) }
        log("Live", "Início para ${targets.joinToString()} em ${quality.label}")
        session = s
        s.begin()
    }

    @Synchronized
    fun stop(why: String? = null) {
        val s = session ?: return
        session = null
        s.running = false
        _state.update { it.copy(active = false, targets = emptyList(), ended = why) }
        log("Live", why ?: "Encerrada")
    }

    fun setMic(on: Boolean) { micFailed = false; _state.update { it.copy(micOn = on, micProblem = null) } }

    private inner class Session(targets: List<Pair<Target, RtmpUrl>>, val q: Quality) {
        @Volatile var running = true
        @Volatile private var codec: MediaCodec? = null
        private val format = StreamFormat(q.width, q.height, FPS, q.bps, RATE, AUDIO_BPS)
        private val senders = targets.map { (t, url) -> t to Sender(url, format, ::now, ::askKeyframe) }
        private val seen = HashMap<String, String>()

        fun status() = senders.map { (t, s) -> TargetStatus(t, s.status) }

        fun begin() {
            senders.forEach { it.second.start() }
            Thread({ video() }, "live-video").start()
            Thread({ audio() }, "live-som").start()
        }

        private fun askKeyframe() { runCatching { codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) } }

        // ---------- Imagem ----------

        /** Nem todo celular aceita todos os ajustes: tenta do melhor para o mais simples. */
        private fun encoder(): Pair<MediaCodec, Surface> {
            var error: Exception? = null
            for (level in 0..2) {
                val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, q.width, q.height).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, q.bps)
                    setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                    // As plataformas pedem um quadro completo a cada 2 segundos.
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                    // Sem imagem nova, repete a última: a live não cai quando o sinal do drone falha.
                    setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000)
                    if (level < 2) setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
                    if (level == 0) { setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh); setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel41); setInteger("max-bframes", 0) }
                }
                val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                try {
                    c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    val input = c.createInputSurface()
                    c.start()
                    return c to input
                } catch (e: Exception) { c.release(); error = e }
            }
            throw error!!
        }

        private fun video() {
            var c: MediaCodec? = null
            var input: Surface? = null
            try {
                val (enc, surface) = encoder()
                c = enc; input = surface; codec = enc
                drone.attachVideo(surface, q.width, q.height)
                val info = MediaCodec.BufferInfo()
                val pacer = Pacer()
                val rate = BitrateControl(q.bps)
                var drops = 0
                var tick = now()
                while (running) {
                    val i = enc.dequeueOutputBuffer(info, 100_000)
                    if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val units = listOfNotNull(enc.outputFormat.getByteBuffer("csd-0"), enc.outputFormat.getByteBuffer("csd-1")).flatMap { Flv.units(it.bytes()) }
                        header(units)
                    } else if (i >= 0) {
                        val data = enc.getOutputBuffer(i)?.run { position(info.offset); limit(info.offset + info.size); bytes() } ?: ByteArray(0)
                        enc.releaseOutputBuffer(i, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) header(Flv.units(data))
                        else if (data.isNotEmpty()) {
                            val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                            val at = pacer.stamp(now())
                            Flv.video(data, key)?.let { tag -> senders.forEach { it.second.video(tag, key, at) } }
                        }
                    }
                    if (now() - tick >= 1_000) {
                        tick = now()
                        val all = status()
                        val total = all.sumOf { it.status.drops }
                        rate.tick(all.filter { it.status.phase == SendPhase.LIVE }.map { it.status.delayMs }, total > drops)?.let { bps ->
                            runCatching { enc.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bps) }) }
                            log("Live", "Qualidade ajustada à internet: ${bps / 1000} kbps")
                        }
                        drops = total
                        note(all)
                        _state.update { if (running) it.copy(targets = all, videoBps = rate.current) else it }
                    }
                }
            } catch (e: Exception) {
                if (running) stop("A live parou: o celular não conseguiu preparar o vídeo (${e.message ?: e.javaClass.simpleName})")
            } finally {
                codec = null
                input?.let { runCatching { drone.detachVideo(it) } }
                senders.forEach { it.second.stop() }
                runCatching { c?.stop() }
                runCatching { c?.release() }
                input?.release()
            }
        }

        private fun header(units: List<ByteArray>) {
            val sps = units.firstOrNull { Flv.type(it) == 7 } ?: return
            val pps = units.firstOrNull { Flv.type(it) == 8 } ?: return
            val tag = Flv.videoHeader(sps, pps)
            senders.forEach { it.second.setHeader(tag) }
        }

        private fun ByteBuffer.bytes() = ByteArray(remaining()).also { get(it) }

        /** Anota só o que mudou em cada destino. */
        private fun note(all: List<TargetStatus>) = all.forEach { (t, s) ->
            val text = when (s.phase) { SendPhase.LIVE -> "no ar"; SendPhase.WAITING -> s.problem ?: "sem conexão"; SendPhase.CONNECTING -> return@forEach; SendPhase.ENDED -> "encerrado" }
            if (seen.put(t.id, text) != text) log("Live", "$t: $text")
        }

        // ---------- Som ----------

        @SuppressLint("MissingPermission")
        private fun recorder(): AudioRecord? {
            return try {
                val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val r = AudioRecord(MediaRecorder.AudioSource.CAMCORDER, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, BLOCK * 8))
                if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); error("ocupado") }
                r.startRecording()
                r
            } catch (e: Exception) {
                micFailed = true
                _state.update { it.copy(micProblem = "O microfone não abriu. A live segue sem som") }
                null
            }
        }

        /** As plataformas esperam sempre uma trilha de som: sem microfone ou no mudo, ela vai em silêncio. */
        private fun audio() {
            var record: AudioRecord? = null
            var c: MediaCodec? = null
            try {
                val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                c = enc
                enc.configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BPS)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, BLOCK * 4)
                }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                enc.start()
                val pcm = ShortArray(BLOCK)
                val info = MediaCodec.BufferInfo()
                var start = now()
                var samples = 0L
                var lastAt = 0L
                while (running) {
                    // No mudo o microfone fica mesmo fechado.
                    val want = micAllowed && _state.value.micOn && !micFailed
                    if (!want) record = record?.let { it.release(); null } else if (record == null) record = recorder()
                    var got = 0
                    while (running && record != null && got < BLOCK) {
                        val n = record.read(pcm, got, BLOCK - got)
                        if (n <= 0) { record.release(); record = null; micFailed = true; _state.update { it.copy(micProblem = "O microfone parou. A live segue sem som") } } else got += n
                    }
                    if (record == null) {
                        pcm.fill(0)
                        val wait = start + samples * 1000 / RATE - now()
                        if (wait > 0) Thread.sleep(wait)
                    }
                    // O relógio do som não pode se afastar do relógio da imagem.
                    val clock = now() - BLOCK * 1000L / RATE
                    if (kotlin.math.abs(start + samples * 1000 / RATE - clock) > 200) { start = clock; samples = 0 }
                    val at = maxOf(lastAt + 1, start + samples * 1000 / RATE)
                    lastAt = at
                    samples += BLOCK
                    val i = enc.dequeueInputBuffer(50_000)
                    if (i >= 0) {
                        val b = enc.getInputBuffer(i)!!
                        b.clear()
                        b.order(ByteOrder.nativeOrder()).asShortBuffer().put(pcm)
                        enc.queueInputBuffer(i, 0, BLOCK * 2, at * 1000, 0)
                    }
                    while (true) {
                        val o = enc.dequeueOutputBuffer(info, 0)
                        if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue
                        if (o < 0) break
                        val data = enc.getOutputBuffer(o)?.run { position(info.offset); limit(info.offset + info.size); bytes() } ?: ByteArray(0)
                        enc.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && data.isNotEmpty()) Flv.audio(data).let { tag -> senders.forEach { it.second.audio(tag, info.presentationTimeUs / 1000) } }
                    }
                }
            } catch (e: Exception) {
                if (running) { log("Live", "Falha no som: ${e.message}"); _state.update { it.copy(micProblem = "Falha no som. A live segue sem ele") } }
            } finally {
                runCatching { record?.stop() }
                record?.release()
                runCatching { c?.stop() }
                runCatching { c?.release() }
            }
        }
    }

    private companion object { const val FPS = 30; const val RATE = 44_100; const val AUDIO_BPS = 96_000; const val BLOCK = 1024 }
}
