package br.com.dennys.skylive.ui

import android.Manifest
import android.graphics.SurfaceTexture
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import br.com.dennys.drone.CameraSetting
import br.com.dennys.drone.DroneLink
import br.com.dennys.drone.DroneState
import br.com.dennys.drone.cameraLabel
import br.com.dennys.drone.rateLabel
import br.com.dennys.drone.resolutionLabel
import br.com.dennys.live.SendPhase
import br.com.dennys.live.Target
import br.com.dennys.skylive.*
import br.com.dennys.skylive.R
import kotlinx.coroutines.delay
import kotlin.math.abs

val LiveRed = Color(0xFFFF3B4E)
private val Rail = Color(0xFF0C1114)

enum class SetupTab(val label: String) { CAMERA("Câmera"), VIDEO("Vídeo"), LIVE("Live"), FLIGHT("Voo") }

/** Tela do piloto. Nada do que aparece aqui por cima da imagem vai para a live. */
@Composable
fun FlyScreen(vm: LiveViewModel, s: UiState, d: DroneState, live: LiveState, panel: MutableState<Boolean>, back: () -> Unit, edit: (Target?) -> Unit) {
    var setup by panel
    var tab by remember { mutableStateOf(SetupTab.LIVE) }
    var base by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<Ask?>(null) }
    val leave = { if (live.active) vm.say("Encerre a live antes de sair desta tela") else back() }
    BackHandler { if (setup) setup = false else leave() }
    LaunchedEffect(d.cameraConnected, d.videoMode == false) { delay(800); vm.ensureVideo() }
    LaunchedEffect(d.flying, d.aircraftConnected) { base = false }

    // Sem microfone autorizado a live sai muda; a pergunta do Android aparece só quando ele é necessário.
    var afterMic by remember { mutableStateOf<(() -> Unit)?>(null) }
    val micRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        vm.refreshMic()
        if (!ok) vm.say("Sem a permissão do microfone, a live vai sem som")
        afterMic?.invoke(); afterMic = null
    }
    fun withMic(then: () -> Unit) { if (vm.refreshMic()) then() else { afterMic = then; micRequest.launch(Manifest.permission.RECORD_AUDIO) } }

    var now by remember { mutableStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { now = SystemClock.elapsedRealtime(); delay(500) } }
    val alert = flightAlert(d, now)
    LaunchedEffect(alert) {
        if (alert != null) runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_ALARM, 90)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 700)
            delay(800)
            tone.release()
        }
    }

    Column(Modifier.fillMaxSize().background(Night)) {
        BatteryBar(d)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val side = (maxWidth * 0.3f).coerceIn(220.dp, 300.dp)
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(52.dp).fillMaxHeight().background(Rail).padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.align(Alignment.TopCenter)) { RailButton(R.drawable.dennys_back, "Voltar") { leave() } }
                    RailButton(R.drawable.dennys_chat, "Comentários", active = s.showChat && !setup) { if (setup) { setup = false; vm.setShowChat(true) } else vm.setShowChat(!s.showChat) }
                    Box(Modifier.align(Alignment.BottomCenter)) { HomeButton(d.aircraftConnected && d.flying == true, base) { base = !base } }
                }
                Box(Modifier.weight(1f).fillMaxHeight().background(Color.Black), contentAlignment = Alignment.Center) {
                    CameraView(vm.drone, Modifier.fillMaxSize())
                    if (s.grid && d.videoAvailable) Grid()
                    if (!d.videoAvailable) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Sem imagem do drone", color = Ink, style = MaterialTheme.typography.titleMedium)
                        Text(connectionText(d), color = Soft, style = MaterialTheme.typography.bodySmall)
                    }
                    Numbers(d, s)
                    Column(Modifier.align(Alignment.TopCenter).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        TopBar(d, live, now)
                        if (alert != null) Text(alert, color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xFFC62828)).padding(horizontal = 12.dp, vertical = 5.dp))
                        live.targets.filter { it.status.phase == SendPhase.WAITING }.forEach { Text("${it.target.name}: ${it.status.problem ?: "sem conexão"}. Tentando de novo", color = Night, style = MaterialTheme.typography.labelLarge, modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Amber).padding(horizontal = 10.dp, vertical = 4.dp)) }
                        if (d.confirmLanding) GlassButton("Chão livre? Confirmar pouso", active = true) { vm.confirmLanding() }
                    }
                    if (base) Column(Modifier.align(Alignment.BottomStart).padding(6.dp).width(210.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xF011181C)).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        GlassButton("Voltar para a base", Modifier.fillMaxWidth()) { base = false; ask = Ask.RETURN }
                        LandButton { base = false; ask = Ask.LAND }
                        GlassButton("Parar no ar", Modifier.fillMaxWidth(), enabled = d.goingHome || d.landing, active = d.goingHome || d.landing) { base = false; vm.holdHere() }
                    }
                }
                if (setup) SetupPanel(vm, s, d, live, tab, { tab = it }, edit, { setup = false }, Modifier.width(side).fillMaxHeight())
                else if (s.showChat) ChatPanel(s, edit, Modifier.width(side).fillMaxHeight())
                Column(Modifier.width(72.dp).fillMaxHeight().background(Rail).padding(vertical = 6.dp), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.CenterHorizontally) {
                    RailButton(R.drawable.dennys_photo, "Foto", enabled = d.cameraConnected && !d.recording && !d.shooting) { vm.photo() }
                    val mic = live.micOn
                    RailButton(if (mic) R.drawable.dennys_mic else R.drawable.dennys_mic_off, if (mic) "Silenciar o microfone" else "Ligar o microfone", color = if (mic && live.micProblem == null) Ink else Amber) { if (mic && live.micProblem == null) vm.setMic(false) else withMic { vm.setMic(true) } }
                    ShutterButton(true, d.recording, d.cameraConnected) { vm.toggleRecording() }
                    LiveButton(live.active) { if (live.active) ask = Ask.END else vm.liveProblem(d)?.let { vm.say(it); if (s.targets.none { t -> t.on && t.problem() == null }) { tab = SetupTab.LIVE; setup = true } } ?: run { ask = Ask.START } }
                    RailButton(R.drawable.dennys_tune, "Configuração", active = setup) { setup = !setup }
                }
            }
        }
    }

    ask?.let { a ->
        val red = a == Ask.LAND || a == Ask.LAND_SURE
        // O segundo botão demora a valer: dois toques seguidos sem ler não pousam o drone.
        var ready by remember(a) { mutableStateOf(a != Ask.LAND_SURE) }
        LaunchedEffect(a) { delay(1_500); ready = true }
        // O drone pousou ou desconectou com o aviso aberto: a pergunta perdeu o sentido.
        LaunchedEffect(d.flying, d.aircraftConnected) { if (a.flight && (d.flying != true || !d.aircraftConnected)) ask = null }
        val ink = if (red) Color.White else Ink
        AlertDialog(
            onDismissRequest = { ask = null },
            icon = if (red) ({ Icon(painterResource(R.drawable.dennys_alert), contentDescription = "Atenção", tint = Color.White, modifier = Modifier.size(44.dp)) }) else null,
            title = { Text(a.title, color = ink) },
            text = {
                Text(when (a) {
                    Ask.START -> {
                        val on = s.targets.filter { it.on }
                        "${on.joinToString(", ") { it.name }}\n\n${s.quality.label}, ${s.quality.height}p. Precisa de uns ${num(s.quality.mbps(on.size))} Mbps de envio.\n\n" + (if (s.recordWithLive) "Também grava no cartão do drone. " else "") + "Quem assiste vê só a imagem da câmera${if (live.micOn) " e ouve o microfone" else ", sem som"}."
                    }
                    Ask.END -> "A transmissão para em todos os destinos." + if (s.recordWithLive && d.recording) " A gravação que começou com a live também termina." else if (d.recording) " A gravação no cartão continua." else ""
                    Ask.RETURN -> "O drone sobe até a altura de retorno${d.returnHeightM?.let { " de $it m" }.orEmpty()}, volta ao ponto de decolagem e pousa. Confira se o caminho está livre. Você pode retomar pelo controle."
                    Ask.LAND -> "O drone NÃO volta para a base. Ele desce reto, exatamente onde está${d.heightM?.let { ", de ${num(it, 0)} m de altura" }.orEmpty()}."
                    Ask.LAND_SURE -> "Confirme pela câmera que embaixo há chão firme, sem água, fios, galhos, pessoas ou animais. Para interromper a descida: H e Parar no ar."
                }, color = ink)
            },
            confirmButton = {
                TextButton({ ask = null; when (a) { Ask.START -> if (live.micOn) withMic { vm.goLive() } else vm.goLive(); Ask.END -> vm.endLive(); Ask.RETURN -> vm.returnHome(); Ask.LAND -> ask = Ask.LAND_SURE; Ask.LAND_SURE -> vm.land() } }, enabled = ready) { Text(a.yes, color = if (red) Color.White.copy(alpha = if (ready) 1f else 0.4f) else Mint) }
            },
            dismissButton = { TextButton({ ask = null }) { Text("Cancelar", color = if (red) Color.White else Mint) } },
            containerColor = if (red) Color(0xFFB71C1C) else Color(0xFF1B2429),
        )
    }
}

