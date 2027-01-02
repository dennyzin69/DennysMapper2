package br.com.dennysmapper.app.ui

import android.os.SystemClock
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import br.com.dennysmapper.app.R
import br.com.dennysmapper.app.UiState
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

/** O quadro do canto mostra a outra vista ou só um ícone. */
enum class Mini { VIEW, HIDDEN }
enum class FlyPanel(val title: String) { MISSION("Missão"), AREAS("Áreas"), POINTS("Pontos"), SETUP("Configuração") }

/** Texto sobre a imagem: contorno escuro em vez de fundo. */
@Composable
private fun hud(style: TextStyle) = style.copy(shadow = Shadow(Color.Black, Offset(0f, 0f), 8f))

@Composable
private fun HudText(text: String, big: Boolean = false, color: Color = Ink) =
    Text(text, color = color, style = hud(MaterialTheme.typography.titleMedium).copy(fontSize = if (big) 21.sp else 13.5.sp, lineHeight = if (big) 23.sp else 17.sp, letterSpacing = 0.sp), fontWeight = FontWeight.Bold, maxLines = 1)

@Composable
private fun HudIcon(@DrawableRes icon: Int, description: String, color: Color = Ink) = Icon(painterResource(icon), contentDescription = description, tint = color, modifier = Modifier.size(17.dp))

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
                HudText(d.batteryPercent?.let { "$it%" } ?: "—", color = batteryColor(d))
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
            listOf("Lat" to d.lat, "Lon" to d.lon).forEach { (k, v) -> Text("$k ${v?.let { "%.6f".format(Locale.US, it) } ?: "—"}", color = Ink, style = hud(MaterialTheme.typography.labelSmall).copy(fontSize = 10.5.sp, lineHeight = 13.sp, letterSpacing = 0.sp), fontWeight = FontWeight.Bold, maxLines = 1) }
        }
    }
    if (wide) Row(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { status() }; place(); numbers() }
    else Column(modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) { status(); Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) { numbers(); place() } }
}

private fun batteryColor(d: DroneState): Color {
    val level = d.batteryPercent ?: return Soft
    return if (level <= maxOf(d.batteryToLand ?: 0, 15)) Danger else if (level <= maxOf(d.batteryToHome ?: 0, 25)) Amber else Mint
}

/** Bateria do drone, de ponta a ponta no alto da tela. As faixas são a carga que o próprio drone calcula para pousar e para voltar. */
@Composable
fun BatteryBar(d: DroneState) = Canvas(Modifier.fillMaxWidth().height(6.dp).semantics { contentDescription = "Bateria do drone" }) {
    val level = (d.batteryPercent ?: 0).coerceIn(0, 100)
    val home = (d.batteryToHome ?: 0).coerceIn(0, 100)
    val land = (d.batteryToLand ?: 0).coerceIn(0, home)
    drawRect(Color(0xFF2B3439))
    fun part(from: Int, to: Int, c: Color) { if (to > from) drawRect(c, Offset(size.width * from / 100, 0f), Size(size.width * (to - from) / 100, size.height)) }
    if (land == 0 && home == 0) part(0, level, batteryColor(d)) else { part(0, minOf(level, land), Danger); part(minOf(level, land), minOf(level, home), Amber); part(minOf(level, home), level, Mint) }
    listOf(land, home).filter { it > 0 }.forEach { drawRect(Color.White, Offset(size.width * it / 100 - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height)) }
}

@Composable
private fun SignalBars(percent: Int?) = Canvas(Modifier.size(18.dp, 14.dp)) {
    val on = if (percent == null) 0 else ((percent + 19) / 20).coerceIn(0, 5)
    val step = size.width / 5
    for (i in 0 until 5) {
        val h = size.height * (i + 1) / 5
        drawRect(if (i < on) (if (on <= 2) Danger else Color.White) else Color(0x66FFFFFF), Offset(i * step, size.height - h), Size(step * 0.62f, h))
    }
}

