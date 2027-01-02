package br.com.dennysmapper.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import br.com.dennysmapper.app.UiState
import br.com.dennysmapper.drone.DroneState
import kotlinx.coroutines.delay

/** Primeiro passo: o que o drone vai fazer e o que o piloto precisa conferir. */
@Composable
fun LaunchDialog(s: UiState, d: DroneState, ok: () -> Unit, cancel: () -> Unit) {
    val lost = d.lostSignalAction.orEmpty().uppercase().let { n -> when { "HOME" in n -> "voltar para casa"; "HOVER" in n -> "parar no ar"; "LAND" in n -> "pousar"; else -> "não informado" } }
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(if (d.flying == true) "Entregar o comando ao app?" else "Decolar e voar sozinho?") },
        text = {
            Text(
                "${s.area?.name.orEmpty()}: ${s.plan?.photoCount ?: 0} fotos.\n\n" +
                    (if (d.flying == true) "" else "O drone decola, ") + "sobe a ${s.form.height} m em linha reta, vai até a rota, fotografa e volta para casa no fim ou com a bateria em ${s.returnBattery}%.\n\n" +
                    "Altura de retorno: ${d.returnHeightM?.let { "$it m" } ?: "não informada"}\nSe perder o sinal: $lost\n\n" +
                    "O app não desvia de obstáculos. Toque em OK só se a subida, a rota e o retorno estiverem livres de árvores, fios e pessoas.",
            )
        },
        confirmButton = { TextButton(ok) { Text("OK, caminho livre") } },
        dismissButton = { TextButton(cancel) { Text("Cancelar") } },
    )
}

/** Segundo passo: só vale arrastar do começo ao fim e soltar lá. Soltar antes volta ao início. */
@Composable
fun SlideToFly(label: String, modifier: Modifier, hint: String? = null, done: () -> Unit, timeoutMs: Long = 20_000, cancel: () -> Unit) {
    val finish by rememberUpdatedState(done)
    val giveUp by rememberUpdatedState(cancel)
    // Esquecido na tela, some: um toque sem querer não pode decolar o drone.
    LaunchedEffect(Unit) { delay(timeoutMs); giveUp() }
    Column(modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(24.dp)).background(Color(0xF011181C)).padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (hint != null) Text(hint, color = Ink, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.width(300.dp).padding(bottom = 10.dp))
        BoxWithConstraints(Modifier.width(300.dp).height(58.dp).clip(CircleShape).background(Color(0xFF22302C)).border(1.dp, Mint, CircleShape)) {
            val density = LocalDensity.current
            val travel = with(density) { (maxWidth - 58.dp).toPx() }
            val knob = with(density) { 58.dp.toPx() }
            var x by remember { mutableStateOf(0f) }
            var held by remember { mutableStateOf(false) }
            Text(if (x > travel * 0.95f) "Solte para voar" else label, color = Ink, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.Center).padding(start = 46.dp))
            Box(Modifier.offset(x = with(density) { x.toDp() }).size(58.dp).padding(4.dp).clip(CircleShape).background(Mint), contentAlignment = Alignment.Center) { Text("››", color = Night, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
            Box(Modifier.fillMaxSize().systemGestureExclusion().pointerInput(travel) {
                detectHorizontalDragGestures(
                    onDragStart = { held = it.x <= knob * 1.3f; x = 0f },
                    onDragEnd = { if (held && x > travel * 0.95f) finish(); x = 0f; held = false },
                    onDragCancel = { x = 0f; held = false },
                ) { change, amount -> change.consume(); if (held) x = (x + amount).coerceIn(0f, travel) }
            })
        }
        TextButton(cancel) { Text("Cancelar") }
    }
}
