package br.com.dennysmapper.app.ui

import android.graphics.SurfaceTexture
import android.media.AudioManager
import android.media.ToneGenerator
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import br.com.dennysmapper.app.*
import br.com.dennysmapper.drone.CameraSetting
import br.com.dennysmapper.drone.DroneLink
import br.com.dennysmapper.drone.RATIO_4_3
import br.com.dennysmapper.drone.cameraLabel
import br.com.dennysmapper.drone.DroneState
import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.Measure
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private enum class FlyView(val label: String) { MAP("Mapa"), CAMERA("Câmera"), SPLIT("Dividido") }

@Composable
fun FlyScreen(vm: AppViewModel, s: UiState, d: DroneState, startOnCamera: Boolean, back: () -> Unit, toPoints: () -> Unit, toMissions: () -> Unit) {
    var mode by rememberSaveable { mutableStateOf(if (startOnCamera) FlyView.CAMERA else FlyView.MAP) }
    var base by rememberSaveable { mutableStateOf(BaseMap.best(s.customTiles)) }
    var tools by rememberSaveable { mutableStateOf(false) }
    var askReturn by remember { mutableStateOf(false) }
    val handle = remember { MapHandle() }
    val route = remember(s.plan) { s.plan?.route().orEmpty() }
    val here = if (d.lat != null && d.lon != null) GeoPoint(d.lat!!, d.lon!!) else null

    val home = if (d.homeLat != null && d.homeLon != null) GeoPoint(d.homeLat!!, d.homeLon!!) else null
    val auto = s.auto.phase.active
    LaunchedEffect(handle.map, s.plan == null) { s.area?.let { handle.fit(it.polygon.outer) } }

    // Alerta sonoro só em voo e só quando surge um problema novo.
    var known by remember { mutableStateOf(emptySet<br.com.dennysmapper.drone.Blocker>()) }
    LaunchedEffect(s.blockers, d.flying) {
        if (d.flying == true && (s.blockers - known).isNotEmpty()) runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_ALARM, 90)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 500)
            kotlinx.coroutines.delay(600)
            tone.release()
        }
        known = if (d.flying == true) s.blockers else emptySet()
    }

    // Aviso sonoro quando a missão para sozinha ou termina.
    var wasAuto by remember { mutableStateOf(auto) }
    LaunchedEffect(auto) {
        if (wasAuto && !auto) runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_ALARM, 90)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 900)
            kotlinx.coroutines.delay(1000)
            tone.release()
        }
        wasAuto = auto
    }

    Column(Modifier.fillMaxSize().background(Night)) {
        TelemetryBar(d, here, home, back)
        PanelLayout(main = {
            Box(Modifier.fillMaxSize()) {
            FlightViews(mode, { mode = it }, map = { m ->
                MapCanvas(handle, base, s.customTiles, s.areas, s.selectedId, s.plan, m, track = s.track, drone = d, next = s.guidance?.let { route.getOrNull(it.nextIndex) }, phone = s.phone, done = s.done, spots = s.spots)
            }, camera = { m ->
                Box(m.background(Color.Black), contentAlignment = Alignment.Center) {
                    CameraView(vm.drone, Modifier.fillMaxSize())
                    if (!d.videoAvailable) Text("Sem vídeo", color = Soft, style = MaterialTheme.typography.bodySmall)
                    // Com a câmera reta para baixo, o centro da imagem é o lugar exato sob o drone.
                    else if ((d.gimbalPitch ?: 0.0) < -85) Text("+", color = Mint, style = MaterialTheme.typography.headlineLarge)
                }
            })
            FlightDial(d, here, home, s.phone?.point, Modifier.align(Alignment.BottomStart).padding(start = 8.dp, bottom = 30.dp))
            if (auto) StopButton(Modifier.align(Alignment.TopCenter).padding(top = 10.dp)) { vm.pauseAuto() }
            }
        }) {
            AutoPanel(vm, s, d, toMissions)
            if (d.flying == true && s.blockers.isNotEmpty()) Glass(Modifier.fillMaxWidth()) {
                Text("Atenção: assuma o controle", color = Danger, style = MaterialTheme.typography.titleMedium)
                s.blockers.forEach { Text(it.message, color = Ink) }
            }
            ButtonGrid(FlyView.entries, 3) { v, m -> GlassButton(v.label, m, active = v == mode) { mode = v } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton("Foto", Modifier.weight(1f), enabled = d.cameraConnected && !d.recording && !auto) { vm.command("Foto enviada") { takePhoto(it) } }
                GlassButton(if (d.recording) "Parar vídeo" else "Gravar", Modifier.weight(1f), enabled = d.cameraConnected && !auto, active = d.recording) { val on = !d.recording; vm.command(if (on) "Gravando" else "Gravação encerrada") { setRecording(on, it) } }
            }
            if (!auto) CollectPanel(vm, s, d, toPoints)
            GlassButton("Voltar para casa", Modifier.fillMaxWidth(), enabled = d.flying == true, color = Amber) { askReturn = true }
            if (s.guiding) GuidePanel(vm, s)
            else if (s.plan != null && !auto) GlassButton("Pilotar a rota manualmente", Modifier.fillMaxWidth()) { vm.startGuide() }
            GlassButton(if (tools) "Recolher câmera e gimbal" else "Câmera e gimbal", Modifier.fillMaxWidth()) { tools = !tools }
            if (tools && !auto) CameraTools(vm, s, d)
            Title("Mapa")
            LayerPicker(base, s.customTiles) { base = it }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton("Drone", Modifier.weight(1f), enabled = here != null) { here?.let { handle.fit(listOf(it)) } }
                GlassButton("Eu", Modifier.weight(1f), enabled = s.phone != null) { s.phone?.let { handle.fit(listOf(it.point)) } }
                GlassButton("Base H", Modifier.weight(1f), enabled = home != null) { home?.let { handle.fit(listOf(it)) } }
            }
        }
    }

    if (askReturn) AlertDialog(
        onDismissRequest = { askReturn = false },
        title = { Text("Voltar para casa?") },
        text = { Text("O drone sobe até a altura de retorno${d.returnHeightM?.let { " de $it m" } ?: " definida no DJI Fly"} e volta ao ponto de decolagem. Confira se o caminho está livre. Você pode retomar pelo controle.") },
        confirmButton = { TextButton({ askReturn = false; vm.returnHome() }) { Text("Iniciar retorno") } },
        dismissButton = {
            Row {
                TextButton({ askReturn = false; vm.command("Retorno cancelado") { stopReturnHome(it) } }) { Text("Cancelar retorno em curso") }
                TextButton({ askReturn = false }) { Text("Fechar") }
            }
        },
    )
}

