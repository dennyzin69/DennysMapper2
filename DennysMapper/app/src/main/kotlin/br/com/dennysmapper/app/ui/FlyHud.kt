package br.com.dennysmapper.app.ui

import android.os.SystemClock
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import br.com.dennysmapper.app.R
import br.com.dennysmapper.app.UiState
import br.com.dennysmapper.app.Wind
import br.com.dennysmapper.app.clock
import br.com.dennysmapper.app.flightStatus
import br.com.dennysmapper.app.modeLetter
import br.com.dennysmapper.drone.CameraSetting
import br.com.dennysmapper.drone.DroneState
import br.com.dennysmapper.drone.RATIO_4_3
import br.com.dennysmapper.drone.cameraLabel
import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.Measure
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs

/** O que o quadro do canto mostra: a outra vista, a bússola, ou só um ícone. */
enum class Mini { VIEW, COMPASS, HIDDEN }
enum class FlyPanel(val title: String) { MISSION("Missão"), AREAS("Áreas"), POINTS("Pontos"), CAMERA("Câmera") }

/** Texto sobre a imagem: contorno escuro em vez de fundo. */
@Composable
private fun hud(style: TextStyle) = style.copy(shadow = Shadow(Color.Black, Offset(0f, 0f), 8f))

@Composable
private fun HudText(text: String, big: Boolean = false, color: Color = Ink) =
    Text(text, color = color, style = hud(if (big) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium), fontWeight = FontWeight.Bold, maxLines = 1)

@Composable
private fun HudIcon(@DrawableRes icon: Int, description: String, color: Color = Ink) = Icon(painterResource(icon), contentDescription = description, tint = color, modifier = Modifier.size(20.dp))

/** Modo e situação à esquerda; baterias, tempo, sinal e satélites à direita. */
@Composable
fun FlyTopBar(d: DroneState, s: UiState, wide: Boolean, modifier: Modifier) {
    val status = @Composable {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (d.simulator) HudText("SIMULADOR", color = Amber)
            modeLetter(d)?.let { HudText("Modo $it"); Box(Modifier.width(1.dp).height(18.dp).background(Color(0x88FFFFFF))) }
            HudText(flightStatus(d, s.auto), color = if (d.aircraftConnected) Ink else Amber)
        }
    }
    val numbers = @Composable {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                BatteryRing(d)
                val left = d.remainingS?.takeIf { d.flying == true && it in 1..5400 }
                if (left != null) HudText("%02d'%02d\"".format(left / 60, left % 60))
            }
            val rc = d.controllerBattery
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                HudIcon(R.drawable.dennys_rc, "Bateria do controle")
                HudText(rc?.let { "$it%" } ?: "—", color = if ((rc ?: 100) <= 20) Danger else Ink)
            }
            SignalBars(d.signalPercent)
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                HudIcon(R.drawable.dennys_sat, "Satélites")
                HudText(d.satellites?.toString() ?: "—", color = if ((d.satellites ?: 99) < 10) Danger else Ink)
            }
        }
    }
    // Graus decimais, como no KML e no Google Maps.
    val place = @Composable {
        Column {
            listOf("Lat" to d.lat, "Lon" to d.lon).forEach { (k, v) -> Text("$k ${v?.let { "%.6f".format(Locale.US, it) } ?: "—"}", color = Ink, style = hud(MaterialTheme.typography.labelLarge), fontWeight = FontWeight.Bold, maxLines = 1) }
        }
    }
    if (wide) Row(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { status() }; place(); numbers() }
    else Column(modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) { status(); Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) { numbers(); place() } }
}

