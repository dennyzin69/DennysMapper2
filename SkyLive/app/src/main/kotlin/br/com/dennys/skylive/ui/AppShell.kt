package br.com.dennys.skylive.ui

import android.app.Activity
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import br.com.dennys.drone.DroneState
import br.com.dennys.drone.SdkPhase
import br.com.dennys.live.Target
import br.com.dennys.skylive.BuildConfig
import br.com.dennys.skylive.LiveViewModel
import br.com.dennys.skylive.R
import br.com.dennys.skylive.flightAlert
import kotlinx.coroutines.delay

enum class Screen(val title: String) { HOME("Início"), FLY("Câmera"), TARGETS("Destinos da live"), TARGET("Destino"), SETTINGS("Ajustes") }

@Composable
fun AppShell(vm: LiveViewModel = viewModel()) {
    val s by vm.state.collectAsState()
    val d by vm.drone.state.collectAsState()
    val live by vm.live.state.collectAsState()
    var stack by rememberSaveable { mutableStateOf(arrayListOf(Screen.HOME)) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    // Editar um destino e voltar não fecha a configuração.
    val panel = rememberSaveable { mutableStateOf(false) }
    val screen = stack.last()
    fun go(to: Screen) { if (screen != to) stack = ArrayList(stack + to) }
    fun back() { if (stack.size > 1) stack = ArrayList(stack.dropLast(1)) }
    val edit = { t: Target? -> editing = t?.id; go(Screen.TARGET) }
    BackHandler(stack.size > 1) { back() }

    val view = LocalView.current
    LaunchedEffect(screen, live.active) { view.keepScreenOn = screen == Screen.FLY || live.active }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) vm.onForeground() else if (e == Lifecycle.Event.ON_STOP) vm.onBackground() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) {
        (view.context as? Activity)?.window?.let { w ->
            WindowCompat.getInsetsController(w, view).run { systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; hide(WindowInsetsCompat.Type.systemBars()) }
        }
    }

    Surface(Modifier.fillMaxSize(), color = Night) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))) {
            Column(Modifier.fillMaxSize()) {
                if (screen != Screen.HOME && screen != Screen.FLY) Row(Modifier.fillMaxWidth().background(Color(0xFF0F1417)).padding(end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    RailButton(R.drawable.dennys_back, "Voltar") { back() }
                    Title(screen.title)
                }
                if (d.flying == true && screen != Screen.FLY) Text("O drone está no ar. ${flightAlert(d, SystemClock.elapsedRealtime()) ?: "Volte para a câmera"}", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth().background(Color(0xFFC62828)).padding(horizontal = 16.dp, vertical = 7.dp))
                Box(Modifier.weight(1f)) {
                    when (screen) {
                        Screen.HOME -> HomeScreen { go(it) }
                        Screen.FLY -> FlyScreen(vm, s, d, live, panel, { panel.value = false; back() }, edit)
                        Screen.TARGETS -> TargetsScreen(vm, s, live, edit)
                        Screen.TARGET -> TargetScreen(vm, s.targets.firstOrNull { it.id == editing }) { back() }
                        Screen.SETTINGS -> SettingsScreen(vm, d)
                    }
                }
            }
            s.message?.let { m ->
                LaunchedEffect(m) { delay(if (m.length > 60) 6_000 else 3_500); vm.say(null) }
                Text(m, color = Ink, modifier = Modifier.align(Alignment.TopCenter).padding(top = 44.dp).widthIn(max = 460.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xF0202A30)).clickable { vm.say(null) }.padding(horizontal = 16.dp, vertical = 9.dp))
            }
        }
    }
}

@Composable
fun ScrollScreen(content: @Composable ColumnScope.() -> Unit) = GlassBackdrop {
    Column(
        Modifier.align(Alignment.TopCenter).widthIn(max = 640.dp).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), content = content,
    )
}

fun connectionText(d: DroneState) = when {
    d.sdk == SdkPhase.FAILED -> d.sdkMessage ?: "Falha na SDK da DJI"
    d.sdk != SdkPhase.REGISTERED -> d.sdkMessage ?: "SDK da DJI não iniciada"
    d.aircraftConnected -> "${d.aircraftModel ?: "Drone"} conectado"
    d.controllerConnected -> "Controle conectado. Ligue o drone"
    else -> "Conecte o controle ao celular pelo cabo USB"
}

@Composable
private fun SettingsScreen(vm: LiveViewModel, d: DroneState) = ScrollScreen {
    Glass(Modifier.fillMaxWidth()) {
        Title("Conexão")
        Text(connectionText(d), color = if (d.sdk == SdkPhase.FAILED) Amber else Soft, modifier = Modifier.padding(vertical = 8.dp))
        if (d.sdk == SdkPhase.FAILED) GlassButton("Tentar de novo", active = true) { vm.drone.reconnect() }
        Hint("Só um app usa o controle por vez: feche o DJI Fly e o SkyMap antes de conectar.")
    }
    JournalPanel(vm)
}

@Composable
private fun HomeScreen(go: (Screen) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF07090B)).padding(horizontal = 24.dp, vertical = 10.dp)) {
    val items = listOf(Triple("Câmera e live", R.drawable.dennys_video, Screen.FLY), Triple("Destinos", R.drawable.dennys_send, Screen.TARGETS), Triple("Ajustes", R.drawable.dennys_tune, Screen.SETTINGS))
    val logo = minOf(maxHeight - 60.dp, maxWidth * 0.34f, 320.dp)
    val tall = ((logo - 28.dp) / 3).coerceIn(60.dp, 96.dp)
    Row(Modifier.align(Alignment.Center).widthIn(max = 860.dp).fillMaxWidth().padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.dennys_logo), contentDescription = "SkyLive Drone", modifier = Modifier.size(logo))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            items.forEach { (name, icon, to) ->
                Row(Modifier.fillMaxWidth().height(tall).clip(RoundedCornerShape(24.dp)).background(Color(0xFF232C31)).clickable { go(to) }.padding(horizontal = 30.dp), horizontalArrangement = Arrangement.spacedBy(22.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(icon), contentDescription = null, tint = Color.White, modifier = Modifier.size(34.dp))
                    Text(name, color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
    }
    Text("SkyLive ${BuildConfig.VERSION_NAME} · compilação ${BuildConfig.VERSION_CODE}", color = Soft, style = MaterialTheme.typography.bodySmall, modifier = Modifier.align(Alignment.BottomCenter))
}
