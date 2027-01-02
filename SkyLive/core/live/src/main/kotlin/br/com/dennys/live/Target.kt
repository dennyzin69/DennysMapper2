package br.com.dennys.live

import java.net.URLDecoder
import java.net.URLEncoder

/** Plataformas com endereço conhecido. As outras usam o endereço que elas mesmas informam. */
enum class Platform(val label: String, val server: String, val color: Long) {
    YOUTUBE("YouTube", "rtmps://a.rtmps.youtube.com/live2", 0xFFE5383B),
    TWITCH("Twitch", "rtmp://live.twitch.tv/app", 0xFF8B5CF6),
    INSTAGRAM("Instagram", "", 0xFFE1578A),
    TIKTOK("TikTok", "", 0xFF1FA9A4),
    OTHER("Outro", "", 0xFF64748B),
}

/** Um lugar para onde a live vai. [chat] é o link da live no YouTube ou o canal na Twitch, para ler os comentários. */
data class Target(val id: String, val platform: Platform, val name: String, val server: String, val key: String, val chat: String = "", val on: Boolean = true) {
    /** null = pronto; texto = o que falta. */
    fun problem(): String? = runCatching { RtmpUrl.parse(server, key) }.exceptionOrNull()?.message

    override fun toString() = "$name (${platform.label})"

    companion object {
        private fun e(s: String) = URLEncoder.encode(s, "UTF-8")
        private fun d(s: String) = URLDecoder.decode(s, "UTF-8")

        fun encode(list: List<Target>) = list.joinToString("\n") { t -> listOf(t.id, t.platform.name, t.name, t.server, t.key, t.chat, if (t.on) "1" else "0").joinToString("&", transform = ::e) }

        /** Uma linha estragada é ignorada sem perder as outras. */
        fun decode(text: String) = text.lines().mapNotNull { line ->
            runCatching {
                val f = line.split('&').map(::d)
                Target(f[0], Platform.entries.firstOrNull { it.name == f[1] } ?: Platform.OTHER, f[2], f[3], f[4], f[5], f[6] == "1").takeIf { it.id.isNotBlank() }
            }.getOrNull()
        }
    }
}

enum class Quality(val label: String, val width: Int, val height: Int, val bps: Int) {
    SAVE("Economia", 1280, 720, 1_800_000), GOOD("Boa", 1280, 720, 3_000_000), HIGH("Alta", 1920, 1080, 4_500_000);

    /** Internet necessária, com o som, para [count] destinos. */
    fun mbps(count: Int) = (bps + 96_000) / 1e6 * count.coerceAtLeast(1)
}

/**
 * Hora de cada quadro. O vídeo do drone chega pelo rádio aos solavancos; aqui o ritmo é alisado para a imagem correr lisa,
 * sem nunca se afastar do relógio, que é o mesmo do som.
 */
class Pacer {
    private var last = -1.0
    private var lastArrival = 0L
    private var step = 33.3

    fun stamp(arrival: Long): Long {
        if (last < 0) { last = arrival.toDouble(); lastArrival = arrival; return arrival }
        step += ((arrival - lastArrival).coerceIn(8, 120) - step) * 0.05
        lastArrival = arrival
        val expected = last + step
        val error = arrival - expected
        last = maxOf(last + 1, if (error > 150 || error < -150) arrival.toDouble() else expected + error * 0.1)
        return last.toLong()
    }
}
