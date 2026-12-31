package br.com.dennysmapper.app.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import br.com.dennysmapper.app.AppViewModel
import br.com.dennysmapper.app.BaseMap
import br.com.dennysmapper.app.R
import br.com.dennysmapper.app.UiState
import br.com.dennysmapper.drone.DroneState
import br.com.dennysmapper.drone.SdkPhase
import br.com.dennysmapper.geo.Measure
import kotlinx.coroutines.delay

enum class Tab(val label: String, @DrawableRes val icon: Int) {
    HOME("Início", R.drawable.dennys_home), FLY("Voar", R.drawable.dennys_fly), MISSIONS("Missões", R.drawable.dennys_missions),
    MAPS("Mapas", R.drawable.dennys_map), SETTINGS("Ajustes", R.drawable.dennys_settings),
}

@Composable
fun AppShell(vm: AppViewModel = viewModel()) {
    val s by vm.state.collectAsState()
    val d by vm.drone.state.collectAsState()
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    val view = LocalView.current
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
            LaunchedEffect(s.landscape) {
                (view.context as? Activity)?.requestedOrientation = if (s.landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            // A navegação tem área própria: nada do conteúdo passa por baixo dela.
            Box(Modifier.fillMaxSize().padding(start = if (wide) RAIL else 0.dp, bottom = if (wide) 0.dp else BAR)) {
                Crossfade(tab, label = "tela") { t ->
                    when (t) {
                        Tab.HOME -> HomeScreen(vm, s, d) { tab = it }
                        Tab.FLY -> FlyScreen(vm, s, d) { tab = Tab.MISSIONS }
                        Tab.MISSIONS -> MissionsScreen(vm, s) { tab = it }
                        Tab.MAPS -> MapsScreen(vm, s) { tab = Tab.MISSIONS }
                        Tab.SETTINGS -> SettingsScreen(vm, s, d)
                    }
                }
                s.message?.let { m ->
                    LaunchedEffect(m) { delay(6000); vm.say(null) }
                    Glass(Modifier.align(Alignment.BottomCenter).padding(12.dp).widthIn(max = 480.dp).clickable { vm.say(null) }, fill = Color(0xF5151C20)) { Text(m, style = MaterialTheme.typography.bodyMedium) }
                }
            }
            if (wide) Column(Modifier.align(Alignment.CenterStart).width(RAIL).fillMaxHeight().background(BarColor), verticalArrangement = Arrangement.SpaceEvenly) {
                Tab.entries.forEach { NavItem(it, it == tab, Modifier.fillMaxWidth()) { tab = it } }
            } else Row(Modifier.align(Alignment.BottomCenter).height(BAR).fillMaxWidth().background(BarColor), verticalAlignment = Alignment.CenterVertically) {
                Tab.entries.forEach { NavItem(it, it == tab, Modifier.weight(1f)) { tab = it } }
            }
        }
    }
}

private val RAIL = 72.dp
private val BAR = 64.dp
private val BarColor = Color(0xFF11181C)

@Composable
private fun NavItem(t: Tab, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val color = if (on) Mint else Soft
    Column(modifier.clickable(onClick = onClick).padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(painterResource(t.icon), contentDescription = null, tint = color, modifier = Modifier.size(24.dp))
        Text(t.label, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1)
    }
}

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
fun LayerPicker(base: BaseMap, customTiles: String, onPick: (BaseMap) -> Unit) =
    ButtonGrid(BaseMap.entries.filter { it != BaseMap.CUSTOM || customTiles.isNotBlank() }, 3) { b, m -> GlassButton(b.label, m, active = b == base) { onPick(b) } }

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

@Composable
private fun HomeScreen(vm: AppViewModel, s: UiState, d: DroneState, go: (Tab) -> Unit) = ScrollScreen {
    Text("Dennys Mapper", style = MaterialTheme.typography.headlineMedium, color = Ink)
    Glass(Modifier.fillMaxWidth()) {
        Title("Equipamento")
        Text(connectionText(d), color = if (d.sdk == SdkPhase.FAILED) Amber else Soft, modifier = Modifier.padding(vertical = 8.dp))
        if (d.aircraftConnected) MetricGrid(listOf(
            "Bateria" to (d.batteryPercent?.let { "$it%" } ?: "—"), "Satélites" to (d.satellites?.toString() ?: "—"), "Sinal" to (d.signalPercent?.let { "$it%" } ?: "—"),
        ), 3)
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton("Abrir voo") { go(Tab.FLY) }
            GlassButton("Ver conexão") { go(Tab.SETTINGS) }
        }
    }
    Glass(Modifier.fillMaxWidth()) {
        Title("Missões recentes")
        if (s.missions.isEmpty()) Text("Desenhe ou importe uma área em Mapas e gere a primeira missão.", color = Soft, modifier = Modifier.padding(top = 8.dp))
        s.missions.take(4).forEach { m ->
            Column(Modifier.fillMaxWidth().clickable { vm.openMission(m); go(Tab.MISSIONS) }.padding(vertical = 10.dp)) {
                Text(m.name, color = Ink)
                Text(listOf(m.area.client, m.area.farm, "${num(Measure.hectares(m.area.polygon), 2)} ha").filter { it.isNotBlank() }.joinToString(" · "), color = Soft, style = MaterialTheme.typography.bodySmall)
            }
        }
        GlassButton("Desenhar ou importar área", Modifier.padding(top = 10.dp)) { go(Tab.MAPS) }
    }
}
