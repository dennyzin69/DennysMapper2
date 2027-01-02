package br.com.dennys.live

import org.junit.Assert.*
import org.junit.Test
import java.io.DataInputStream
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.TimeUnit

class LiveTest {
    private val sps = byteArrayOf(0x67, 0x42, 0xC0.toByte(), 0x1F, 1, 2)
    private val pps = byteArrayOf(0x68, 5, 6)
    private val mark = byteArrayOf(0, 0, 0, 1)

    @Test fun enderecos() {
        val y = RtmpUrl.parse(" rtmps://a.rtmps.youtube.com/live2 ", " abcd-1234 ")
        assertEquals(RtmpUrl(true, "a.rtmps.youtube.com", 443, "live2", "abcd-1234"), y); assertFalse(y.toString().contains("abcd"))
        assertEquals(RtmpUrl(false, "x.com", 1936, "app/sala", "k?a=1"), RtmpUrl.parse("rtmp://x.com:1936/app/sala/", "k?a=1"))
        assertEquals("chave", RtmpUrl.parse("rtmp://x.com/app/chave", "").key)
        for ((s, k) in listOf("http://x.com/app" to "k", "rtmp://x.com/app" to "", "x.com" to "k", "rtmp://x.com/app" to "a b")) assertTrue(runCatching { RtmpUrl.parse(s, k) }.isFailure)
    }

    @Test fun empacotaVideo() {
        val frame = mark + sps + byteArrayOf(0, 0, 1) + pps + mark + byteArrayOf(0x65, 9, 9, 9)
        assertEquals(listOf(7, 8, 5), Flv.units(frame).map(Flv::type))
        assertArrayEquals(sps, Flv.units(frame)[0])
        val v = Flv.video(frame, true)!!
        assertArrayEquals(byteArrayOf(0x17, 1, 0, 0, 0, 0, 0, 0, 4, 0x65, 9, 9, 9), v)
        assertNull(Flv.video(mark + sps, false))
        val h = Flv.videoHeader(sps, pps)
        assertEquals(1, h[5].toInt()); assertEquals(0x42, h[6].toInt())
        assertArrayEquals(byteArrayOf(0xAF.toByte(), 0, 0x12, 0x08), Flv.audioHeader(44100, 1))
    }

    @Test fun comandos() {
        val v = Amf0.read(Amf0.write("connect", 1, mapOf("app" to "live", "ok" to true), null, "ação"))
        assertEquals(listOf("connect", 1.0, mapOf("app" to "live", "ok" to true), null, "ação"), v)
    }

    @Test fun comentarios() {
        val m = Chat.twitch("@badge-info=;color=#1E90FF;display-name=Leo_Dev :leo_dev!leo_dev@leo_dev.tmi.twitch.tv PRIVMSG #canal :isso é : ao vivo?")!!
        assertEquals("Leo_Dev", m.from); assertEquals("isso é : ao vivo?", m.text); assertEquals(0x1E90FF, m.color)
        assertEquals("ana", Chat.twitch(":ana!ana@x PRIVMSG #c :oi")!!.from)
        assertNull(Chat.twitch("PING :tmi.twitch.tv")); assertNull(Chat.twitch(":x JOIN #c"))
        assertEquals("meucanal", Chat.twitchChannel("https://www.twitch.tv/MeuCanal?x=1")); assertEquals("meucanal", Chat.twitchChannel("@meucanal")); assertNull(Chat.twitchChannel("a b"))
        for (l in listOf("https://youtube.com/live/abcdefghijk?feature=share", "https://www.youtube.com/watch?v=abcdefghijk&t=1", "https://youtu.be/abcdefghijk", "https://studio.youtube.com/video/abcdefghijk/livestreaming", "abcdefghijk")) assertEquals(l, "abcdefghijk", Chat.youtubeId(l))
        assertNull(Chat.youtubeId("https://x.com/abcdefghijk"))
    }

    @Test fun qualidadeSegueAInternet() {
        val b = BitrateControl(3_000_000)
        assertNull(b.tick(listOf(0), false))
        assertEquals(2_100_000, b.tick(listOf(2_000), false)); assertNull(b.tick(listOf(2_000), false))
        repeat(40) { b.tick(listOf(5_000), true) }; assertEquals(500_000, b.current)
        repeat(300) { b.tick(listOf(0), false) }; assertEquals(3_000_000, b.current)
        assertNull(b.tick(emptyList(), false))
    }

    @Test fun destinosGuardados() {
        val a = Target("1", Platform.YOUTUBE, "Canal & cia", "rtmps://a.rtmps.youtube.com/live2", "ab&c=1", "https://youtu.be/abcdefghijk"); val b = Target("2", Platform.OTHER, "x", "", "", on = false)
        assertEquals(listOf(a, b), Target.decode(Target.encode(listOf(a, b)) + "\nlixo")); assertNull(a.problem()); assertNotNull(b.problem()); assertFalse("$a".contains("ab&c"))
        assertEquals(emptyList<Target>(), Target.decode(""))
    }

    @Test fun ritmoDosQuadros() {
        val p = Pacer(); var last = -1L; var worst = 0L; val gaps = ArrayList<Long>()
        // 30 quadros por segundo chegando aos pares.
        for (i in 0 until 900) { val at = 1000 + (i / 2) * 67L; val t = p.stamp(at); assertTrue(t > last); if (i > 100) { worst = maxOf(worst, Math.abs(t - at)); gaps += t - last }; last = t }
        assertTrue("$worst", worst < 80); assertTrue("${gaps.max()}", gaps.max() < 50)
        // Depois de uma parada volta ao relógio na hora.
        assertEquals(60_000L, p.stamp(60_000))
    }

