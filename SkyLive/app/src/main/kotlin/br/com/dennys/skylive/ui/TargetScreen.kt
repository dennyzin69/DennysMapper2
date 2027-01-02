package br.com.dennys.skylive.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import br.com.dennys.live.Chat
import br.com.dennys.live.Platform
import br.com.dennys.live.Target
import br.com.dennys.skylive.LiveState
import br.com.dennys.skylive.LiveViewModel
import br.com.dennys.skylive.UiState

@Composable
fun TargetsScreen(vm: LiveViewModel, s: UiState, live: LiveState, edit: (Target?) -> Unit) = ScrollScreen {
    if (s.targets.isEmpty()) Text("Cadastre aqui para onde a live vai. Cada plataforma dá um endereço e uma chave.", color = Soft)
    s.targets.forEach { TargetRow(vm, it, live, edit) }
    if (live.active) Hint("Para mudar os destinos, encerre a live.", Amber) else GlassButton("+ Adicionar destino", Modifier.fillMaxWidth(), active = s.targets.isEmpty()) { edit(null) }
}

private fun help(p: Platform) = when (p) {
    Platform.YOUTUBE -> "No YouTube Studio, abra Criar e Transmitir ao vivo e copie a Chave de transmissão. O canal precisa estar liberado para lives; a primeira liberação pode levar 24 horas."
    Platform.TWITCH -> "No painel da Twitch, abra Configurações e Transmissão e copie a Chave de transmissão principal."
    Platform.INSTAGRAM -> "No instagram.com pelo navegador, no modo computador, crie um Vídeo ao vivo e copie o endereço e a chave. A chave muda a cada live, e o Instagram exige conta profissional pública com pelo menos 1.000 seguidores."
    Platform.TIKTOK -> "Só funciona se o TikTok tiver liberado a chave de transmissão na sua conta. Copie o endereço e a chave que ele mostra."
    Platform.OTHER -> "Serve para qualquer plataforma que dê um endereço rtmp:// ou rtmps:// e uma chave."
}

@Composable
fun TargetScreen(vm: LiveViewModel, old: Target?, done: () -> Unit) = ScrollScreen {
    var platform by rememberSaveable { mutableStateOf(old?.platform ?: Platform.YOUTUBE) }
    var name by rememberSaveable { mutableStateOf(old?.name ?: Platform.YOUTUBE.label) }
    var server by rememberSaveable { mutableStateOf(old?.server ?: Platform.YOUTUBE.server) }
    var key by rememberSaveable { mutableStateOf(old?.key ?: "") }
    var chat by rememberSaveable { mutableStateOf(old?.chat ?: "") }
    var show by remember { mutableStateOf(false) }
    var sure by remember { mutableStateOf(false) }
    if (old == null) Platform.entries.chunked(3).forEach { row ->
        Choice(row.map { it to it.label }, platform) { p ->
            if (name.isBlank() || name == platform.label) name = p.label
            if (server.isBlank() || server == platform.server) server = p.server
            platform = p
        }
    }
    Hint(help(platform))
    Field("Nome", name) { name = it }
    Field("Endereço do servidor", server, KeyboardType.Uri) { server = it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Field("Chave da live", key, KeyboardType.Password, Modifier.weight(1f), hidden = !show) { key = it }
        GlassButton(if (show) "Esconder" else "Ver") { show = !show }
    }
    Hint("A chave é como uma senha: fica só neste celular e não aparece em nenhum registro. Não mostre a ninguém.")
    if (platform == Platform.YOUTUBE) Field("Link da live, para ver os comentários (opcional)", chat, KeyboardType.Uri) { chat = it }
    if (platform == Platform.TWITCH) Field("Seu canal, para ver os comentários (opcional)", chat) { chat = it }
    val made = Target(old?.id ?: "", platform, name.trim().ifBlank { platform.label }, server.trim(), key.trim(), chat.trim(), old?.on ?: true)
    val problem = made.problem() ?: when {
        chat.isBlank() -> null
        platform == Platform.YOUTUBE && Chat.youtubeId(chat) == null -> "Esse link não é de um vídeo do YouTube"
        platform == Platform.TWITCH && Chat.twitchChannel(chat) == null -> "Escreva só o nome do canal da Twitch"
        else -> null
    }
    if (problem != null && (key.isNotBlank() || old != null)) Hint(problem, Amber)
    GlassButton("Salvar", Modifier.fillMaxWidth(), enabled = problem == null, active = problem == null) { vm.saveTarget(if (old == null) made.copy(id = vm.newTargetId()) else made); vm.say("${made.name} salvo"); done() }
    if (old != null) GlassButton(if (sure) "Toque de novo para apagar" else "Apagar destino", Modifier.fillMaxWidth(), color = Danger) { if (sure) { vm.deleteTarget(old.id); done() } else sure = true }
}

@Composable
private fun Field(label: String, value: String, type: KeyboardType = KeyboardType.Text, modifier: Modifier = Modifier.fillMaxWidth(), hidden: Boolean = false, change: (String) -> Unit) = OutlinedTextField(
    value, change, modifier, label = { Text(label) }, singleLine = true, textStyle = MaterialTheme.typography.bodyLarge, keyboardOptions = KeyboardOptions(keyboardType = type),
    visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
)
