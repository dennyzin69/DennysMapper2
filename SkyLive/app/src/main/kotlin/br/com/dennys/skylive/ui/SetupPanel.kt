package br.com.dennys.skylive.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import br.com.dennys.drone.CameraSetting
import br.com.dennys.drone.DroneState
import br.com.dennys.drone.VideoFormat
import br.com.dennys.drone.cameraLabel
import br.com.dennys.drone.rateLabel
import br.com.dennys.drone.resolutionLabel
import br.com.dennys.live.Quality
import br.com.dennys.live.SendPhase
import br.com.dennys.live.Target
import br.com.dennys.skylive.LiveState
import br.com.dennys.skylive.LiveViewModel
import br.com.dennys.skylive.UiState
import br.com.dennys.skylive.clock
import kotlin.math.roundToInt

val PanelColor = Color(0xFF11161A)
val Card = Color(0xFF1C2329)

/** Opções lado a lado, uma só ligada. */
@Composable
fun <T> Choice(items: List<Pair<T, String>>, current: T?, enabled: Boolean = true, pick: (T) -> Unit) = Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(Card).padding(3.dp)) {
    items.forEach { (v, label) ->
        val on = v == current
        Box(Modifier.weight(1f).heightIn(min = 42.dp).clip(RoundedCornerShape(11.dp)).background(if (on) Color.White else Color.Transparent).clickable(enabled = enabled) { pick(v) }.padding(3.dp), contentAlignment = Alignment.Center) {
            Text(label, color = if (on) Night else if (enabled) Ink else Soft, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1)
        }
    }
}

@Composable
fun Hint(text: String, color: Color = Soft) = Text(text, color = color, style = MaterialTheme.typography.bodySmall)

@Composable
fun Toggle(name: String, on: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(Card).clickable(enabled = enabled) { change(!on) }.padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(name, color = Ink, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
    Switch(on, { change(it) }, enabled = enabled, colors = SwitchDefaults.colors(checkedTrackColor = LiveRed, checkedThumbColor = Color.White))
}

@Composable
fun SetupPanel(vm: LiveViewModel, s: UiState, d: DroneState, live: LiveState, tab: SetupTab, pick: (SetupTab) -> Unit, edit: (Target?) -> Unit, close: () -> Unit, modifier: Modifier) = Box(modifier.background(PanelColor)) {
    Compact(0.86f) {
        Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp)) {
            Choice(SetupTab.entries.map { it to it.label }, tab) { pick(it) }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (tab) {
                    SetupTab.CAMERA -> CameraTab(vm, d)
                    SetupTab.VIDEO -> VideoTab(vm, s, d)
                    SetupTab.LIVE -> LiveTab(vm, s, live, edit)
                    SetupTab.FLIGHT -> FlightTab(vm, d)
                }
            }
        }
    }
}