    /** Servidor que aceita a conexão e para de ler: o envio não pode travar quem filma nem guardar vídeo para sempre. */
    @Test fun servidorTravadoNaoAcumula() {
        ServerSocket(0).use { server ->
            Thread { runCatching { server.accept().use { Thread.sleep(6_000) } } }.apply { isDaemon = true }.start()
            val s = Sender(RtmpUrl(false, "127.0.0.1", server.localPort, "a", "k"), StreamFormat(1280, 720, 30, 2_000_000, 44100, 96_000), { System.nanoTime() / 1_000_000 }, {})
            s.setHeader(Flv.videoHeader(sps, pps)); s.start()
            val t = System.nanoTime(); repeat(2_000) { s.video(ByteArray(50_000), it % 60 == 0, it * 33L) }
            assertTrue((System.nanoTime() - t) / 1_000_000 < 2_000); assertEquals(0, s.delayMs()); s.stop()
        }
    }

    /** Envia um vídeo de verdade para o ffmpeg, que faz o papel da plataforma, e confere o que chegou. */
    @Test fun transmiteParaUmServidorDeVerdade() {
        val ffmpeg = File("/usr/local/bin/ffmpeg").takeIf { it.canExecute() } ?: File("/usr/bin/ffmpeg").takeIf { it.canExecute() } ?: return
        val dir = File.createTempFile("live", "").apply { delete(); mkdirs() }
        fun run(vararg a: String) = ProcessBuilder(ffmpeg.path, "-hide_banner", "-loglevel", "error", "-y", *a).redirectErrorStream(true).redirectOutput(File(dir, "log${System.nanoTime()}.txt")).start()
        val raw = File(dir, "v.h264"); val adts = File(dir, "a.aac"); val got = File(dir, "recebido.flv")
        val enc = run("-f", "lavfi", "-i", "testsrc2=s=1280x720:r=30:d=6", "-c:v", "libx264", "-preset", "ultrafast", "-bf", "0", "-g", "60", "-b:v", "2M", "-x264-params", "slices=1", raw.path)
        enc.waitFor(60, TimeUnit.SECONDS); if (enc.exitValue() != 0) return
        run("-f", "lavfi", "-i", "sine=440:r=44100:d=6", "-ac", "1", "-c:a", "aac", "-b:a", "96k", adts.path).waitFor(60, TimeUnit.SECONDS)
        val port = ServerSocket(0).use { it.localPort }
        val server = run("-listen", "1", "-i", "rtmp://127.0.0.1:$port/live/chave", "-c", "copy", got.path)
        Thread.sleep(1_500)
        // Junta as unidades em quadros, como o codificador do Android entrega.
        val units = Flv.units(raw.readBytes())
        val frames = ArrayList<ByteArray>(); var acc = ByteArray(0)
        for (u in units) { acc += mark + u; if (Flv.type(u) in listOf(1, 5)) { frames += acc; acc = ByteArray(0) } }
        assertEquals(180, frames.size)
        val sounds = ArrayList<ByteArray>()
        DataInputStream(adts.inputStream()).use { i -> while (true) { val h = ByteArray(7); if (i.read(h) < 7) break; val n = ((h[3].toInt() and 3) shl 11) or ((h[4].toInt() and 0xFF) shl 3) or ((h[5].toInt() and 0xFF) ushr 5); sounds += ByteArray(n - 7).also { i.readFully(it) } } }
        var asked = 0
        val s = Sender(RtmpUrl.parse("rtmp://127.0.0.1:$port/live", "chave"), StreamFormat(1280, 720, 30, 2_000_000, 44100, 96_000), { System.nanoTime() / 1_000_000 }, { asked++ })
        s.setHeader(Flv.videoHeader(units.first { Flv.type(it) == 7 }, units.first { Flv.type(it) == 8 })); s.start()
        val limit = System.nanoTime() + 8_000_000_000; while (s.status.phase != SendPhase.LIVE && System.nanoTime() < limit) Thread.sleep(20)
        assertEquals("${s.status}", SendPhase.LIVE, s.status.phase); assertTrue(asked >= 1)
        var a = 0
        frames.forEachIndexed { i, f ->
            val at = 5_000 + i * 1000L / 30
            s.video(Flv.video(f, i % 60 == 0)!!, i % 60 == 0, at)
            while (a < sounds.size && a * 1024 * 1000L / 44100 <= i * 1000L / 30) { s.audio(Flv.audio(sounds[a]), 5_000 + a * 1024 * 1000L / 44100); a++ }
            Thread.sleep(8)
        }
        Thread.sleep(500); s.stop(); server.waitFor(15, TimeUnit.SECONDS)
        val probe = ProcessBuilder("ffprobe", "-v", "error", "-count_frames", "-show_entries", "stream=codec_name,width,height,nb_read_frames,sample_rate", "-of", "compact", got.path).redirectErrorStream(true).start()
        val info = probe.inputStream.bufferedReader().readText()
        assertTrue(info, info.contains("codec_name=h264") && info.contains("width=1280") && info.contains("codec_name=aac") && info.contains("sample_rate=44100"))
        val count = Regex("h264.*nb_read_frames=(\\d+)").find(info)!!.groupValues[1].toInt()
        assertTrue("quadros: $info", count >= 178)
        val check = run("-i", got.path, "-f", "null", "-"); check.waitFor(30, TimeUnit.SECONDS); assertEquals(0, check.exitValue())
        assertEquals("", dir.listFiles()!!.filter { it.name.startsWith("log") }.maxByOrNull { it.lastModified() }!!.readText().trim())
        dir.deleteRecursively()
    }
}
