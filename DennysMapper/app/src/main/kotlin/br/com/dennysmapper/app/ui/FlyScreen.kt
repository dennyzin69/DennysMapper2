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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import br.com.dennysmapper.app.*
import br.com.dennysmapper.drone.DroneLink
import br.com.dennysmapper.drone.DroneState
import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.Measure
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private enum class FlyView(val label: String) { MAP("Mapa"), CAMERA("Câmera"), SPLIT("Dividido") }

@Composable
fun FlyScreen(vm: AppViewModel, s: UiState, d: DroneState, toMissions: () -> Unit) {
    var mode by rememberSaveable { mutableStateOf(FlyView.MAP) }
    var base by rememberSaveable { mutableStateOf(BaseMap.SATELLITE) }
    var tools by rememberSaveable { mutableStateOf(false) }
    var askReturn by remember { mutableStateOf(false) }
    val handle = remember { MapHandle() }
    val route = remember(s.plan) { s.plan?.route().orEmpty() }
    val here = if (d.lat != null && d.lon != null) GeoPoint(d.lat!!, d.lon!!) else null

    val view = LocalView.current
    DisposableEffect(view) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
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

    BoxWithConstraints(Modifier.fillMaxSize().background(Night)) {
        val wide = maxWidth > maxHeight
        val fullW = maxWidth
        val fullH = maxHeight
        var offset by remember { mutableStateOf(Offset(24f, 420f)) }
        var size by rememberSaveable { mutableStateOf(1) }
        var minimized by rememberSaveable { mutableStateOf(false) }
        val floatW: Dp = listOf(170.dp, 230.dp, 310.dp)[size].coerceAtMost(fullW - 24.dp)

        // Mapa e câmera ficam sempre no mesmo lugar da composição; só o tamanho e a ordem mudam.
        @Composable
        fun Pane(isMap: Boolean, content: @Composable (Modifier) -> Unit) {
            val floating = (mode == FlyView.MAP && !isMap) || (mode == FlyView.CAMERA && isMap)
            val place = when {
                floating -> Modifier.zIndex(1f).offset {
                    IntOffset(
                        offset.x.coerceIn(0f, max(0f, (fullW - floatW).toPx())).roundToInt(),
                        offset.y.coerceIn(0f, max(0f, (fullH - 120.dp).toPx())).roundToInt(),
                    )
                }.width(floatW)
                mode == FlyView.SPLIT && wide -> Modifier.width(fullW / 2).fillMaxHeight().offset(x = if (isMap) fullW / 2 else 0.dp)
                mode == FlyView.SPLIT -> Modifier.fillMaxWidth().height(fullH / 2).offset(y = if (isMap) fullH / 2 else 0.dp)
                else -> Modifier.fillMaxSize()
            }
            val shape = RoundedCornerShape(if (floating) 18.dp else 0.dp)
            Column(place.clip(shape).then(if (floating) Modifier.border(1.dp, Color(0x66FFFFFF), shape) else Modifier)) {
                if (floating) Row(
                    Modifier.fillMaxWidth().background(Color(0xE6151C20)).pointerInput(fullW, fullH, floatW) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            offset = Offset(
                                (offset.x + drag.x).coerceIn(0f, max(0f, fullW.toPx() - floatW.toPx())),
                                (offset.y + drag.y).coerceIn(0f, max(0f, fullH.toPx() - 120.dp.toPx())),
                            )
                        }
                    }.padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { mode = if (isMap) FlyView.MAP else FlyView.CAMERA }) { Text(if (isMap) "Mapa" else "Câmera") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { size = (size + 1) % 3 }) { Text("Tam.") }
                    TextButton(onClick = { minimized = !minimized }) { Text(if (minimized) "+" else "–") }
                }
                content(
                    when {
                        !floating -> Modifier.fillMaxWidth().weight(1f)
                        minimized -> Modifier.fillMaxWidth().height(0.dp)
                        else -> Modifier.fillMaxWidth().height(floatW * 0.62f)
                    }
                )
            }
        }

        Pane(true) { m ->
            MapCanvas(handle, base, s.customTiles, s.areas, s.selectedId, s.plan, m, track = s.track, drone = d, next = s.guidance?.let { route.getOrNull(it.nextIndex) })
        }
        Pane(false) { m ->
            Box(m.background(Color.Black), contentAlignment = Alignment.Center) {
                CameraView(vm.drone, Modifier.fillMaxSize())
                if (!d.videoAvailable) Text("Sem vídeo", color = Soft, style = MaterialTheme.typography.bodySmall)
            }
        }

        // ---------- Painéis ----------
        Column(Modifier.zIndex(2f).statusBarsPadding().displayCutoutPadding().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Glass(Modifier.fillMaxWidth(), padding = 12.dp) {
                Text(connectionText(d), color = if (d.aircraftConnected) Mint else Amber, style = MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    val home = if (d.homeLat != null && d.homeLon != null) GeoPoint(d.homeLat!!, d.homeLon!!) else null
                    Metric("Bateria", d.batteryPercent?.let { "$it%" } ?: "—", color = if ((d.batteryPercent ?: 100) < 30) Danger else Ink)
                    Metric("Altura", num(d.heightM, "m"))
                    Metric("Velocidade", num(d.horizontalSpeed, "m/s"))
                    Metric("Vertical", num(d.verticalSpeed, "m/s"))
                    Metric("Até a decolagem", if (home != null && here != null) "${num(Measure.distanceM(home, here), 0)} m" else "—")
                    Metric("Satélites", d.satellites?.toString() ?: "—")
                    Metric("Sinal", d.signalPercent?.let { "$it%" } ?: "—")
                    Metric("Rumo", num(d.headingDeg, "°", 0))
                    Metric("Gimbal", num(d.gimbalPitch, "°", 0))
                    Metric("Voo", d.flightTimeS?.let { "%d:%02d".format(it / 60, it % 60) } ?: "—")
                    Metric("Fotos", if (d.cameraConnected) "${d.photoCount}" else "—")
                    Metric("Modo", d.flightMode ?: "—")
                    Metric("Posição", here?.let { "%.5f, %.5f".format(java.util.Locale.US, it.lat, it.lon) } ?: "—")
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FlyView.entries.forEach { v -> GlassButton(v.label, active = v == mode) { mode = v } }
                GlassButton(if (base == BaseMap.SATELLITE) "Ruas" else "Satélite") { base = if (base == BaseMap.SATELLITE) BaseMap.STREETS else BaseMap.SATELLITE }
                GlassButton("Achar drone", enabled = here != null) { here?.let { handle.fit(listOf(it)) } }
            }
        }

        Column(
            Modifier.zIndex(2f).align(Alignment.BottomCenter).navigationBarsPadding().padding(10.dp).padding(bottom = NAV_SPACE).widthIn(max = 560.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (d.flying == true && s.blockers.isNotEmpty()) Glass(Modifier.fillMaxWidth()) {
                Text("Atenção: assuma o controle", color = Danger, style = MaterialTheme.typography.titleMedium)
                s.blockers.forEach { Text(it.message, color = Ink) }
            }
            if (tools) CameraTools(vm, s, d)
            if (s.guiding) GuidePanel(vm, s)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton("Foto", enabled = d.cameraConnected && !d.recording) { vm.command("Foto enviada") { takePhoto(it) } }
                GlassButton(if (d.recording) "Parar vídeo" else "Gravar", enabled = d.cameraConnected, active = d.recording) { val on = !d.recording; vm.command(if (on) "Gravando" else "Gravação encerrada") { setRecording(on, it) } }
                GlassButton("Câmera e gimbal", active = tools) { tools = !tools }
                if (!s.guiding) GlassButton(if (s.plan == null) "Escolher missão" else "Preparar missão") { if (s.plan == null) toMissions() else vm.startGuide() }
                GlassButton("Voltar para casa", enabled = d.flying == true, color = Amber) { askReturn = true }
            }
        }
    }

    if (askReturn) AlertDialog(
        onDismissRequest = { askReturn = false },
        title = { Text("Voltar para casa?") },
        text = { Text("O drone sobe até a altura de retorno definida no DJI Fly e volta ao ponto de decolagem. Confira se o caminho está livre. Você pode retomar pelo controle.") },
        confirmButton = { TextButton({ askReturn = false; vm.command("Retorno iniciado") { startReturnHome(it) } }) { Text("Iniciar retorno") } },
        dismissButton = {
            Row {
                TextButton({ askReturn = false; vm.command("Retorno cancelado") { stopReturnHome(it) } }) { Text("Cancelar retorno em curso") }
                TextButton({ askReturn = false }) { Text("Fechar") }
            }
        },
    )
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