/** Bateria do drone. As faixas do anel são a carga que o próprio drone calcula para pousar e para voltar. */
@Composable
private fun BatteryRing(d: DroneState) {
    val level = d.batteryPercent
    val home = (d.batteryToHome ?: 0).coerceIn(0, 100)
    val land = (d.batteryToLand ?: 0).coerceIn(0, home)
    val color = when { level == null -> Soft; level <= maxOf(land, 15) -> Danger; level <= maxOf(home, 25) -> Amber; else -> Mint }
    Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(Color(0x8A0B1013))
            val w = 3.dp.toPx()
            fun arc(from: Int, to: Int, c: Color) { if (to > from) drawArc(c, -90f + from * 3.6f, (to - from) * 3.6f, false, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), style = Stroke(w)) }
            val top = level ?: 0
            arc(0, minOf(top, land), Danger)
            arc(minOf(top, land), minOf(top, home), Amber)
            arc(minOf(top, home), top, Mint)
        }
        Text(level?.toString() ?: "—", color = color, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SignalBars(percent: Int?) = Canvas(Modifier.size(22.dp, 16.dp)) {
    val on = if (percent == null) 0 else ((percent + 19) / 20).coerceIn(0, 5)
    val step = size.width / 5
    for (i in 0 until 5) {
        val h = size.height * (i + 1) / 5
        drawRect(if (i < on) (if (on <= 2) Danger else Color.White) else Color(0x66FFFFFF), Offset(i * step, size.height - h), Size(step * 0.62f, h))
    }
}

/** A ponta da seta mostra para onde o vento vai, com a frente do drone para cima, como na bússola. */
@Composable
private fun WindRow(w: Wind, d: DroneState) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    val color = when (d.windLevel) { 2 -> Danger; 1 -> Amber; else -> Ink }
    val heading = d.headingDeg
    if (w.weak) HudText("Vento fraco")
    else {
        if (heading != null) androidx.compose.foundation.Canvas(Modifier.size(24.dp).semantics { contentDescription = "Vento de ${w.fromLabel}" }) {
            rotate((w.fromDeg + 180 - heading).toFloat()) {
                val x = size.width / 2; val h = size.height; val a = h * 0.3f
                listOf(Color(0xB3000000) to h * 0.24f, color to h * 0.13f).forEach { (c, wide) ->
                    drawLine(c, Offset(x, h * 0.95f), Offset(x, h * 0.08f), wide, StrokeCap.Round)
                    drawLine(c, Offset(x - a, h * 0.08f + a), Offset(x, h * 0.08f), wide, StrokeCap.Round)
                    drawLine(c, Offset(x + a, h * 0.08f + a), Offset(x, h * 0.08f), wide, StrokeCap.Round)
                }
            }
        }
        HudText("${w.kmh} km/h", big = true, color = color)
        HudText("de ${w.fromLabel}", color = color)
    }
    val note = listOfNotNull("estimado".takeIf { w.estimated && !w.weak }, "há ${if (w.ageS < 60) "${w.ageS} s" else "${w.ageS / 60} min"}".takeIf { w.ageS >= 5 }).joinToString(" · ")
    if (note.isNotEmpty()) Text(note, color = Ink, style = hud(MaterialTheme.typography.labelSmall))
}

/** Altura e distância, cada uma com a sua velocidade. */
@Composable
fun FlightReadout(d: DroneState, here: GeoPoint?, home: GeoPoint?, wind: Wind?) = Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    if (wind != null) WindRow(wind, d)
    val away = if (home != null && here != null) "${num(Measure.distanceM(home, here), 0)} m" else "—"
    // Sem isto, um drone parado mostraria "-0,0".
    val climb = d.verticalSpeed?.let { if (abs(it) < 0.05) 0.0 else it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { HudIcon(R.drawable.dennys_height, "Altura"); HudText(num(d.heightM, "m"), big = true); HudText(num(climb, "m/s")) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { HudIcon(R.drawable.dennys_dist, "Distância"); HudText(away, big = true); HudText(num(d.horizontalSpeed, "m/s")) }
}

@Composable
fun CameraReadout(d: DroneState, wide: Boolean, modifier: Modifier, spread: Arrangement.Horizontal = Arrangement.spacedBy(12.dp)) = Row(modifier, horizontalArrangement = spread) {
    fun of(c: CameraSetting) = d.camera[c]?.let(::cameraLabel) ?: "—"
    val ratio = d.camera[CameraSetting.RATIO]
    val items = listOfNotNull(
        Triple("Formato", of(CameraSetting.RATIO), if (ratio == null || ratio == RATIO_4_3) Ink else Amber),
        if (wide) Triple("Obturador", of(CameraSetting.SHUTTER), Ink) else null,
        if (wide) Triple("ISO", of(CameraSetting.ISO), Ink) else null,
        Triple("EV", of(CameraSetting.EV), Ink),
    )
    items.forEach { (label, value, color) ->
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, color = Ink, style = hud(MaterialTheme.typography.labelSmall))
            HudText(value, color = color)
        }
    }
}