private fun windName(sdk: String) = when (sdk) {
    "NORTH" -> " N"; "NORTH_EAST" -> " NE"; "EAST" -> " L"; "SOUTH_EAST" -> " SE"; "SOUTH" -> " S"; "SOUTH_WEST" -> " SO"; "WEST" -> " O"; "NORTH_WEST" -> " NO"; else -> ""
}

/** Uma linha só, para sobrar altura na horizontal. Desliza para o lado quando não couber. */
@Composable
private fun TelemetryBar(d: DroneState, here: GeoPoint?, home: GeoPoint?, back: () -> Unit) = Row(
    Modifier.fillMaxWidth().background(Color(0xFF11181C)).horizontalScroll(rememberScrollState()).padding(end = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically,
) {
    BackArrow(back)
    if (d.simulator) Text("SIMULADOR", color = Amber, style = MaterialTheme.typography.titleMedium)
    Metric("Conexão", if (d.aircraftConnected) d.aircraftModel ?: "Drone" else if (d.controllerConnected) "Só controle" else "Desconectado", color = if (d.aircraftConnected) Mint else Amber)
    Metric("Drone", d.batteryPercent?.let { "$it%" } ?: "—", color = if ((d.batteryPercent ?: 100) < 30) Danger else Ink)
    Metric("Controle", d.controllerBattery?.let { "$it%" } ?: "—", color = if ((d.controllerBattery ?: 100) < 20) Danger else Ink)
    Metric("Altura", num(d.heightM, "m"))
    Metric("Velocidade", num(d.horizontalSpeed, "m/s"))
    Metric("Vertical", num(d.verticalSpeed, "m/s"))
    Metric("Até a decolagem", if (home != null && here != null) "${num(Measure.distanceM(home, here), 0)} m" else "—")
    Metric("Satélites", d.satellites?.toString() ?: "—")
    Metric("Vento", num(d.windSpeed, "m/s") + (d.windFrom?.let { windName(it) } ?: ""), color = when (d.windLevel) { 2 -> Danger; 1 -> Amber; else -> Ink })
    Metric("Sinal", d.signalPercent?.let { "$it%" } ?: "—")
    Metric("Voo", d.flightTimeS?.let { "%d:%02d".format(it / 60, it % 60) } ?: "—")
    Metric("Fotos", if (d.cameraConnected) "${d.photoCount}" else "—")
    Metric("Cabem", d.photosLeft?.let { "$it fotos" } ?: "—")
    Metric("Foto", d.camera[CameraSetting.RATIO]?.let(::cameraLabel) ?: "—", color = if (d.camera[CameraSetting.RATIO].let { it == null || it == RATIO_4_3 }) Ink else Amber)
    Metric("Obturador", d.camera[CameraSetting.SHUTTER]?.let(::cameraLabel) ?: "—")
    Metric("ISO", d.camera[CameraSetting.ISO]?.let(::cameraLabel) ?: "—")
    Metric("Temp. bateria", num(d.batteryTemperature, "°C", 0))
    Metric("Gimbal", num(d.gimbalPitch, "°", 0))
    Metric("Rumo", num(d.headingDeg, "°", 0))
    Metric("Modo", d.flightMode ?: "—")
    Metric("Posição", here?.let { "%.5f, %.5f".format(java.util.Locale.US, it.lat, it.lon) } ?: "—")
}

/**
 * Mapa e câmera em destaque, flutuante ou lado a lado. Cada um fica sempre no mesmo lugar da
 * composição; só mudam o tamanho e a ordem, para o vídeo e o mapa não reiniciarem na troca.
 */
@Composable
private fun FlightViews(mode: FlyView, onMode: (FlyView) -> Unit, map: @Composable (Modifier) -> Unit, camera: @Composable (Modifier) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val fullW = maxWidth
    val fullH = maxHeight
    val wide = fullW > fullH
    var offset by remember { mutableStateOf(Offset(24f, 24f)) }
    var width by rememberSaveable { mutableStateOf(200f) }
    var minimized by rememberSaveable { mutableStateOf(false) }
    val floatW = width.dp.coerceIn(130.dp, max(130f, fullW.value * 0.7f).dp)

    @Composable
    fun Pane(isMap: Boolean, content: @Composable (Modifier) -> Unit) {
        val floating = (mode == FlyView.MAP && !isMap) || (mode == FlyView.CAMERA && isMap)
        val place = when {
            floating -> Modifier.zIndex(1f).offset {
                IntOffset(
                    offset.x.coerceIn(0f, max(0f, (fullW - floatW).toPx())).roundToInt(),
                    offset.y.coerceIn(0f, max(0f, (fullH - 90.dp).toPx())).roundToInt(),
                )
            }.width(floatW)
            mode == FlyView.SPLIT && wide -> Modifier.offset(x = if (isMap) fullW / 2 else 0.dp).width(fullW / 2).fillMaxHeight()
            mode == FlyView.SPLIT -> Modifier.offset(y = if (isMap) fullH / 2 else 0.dp).fillMaxWidth().height(fullH / 2)
            else -> Modifier.fillMaxSize()
        }
        val shape = RoundedCornerShape(if (floating) 16.dp else 0.dp)
        Column(place.clip(shape).then(if (floating) Modifier.border(1.dp, Color(0x66FFFFFF), shape) else Modifier)) {
            if (floating) Row(
                Modifier.fillMaxWidth().background(Color(0xF0151C20)).pointerInput(fullW, fullH, floatW) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        offset = Offset(
                            (offset.x + drag.x).coerceIn(0f, max(0f, (fullW - floatW).toPx())),
                            (offset.y + drag.y).coerceIn(0f, max(0f, (fullH - 90.dp).toPx())),
                        )
                    }
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { onMode(if (isMap) FlyView.MAP else FlyView.CAMERA) }) { Text(if (isMap) "Mapa" else "Câmera") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { minimized = !minimized }) { Text(if (minimized) "+" else "–") }
            }
            Box(
                when {
                    !floating -> Modifier.fillMaxWidth().weight(1f)
                    minimized -> Modifier.fillMaxWidth().height(0.dp)
                    else -> Modifier.fillMaxWidth().height(floatW * 0.62f)
                }
            ) {
                content(Modifier.fillMaxSize())
                // Canto de redimensionar.
                if (floating && !minimized) Box(
                    Modifier.align(Alignment.BottomEnd).size(44.dp).pointerInput(fullW) {
                        detectDragGestures { change, drag -> change.consume(); width = (width + drag.x.toDp().value).coerceIn(130f, max(130f, fullW.value * 0.7f)) }
                    }, contentAlignment = Alignment.BottomEnd,
                ) { Text("⤡", color = Ink, modifier = Modifier.padding(8.dp)) }
            }
        }
    }

    Pane(true, map)
    Pane(false, camera)
}

