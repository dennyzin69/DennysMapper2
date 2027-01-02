package br.com.dennys.live

data class ChatMessage(val from: String, val text: String, val color: Int? = null)

object Chat {
    /** Linha do chat da Twitch: "@tags :nome!... PRIVMSG #canal :texto". Outras linhas devolvem null. */
    fun twitch(line: String): ChatMessage? {
        var rest = line.trim()
        val tags = HashMap<String, String>()
        if (rest.startsWith("@")) {
            rest.substring(1).substringBefore(' ').split(';').forEach { tags[it.substringBefore('=')] = it.substringAfter('=', "") }
            rest = rest.substringAfter(' ', "")
        }
        if (!rest.startsWith(":")) return null
        val prefix = rest.substring(1).substringBefore(' ')
        val command = rest.substringAfter(' ', "")
        if (!command.startsWith("PRIVMSG ")) return null
        val text = command.substringAfter(" :", "").removePrefix("\u0001ACTION ").removeSuffix("\u0001")
        if (text.isBlank()) return null
        val name = tags["display-name"].orEmpty().ifBlank { prefix.substringBefore('!') }
        return ChatMessage(name, text, tags["color"]?.removePrefix("#")?.toIntOrNull(16))
    }

    /** Canal da Twitch, do link ou do nome. */
    fun twitchChannel(s: String): String? {
        val t = s.trim().removePrefix("@")
        val name = Regex("twitch\\.tv/(?:popout/)?([A-Za-z0-9_]+)").find(t)?.groupValues?.get(1) ?: t
        return name.lowercase().takeIf { Regex("[a-z0-9_]{2,25}").matches(it) }
    }

    /** Código do vídeo, de qualquer formato de link do YouTube. */
    fun youtubeId(s: String): String? {
        val t = s.trim()
        if (Regex("[A-Za-z0-9_-]{11}").matches(t)) return t
        if (!t.contains("youtu")) return null
        return Regex("(?:v=|youtu\\.be/|/live/|/video/|/embed/|/shorts/)([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])").find(t)?.groupValues?.get(1)
    }
}
