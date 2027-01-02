package br.com.dennysmapper.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import br.com.dennysmapper.app.AppViewModel
import br.com.dennysmapper.app.UiState
import br.com.dennysmapper.drone.DroneState
import br.com.dennysmapper.geo.Measure

/** Criar um mapa ou escolher qual aparece. Só um fica aberto por vez; tocar de novo nele tira do mapa. */
@Composable
fun AreasPanel(vm: AppViewModel, s: UiState, go: (Screen) -> Unit) {
    var list by rememberSaveable { mutableStateOf(s.selectedId != null) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassButton("Criar mapa", Modifier.weight(1f)) { if (s.editor == null) { vm.select(null); vm.startDrawing() }; go(Screen.MAP) }
        GlassButton("Selecionar mapa", Modifier.weight(1f), active = list) { list = !list }
    }
    s.area?.let { a ->
        Glass(Modifier.fillMaxWidth()) {
            Title(a.name)
            Text("${num(Measure.hectares(a.polygon), 2)} ha" + (s.plan?.let { " · ${it.photoCount} fotos" } ?: ""), color = Soft, modifier = Modifier.padding(bottom = 8.dp))
            s.planError?.let { Text(it, color = Danger, modifier = Modifier.padding(bottom = 8.dp)) }
            GlassButton("Plano de voo", Modifier.fillMaxWidth(), active = true) { go(Screen.PLAN) }
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton("Editar contorno", Modifier.weight(1f)) { vm.editSelected(); go(Screen.MAP) }
                GlassButton("Tirar do mapa", Modifier.weight(1f)) { vm.select(null) }
            }
        }
    }
    if (list) {
        if (s.areas.isEmpty()) Text("Nenhum mapa ainda. Toque em Criar mapa.", color = Soft)
        s.areas.groupBy { listOf(it.client, it.farm).filter { n -> n.isNotBlank() }.joinToString(" · ").ifEmpty { "Sem cliente" } }.toSortedMap().forEach { (group, areas) ->
            Text(group, color = Mint)
            areas.sortedBy { it.name.lowercase() }.forEach { a ->
                val on = a.id == s.selectedId
                GlassButton("${a.name} · ${num(Measure.hectares(a.polygon), 2)} ha" + if (a.id in s.sessions) " · missão começada" else "", Modifier.fillMaxWidth(), active = on) { vm.select(if (on) null else a.id) }
            }
        }
    }
    GlassButton("Importar, buscar e editar dados", Modifier.fillMaxWidth()) { go(Screen.PLANS) }
}

/** Pastas de pontos: cada atividade na sua. Só a pasta aberta aparece no mapa e recebe os pontos novos. */
@Composable
fun FolderPicker(vm: AppViewModel, s: UiState) {
    var list by rememberSaveable { mutableStateOf(s.folder == null) }
    var naming by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassButton("Criar pasta", Modifier.weight(1f)) { naming = true }
        GlassButton("Selecionar pasta", Modifier.weight(1f), active = list) { list = !list }
    }
    if (list) {
        if (s.allFolders.isEmpty()) Text("Nenhuma pasta ainda. Crie uma com o nome da fazenda ou do serviço.", color = Soft)
        s.allFolders.forEach { f ->
            val on = f == s.folder
            GlassButton("${folderLabel(f)} · ${s.spots.count { it.folder == f }} pontos", Modifier.fillMaxWidth(), active = on) { vm.openFolder(if (on) null else f) }
        }
    }
    if (naming) NameDialog("Nova pasta de pontos", "Nome da fazenda ou do serviço", "", { naming = false }) { vm.createFolder(it); list = false }
}

fun folderLabel(f: String) = f.ifEmpty { "Sem pasta" }

@Composable
fun NameDialog(title: String, label: String, start: String, close: () -> Unit, save: (String) -> Unit) {
    var name by remember { mutableStateOf(start) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title) },
        text = { OutlinedTextField(name, { name = it }, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton({ save(name.trim()); close() }, enabled = name.isNotBlank()) { Text("Salvar") } },
        dismissButton = { TextButton(close) { Text("Cancelar") } },
    )
}

@Composable
fun PointsPanel(vm: AppViewModel, s: UiState, d: DroneState, go: (Screen) -> Unit, follow: () -> Unit) {
    FolderPicker(vm, s)
    val f = s.folder ?: return
    Glass(Modifier.fillMaxWidth()) {
        Title(folderLabel(f))
        Text("${s.folderSpots.size} pontos", color = Soft, modifier = Modifier.padding(bottom = 8.dp))
        GlassButton(if (s.collecting) "Parando para marcar…" else "Coletar ponto aqui", Modifier.fillMaxWidth(), enabled = d.flying == true && !s.collecting, active = d.flying == true) { vm.collectSpot() }
        if (d.flying != true) Text("Decole para coletar.", color = Soft, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
        if (s.folderSpots.isNotEmpty()) GlassButton("Seguir pontos", Modifier.fillMaxWidth().padding(top = 8.dp), enabled = !s.collecting) { follow() }
        GlassButton("Ver lista, criar talhão e exportar", Modifier.fillMaxWidth().padding(top = 8.dp)) { go(Screen.POINTS) }
    }
}
