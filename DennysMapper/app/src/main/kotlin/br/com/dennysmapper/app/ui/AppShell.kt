package br.com.dennysmapper.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import br.com.dennysmapper.app.AppViewModel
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
    Surface(Modifier.fillMaxSize(), color = Night) {
        Box(Modifier.fillMaxSize()) {
            Crossfade(tab, label = "tela") { t ->
                when (t) {
                    Tab.HOME -> HomeScreen(vm, s, d) { tab = it }
                    Tab.FLY -> FlyScreen(vm, s, d) { tab = Tab.MISSIONS }
                    Tab.MISSIONS -> MissionsScreen(vm, s) { tab = it }
                    Tab.MAPS -> MapsScreen(vm, s) { tab = Tab.MISSIONS }
                    Tab.SETTINGS -> SettingsScreen(vm, s, d)
                }
            }
            Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                s.message?.let { m ->
                    LaunchedEffect(m) { delay(6000); vm.say(null) }
                    Glass(Modifier.clickable { vm.say(null) }.padding(bottom = 8.dp)) { Text(m, style = MaterialTheme.typography.bodyMedium) }
                }
                NavBar(tab) { tab = it }
            }
        }
    }
}

/** Espaço que as telas reservam para a barra de navegação. */
val NAV_SPACE = 84.dp

@Composable
private fun NavBar(selected: Tab, onSelect: (Tab) -> Unit) = Glass(Modifier.widthIn(max = 480.dp).fillMaxWidth(), corner = 28.dp, padding = 4.dp) {
    Row {
        Tab.entries.forEach { t ->
            val color = if (t == selected) Mint else Soft
            Column(Modifier.weight(1f).clickable { onSelect(t) }.padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(painterResource(t.icon), contentDescription = null, tint = color, modifier = Modifier.size(24.dp))
                Text(t.label, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1)
            }
        }
    }
}

@Composable
fun ScrollScreen(content: @Composable ColumnScope.() -> Unit) = GlassBackdrop {
    Column(
        Modifier.align(Alignment.TopCenter).widthIn(max = 640.dp).fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(16.dp).padding(bottom = NAV_SPACE + 24.dp),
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
