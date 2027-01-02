package br.com.dennys.skylive.ui

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import br.com.dennys.live.Chat
import br.com.dennys.live.ChatMessage
import br.com.dennys.live.Platform
import br.com.dennys.live.Target
import br.com.dennys.skylive.UiState

/** Comentários, só para o piloto. Instagram e TikTok não deixam outros apps lerem os deles. */
@Composable
fun ChatPanel(s: UiState, edit: (Target?) -> Unit, modifier: Modifier) = Box(modifier.background(PanelColor)) {
    Compact(0.86f) {
        Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp)) {
            val places = listOf(Platform.YOUTUBE, Platform.TWITCH).filter { p -> s.targets.any { it.platform == p } }
            var tab by rememberSaveable { mutableStateOf(Platform.YOUTUBE) }
            val shown = if (tab in places) tab else places.firstOrNull()
            if (places.size > 1) Choice(places.map { it to it.label }, shown) { tab = it } else Title("Comentários" + (shown?.let { " · ${it.label}" } ?: ""))
            val target = shown?.let(s::chatOf)
            Box(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp)) {
                when {
                    target == null -> Hint("Os comentários do YouTube e da Twitch aparecem aqui depois que você adicionar esses destinos.")
                    shown == Platform.YOUTUBE -> {
                        val id = Chat.youtubeId(target.chat)
                        if (id == null) Missing("Cole no destino ${target.name} o link desta live do YouTube.", target, edit) else YoutubeChat(id)
                    }
                    Chat.twitchChannel(target.chat) == null -> Missing("Escreva no destino ${target.name} o nome do seu canal na Twitch.", target, edit)
                    s.twitch.isEmpty() -> Hint(if (s.twitchOn) "Conectado. Esperando os comentários." else "Conectando aos comentários")
                    else -> Messages(s.twitch)
                }
            }
        }
    }
}

@Composable
private fun Missing(text: String, t: Target, edit: (Target?) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { Hint(text); GlassButton("Abrir ${t.name}", Modifier.fillMaxWidth()) { edit(t) } }

@Composable
private fun Messages(list: List<ChatMessage>) {
    val state = rememberLazyListState()
    LaunchedEffect(list.size, list.lastOrNull()) { state.scrollToItem(list.lastIndex) }
    LazyColumn(Modifier.fillMaxSize(), state = state, verticalArrangement = Arrangement.spacedBy(9.dp, Alignment.Bottom)) {
        items(list) { m ->
            Text(buildAnnotatedString {
                withStyle(SpanStyle(color = nameColor(m.color), fontWeight = FontWeight.Bold)) { append(m.from) }
                append(" ${m.text}")
            }, color = Ink, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** A cor é do próprio comentarista; as escuras são clareadas para dar para ler. */
private fun nameColor(rgb: Int?): Color {
    val c = (rgb ?: 0xB794F6)
    val parts = listOf(c shr 16 and 255, c shr 8 and 255, c and 255)
    val light = parts[0] * 3 + parts[1] * 6 + parts[2]
    val (r, g, b) = if (light > 1150) parts else parts.map { (it + 255) / 2 }
    return Color(0xFF000000L or (r.toLong() shl 16) or (g.toLong() shl 8) or b.toLong())
}

/** A janela de comentários do próprio YouTube, sem conta. Só abre páginas do YouTube. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun YoutubeChat(id: String) = key(id) {
    AndroidView(
        factory = { context ->
            WebView(context).apply {
                setBackgroundColor(0xFF11161A.toInt())
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                // O YouTube só oferece esta janela para navegadores de computador.
                settings.userAgentString = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = request.url.host?.let { it == "www.youtube.com" || it == "consent.youtube.com" } != true
                }
                loadUrl("https://www.youtube.com/live_chat?is_popout=1&dark_theme=1&v=$id")
            }
        },
        modifier = Modifier.fillMaxSize(),
        onRelease = { it.stopLoading(); it.destroy() },
    )
}