/** Só mostra as opções que a própria câmera informa aceitar. */
@Composable
private fun CameraTab(vm: LiveViewModel, d: DroneState) {
    if (!d.cameraConnected) return Hint("Ligue o drone para ver os ajustes da câmera.")
    val manual = d.camera[CameraSetting.EXPOSURE] == "MANUAL"
    CameraSetting.entries.forEach { c ->
        // ISO e obturador só valem no manual; a compensação, só no automático.
        if (when (c) { CameraSetting.SHUTTER, CameraSetting.ISO -> !manual; CameraSetting.EV -> manual; else -> false }) return@forEach
        val now = d.camera[c]
        val options = d.cameraOptions[c].orEmpty().filter { c != CameraSetting.SHUTTER || (it.startsWith("SHUTTER_SPEED1_") && (it.removePrefix("SHUTTER_SPEED1_").toIntOrNull() ?: 0) in 24..8000) }
        Hint(c.label + if (options.size > 1) "" else ": ${now?.let(::cameraLabel) ?: "não informado"}")
        if (options.size in 2..3) Choice(options.map { it to cameraLabel(it) }, now) { v -> vm.command("${c.label}: ${cameraLabel(v)}") { setCamera(c, v, it) } }
        else if (options.size > 3) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { v ->
                val on = v == now
                Box(Modifier.heightIn(min = 42.dp).clip(RoundedCornerShape(11.dp)).background(if (on) Color.White else Card).clickable { vm.command("${c.label}: ${cameraLabel(v)}") { setCamera(c, v, it) } }.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                    Text(cameraLabel(v), color = if (on) Night else Ink, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
    }
    if (!manual) Hint("Para escolher ISO e obturador, passe a exposição para Manual.")
}

@Composable
private fun VideoTab(vm: LiveViewModel, s: UiState, d: DroneState) {
    val now = d.videoFormat
    val free = d.cameraConnected && !d.recording
    Hint("Gravação no cartão do drone")
    if (d.videoFormats.isEmpty()) Hint(if (d.cameraConnected) "A câmera ainda não informou as opções." else "Ligue o drone para ver as opções.")
    else {
        val sizes = d.videoFormats.map { it.resolution }.distinct()
        fun rates(r: String) = d.videoFormats.filter { it.resolution == r }.map { it.rate }.distinct()
        sizes.chunked(3).forEach { row -> Choice(row.map { it to resolutionLabel(it) }, now?.resolution, free) { r -> val f = rates(r); vm.setVideo(VideoFormat(r, now?.rate?.takeIf { it in f } ?: f.firstOrNull { "30" in it } ?: f.first())) } }
        if (now != null && rates(now.resolution).isNotEmpty()) {
            Hint("Quadros por segundo")
            rates(now.resolution).chunked(4).forEach { row -> Choice(row.map { it to rateLabel(it) }, now.rate, free) { vm.setVideo(VideoFormat(now.resolution, it)) } }
        }
        if (d.recording) Hint("Pare a gravação para mudar.", Amber)
    }
    d.recordLeftS?.takeIf { it > 0 }?.let { Hint("Ainda cabem ${clock(it)} no cartão.") }
    Hint("Gravar junto com a live")
    Toggle("Começa e para com a live", s.recordWithLive) { vm.setRecordWithLive(it) }
    Hint("Linhas de grade")
    Toggle("Só na sua tela", s.grid) { vm.setGrid(it) }
}

@Composable
private fun LiveTab(vm: LiveViewModel, s: UiState, live: LiveState, edit: (Target?) -> Unit) {
    Hint("Destinos")
    if (s.targets.isEmpty()) Hint("Nenhum ainda. Adicione o YouTube, a Twitch ou outra plataforma.")
    s.targets.forEach { t -> TargetRow(vm, t, live, edit) }
    if (live.active) Hint("Para mudar os destinos ou a qualidade, encerre a live.", Amber) else GlassButton("+ Adicionar destino", Modifier.fillMaxWidth()) { edit(null) }
    Hint("Qualidade da live")
    Choice(Quality.entries.map { it to it.label }, if (live.active) live.quality else s.quality, !live.active) { vm.setQuality(it) }
    val count = s.targets.count { it.on }
    Hint("${s.quality.height}p, 30 quadros. Com ${if (count <= 1) "1 destino" else "$count destinos"}, usa uns ${num(s.quality.mbps(count))} Mbps de envio e ${num(s.quality.mbps(count) * 3600 / 8 / 1000)} GB por hora. Se a internet piorar, a qualidade baixa sozinha.")
    if (live.active) Hint("Agora: ${num(live.videoBps / 1e6)} Mbps de imagem.", Mint)
}

@Composable
fun TargetRow(vm: LiveViewModel, t: Target, live: LiveState, edit: (Target?) -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(Card).clickable(enabled = !live.active) { edit(t) }.padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
) {
    val status = live.targets.firstOrNull { it.target.id == t.id }?.status
    val problem = t.problem()
    PlatformDot(t, 30)
    Column(Modifier.weight(1f)) {
        Text(t.name, color = Ink, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val (text, color) = when (status?.phase) {
            SendPhase.LIVE -> "No ar, ${num(status.kbps / 1000.0)} Mbps" to Mint
            SendPhase.WAITING -> (status.problem ?: "Sem conexão") to Danger
            SendPhase.CONNECTING -> "Conectando" to Amber
            else -> if (problem != null) problem to Amber else "Toque para editar" to Soft
        }
        Text(text, color = color, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    Switch(t.on, { vm.switchTarget(t) }, enabled = !live.active, colors = SwitchDefaults.colors(checkedTrackColor = LiveRed, checkedThumbColor = Color.White))
}

/** Limites gravados no próprio drone. Valem também fora deste app. */
@Composable
private fun FlightTab(vm: LiveViewModel, d: DroneState) {
    if (!d.aircraftConnected) return Hint("Ligue o drone para ver e mudar os limites de voo.")
    var height by remember(d.heightLimitM) { mutableStateOf(d.heightLimitM ?: 120) }
    var distance by remember(d.distanceLimitM, d.distanceLimitOn) { mutableStateOf(d.distanceLimitM?.takeIf { d.distanceLimitOn == true } ?: 500) }
    var back by remember(d.returnHeightM) { mutableStateOf(d.returnHeightM ?: 60) }
    Limit("Altura máxima", "Até onde o drone sobe", height, d.heightLimitRange ?: 20..500, 5) { height = it; if (back > it) back = it }
    // Num controle que fosse até o limite da DJI, de quilômetros, não daria para acertar 300 m.
    Limit("Distância máxima", if (d.distanceLimitOn == false) "Hoje o drone está sem limite" else "Até onde se afasta da base", distance, (d.distanceLimitRange ?: 15..5000).let { it.first..maxOf(distance, minOf(it.last, 2000)) }, 10) { distance = it }
    Limit("Altura do RTH", "Altura para voltar à base", back, (d.returnHeightRange ?: 20..500).let { it.first..minOf(it.last, maxOf(height, it.first)) }, 5) { back = it }
    if (height > 120) Hint("Acima de 120 m o voo precisa de autorização.", Amber)
    Hint("A menos de 50 m da base, o drone pode voltar sem subir até a altura do RTH.")
    GlassButton("Salvar no drone", Modifier.fillMaxWidth(), active = true) { vm.setFlightLimits(height, distance, back) }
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