/** O que saiu da barra de cima continua aqui, nos Ajustes. */
@Composable
fun TelemetryGrid(d: DroneState, here: GeoPoint?, home: GeoPoint?) = Glass(Modifier.fillMaxWidth()) {
    Title("Telemetria")
    Spacer(Modifier.height(8.dp))
    MetricGrid(listOf(
        "Drone" to (d.aircraftModel ?: if (d.controllerConnected) "Só controle" else "Desconectado"),
        "Tempo de voo" to (d.flightTimeS?.let { "%d:%02d".format(it / 60, it % 60) } ?: "—"),
        "Bateria para voltar" to (d.batteryToHome?.takeIf { it > 0 }?.let { "$it%" } ?: if (d.flying == true) "O drone não informa" else "—"),
        "Temp. da bateria" to num(d.batteryTemperature, "°C", 0),
        "Sinal" to (d.signalPercent?.let { "$it%" } ?: "—"),
        "Direção" to num(d.headingDeg, "°", 0),
        "Gimbal" to num(d.gimbalPitch, "°", 0),
        "Cabem no cartão" to (d.photosLeft?.let { "$it fotos" } ?: "—"),
        "Modo de voo" to (d.flightMode ?: "—"),
        "Altura de retorno" to (d.returnHeightM?.let { "$it m" } ?: "—"),
    ))
    Metric("Posição do drone", here?.let { "%.6f, %.6f".format(Locale.US, it.lat, it.lon) } ?: "—", Modifier.padding(top = 10.dp))
    Metric("Base H", home?.let { "%.6f, %.6f".format(Locale.US, it.lat, it.lon) } ?: "—", Modifier.padding(top = 10.dp))
}

@Composable
fun RailButton(@DrawableRes icon: Int, description: String, enabled: Boolean = true, active: Boolean = false, color: Color = Ink, onClick: () -> Unit) = Box(
    Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(if (active) Mint else Color.Transparent).clickable(enabled = enabled, onClick = onClick).alpha(if (enabled) 1f else 0.35f),
    contentAlignment = Alignment.Center,
) { Icon(painterResource(icon), contentDescription = description, tint = if (active) Night else color, modifier = Modifier.size(26.dp)) }

/** Branco para foto, vermelho para vídeo, quadrado enquanto grava. */
@Composable
fun ShutterButton(video: Boolean, recording: Boolean, enabled: Boolean, onClick: () -> Unit) = Box(
    Modifier.size(60.dp).clip(CircleShape).border(3.dp, Color.White, CircleShape).clickable(enabled = enabled, onClick = onClick).alpha(if (enabled) 1f else 0.35f),
    contentAlignment = Alignment.Center,
) { Box(Modifier.size(if (recording) 24.dp else 46.dp).clip(if (recording) RoundedCornerShape(5.dp) else CircleShape).background(if (video) Danger else Color.White)) }

@Composable
fun FlyPanelColumn(panel: FlyPanel, close: () -> Unit, modifier: Modifier, content: @Composable ColumnScope.(FlyPanel) -> Unit) = Column(modifier.background(Color(0xFF11181C)).imePadding().padding(horizontal = 10.dp)) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { Title(panel.title) }
        Box(Modifier.size(46.dp).clickable(onClick = close), contentAlignment = Alignment.Center) { Text("✕", color = Ink) }
    }
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content(panel) }
}

