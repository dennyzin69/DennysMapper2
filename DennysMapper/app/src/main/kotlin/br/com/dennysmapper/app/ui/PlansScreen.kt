package br.com.dennysmapper.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import br.com.dennysmapper.app.AppViewModel
import br.com.dennysmapper.app.Area
import br.com.dennysmapper.app.UiState
import br.com.dennysmapper.geo.Measure

/** Todos os talhões, separados por cliente e fazenda. */
@Composable
fun PlansScreen(vm: AppViewModel, s: UiState, go: (Screen) -> Unit) = ScrollScreen {
    var search by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf<Area?>(null) }
    if (s.editor == null) GlassButton("Criar voo", Modifier.fillMaxWidth(), active = true) { vm.select(null); vm.startDrawing(); go(Screen.MAP) }
    else GlassButton("Continuar desenho", Modifier.fillMaxWidth(), active = true) { go(Screen.MAP) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.importFile(it) } }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassButton("Importar KML", Modifier.weight(1f)) { open.launch(arrayOf("*/*")) }
        GlassButton("Ver no mapa", Modifier.weight(1f)) { go(Screen.MAP) }
    }
    Text("Também importa KMZ, Shapefile em .zip e GeoJSON. Um KML recebido no WhatsApp pode ser aberto direto com o SkyMap.", color = Soft, style = MaterialTheme.typography.bodySmall)
    if (s.areas.size > 5) OutlinedTextField(search, { search = it }, label = { Text("Buscar talhão, fazenda ou cliente") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    val shown = s.areas.filter { a -> listOf(a.name, a.farm, a.client).any { it.contains(search.trim(), ignoreCase = true) } }
    if (s.areas.isEmpty()) Text("Toque em Criar voo e marque o contorno do talhão no mapa.", color = Soft)
    shown.groupBy { it.client.ifBlank { "Sem cliente" } }.toSortedMap(compareBy({ it == "Sem cliente" }, { it.lowercase() }, { it })).forEach { (client, areas) ->
        Glass(Modifier.fillMaxWidth()) {
            Title(client)
            Text("${areas.size} talhões · ${num(areas.sumOf { Measure.hectares(it.polygon) }, 1)} ha", color = Soft, style = MaterialTheme.typography.bodySmall)
            areas.groupBy { it.farm.ifBlank { "Sem fazenda" } }.toSortedMap().forEach { (farm, fields) ->
                Text(farm, color = Mint, modifier = Modifier.padding(top = 12.dp))
                fields.sortedBy { it.name }.forEach { a ->
                    Row(Modifier.fillMaxWidth().clickable { vm.select(a.id); go(Screen.PLAN) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(a.name, color = Ink, style = MaterialTheme.typography.titleMedium)
                            val saved = s.missions.count { it.area.id == a.id }
                            Text("${num(Measure.hectares(a.polygon), 2)} ha" + if (saved > 0) " · $saved missões salvas" else "", color = Soft, style = MaterialTheme.typography.bodySmall)
                            if (a.id in s.sessions) Text("Missão começada", color = Amber, style = MaterialTheme.typography.bodySmall)
                        }
                        GlassButton("Dados") { vm.select(a.id); editing = a }
                    }
                }
            }
        }
    }
    // Missões de talhões que já foram excluídos continuam acessíveis.
    val lost = s.missions.filter { m -> s.areas.none { it.id == m.area.id } }
    if (lost.isNotEmpty()) Glass(Modifier.fillMaxWidth()) {
        Title("Missões de talhões excluídos")
        lost.forEach { m ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(m.name, Modifier.weight(1f))
                GlassButton("Recuperar") { vm.openMission(m); go(Screen.PLAN) }
            }
        }
    }
    editing?.let { a -> AreaSheet(vm, s, s.areas.firstOrNull { it.id == a.id } ?: a, false, {}) { editing = null } }
}