@Composable
private fun CameraTools(vm: AppViewModel, s: UiState, d: DroneState) = Glass(Modifier.fillMaxWidth()) {
    var pitch by remember { mutableStateOf(-90f) }
    Text("Inclinação da câmera: ${pitch.roundToInt()}°")
    Slider(pitch, { pitch = it }, valueRange = -90f..0f, enabled = d.aircraftConnected, onValueChangeFinished = { vm.command("Gimbal ajustado") { setGimbalPitch(pitch.toDouble(), it) } })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassButton("Para baixo", enabled = d.aircraftConnected) { pitch = -90f; vm.command("Câmera para baixo") { setGimbalPitch(-90.0, it) } }
        GlassButton("Horizonte", enabled = d.aircraftConnected) { pitch = 0f; vm.command("Câmera no horizonte") { setGimbalPitch(0.0, it) } }
    }
    CameraSettings(vm, d)
    s.plan?.let { p ->
        // O intervalo é arredondado para baixo: mais sobreposição, nunca menos.
        val seconds = max(p.photoIntervalS.toInt().toDouble(), if (s.form.raw) 5.0 else 2.0)
        GlassButton(if (s.intervalOn) "Parar disparo automático" else "Disparar a cada ${seconds.toInt()} s", Modifier.fillMaxWidth().padding(top = 8.dp), enabled = d.cameraConnected, active = s.intervalOn) { vm.toggleInterval(seconds) }
    }
}