/**
 * Uma vista em tela cheia e, no canto inferior esquerdo, o quadro pequeno. Deslizar o dedo no quadro troca
 * a vista pequena pela bússola e volta; tocar nele troca o que está grande. Cada vista fica sempre no mesmo
 * lugar da composição, para o vídeo e o mapa não reiniciarem.
 */
@Composable
fun FlightViews(
    mode: FlyView, onMode: (FlyView) -> Unit, mini: Mini, onMini: (Mini) -> Unit,
    dial: @Composable (Modifier) -> Unit, map: @Composable (Modifier) -> Unit, camera: @Composable (Modifier) -> Unit, readout: @Composable () -> Unit,
) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val fullW = maxWidth
    val fullH = maxHeight
    val wide = fullW > fullH
    val smallW = (fullW * 0.3f).coerceIn(124.dp, 216.dp)
    val smallH = (smallW * 0.62f).coerceIn(88.dp, 132.dp)
    val split = mode == FlyView.SPLIT
    // No dividido as duas vistas já aparecem: o quadro só pode ser a bússola.
    val shown = if (split && mini == Mini.VIEW) Mini.COMPASS else mini

    @Composable
    fun Pane(isMap: Boolean, content: @Composable (Modifier) -> Unit) {
        val small = (mode == FlyView.MAP && !isMap) || (mode == FlyView.CAMERA && isMap)
        val visible = !small || shown == Mini.VIEW
        val place = when {
            small -> Modifier.zIndex(if (visible) 1f else -1f).align(Alignment.BottomStart).padding(8.dp).width(smallW).height(smallH)
            split && wide -> Modifier.offset(x = if (isMap) fullW / 2 else 0.dp).width(fullW / 2).fillMaxHeight()
            split -> Modifier.offset(y = if (isMap) fullH / 2 else 0.dp).fillMaxWidth().height(fullH / 2)
            else -> Modifier.fillMaxSize()
        }
        val shape = RoundedCornerShape(if (small) 10.dp else 0.dp)
        // Escondida, a vista fica atrás da grande em vez de ser desmontada.
        Box(place.clip(shape).then(if (small) Modifier.border(1.dp, Color(0x88FFFFFF), shape) else Modifier)) {
            content(Modifier.fillMaxSize())
            if (small && visible) Box(Modifier.fillMaxSize().swipe { onMini(Mini.COMPASS) }.clickable { onMode(if (isMap) FlyView.MAP else FlyView.CAMERA) }) {
                MiniButton("–", null, "Minimizar", Modifier.align(Alignment.TopEnd)) { onMini(Mini.HIDDEN) }
                MiniButton(null, R.drawable.dennys_compass, "Trocar para a bússola", Modifier.align(Alignment.BottomEnd)) { onMini(Mini.COMPASS) }
            }
        }
    }

    Pane(true, map)
    Pane(false, camera)

    val other = if (mode == FlyView.CAMERA) R.drawable.dennys_map else R.drawable.dennys_photo
    Row(Modifier.zIndex(2f).align(Alignment.BottomStart).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
        when (shown) {
            Mini.VIEW -> Spacer(Modifier.width(smallW))
            Mini.COMPASS -> Box(Modifier.size(136.dp).clip(RoundedCornerShape(12.dp)).background(Color(0x8A11181C)).swipe { onMini(if (split) Mini.HIDDEN else Mini.VIEW) }) {
                dial(Modifier.align(Alignment.Center).size(122.dp))
                MiniButton("–", null, "Minimizar", Modifier.align(Alignment.TopEnd)) { onMini(Mini.HIDDEN) }
                if (!split) MiniButton(null, other, "Trocar pela outra vista", Modifier.align(Alignment.BottomEnd)) { onMini(Mini.VIEW) }
            }
            Mini.HIDDEN -> RoundButton(if (split) R.drawable.dennys_compass else other, "Mostrar o quadro", false) { onMini(if (split) Mini.COMPASS else Mini.VIEW) }
        }
        readout()
    }
}

