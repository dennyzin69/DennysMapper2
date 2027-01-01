package br.com.dennysmapper.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import br.com.dennysmapper.app.AppViewModel
import br.com.dennysmapper.app.Area
import br.com.dennysmapper.app.Client
import br.com.dennysmapper.app.UiState
import br.com.dennysmapper.app.allFarms
import br.com.dennysmapper.geo.Measure
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Clientes à esquerda; à direita, tudo do cliente escolhido: contato, propriedades, áreas, voos e pontos. */
@Composable
fun ClientsScreen(vm: AppViewModel, s: UiState, go: (Screen) -> Unit) {
    // Texto vazio é "Sem cliente"; nulo é nenhum escolhido.
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf<Client?>(null) }
    var fresh by remember { mutableStateOf(false) }
    val clients = s.everyClient
    val loose = s.areas.filter { it.client.isBlank() }
    Row(Modifier.fillMaxSize().background(Night)) {
        Column(Modifier.width(270.dp).fillMaxHeight().background(Color(0xFF11181C)).imePadding().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton("Novo cliente", Modifier.fillMaxWidth(), active = true) { fresh = true; editing = Client("") }
            if (clients.size > 5) OutlinedTextField(search, { search = it }, label = { Text("Buscar") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            clients.filter { it.name.contains(search.trim(), ignoreCase = true) || it.city.contains(search.trim(), ignoreCase = true) }.forEach { c ->
                val areas = s.areas.filter { it.client == c.name }
                ClientRow(c.name, "${c.allFarms(s.areas).size} propriedades · ${areas.size} áreas · ${num(areas.sumOf { Measure.hectares(it.polygon) }, 1)} ha", chosen == c.name) { chosen = c.name }
            }
            if (loose.isNotEmpty()) ClientRow("Sem cliente", "${loose.size} áreas para organizar", chosen == "") { chosen = "" }
        }
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val c = clients.firstOrNull { it.name == chosen }
            when {
                c != null -> ClientDetail(vm, s, c, go) { fresh = false; editing = c }
                chosen == "" && loose.isNotEmpty() -> {
                    Title("Sem cliente")
                    Text("Abra os dados da área e escolha o cliente dela.", color = Soft)
                    loose.forEach { AreaRow(vm, s, it, go) }
                }
                clients.isEmpty() -> Text("Nenhum cliente ainda. Toque em Novo cliente.", color = Soft)
                else -> Text("Escolha um cliente na lista.", color = Soft)
            }
        }
    }
    editing?.let { c ->
        ClientSheet(c, fresh, { editing = null }, { vm.deleteClient(c.name); chosen = null; editing = null }) { n -> if (vm.saveClient(if (fresh) null else c.name, n)) { chosen = n.name; editing = null } }
    }
}

@Composable
private fun ClientRow(name: String, detail: String, on: Boolean, onClick: () -> Unit) = Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (on) Mint else Color(0x1FFFFFFF)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 9.dp)) {
    Text(name, color = if (on) Night else Ink, style = MaterialTheme.typography.titleMedium, maxLines = 1)
    Text(detail, color = if (on) Night else Soft, style = MaterialTheme.typography.bodySmall, maxLines = 2)
}

