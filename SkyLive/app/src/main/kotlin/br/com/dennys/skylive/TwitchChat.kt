package br.com.dennys.skylive

import br.com.dennys.live.Chat
import br.com.dennys.live.ChatMessage
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.retryWhen
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Lê os comentários de um canal da Twitch, sem conta e sem enviar nada. Se cair, liga de novo. */
object TwitchChat {
    private val http by lazy { OkHttpClient.Builder().pingInterval(30, TimeUnit.SECONDS).build() }

    fun messages(channel: String, connected: (Boolean) -> Unit): Flow<ChatMessage> = callbackFlow {
        val socket = http.newWebSocket(Request.Builder().url("wss://irc-ws.chat.twitch.tv:443").build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("CAP REQ :twitch.tv/tags")
                webSocket.send("NICK justinfan${(10_000..99_999).random()}")
                webSocket.send("JOIN #$channel")
            }

            override fun onMessage(webSocket: WebSocket, text: String) = text.split("\r\n").forEach { line ->
                if (line.startsWith("PING")) webSocket.send("PONG" + line.removePrefix("PING"))
                else if (" JOIN #" in line) connected(true)
                else Chat.twitch(line)?.let { trySend(it) }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); close(IOException("encerrado")) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { close(IOException(t)) }
        })
        awaitClose { socket.cancel() }
    }.retryWhen { _, _ -> connected(false); delay(5_000); true }
}
