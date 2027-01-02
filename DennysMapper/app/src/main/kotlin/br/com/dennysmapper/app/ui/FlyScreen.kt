package br.com.dennysmapper.app.ui

import android.graphics.SurfaceTexture
import android.media.AudioManager
import android.media.ToneGenerator
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import br.com.dennysmapper.app.*
import br.com.dennysmapper.app.R
import br.com.dennysmapper.drone.DroneLink
import br.com.dennysmapper.drone.DroneState
import br.com.dennysmapper.geo.GeoPoint
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

enum class FlyView(val label: String) { MAP("Mapa"), CAMERA("Câmera"), SPLIT("Dividido") }

@Composable
fun FlyScreen(vm: AppViewModel, s: UiState, d: DroneState, startOnCamera: Boolean, back: () -> Unit, go: (Screen) -> Unit) {
    val toMissions = { go(Screen.PLANS) }
    var mode by rememberSaveable { mutableStateOf(if (startOnCamera) FlyView.CAMERA else FlyView.MAP) }
    var base by rememberSaveable { mutableStateOf(BaseMap.HYBRID) }
    var mini by rememberSaveable { mutableStateOf(Mini.VIEW) }
    var panel by rememberSaveable { mutableStateOf<FlyPanel?>(null) }
    // Iniciar o voo tem dois passos: confirmar no aviso e arrastar o dedo.
    var launch by remember { mutableStateOf(0) }
    var flightTab by rememberSaveable { mutableStateOf(false) }
    var base1 by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<Ask?>(null) }
    var picking by remember { mutableStateOf(false) }
    LaunchedEffect(picking) { if (picking) { kotlinx.coroutines.delay(6_000); picking = false } }
    val handle = remember { MapHandle() }
    val route = remember(s.plan) { s.plan?.route().orEmpty() }
    val here = if (d.lat != null && d.lon != null) GeoPoint(d.lat!!, d.lon!!) else null

    val home = if (d.homeLat != null && d.homeLon != null) GeoPoint(d.homeLat!!, d.homeLon!!) else null
    val auto = s.auto.phase.active
    // Pelos pontos, sem foto automática, a câmera continua com o piloto.
    val cam = auto && s.auto.camera
    LaunchedEffect(s.customTiles) { if (s.customTiles.isBlank() && base == BaseMap.CUSTOM) base = BaseMap.HYBRID }
    // Pedidos vindos dos botões do controle.
    var swapped by rememberSaveable { mutableStateOf(s.swapView) }
    LaunchedEffect(s.swapView) { if (s.swapView != swapped) { swapped = s.swapView; mode = if (mode == FlyView.CAMERA) FlyView.MAP else FlyView.CAMERA } }
    var centered by rememberSaveable { mutableStateOf(s.centerDrone) }
    LaunchedEffect(s.centerDrone) { if (s.centerDrone != centered) { centered = s.centerDrone; handle.following = true } }
    LaunchedEffect(handle.following, here) { if (handle.following) here?.let { handle.follow(it) } }
    LaunchedEffect(handle.map, s.selectedId) { s.area?.let { handle.fit(it.polygon.outer) } }
    LaunchedEffect(handle.map, s.folder) { if (s.folderSpots.isNotEmpty()) handle.fit(s.folderSpots.map { it.point }) }
    // Áreas e pontos são do mapa: na câmera o painel deles fecha.
    LaunchedEffect(mode) { if (mode == FlyView.CAMERA && (panel == FlyPanel.AREAS || panel == FlyPanel.POINTS)) panel = null }
    LaunchedEffect(s.selectedId, s.obstacles.isEmpty(), auto) { if (launch in 1..2 && (auto || s.plan == null || s.obstacles.isNotEmpty())) { launch = 0; if (!auto) s.obstacles.firstOrNull()?.let { vm.say(it) } } }
    fun askLaunch() { if (s.obstacles.isNotEmpty()) { panel = FlyPanel.MISSION; vm.say("Antes de voar: ${s.obstacles.first()}") } else { panel = null; launch = 1 } }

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

    // Com a missão no ar, a tela fica livre; o andamento aparece no topo.
    LaunchedEffect(auto) { if (auto) panel = null }

    val video = d.videoMode == true || d.recording
    val main: @Composable BoxScope.(Boolean) -> Unit = { wide ->
        FlightViews(mode, { mode = it }, mini, { mini = it }, map = { m ->
            MapCanvas(handle, base, s.customTiles, listOfNotNull(s.area), s.selectedId, s.plan, m, track = s.track, drone = d, next = if (auto) (if (s.auto.spots) s.folderSpots.getOrNull(s.auto.next - 1)?.point else route.getOrNull(s.auto.next - 1)) else s.guidance?.let { route.getOrNull(it.nextIndex) }, following = s.auto.spots || launch == 4, phone = s.phone, done = s.done, spots = s.folderSpots, coverage = s.gaps)
        }, camera = { m ->
            Box(m.background(Color.Black), contentAlignment = Alignment.Center) {
                CameraView(vm.drone, Modifier.fillMaxSize())
                if (!d.videoAvailable) Text("Sem vídeo", color = Soft, style = MaterialTheme.typography.bodySmall)
                // Com a câmera reta para baixo, o centro da imagem é o lugar exato sob o drone.
                else if ((d.gimbalPitch ?: 0.0) < -85) Text("+", color = Mint, style = MaterialTheme.typography.headlineLarge)
            }
        })
        // Com o painel aberto sobra menos largura: o topo vai para duas linhas.
        val roomy = wide && panel == null
        FlyTopBar(d, s, roomy, Modifier.align(Alignment.TopCenter))
        // Da base ao ponto 1, do 1 ao 2 e assim por diante.
        val next = if (s.auto.next > 0) s.auto.next to s.auto.nextM else s.guidance?.takeIf { s.guiding && !it.finished }?.let { it.nextIndex + 1 to it.distanceM.roundToInt() }
        if (launch != 4) FlightOverlay(d, here, home, s.phone?.point, next, mode != FlyView.SPLIT && mini == Mini.VIEW, roomy)
        if (picking) ViewPicker(mode, if (wide) Modifier.align(Alignment.TopEnd).padding(top = if (roomy) 38.dp else 58.dp, end = 8.dp) else Modifier.align(Alignment.BottomEnd).padding(8.dp)) { mode = it; picking = false }
        if (base1) Column(Modifier.align(Alignment.BottomStart).padding(start = 6.dp, bottom = 6.dp).width(210.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xF011181C)).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (d.flying == true) {
                GlassButton("Voltar para a base", Modifier.fillMaxWidth()) { base1 = false; ask = Ask.RETURN }
                LandButton { base1 = false; ask = Ask.LAND }
                GlassButton("Parar no ar", Modifier.fillMaxWidth(), enabled = auto || d.goingHome || d.landing || s.auto.returning, active = d.goingHome || d.landing) { base1 = false; vm.holdHere() }
            } else GlassButton("Decolar e pairar a 1,5 m", Modifier.fillMaxWidth(), active = true) { base1 = false; if (vm.canLift()) { panel = null; launch = 3 } }
        }
        // Só centraliza: quem está grande continua grande.
        val track = if (handle.following) "Parar de seguir" else "Seguir drone"
        MapButtons(vm, s, base, { base = it }, listOf(track to here, "Controle" to s.phone?.point, "Base H" to home), Modifier.align(Alignment.CenterEnd).padding(end = 8.dp), handle.following, layers = mode != FlyView.CAMERA, extra = {
            val down = (d.gimbalPitch ?: 0.0) < -45
            RoundButton(R.drawable.dennys_tilt, if (down) "Câmera no horizonte" else "Câmera para baixo", down) {
                if (cam) vm.say("Não disponível durante a missão") else vm.command(if (down) "Câmera no horizonte" else "Câmera para baixo") { setGimbalPitch(if (down) 0.0 else -90.0, it) }
            }
            if (mode != FlyView.CAMERA) RoundButton(R.drawable.dennys_eraser, "Apagar a linha do voo", false) { vm.eraseTrack() }
        }) { label, p ->
            val start = label == track && !handle.following
            if (label != track) handle.fit(listOf(p))
            handle.following = start
        }
        Column(Modifier.align(Alignment.TopCenter).padding(top = if (roomy) 38.dp else 58.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            RecordingPill(d, s)
            if (s.erased) Row(Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xF011181C)).clickable { vm.restoreTrack() }.padding(horizontal = 14.dp, vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Linha do voo apagada", color = Ink, style = MaterialTheme.typography.labelLarge)
                Text("Desfazer", color = Mint, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            }
            if (d.confirmLanding) GlassButton("Chão livre? Confirmar pouso", active = true) { vm.confirmLanding() }
            if (auto) StopButton { vm.pauseAuto() }
            else if (mode != FlyView.CAMERA && s.plan != null && panel == null && launch == 0 && !s.auto.returning) GlassButton(if (s.session != null) "Continuar voo" else "Iniciar voo", active = true) { askLaunch() }
            if (d.flying == true && s.blockers.isNotEmpty()) Text(s.blockers.first().message, color = Night, modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Danger).padding(horizontal = 12.dp, vertical = 5.dp))
        }
    }
    val content: @Composable ColumnScope.(FlyPanel) -> Unit = { p ->
        when (p) {
            FlyPanel.MISSION -> {
                AutoPanel(vm, s, d, toMissions) { askLaunch() }
                if (!auto) RecordsPanel(vm, s, onlyLast = true)
                if (s.guiding) GuidePanel(vm, s)
                else if (s.plan != null && !auto) GlassButton("Pilotar a rota manualmente", Modifier.fillMaxWidth()) { vm.startGuide() }
            }
            FlyPanel.AREAS -> AreasPanel(vm, s, go)
            FlyPanel.POINTS -> PointsPanel(vm, s, d, go) { if (vm.canFollow()) { panel = null; launch = 4 } }
            FlyPanel.SETUP -> {
                Choice(listOf(false to "Câmera", true to "Voo"), flightTab) { flightTab = it }
                if (flightTab) FlightLimits(vm, s, d) else if (cam) Text("Durante a missão o app controla a câmera.", color = Soft) else CameraTools(vm, s, d)
            }
        }
    }
    val home1 = @Composable { RailButton(R.drawable.dennys_back, "Voltar") { back() } }
    val rth = @Composable { HomeButton(d.aircraftConnected, base1) { base1 = !base1 } }
    val mission = @Composable { RailButton(R.drawable.dennys_missions, "Missão", active = panel == FlyPanel.MISSION) { panel = if (panel == FlyPanel.MISSION) null else FlyPanel.MISSION } }
    val areas = @Composable { RailButton(R.drawable.dennys_area, "Áreas", active = panel == FlyPanel.AREAS) { panel = if (panel == FlyPanel.AREAS) null else FlyPanel.AREAS } }
    val points = @Composable { RailButton(R.drawable.dennys_pin, "Pontos", active = panel == FlyPanel.POINTS) { panel = if (panel == FlyPanel.POINTS) null else FlyPanel.POINTS } }
    val menu = @Composable { RailButton(R.drawable.dennys_view, "Modo de visualização", active = picking) { picking = !picking } }
    val kind = @Composable { RailButton(if (video) R.drawable.dennys_video else R.drawable.dennys_photo, if (video) "Mudar para foto" else "Mudar para vídeo", enabled = d.cameraConnected && !d.recording && !s.recPaused && !cam) { vm.setVideoMode(!video) } }
    // Gravando, o lugar da galeria vira pausa e continuar.
    val extra = @Composable {
        if (d.recording) RailButton(R.drawable.dennys_pause, "Pausar gravação", enabled = !cam) { vm.pauseRecording() }
        else if (s.recPaused) RailButton(R.drawable.dennys_play, "Continuar gravação", active = true) { vm.resumeRecording() }
        else RailButton(R.drawable.dennys_gallery, "Galeria", enabled = d.cameraConnected && !auto) { if (d.flying == true) ask = Ask.GALLERY else go(Screen.GALLERY) }
    }
    val shutter = @Composable { ShutterButton(video || s.recPaused, d.recording || s.recPaused, d.cameraConnected && !cam) { if (video || s.recPaused) vm.toggleRecording() else vm.command("Foto enviada") { takePhoto(it) } } }
    val tune = @Composable { RailButton(R.drawable.dennys_tune, "Configuração", active = panel == FlyPanel.SETUP) { panel = if (panel == FlyPanel.SETUP) null else FlyPanel.SETUP } }

    Column(Modifier.fillMaxSize().background(Night)) {
    BatteryBar(d)
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        val height = maxHeight
        val side = (maxWidth * 0.36f).coerceIn(240.dp, 320.dp)
        if (maxWidth > maxHeight) Row(Modifier.fillMaxSize()) {
            // A rota e o H ficam sempre no mesmo lugar, com ou sem os botões do mapa.
            Box(Modifier.width(52.dp).fillMaxHeight().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.align(Alignment.TopCenter)) { home1() }
                mission()
                if (mode != FlyView.CAMERA) {
                    Box(Modifier.offset(y = 49.dp)) { areas() }
                    Box(Modifier.offset(y = 98.dp)) { points() }
                }
                Box(Modifier.align(Alignment.BottomCenter)) { rth() }
            }
            Box(Modifier.weight(1f).fillMaxHeight()) { main(true) }
            panel?.let { p -> FlyPanelColumn(p, { panel = null }, Modifier.width(side).fillMaxHeight(), content) }
            Column(Modifier.width(72.dp).fillMaxHeight().padding(vertical = 6.dp), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.CenterHorizontally) { menu(); kind(); shutter(); extra(); tune() }
        } else Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                main(false)
                // Em pé não cabem na barra de baixo.
                if (mode != FlyView.CAMERA) Column(Modifier.align(Alignment.CenterStart).padding(start = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    RoundButton(R.drawable.dennys_area, "Áreas", panel == FlyPanel.AREAS) { panel = if (panel == FlyPanel.AREAS) null else FlyPanel.AREAS }
                    RoundButton(R.drawable.dennys_pin, "Pontos", panel == FlyPanel.POINTS) { panel = if (panel == FlyPanel.POINTS) null else FlyPanel.POINTS }
                }
            }
            panel?.let { p -> FlyPanelColumn(p, { panel = null }, Modifier.fillMaxWidth().height(height * 0.45f), content) }
            CameraReadout(d, true, Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceEvenly)
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) { home1(); rth(); mission(); shutter(); extra(); kind(); tune(); menu() }
        }
        if (launch == 3) SlideToFly("Arraste para decolar", Modifier.align(Alignment.Center), "O drone sobe reto até 1,5 m e fica pairando. Afaste as pessoas e confira se não há nada acima dele.", { launch = 0; vm.lift() }) { launch = 0 }
        if (launch == 2) SlideToFly(if (d.flying == true) "Arraste para iniciar" else "Arraste para decolar", Modifier.align(Alignment.Center), null, { launch = 0; vm.startAuto() }) { launch = 0 }
        if (launch == 4) FollowCard(vm, s, d, Modifier.align(Alignment.Center)) { launch = 0 }
    }
    }

    LaunchedEffect(d.flying, d.aircraftConnected) { if (launch == 3 && (d.flying == true || !d.aircraftConnected)) launch = 0 }
    LaunchedEffect(s.folder, auto) { if (launch == 4 && (s.folder == null || auto)) launch = 0 }
    if (launch == 1) LaunchDialog(s, d, { launch = 2 }) { launch = 0 }
    LaunchedEffect(d.flying, d.aircraftConnected) { base1 = false }
    ask?.let { a ->
        val red = a == Ask.LAND || a == Ask.LAND_SURE
        // O segundo botão demora a valer: dois toques seguidos sem ler não pousam o drone.
        var ready by remember(a) { mutableStateOf(a != Ask.LAND_SURE) }
        LaunchedEffect(a) { kotlinx.coroutines.delay(1_500); ready = true }
        // O drone pousou ou desconectou com o aviso aberto: a pergunta perdeu o sentido.
        LaunchedEffect(d.flying, d.aircraftConnected) { if (d.flying != true || !d.aircraftConnected) ask = null }
        val ink = if (red) Color.White else Ink
        AlertDialog(
            onDismissRequest = { ask = null },
            icon = if (red) ({ Icon(painterResource(R.drawable.dennys_alert), contentDescription = "Atenção", tint = Color.White, modifier = Modifier.size(44.dp)) }) else null,
            title = { Text(a.title, color = ink) },
            text = {
                Text(when (a) {
                    Ask.RETURN -> "O drone sobe até a altura de retorno${d.returnHeightM?.let { " de $it m" } ?: " definida no DJI Fly"}, volta ao ponto de decolagem e pousa. Confira se o caminho está livre. Você pode retomar pelo controle."
                    Ask.LAND -> "O drone NÃO volta para a base. Ele desce reto, exatamente onde está${d.heightM?.let { ", de ${num(it, 0)} m de altura" }.orEmpty()}."
                    Ask.LAND_SURE -> "Confirme pela câmera que embaixo há chão firme, sem água, fios, galhos, pessoas ou animais. Para interromper a descida: H e Parar no ar."
                    Ask.GALLERY -> "Com a galeria aberta, a imagem ao vivo some e a câmera não fotografa nem filma. O drone continua no ar. Abra só com ele parado, em lugar seguro e à vista."
                }, color = ink)
            },
            confirmButton = {
                TextButton({ ask = null; when (a) { Ask.RETURN -> vm.returnHome(); Ask.LAND -> ask = Ask.LAND_SURE; Ask.LAND_SURE -> vm.land(); Ask.GALLERY -> go(Screen.GALLERY) } }, enabled = ready) { Text(a.yes, color = if (red) Color.White.copy(alpha = if (ready) 1f else 0.4f) else Mint) }
            },
            dismissButton = { TextButton({ ask = null }) { Text("Cancelar", color = if (red) Color.White else Mint) } },
            containerColor = if (red) Color(0xFFB71C1C) else Color(0xFF1B2429),
        )
    }
}

private enum class Ask(val title: String, val yes: String) { RETURN("Voltar para a base?", "Iniciar retorno"), LAND("Atenção: pousar aqui?", "Continuar"), LAND_SURE("O chão está livre?", "Sim, pousar agora"), GALLERY("Abrir a galeria em voo?", "Abrir") }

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
fun CameraView(drone: DroneLink, modifier: Modifier) = AndroidView(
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
