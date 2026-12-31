package br.com.dennysmapper.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import br.com.dennysmapper.app.AppViewModel
import br.com.dennysmapper.app.AutoPhase
import br.com.dennysmapper.app.UiState
import br.com.dennysmapper.drone.DroneState
import kotlin.math.roundToInt

/** Missão automática: começar, acompanhar, pausar, mudar a direção do que falta e continuar. */
@Composable
fun AutoPanel(vm: AppViewModel, s: UiState, d: DroneState, toPlans: () -> Unit) = Glass(Modifier.fillMaxWidth()) {
    var confirm by remember { mutableStateOf(false) }
    var restart by remember { mutableStateOf(false) }
    val a = s.auto
    val plan = s.plan
    val started = s.session != null
    Title(s.area?.name?.let { "Voo automático · $it" } ?: "Voo automático")
    a.message?.let { Text(it, color = if (a.phase == AutoPhase.DONE) Mint else Amber, modifier = Modifier.padding(top = 6.dp)) }
    if (a.phase.active) {
        Text(a.step, color = Ink, modifier = Modifier.padding(top = 6.dp))
        LinearProgressIndicator(progress = { if (a.total == 0) 0f else (a.photos.toFloat() / a.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp))
        Text("${a.photos} de ${a.total} fotos" + if (a.photoFailures > 0) " · ${a.photoFailures} recusadas" else "", color = Soft)
        Text("Mexer nos manches ou apertar pausa no controle também devolve o comando a você.", color = Soft, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
        return@Glass
    }
    if (plan == null) {
        Text(s.planError ?: "Escolha um plano de voo para começar.", color = Soft, modifier = Modifier.padding(vertical = 8.dp))
        GlassButton("Abrir planos de voo", Modifier.fillMaxWidth(), active = true) { toPlans() }
        return@Glass
    }
    Text((if (started) "Faltam " else "") + "${plan.photoCount} fotos · ${num(plan.distanceM / 1000, 2)} km · cerca de ${num(plan.estimatedTimeS / 60, 0)} min", color = Soft, modifier = Modifier.padding(vertical = 6.dp))
    if (started) {
        var angle by remember(plan.azimuthDeg) { mutableStateOf((plan.azimuthDeg % 180).toFloat()) }
        Text("Direção das linhas que faltam: ${angle.roundToInt()}°")
        Slider(angle, { angle = it }, valueRange = 0f..179f, onValueChangeFinished = { vm.edit(s.form.copy(azimuth = "${angle.roundToInt()}")) })
    }
    if (s.obstacles.isNotEmpty()) Text("Para iniciar, resolva:", color = Ink, modifier = Modifier.padding(top = 4.dp))
    s.obstacles.forEach { Text("• $it", color = Amber, style = MaterialTheme.typography.bodyMedium) }
    GlassButton(
        if (started) "Continuar de onde parou" else if (a.phase == AutoPhase.DONE) "Refazer missão" else "Iniciar missão", Modifier.fillMaxWidth().padding(top = 8.dp),
        enabled = s.obstacles.isEmpty() && !a.returning, active = s.obstacles.isEmpty() && !a.returning,
    ) { confirm = true }
    if (started) GlassButton("Refazer desde o início", Modifier.fillMaxWidth().padding(top = 8.dp), color = Danger) { restart = true }

    if (confirm) {
        var checked by remember { mutableStateOf(false) }
        val lost = d.lostSignalAction.orEmpty().uppercase().let { n -> when { "HOME" in n -> "voltar para casa"; "HOVER" in n -> "parar no ar"; "LAND" in n -> "pousar"; else -> "não informado" } }
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(if (d.flying == true) "Entregar o comando ao app?" else "Decolar e voar sozinho?") },
            text = {
                Column {
                    Text(
                        (if (d.flying == true) "" else "O drone decola, ") + "sobe a ${s.form.height} m em linha reta, vai até a rota, fotografa e volta para casa no fim ou com a bateria em ${s.returnBattery}%.\n\n" +
                            "Altura de retorno: ${d.returnHeightM?.let { "$it m" } ?: "não informada"}\nSe perder o sinal: $lost\n\n" +
                            "O app não desvia de obstáculos. Fique com o controle na mão e o drone à vista.",
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked, { checked = it })
                        Text("A subida, a rota e o retorno estão livres de árvores, fios e pessoas")
                    }
                }
            },
            confirmButton = { TextButton({ confirm = false; vm.startAuto() }, enabled = checked) { Text(if (d.flying == true) "Iniciar" else "Decolar") } },
            dismissButton = { TextButton({ confirm = false }) { Text("Cancelar") } },
        )
    }
    if (restart) AlertDialog(
        onDismissRequest = { restart = false },
        title = { Text("Refazer desde o início?") },
        text = { Text("O app esquece o que já foi fotografado neste talhão e volta à missão inteira. As fotos no cartão não são apagadas.") },
        confirmButton = { TextButton({ restart = false; vm.restartMission() }) { Text("Recomeçar") } },
        dismissButton = { TextButton({ restart = false }) { Text("Cancelar") } },
    )
}
