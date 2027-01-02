package br.com.dennys.live

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocketFactory
import kotlin.random.Random

/** Endereço de uma live: servidor, aplicação e chave. */
data class RtmpUrl(val secure: Boolean, val host: String, val port: Int, val app: String, val key: String) {
    val base: String get() = "${if (secure) "rtmps" else "rtmp"}://$host${if (port == (if (secure) 443 else 1935)) "" else ":$port"}/$app"
    /** A chave é uma senha: nunca pode aparecer num registro. */
    override fun toString() = "$base/•••"

    companion object {
        /** [server] é o endereço que a plataforma mostra; a chave pode vir separada ou já no fim dele. */
        fun parse(server: String, key: String): RtmpUrl {
            val s = server.trim(); val k = key.trim()
            val m = Regex("^(rtmps?)://([^/:\\s]+)(?::(\\d{1,5}))?/(\\S+)$", RegexOption.IGNORE_CASE).find(s) ?: throw IllegalArgumentException("O endereço precisa começar com rtmp:// ou rtmps://")
            val (scheme, host, port, rest) = m.destructured
            val secure = scheme.equals("rtmps", true)
            val path = rest.trim('/')
            val (app, name) = if (k.isNotEmpty()) path to k.trimStart('/') else path.substringBeforeLast('/', "") to path.substringAfterLast('/')
            require(app.isNotEmpty() && name.isNotEmpty()) { "Falta a chave da live" }
            require(name.none { it.isWhitespace() }) { "A chave não pode ter espaços" }
            return RtmpUrl(secure, host, port.toIntOrNull() ?: if (secure) 443 else 1935, app, name)
        }
    }
}

/** O servidor respondeu que não aceita esta live, por exemplo por causa da chave. */
class RtmpRefused(message: String) : IOException(message)

/** Uma conexão de envio. Serve para uma vez só: depois de fechar, cria-se outra. */
class RtmpClient(private val url: RtmpUrl) {
    private lateinit var socket: Socket
    private lateinit var out: OutputStream
    private lateinit var input: DataInputStream
    private val replies = LinkedBlockingQueue<List<Any?>>()
    @Volatile private var failure: IOException? = null
    private var stream = 0
    private var calls = 0
    var sentBytes = 0L
        private set