/** Rótulo pequeno e valor, como no painel do RC Pro. */
@Composable
private fun Reading(label: String, value: String, unit: String, big: Boolean = false, color: Color = Ink) {
    val style = hud(MaterialTheme.typography.labelSmall)
    Text(label, color = color, style = style.copy(fontSize = 7.5.sp, lineHeight = 9.sp, letterSpacing = 0.2.sp), fontWeight = FontWeight.Bold, maxLines = 1)
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        Text(value, color = color, style = style.copy(fontSize = if (big) 16.sp else 12.sp, lineHeight = if (big) 18.sp else 14.sp, letterSpacing = 0.sp), fontWeight = FontWeight.Bold, maxLines = 1)
        Text(unit, color = color, style = style.copy(fontSize = 8.5.sp, lineHeight = if (big) 15.sp else 12.sp, letterSpacing = 0.sp), fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

private const val MINI_RATIO = 0.64f

/** Largura da janela pequena numa tela com [full] de largura. */
private fun miniWidth(full: Dp) = (full * 0.2f).coerceIn(124.dp, 176.dp)

/**
 * Bússola no meio, embaixo, com os números dos lados. Se não couber centralizada, encosta na janela pequena em vez de cobri-la.
 * [next] é o próximo ponto da rota e a distância em metros até ele.
 */
@Composable
fun FlightOverlay(d: DroneState, here: GeoPoint?, home: GeoPoint?, phone: GeoPoint?, next: Pair<Int, Int>?, mini: Boolean, camera: Boolean) = BoxWithConstraints(Modifier.fillMaxSize()) {
    // O anel e o rótulo do rumo ocupam 359 das 390 partes do desenho: com esta conta, o topo e a base batem com os da janela pequena.
    val tall = miniWidth(maxWidth) * MINI_RATIO
    val dial = tall * (390f / 359f)
    val side = 72.dp
    val total = dial + side * 2 + 12.dp
    val free = if (mini) miniWidth(maxWidth) + 14.dp else 56.dp
    val left = maxOf((maxWidth - total) / 2, free).coerceIn(0.dp, maxOf(maxWidth - total, 0.dp))
    Row(Modifier.align(Alignment.BottomStart).offset(x = left).padding(bottom = (8.dp - dial * (30f / 390f)).coerceAtLeast(0.dp)), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(side), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Column(horizontalAlignment = Alignment.End) { Reading("VELOCIDADE", num(d.horizontalSpeed, "").trim(), "m/s", big = true) }
            Column(horizontalAlignment = Alignment.End) { Reading("DISTÂNCIA", if (home != null && here != null) num(Measure.distanceM(home, here), 0) else "—", "m") }
        }
        FlightDial(d, here, home, phone, Modifier.size(dial))
        Column(Modifier.width(side), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Column { Reading("ALTURA", num(d.heightM, "").trim(), "m", big = true) }
            // Sem isto, um drone parado mostraria "-0,0".
            Column { Reading("SUBIDA", num(d.verticalSpeed?.let { if (abs(it) < 0.05) 0.0 else it }, "").trim(), "m/s") }
            if (next != null) Column { Reading("ATÉ O PONTO ${next.first}", num(next.second.toDouble(), 0), "m", color = NextColor) }
        }
    }
    // Sem espaço à direita, os dados da câmera ficariam por cima da altura.
    if (camera) CameraReadout(d, true, if (maxWidth - left - total >= 240.dp) Modifier.align(Alignment.BottomEnd).padding(end = 10.dp, bottom = 8.dp) else Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 40.dp))
}

/** Próximo ponto da rota, no mapa e nos números. */
val NextColor = Color(0xFFFFD23F)

/** Diminui tudo o que está dentro: letras, botões e espaços. Letra aumentada no Android não estoura a tela de voo. */
@Composable
fun Compact(scale: Float, content: @Composable () -> Unit) {
    val d = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(d.density * scale, d.fontScale.coerceAtMost(1f)), content = content)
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
            Text(label, color = Ink, style = hud(MaterialTheme.typography.labelSmall).copy(fontSize = 9.5.sp, lineHeight = 12.sp))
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
fun FlyPanelColumn(panel: FlyPanel, close: () -> Unit, modifier: Modifier, content: @Composable ColumnScope.(FlyPanel) -> Unit) = Box(modifier.background(Color(0xFF11181C))) {
    Compact(0.86f) {
        Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Title(panel.title) }
                Box(Modifier.size(50.dp).clickable(onClick = close), contentAlignment = Alignment.Center) { Text("✕", color = Ink) }
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content(panel) }
        }
    }
}

/**
 * Uma vista em tela cheia e, no canto inferior esquerdo, o quadro pequeno: tocar nele troca o que está grande.
 * Cada vista fica sempre no mesmo lugar da composição, para o vídeo e o mapa não reiniciarem.
 */
@Composable
fun FlightViews(mode: FlyView, onMode: (FlyView) -> Unit, mini: Mini, onMini: (Mini) -> Unit, map: @Composable (Modifier) -> Unit, camera: @Composable (Modifier) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val fullW = maxWidth
    val fullH = maxHeight
    val wide = fullW > fullH
    val smallW = miniWidth(fullW)
    val smallH = smallW * MINI_RATIO
    val split = mode == FlyView.SPLIT
    @Composable
    fun Pane(isMap: Boolean, content: @Composable (Modifier) -> Unit) {
        val small = (mode == FlyView.MAP && !isMap) || (mode == FlyView.CAMERA && isMap)
        val visible = !small || mini == Mini.VIEW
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
            if (small && visible) Box(Modifier.fillMaxSize().clickable { onMode(if (isMap) FlyView.MAP else FlyView.CAMERA) }) {
                MiniButton("–", Modifier.align(Alignment.TopEnd)) { onMini(Mini.HIDDEN) }
            }
        }
    }

    Pane(true, map)
    Pane(false, camera)

    if (!split && mini == Mini.HIDDEN) Box(Modifier.zIndex(2f).align(Alignment.BottomStart).padding(8.dp)) {
        RoundButton(if (mode == FlyView.CAMERA) R.drawable.dennys_map else R.drawable.dennys_photo, "Mostrar o quadro", false) { onMini(Mini.VIEW) }
    }
}

@Composable
private fun MiniButton(text: String, modifier: Modifier, onClick: () -> Unit) = Box(modifier.size(32.dp).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
    Box(Modifier.size(22.dp).clip(RoundedCornerShape(5.dp)).background(Color(0x99000000)), contentAlignment = Alignment.Center) { Text(text, color = Color.White, style = MaterialTheme.typography.labelLarge) }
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