@Composable
private fun ClientDetail(vm: AppViewModel, s: UiState, c: Client, go: (Screen) -> Unit, edit: () -> Unit) {
    var farming by remember(c.name) { mutableStateOf(false) }
    var linking by remember(c.name) { mutableStateOf(false) }
    val areas = s.areas.filter { it.client == c.name }
    Glass(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Title(c.name)
                Text(listOf(c.phone, c.city).filter { it.isNotBlank() }.joinToString(" · ").ifEmpty { "Sem telefone nem cidade" }, color = Soft)
            }
            GlassButton("Editar", onClick = edit)
        }
        if (c.notes.isNotBlank()) Text(c.notes, color = Ink, modifier = Modifier.padding(top = 8.dp))
    }
    val farms = c.allFarms(s.areas)
    (farms + if (areas.any { it.farm.isBlank() }) listOf("") else emptyList()).forEach { f ->
        val mine = areas.filter { it.farm == f }.sortedBy { it.name.lowercase() }
        Glass(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Title(f.ifEmpty { "Sem propriedade" })
                    Text("${mine.size} áreas · ${num(mine.sumOf { Measure.hectares(it.polygon) }, 2)} ha", color = Soft, style = MaterialTheme.typography.bodySmall)
                }
                GlassButton("Nova área") { vm.drawFor(c.name, f); go(Screen.MAP) }
            }
            mine.forEach { AreaRow(vm, s, it, go) }
        }
    }
    GlassButton("Nova propriedade", Modifier.fillMaxWidth()) { farming = true }
    Glass(Modifier.fillMaxWidth()) {
        Title("Pontos coletados")
        if (c.folders.isEmpty()) Text("Nenhuma pasta ligada a este cliente.", color = Soft, modifier = Modifier.padding(vertical = 6.dp))
        c.folders.forEach { f ->
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                GlassButton("$f · ${s.spots.count { it.folder == f }} pontos", Modifier.weight(1f)) { vm.openFolder(f); go(Screen.POINTS) }
                GlassButton("Desligar") { vm.linkFolder(c, f, false) }
            }
        }
        val free = s.allFolders.filter { f -> f.isNotEmpty() && s.clients.none { f in it.folders } }
        if (linking) free.forEach { f -> GlassButton("Ligar $f", Modifier.fillMaxWidth().padding(top = 8.dp), active = true) { vm.linkFolder(c, f, true); linking = false } }
        else if (free.isNotEmpty()) GlassButton("Ligar uma pasta", Modifier.fillMaxWidth().padding(top = 8.dp)) { linking = true }
    }
    if (farming) NameDialog("Nova propriedade", "Nome da fazenda ou sítio", "", { farming = false }) { vm.addFarm(c, it) }
}

/** Uma área com o que já foi feito nela. */
@Composable
private fun AreaRow(vm: AppViewModel, s: UiState, a: Area, go: (Screen) -> Unit) {
    var open by remember(a.id) { mutableStateOf(false) }
    var data by remember(a.id) { mutableStateOf(false) }
    val flights = s.records.filter { it.area.id == a.id }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(12.dp)).background(Color(0x1FFFFFFF)).clickable { open = !open }.padding(horizontal = 12.dp, vertical = 9.dp)) {
        Text(a.name, color = Ink, style = MaterialTheme.typography.titleMedium)
        val last = flights.maxByOrNull { it.startedAt }?.let { " · último voo ${SimpleDateFormat("dd/MM/yyyy", Locale.ROOT).format(Date(it.startedAt))}" }.orEmpty()
        Text("${num(Measure.hectares(a.polygon), 2)} ha · ${flights.size} voos$last" + if (a.id in s.sessions) " · missão começada" else "", color = Soft, style = MaterialTheme.typography.bodySmall)
        if (open) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton("Ver no mapa", Modifier.weight(1f), active = true) { vm.select(a.id); go(Screen.FLY) }
            GlassButton("Plano e voos", Modifier.weight(1f)) { vm.select(a.id); go(Screen.PLAN) }
            GlassButton("Dados", Modifier.weight(1f)) { vm.select(a.id); data = true }
        }
    }
    if (data) AreaSheet(vm, s, s.areas.firstOrNull { it.id == a.id } ?: a, false, {}) { data = false }
}

@Composable
private fun ClientSheet(c: Client, fresh: Boolean, close: () -> Unit, delete: () -> Unit, save: (Client) -> Unit) = Panel(close) {
    var name by remember { mutableStateOf(c.name) }
    var phone by remember { mutableStateOf(c.phone) }
    var city by remember { mutableStateOf(c.city) }
    var notes by remember { mutableStateOf(c.notes) }
    var sure by remember { mutableStateOf(false) }
    Title(if (fresh) "Novo cliente" else "Dados do cliente")
    OutlinedTextField(name, { name = it }, label = { Text("Nome") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(phone, { phone = it }, label = { Text("Telefone") }, singleLine = true, modifier = Modifier.weight(1f))
        OutlinedTextField(city, { city = it }, label = { Text("Cidade") }, singleLine = true, modifier = Modifier.weight(1f))
    }
    OutlinedTextField(notes, { notes = it }, label = { Text("Observações") }, modifier = Modifier.fillMaxWidth())
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassButton("Salvar", Modifier.weight(1f), enabled = name.isNotBlank(), active = name.isNotBlank()) { save(c.copy(name = name.trim(), phone = phone.trim(), city = city.trim(), notes = notes.trim())) }
        if (!fresh) GlassButton(if (sure) "Confirmar exclusão" else "Excluir cliente", Modifier.weight(1f), color = Danger) { if (sure) delete() else sure = true }
    }
    if (sure) Text("O cadastro é apagado. As áreas continuam, em Sem cliente.", color = Amber)
}