private enum class Ask(val title: String, val yes: String, val flight: Boolean) {
    START("Entrar ao vivo?", "Entrar ao vivo", false), END("Encerrar a live?", "Encerrar", false),
    RETURN("Voltar para a base?", "Iniciar retorno", true), LAND("Atenção: pousar aqui?", "Continuar", true), LAND_SURE("O chão está livre?", "Sim, pousar agora", true),
}

/** Vermelho: entrar. No ar, o mesmo botão encerra. */
@Composable
private fun LiveButton(active: Boolean, onClick: () -> Unit) = Box(
    Modifier.width(60.dp).height(44.dp).clip(RoundedCornerShape(12.dp)).background(if (active) Color.White else LiveRed).clickable(onClick = onClick), contentAlignment = Alignment.Center,
) { Text(if (active) "PARAR" else "LIVE", color = if (active) LiveRed else Color.White, fontSize = if (active) 13.sp else 15.sp, fontWeight = FontWeight.Black, maxLines = 1) }

@Composable
private fun TopBar(d: DroneState, live: LiveState, now: Long) = Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        modeLetter(d)?.let { HudText("Modo $it") }
        if (live.active) {
            val air = live.onAir
            Text(if (air) "AO VIVO ${clock(((now - live.startedAt) / 1000).toInt())}" else "CONECTANDO", color = if (air) Color.White else Night, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.clip(RoundedCornerShape(7.dp)).background(if (air) LiveRed else Amber).padding(horizontal = 8.dp, vertical = 4.dp))
            live.targets.forEach { t -> PlatformDot(t.target, 18, when (t.status.phase) { SendPhase.LIVE -> Mint; SendPhase.WAITING -> Danger; else -> Amber }) }
        } else HudText(flightStatus(d), color = if (d.aircraftConnected) Ink else Amber)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        HudText(d.batteryPercent?.let { "$it%" } ?: "—", color = batteryColor(d))
        d.remainingS?.takeIf { d.flying == true && it in 1..5400 }?.let { HudText("%02d'%02d\"".format(it / 60, it % 60)) }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            HudIcon(R.drawable.dennys_rc, "Bateria do controle")
            HudText(d.controllerBattery?.let { "$it%" } ?: "—", color = if ((d.controllerBattery ?: 100) <= 20) Danger else Ink)
        }
        SignalBars(d.signalPercent)
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            HudIcon(R.drawable.dennys_sat, "Satélites")
            HudText(d.satellites?.toString() ?: "—", color = if ((d.satellites ?: 99) < 10) Danger else Ink)
        }
    }
}

