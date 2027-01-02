package br.com.dennysmapper.app.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
import br.com.dennysmapper.app.App
import br.com.dennysmapper.app.AppViewModel
import br.com.dennysmapper.app.BuildConfig
import br.com.dennysmapper.app.R
import br.com.dennysmapper.app.UiState
import br.com.dennysmapper.drone.DroneState
import br.com.dennysmapper.drone.SdkPhase
import kotlinx.coroutines.delay

enum class Screen(val title: String) { HOME("Início"), FLY("Voo"), PLANS("Planos de voo"), MAP("Mapa"), PLAN("Plano de voo"), SETTINGS("Ajustes"), POINTS("Coletar pontos"), CLIENTS("Mapas"), GALLERY("Galeria") }

@Composable
fun AppShell(vm: AppViewModel = viewModel()) {
    val s by vm.state.collectAsState()
    val d by vm.drone.state.collectAsState()
    var stack by rememberSaveable { mutableStateOf(arrayListOf(Screen.HOME)) }
    var camera by rememberSaveable { mutableStateOf(false) }
    val screen = stack.last()
    fun go(to: Screen) {
        // Voltar a uma tela já aberta não empilha outra igual.
        val i = stack.indexOf(to)
        stack = ArrayList(if (i >= 0) stack.take(i + 1) else stack + to)
    }
    fun back() { if (stack.size > 1) stack = ArrayList(stack.dropLast(1)) }
    BackHandler(stack.size > 1) { back() }

    // Arquivo aberto a partir de outro app.
    val context = LocalContext.current
    val incoming = (context.applicationContext as App).incoming
    val file by incoming.collectAsState()
    LaunchedEffect(file) { file?.let { incoming.value = null; vm.importFile(it); go(Screen.PLANS) } }

    val view = LocalView.current
    LaunchedEffect(screen, s.auto.phase.active) { view.keepScreenOn = screen == Screen.FLY || s.auto.phase.active }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) vm.onForeground() else if (e == Lifecycle.Event.ON_STOP) vm.onBackground()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    Surface(Modifier.fillMaxSize(), color = Night) {
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))) {
            val wide = maxWidth > maxHeight
            // Na horizontal cada linha conta: as barras do Android somem e voltam ao deslizar a borda.
            LaunchedEffect(wide) {
                (view.context as? Activity)?.window?.let { w ->
                    WindowCompat.getInsetsController(w, view).run {
                        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                        if (wide) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
                    }
                }
            }
            Column(Modifier.fillMaxSize()) {
                if (screen != Screen.HOME && screen != Screen.FLY) Row(Modifier.fillMaxWidth().background(BarColor).padding(end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    BackArrow { back() }
                    Title(screen.title)
                }
                Crossfade(screen, Modifier.weight(1f), label = "tela") { t ->
                    when (t) {
                        Screen.HOME -> HomeScreen { to, cam -> camera = cam; go(to) }
                        Screen.FLY -> FlyScreen(vm, s, d, camera, ::back) { camera = it == Screen.GALLERY; go(it) }
                        Screen.PLANS -> PlansScreen(vm, s, ::go)
                        Screen.MAP -> MapsScreen(vm, s, d) { go(Screen.PLAN) }
                        Screen.PLAN -> MissionsScreen(vm, s) { camera = false; go(it) }
                        Screen.CLIENTS -> ClientsScreen(vm, s) { camera = false; go(it) }
                        Screen.GALLERY -> GalleryScreen(vm, d)
                        Screen.SETTINGS -> SettingsScreen(vm, s, d)
                        Screen.POINTS -> PointsScreen(vm, s, d) { go(Screen.PLAN) }
                    }
                }
            }
            // Com a missão no ar, parar fica a um toque em qualquer tela.
            if (s.auto.phase.active && screen != Screen.FLY) StopButton(Modifier.align(Alignment.TopCenter).padding(top = 6.dp)) { vm.pauseAuto() }
            s.message?.let { m ->
                LaunchedEffect(m) { delay(6000); vm.say(null) }
                Glass(Modifier.align(Alignment.BottomCenter).padding(12.dp).widthIn(max = 480.dp).clickable { vm.say(null) }, fill = Color(0xF5151C20)) { Text(m, style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}

private val BarColor = Color(0xFF11181C)

@Composable
fun BackArrow(onClick: () -> Unit) = Box(Modifier.size(48.dp).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
    Text("‹", color = Ink, style = MaterialTheme.typography.headlineMedium)
}

@Composable
fun StopButton(modifier: Modifier = Modifier, onClick: () -> Unit) = Box(
    modifier.clip(RoundedCornerShape(10.dp)).background(Danger).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 7.dp), contentAlignment = Alignment.Center,
) { Text("PARAR", color = Night, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold) }

/**
 * Área principal com painel lateral (horizontal) ou inferior (vertical). O painel nunca cobre a área
 * principal: ao abrir, ela encolhe; ao recolher, ela ocupa tudo.
 */
@Composable
fun PanelLayout(main: @Composable BoxScope.() -> Unit, panel: @Composable ColumnScope.() -> Unit) = BoxWithConstraints(Modifier.fillMaxSize().background(Night)) {
    val wide = maxWidth > maxHeight
    var open by rememberSaveable { mutableStateOf(true) }
    val side = if (wide && open) (maxWidth * 0.4f).coerceIn(240.dp, 320.dp) else 0.dp
    val bottom = if (!wide && open) maxHeight * 0.45f else 0.dp
    Box(Modifier.fillMaxSize().padding(end = side, bottom = bottom)) {
        main()
        GlassButton(if (open) "Ocultar" else "Painel", Modifier.align(Alignment.BottomEnd).padding(8.dp)) { open = !open }
    }
    if (open) Column(
        Modifier.align(if (wide) Alignment.CenterEnd else Alignment.BottomCenter)
            .then(if (wide) Modifier.width(side).fillMaxHeight() else Modifier.height(bottom).fillMaxWidth())
            .background(Color(0xFF11181C)).imePadding().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp), content = panel,
    )
}

/** Botões lado a lado, com a mesma largura, em quantas linhas forem necessárias. */
@Composable
fun <T> ButtonGrid(items: List<T>, columns: Int = 2, button: @Composable (T, Modifier) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    items.chunked(columns).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { button(it, Modifier.weight(1f)) }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
fun ScrollScreen(content: @Composable ColumnScope.() -> Unit) = GlassBackdrop {
    Column(
        Modifier.align(Alignment.TopCenter).widthIn(max = 640.dp).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp), content = content,
    )
}

fun connectionText(d: DroneState) = when {
    d.sdk == SdkPhase.FAILED -> d.sdkMessage ?: "Falha na SDK da DJI"
    d.sdk != SdkPhase.REGISTERED -> d.sdkMessage ?: "SDK da DJI não iniciada"
    d.aircraftConnected -> "${d.aircraftModel ?: "Drone"} conectado"
    d.controllerConnected -> "Controle conectado. Ligue o drone"
    else -> "Conecte o controle ao celular pelo cabo USB"
}

/** Só a logo e os três caminhos. A situação do drone fica na tela de voo e nos Ajustes. */
@Composable
private fun HomeScreen(go: (Screen, Boolean) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF07090B)).padding(horizontal = 24.dp, vertical = 10.dp)) {
    val items = listOf(Triple("Câmera", R.drawable.dennys_photo, Screen.FLY), Triple("Mapas", R.drawable.dennys_map, Screen.CLIENTS), Triple("Ajustes", R.drawable.dennys_tune, Screen.SETTINGS))
    val wide = maxWidth > maxHeight
    val logo = if (wide) minOf(maxHeight - 60.dp, maxWidth * 0.34f, 320.dp) else minOf(maxWidth * 0.6f, 260.dp)
    val tall = if (wide) ((logo - 28.dp) / 3).coerceIn(60.dp, 96.dp) else 76.dp
    val buttons = @Composable {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            items.forEach { (name, icon, to) ->
                Row(Modifier.fillMaxWidth().height(tall).clip(RoundedCornerShape(24.dp)).background(Color(0xFF232C31)).clickable { go(to, to == Screen.FLY) }.padding(horizontal = 30.dp), horizontalArrangement = Arrangement.spacedBy(22.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(icon), contentDescription = null, tint = Color.White, modifier = Modifier.size(34.dp))
                    Text(name, color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
    }
    val mark = @Composable { Image(painterResource(R.drawable.dennys_logo), contentDescription = "SkyMap Drone", modifier = Modifier.size(logo)) }
    if (wide) Row(Modifier.align(Alignment.Center).widthIn(max = 860.dp).fillMaxWidth().padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(48.dp), verticalAlignment = Alignment.CenterVertically) { mark(); Box(Modifier.weight(1f)) { buttons() } }
    else Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(30.dp)) { mark(); buttons() }
    Text("SkyMap ${BuildConfig.VERSION_NAME} · compilação ${BuildConfig.VERSION_CODE}", color = Soft, style = MaterialTheme.typography.bodySmall, modifier = Modifier.align(Alignment.BottomCenter))
}