/** Deslize com curso mínimo, para não confundir com toque. A telemetria redesenha a tela sem interromper o gesto. */
@Composable
private fun Modifier.swipe(action: () -> Unit): Modifier {
    val run by rememberUpdatedState(action)
    return systemGestureExclusion().pointerInput(Unit) {
        var total = 0f
        detectHorizontalDragGestures(onDragStart = { total = 0f }, onDragEnd = { if (abs(total) > 36.dp.toPx()) run() }) { change, amount -> change.consume(); total += amount }
    }
}

@Composable
private fun MiniButton(text: String?, @DrawableRes icon: Int?, description: String, modifier: Modifier, onClick: () -> Unit) = Box(
    modifier.size(32.dp).clickable(onClick = onClick), contentAlignment = Alignment.Center,
) {
    Box(Modifier.size(22.dp).clip(RoundedCornerShape(5.dp)).background(Color(0x99000000)), contentAlignment = Alignment.Center) {
        if (text != null) Text(text, color = Color.White, style = MaterialTheme.typography.labelLarge)
        if (icon != null) Icon(painterResource(icon), contentDescription = description, tint = Color.White, modifier = Modifier.size(16.dp))
    }
}

/** Abre ao lado do botão de visualização: um toque troca o que aparece na tela. */
@Composable
fun ViewPicker(mode: FlyView, modifier: Modifier, pick: (FlyView) -> Unit) = Row(
    modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xF011181C)).border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(16.dp)).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
) {
    listOf(FlyView.CAMERA to R.drawable.dennys_photo, FlyView.MAP to R.drawable.dennys_map, FlyView.SPLIT to R.drawable.dennys_split).forEach { (v, icon) ->
        val on = v == mode
        Column(Modifier.width(74.dp).clip(RoundedCornerShape(12.dp)).background(if (on) Mint else Color(0x22FFFFFF)).clickable { pick(v) }.padding(vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(painterResource(icon), contentDescription = null, tint = if (on) Night else Ink, modifier = Modifier.size(24.dp))
            Text(v.label, color = if (on) Night else Ink, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/** Retorno e pouso: o mesmo H que marca a base no mapa. */
@Composable
fun HomeButton(enabled: Boolean, active: Boolean, onClick: () -> Unit) = Box(
    Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(if (active) Mint else Color.Transparent).clickable(enabled = enabled, onClick = onClick).alpha(if (enabled) 1f else 0.4f).semantics { contentDescription = "Base" },
    contentAlignment = Alignment.Center,
) {
    Box(Modifier.size(34.dp).clip(CircleShape).background(Color(0xFFE86A17)).border(2.dp, Color.White, CircleShape), contentAlignment = Alignment.Center) {
        Text("H", color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

/** Tempo da gravação, somando as partes de antes da pausa. */
@Composable
fun RecordingPill(d: DroneState, s: UiState) {
    var now by remember { mutableStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(d.recording) { while (d.recording) { now = SystemClock.elapsedRealtime(); delay(500) } }
    if (!d.recording && !s.recPaused) return
    val here = if (d.recording) maxOf(d.recordSeconds ?: 0, ((now - s.recStart) / 1000).toInt()) else 0
    Row(Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xCC0B1013)).padding(horizontal = 12.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(11.dp).clip(CircleShape).background(if (d.recording) Danger else Amber))
        Text(clock(s.recBase + here) + if (s.recPaused) " pausado" else "", color = Ink, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

/** Descer onde está é a única ordem daqui que pode pousar em lugar ruim: por isso o vermelho. */
@Composable
fun LandButton(onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFFC62828)).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
) {
    Icon(painterResource(R.drawable.dennys_alert), contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
    Text("Pousar aqui", color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
}