/** A letra da plataforma; o anel diz como está o envio. */
@Composable
fun PlatformDot(t: Target, size: Int, ring: Color? = null) = Box(Modifier.size((size + 4).dp).clip(CircleShape).background(ring ?: Color.Transparent), contentAlignment = Alignment.Center) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(Color(t.platform.color)), contentAlignment = Alignment.Center) { Text(t.name.take(1).uppercase(), color = Color.White, fontSize = (size * 0.5f).sp, lineHeight = (size * 0.6f).sp, fontWeight = FontWeight.Black) }
}

/** Bússola no meio, embaixo, com os números dos lados e os dados da câmera no canto. */
@Composable
private fun BoxScope.Numbers(d: DroneState, s: UiState) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val dial = 122.dp
    val wide = 72.dp
    val total = dial + wide * 2 + 12.dp
    val corner = 168.dp
    val room = maxWidth >= corner + total
    val left = maxOf((maxWidth - total) / 2, if (room) corner else 0.dp).coerceAtLeast(0.dp)
    val here = d.here; val home = d.home
    Row(Modifier.align(Alignment.BottomStart).offset(x = left), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(wide), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Column(horizontalAlignment = Alignment.End) { Reading("VELOCIDADE", num(d.horizontalSpeed, "").trim(), "m/s", big = true) }
            Column(horizontalAlignment = Alignment.End) { Reading("DISTÂNCIA", if (home != null && here != null) num(home.distanceTo(here), 0) else "—", "m") }
        }
        FlightDial(d, here, home, s.phone?.point, Modifier.size(dial))
        Column(Modifier.width(wide), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Column { Reading("ALTURA", num(d.heightM, "").trim(), "m", big = true) }
            // Sem isto, um drone parado mostraria "-0,0".
            Column { Reading("SUBIDA", num(d.verticalSpeed?.let { if (abs(it) < 0.05) 0.0 else it }, "").trim(), "m/s") }
        }
    }
    Row(if (room) Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 10.dp) else Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 38.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val format = d.videoFormat?.let { "${resolutionLabel(it.resolution)} ${rateLabel(it.rate)}" } ?: "—"
        Info(if (d.recording) "Gravando ${clock(d.recordSeconds ?: 0)}" else "Vídeo", format, if (d.recording) LiveRed else Ink)
        Info("Obturador", d.camera[CameraSetting.SHUTTER]?.let(::cameraLabel) ?: "—")
        Info("ISO", d.camera[CameraSetting.ISO]?.let(::cameraLabel)?.replace("Automático", "Auto") ?: "—")
    }
}

@Composable
private fun Info(label: String, value: String, color: Color = Ink) = Column {
    Text(label, color = color, style = hud(MaterialTheme.typography.labelSmall).copy(fontSize = 9.5.sp, lineHeight = 12.sp, letterSpacing = 0.sp), fontWeight = FontWeight.Bold, maxLines = 1)
    HudText(value)
}

/** Terços da imagem, só na tela do piloto. */
@Composable
private fun Grid() = Canvas(Modifier.fillMaxSize()) {
    val w = minOf(size.width, size.height * 16 / 9); val h = w * 9 / 16
    val x = (size.width - w) / 2; val y = (size.height - h) / 2
    for (i in 1..2) {
        drawLine(Color(0x88FFFFFF), Offset(x + w * i / 3, y), Offset(x + w * i / 3, y + h), 1.dp.toPx())
        drawLine(Color(0x88FFFFFF), Offset(x, y + h * i / 3), Offset(x + w, y + h * i / 3), 1.dp.toPx())
    }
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