@Composable
private fun GuidePanel(vm: AppViewModel, s: UiState) = Glass(Modifier.fillMaxWidth()) {
    val g = s.guidance
    Title("Navegação assistida")
    Text("Você pilota. O app só indica o caminho.", color = Soft, style = MaterialTheme.typography.bodySmall)
    if (s.blockers.isNotEmpty()) {
        Text("Antes de voar", color = Amber, modifier = Modifier.padding(top = 8.dp))
        s.blockers.forEach { Text("• ${it.message}", color = Ink, style = MaterialTheme.typography.bodyMedium) }
    } else Text("Verificações em ordem", color = Mint, modifier = Modifier.padding(top = 8.dp))
    Spacer(Modifier.height(8.dp))
    when {
        g == null -> Text("Aguardando a posição do drone", color = Soft)
        g.finished -> Text("Rota concluída", color = Mint)
        else -> MetricGrid(listOf(
            "Próximo ponto" to "${g.nextIndex + 1} de ${g.total}", "Distância" to "${num(g.distanceM, 0)} m", "Rumo" to "${num(g.bearingDeg, 0)}°",
            "Desvio" to (g.offsetM?.let { if (abs(it) < 1) "Na linha" else "${num(abs(it), 0)} m à ${if (it > 0) "direita" else "esquerda"}" } ?: "—"),
        ))
    }
    GlassButton("Encerrar navegação", Modifier.padding(top = 10.dp)) { vm.stopGuide() }
}

/** Vídeo real da SDK, desenhado direto na superfície. */
@Composable
private fun CameraView(drone: DroneLink, modifier: Modifier) = AndroidView(
    factory = { context ->
        TextureView(context).apply {
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                private var surface: Surface? = null
                override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                    surface = Surface(texture).also { drone.attachVideo(it, width, height) }
                }
                override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) { surface?.let { drone.attachVideo(it, width, height) } }
                override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                    surface?.let { drone.detachVideo(it); it.release() }
                    surface = null
                    return true
                }
            }
        }
    },
    modifier = modifier,
)