    fun connect(timeoutMs: Int = 10_000) {
        try {
            val plain = Socket().apply { connect(InetSocketAddress(url.host, url.port), timeoutMs); tcpNoDelay = true; sendBufferSize = 256 * 1024; soTimeout = timeoutMs }
            socket = plain
            if (url.secure) socket = ((SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(plain, url.host, url.port, true) as javax.net.ssl.SSLSocket).apply {
                sslParameters = sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                startHandshake()
            }
            out = BufferedOutputStream(socket.getOutputStream(), 64 * 1024)
            input = DataInputStream(BufferedInputStream(socket.getInputStream(), 16 * 1024))
            handshake()
            // Depois do início só chegam avisos raros do servidor: esperar por eles não é erro.
            socket.soTimeout = 0
            Thread({ listen() }, "rtmp-leitura").apply { isDaemon = true }.start()
            control(1, int4(CHUNK))
            command(3, 0, "connect", ++calls, mapOf("app" to url.app, "type" to "nonprivate", "flashVer" to "FMLE/3.0 (compatible; SkyLive)", "tcUrl" to url.base))
            reply(calls, timeoutMs)
            command(3, 0, "releaseStream", ++calls, null, url.key)
            command(3, 0, "FCPublish", ++calls, null, url.key)
            command(3, 0, "createStream", ++calls, null)
            stream = (reply(calls, timeoutMs).getOrNull(3) as? Double)?.toInt() ?: 1
            command(8, stream, "publish", ++calls, null, url.key, "live")
            status(timeoutMs)
        } catch (e: Exception) { close(); throw e }
    }

    fun metadata(width: Int, height: Int, fps: Int, videoBps: Int, sampleRate: Int, audioBps: Int) {
        message(4, 18, stream, 0, Amf0.write("@setDataFrame", "onMetaData", mapOf(
            "width" to width, "height" to height, "framerate" to fps, "videocodecid" to 7, "videodatarate" to videoBps / 1000.0,
            "audiocodecid" to 10, "audiosamplerate" to sampleRate, "audiosamplesize" to 16, "stereo" to false, "audiodatarate" to audioBps / 1000.0, "encoder" to "SkyLive",
        )))
    }

    fun video(tag: ByteArray, atMs: Long) = message(6, 9, stream, atMs, tag)
    fun audio(tag: ByteArray, atMs: Long) = message(4, 8, stream, atMs, tag)

    fun finish() { runCatching { command(3, 0, "FCUnpublish", ++calls, null, url.key); command(3, 0, "deleteStream", ++calls, null, stream) }; close() }
    fun close() { if (::socket.isInitialized) runCatching { socket.close() } }

    // ---------- Protocolo ----------

    private fun handshake() {
        val c1 = Random.nextBytes(1536).also { it.fill(0, 0, 8) }
        out.write(3); out.write(c1); out.flush()
        if (input.read() != 3) throw IOException("O servidor não respondeu como um servidor de live")
        val s1 = ByteArray(1536).also { input.readFully(it) }
        out.write(s1); out.flush()
        input.readFully(ByteArray(1536))
    }

    private fun int4(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
    private fun control(type: Int, body: ByteArray) = message(2, type, 0, 0, body)
    private fun command(channel: Int, streamId: Int, vararg values: Any?) = message(channel, 20, streamId, 0, Amf0.write(*values))

    @Synchronized
    private fun message(channel: Int, type: Int, streamId: Int, atMs: Long, body: ByteArray) {
        failure?.let { throw it }
        val time = (atMs and 0xFFFFFFFFL).toInt()
        val long = atMs >= 0xFFFFFF
        val head = if (long) 0xFFFFFF else time
        out.write(channel)
        out.write(byteArrayOf((head ushr 16).toByte(), (head ushr 8).toByte(), head.toByte(), (body.size ushr 16).toByte(), (body.size ushr 8).toByte(), body.size.toByte(), type.toByte(),
            streamId.toByte(), (streamId ushr 8).toByte(), (streamId ushr 16).toByte(), (streamId ushr 24).toByte()))
        if (long) out.write(int4(time))
        var at = 0
        while (at < body.size) {
            if (at > 0) { out.write(0xC0 or channel); if (long) out.write(int4(time)) }
            val n = minOf(CHUNK, body.size - at)
            out.write(body, at, n)
            at += n
        }
        out.flush()
        sentBytes += body.size + 12
    }

    private class Incoming { var time = 0; var size = 0; var type = 0; var body = ByteArray(0); var got = 0; var long = false }

    private fun listen() {
        val channels = HashMap<Int, Incoming>()
        var chunk = 128
        var window = 0; var received = 0L; var acked = 0L
        try {
            while (true) {
                val first = input.readUnsignedByte()
                val id = when (val c = first and 0x3F) { 0 -> 64 + input.readUnsignedByte(); 1 -> 64 + input.readUnsignedByte() + 256 * input.readUnsignedByte(); else -> c }
                val format = first ushr 6
                val m = channels.getOrPut(id) { Incoming() }
                fun int3() = (input.readUnsignedByte() shl 16) or (input.readUnsignedByte() shl 8) or input.readUnsignedByte()
                if (format <= 2) { m.time = int3(); m.long = m.time == 0xFFFFFF }
                if (format <= 1) {
                    m.size = int3(); m.type = input.readUnsignedByte()
                    if (m.size > 1_000_000) throw IOException("Resposta inválida do servidor")
                }
                if (format == 0) input.readInt()
                if (m.long) input.readInt()
                if (m.got == 0) m.body = ByteArray(m.size)
                val n = minOf(chunk, m.size - m.got)
                input.readFully(m.body, m.got, n)
                m.got += n; received += n + 12
                if (window > 0 && received - acked >= window / 2) { acked = received; control(3, int4(received.toInt())) }
                if (m.got < m.size) continue
                m.got = 0
                val b = m.body
                fun number(at: Int) = ((b[at].toInt() and 0xFF) shl 24) or ((b[at + 1].toInt() and 0xFF) shl 16) or ((b[at + 2].toInt() and 0xFF) shl 8) or (b[at + 3].toInt() and 0xFF)
                when (m.type) {
                    1 -> if (b.size >= 4) chunk = number(0).coerceIn(1, 1_000_000)
                    4 -> if (b.size >= 6 && b[1].toInt() == 6) control(4, byteArrayOf(0, 7) + b.copyOfRange(2, 6))
                    5 -> if (b.size >= 4) window = number(0)
                    20 -> {
                        val values = Amf0.read(b)
                        replies.put(values)
                        // Depois de começar, o servidor ainda pode recusar, por exemplo se a chave já estiver em uso.
                        if (values.firstOrNull() == "onStatus") problem(values)?.let { throw RtmpRefused(it) }
                    }
                }
            }
        } catch (e: IOException) { end(e) } catch (e: RuntimeException) { end(IOException("Resposta inválida do servidor", e)) }
    }

    private fun end(e: IOException) {
        if (failure == null) failure = if (e is RtmpRefused) e else IOException("A conexão caiu", e)
        replies.put(listOf("fim"))
        close()
    }

    private fun problem(v: List<Any?>): String? {
        val info = v.getOrNull(3) as? Map<*, *> ?: return null
        if (info["level"] != "error") return null
        return (info["description"] ?: info["code"] ?: "sem motivo").toString()
    }

    private fun next(timeoutMs: Int): List<Any?> {
        val r = replies.poll(timeoutMs.toLong(), TimeUnit.MILLISECONDS) ?: throw IOException("O servidor não respondeu")
        if (r.firstOrNull() == "fim") throw failure ?: IOException("A conexão caiu")
        return r
    }

    private fun reply(call: Int, timeoutMs: Int): List<Any?> {
        while (true) {
            val r = next(timeoutMs)
            if ((r.getOrNull(1) as? Double)?.toInt() != call) continue
            if (r[0] == "_result") return r
            if (r[0] == "_error") throw RtmpRefused(problem(r) ?: "O servidor recusou")
        }
    }

    private fun status(timeoutMs: Int) {
        while (true) {
            val r = next(timeoutMs)
            if (r[0] != "onStatus") continue
            problem(r)?.let { throw RtmpRefused(it) }
            if ((r.getOrNull(3) as? Map<*, *>)?.get("code") == "NetStream.Publish.Start") return
        }
    }

    private companion object { const val CHUNK = 4096 }
}
