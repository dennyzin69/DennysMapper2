package br.com.dennysmapper.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import br.com.dennysmapper.app.AppViewModel
import br.com.dennysmapper.app.UiState
import br.com.dennysmapper.drone.DroneState
import br.com.dennysmapper.planner.SpotAction
import kotlin.math.roundToInt

/** Opções lado a lado, uma só ligada. */
@Composable
fun <T> Choice(items: List<Pair<T, String>>, current: T, pick: (T) -> Unit) = Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(Color(0xFF222C31)).padding(3.dp)) {
    items.forEach { (v, label) ->
        val on = v == current
        Box(Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(11.dp)).background(if (on) Mint else Color.Transparent).clickable { pick(v) }.padding(4.dp), contentAlignment = Alignment.Center) {
            Text(label, color = if (on) Night else Ink, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2)
        }
    }
}

/** Limites do voo. Com o drone ligado mostram e gravam o que está nele; valem também no voo manual. */
@Composable
fun FlightLimits(vm: AppViewModel, s: UiState, d: DroneState) = Glass(Modifier.fillMaxWidth()) {
    val on = d.aircraftConnected
    var height by remember(d.heightLimitM, s.maxHeight, on) { mutableStateOf(d.heightLimitM?.takeIf { on } ?: s.maxHeight.roundToInt()) }
    var distance by remember(d.distanceLimitM, d.distanceLimitOn, s.maxDistance, on) { mutableStateOf(d.distanceLimitM?.takeIf { on && d.distanceLimitOn == true } ?: s.maxDistance.roundToInt()) }
    var back by remember(d.returnHeightM, on) { mutableStateOf(d.returnHeightM?.takeIf { on } ?: 60) }
    val heights = d.heightLimitRange ?: 20..500
    Limit("Altura máxima", "Até onde o drone sobe", height, heights, 5) { height = it; if (back > it) back = it }
    // Num controle que fosse até o limite da DJI, de quilômetros, não daria para acertar 300 m.
    Limit("Distância máxima", "Até onde se afasta da base", distance, (d.distanceLimitRange ?: 15..5000).let { it.first..maxOf(distance, minOf(it.last, 2000)) }, 10) { distance = it }
    Limit("Altura do RTH", "Altura para voltar à base", back, (d.returnHeightRange ?: 20..500).let { it.first..minOf(it.last, maxOf(height, it.first)) }, 5, enabled = on) { back = it }
    if (height > 120) Text("Acima de 120 m o voo precisa de autorização.", color = Amber, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
    Text(if (on) "A menos de 50 m da base, o drone pode voltar sem subir até a altura do RTH." else "Conecte o drone para gravar nele e mudar a altura do RTH.", color = Soft, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
    val busy = s.auto.phase.active
    GlassButton(if (busy) "Pause a missão para mudar" else if (on) "Salvar no drone" else "Salvar no app", Modifier.fillMaxWidth().padding(top = 10.dp), enabled = !busy, active = !busy) { vm.setFlightLimits(height, distance, back) }
}

@Composable
private fun Limit(name: String, detail: String, value: Int, range: IntRange, step: Int, enabled: Boolean = true, change: (Int) -> Unit) = Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
    fun set(v: Int) = change(v.coerceIn(range))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, color = Ink, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(detail, color = Soft, style = MaterialTheme.typography.bodySmall, maxLines = 2)
        }
        GlassButton("−", enabled = enabled && value > range.first) { set((value - 1) / step * step) }
        Text("$value m", color = if (enabled) Ink else Soft, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1, modifier = Modifier.width(76.dp))
        GlassButton("+", enabled = enabled && value < range.last) { set((value / step + 1) * step) }
    }
    if (range.last > range.first) Slider(value.coerceIn(range).toFloat(), { set((it / step).roundToInt() * step) }, valueRange = range.first.toFloat()..range.last.toFloat(), enabled = enabled)
}

/** Último passo para seguir os pontos da pasta: conferir, escolher o que fazer em cada um e arrastar. */
@Composable
fun FollowCard(vm: AppViewModel, s: UiState, d: DroneState, modifier: Modifier, close: () -> Unit) {
    val spots = s.folderSpots
    val stop = s.spotStop?.takeIf { it.first == s.folder && it.second in 1 until spots.size }?.second
    var first by remember(stop) { mutableStateOf(stop ?: 0) }
    Column(modifier.clip(RoundedCornerShape(20.dp)).background(Color(0xF511181C)).padding(10.dp).width(400.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Title("Seguir pontos · ${folderLabel(s.folder.orEmpty())}")
        if (stop != null) Choice(listOf(stop to "Continuar do ponto ${stop + 1}", 0 to "Começar do ponto 1"), first) { first = it }
        Choice(SpotAction.entries.map { it to it.label }, s.spotAction) { vm.setSpotAction(it) }
        val low = spots.mapNotNull { it.heightM }.minOrNull()
        Text(
            (if (low != null && low < 10) "Há ponto a só ${num(low)} m de altura. " else "") + "Decole do mesmo lugar em que coletou: as alturas contam da decolagem. O app não desvia de obstáculos, e no fim o drone volta para a base.",
            color = if (low != null && low < 10) Amber else Ink, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
        )
        SlideToFly(if (d.flying == true) "Arraste para iniciar" else "Arraste para decolar", Modifier, null, { close(); vm.followSpots(first) }, 60_000) { close() }
    }
}
