package br.com.dennysmapper.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import br.com.dennysmapper.app.AppViewModel
import br.com.dennysmapper.app.Spot
import br.com.dennysmapper.app.UiState
import br.com.dennysmapper.app.spotsPolygon
import br.com.dennysmapper.drone.DroneState
import br.com.dennysmapper.geo.Measure
import br.com.dennysmapper.gis.GisFormat
import java.util.Locale

/** Marca o lugar que está embaixo do drone. */
@Composable
private fun CollectPanel(vm: AppViewModel, s: UiState, d: DroneState) = Glass(Modifier.fillMaxWidth()) {
    GlassButton(if (s.collecting) "Parando para marcar…" else "Coletar ponto aqui", Modifier.fillMaxWidth(), enabled = d.flying == true && !s.collecting, active = d.flying == true) { vm.collectSpot() }
    if ((d.gimbalPitch ?: -90.0) > -85) GlassButton("Apontar câmera para baixo", Modifier.fillMaxWidth().padding(top = 8.dp), enabled = d.aircraftConnected) { vm.command("Câmera para baixo") { setGimbalPitch(-90.0, it) } }
    else Text("Ponha a cruz da câmera sobre o local, pare e colete. O ponto é marcado na hora.", color = Soft, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
}

/** Onde o drone está agora: é o que será gravado no ponto. */
@Composable
private fun PositionBar(d: DroneState) = BoxWithConstraints(Modifier.fillMaxWidth().background(Color(0xFF11181C)).padding(start = 12.dp, top = 6.dp, end = 104.dp, bottom = 6.dp)) {
    val lat = d.lat; val lon = d.lon
    val place = if (lat != null && lon != null) "%.6f, %.6f".format(Locale.US, lat, lon) else "—"
    if (maxWidth > 400.dp) Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Metric("Altitude", num(d.heightM, "m")); Metric("Velocidade", num(d.horizontalSpeed, "m/s")); Metric("Coordenadas", place)
    } else Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) { Metric("Altitude", num(d.heightM, "m")); Metric("Velocidade", num(d.horizontalSpeed, "m/s")) }
        Metric("Coordenadas", place)
    }
}

@Composable
fun PointsScreen(vm: AppViewModel, s: UiState, d: DroneState, toPlan: () -> Unit) {
    var polygon by rememberSaveable { mutableStateOf(false) }
    var format by remember { mutableStateOf(GisFormat.KML) }
    var editing by remember { mutableStateOf<Spot?>(null) }
    var clear by remember(s.folder) { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri -> uri?.let { vm.exportSpots(it, format, polygon) } }
    PanelLayout(main = {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().weight(1f).background(Color.Black), contentAlignment = Alignment.Center) {
                CameraView(vm.drone, Modifier.fillMaxSize())
                if (!d.videoAvailable) Text(if (d.aircraftConnected) "Sem vídeo" else "Conecte o drone para coletar", color = Soft)
                else if ((d.gimbalPitch ?: 0.0) < -85) Text("+", color = Mint, style = MaterialTheme.typography.headlineLarge)
            }
            PositionBar(d)
        }
    }) {
    FolderPicker(vm, s)
    val folder = s.folder ?: return@PanelLayout
    val spots = s.folderSpots
    CollectPanel(vm, s, d)
    if (spots.isEmpty()) {
        Text("Nenhum ponto ainda. Decole pelo controle, leve o drone até o local e toque em Coletar ponto aqui.", color = Soft)
        return@PanelLayout
    }
    val shape = remember(spots) { runCatching { spotsPolygon(spots) } }
    Glass(Modifier.fillMaxWidth()) {
        Title("Usar os pontos")
        Text(
            shape.fold({ "Ligados na ordem da coleta: ${num(Measure.hectares(it), 3)} ha, perímetro ${num(Measure.perimeterM(it), 0)} m" }, { "Sem polígono: ${it.message}" }),
            color = if (shape.isSuccess) Mint else Amber, modifier = Modifier.padding(vertical = 8.dp),
        )
        GlassButton("Criar talhão com estes pontos", Modifier.fillMaxWidth(), enabled = shape.isSuccess, active = shape.isSuccess) { if (vm.spotsToArea()) toPlan() }
    }
    Glass(Modifier.fillMaxWidth()) {
        Title("Exportar")
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton("Como pontos", Modifier.weight(1f), active = !polygon) { polygon = false }
            GlassButton("Como polígono", Modifier.weight(1f), enabled = shape.isSuccess, active = polygon) { polygon = true }
        }
        ButtonGrid(listOf(GisFormat.KML to "KML", GisFormat.SHP_ZIP to "Shapefile", GisFormat.KMZ to "KMZ", GisFormat.GEOJSON to "GeoJSON", GisFormat.GPX to "GPX"), 2) { (f, label), m ->
            GlassButton(label, m, enabled = !polygon || shape.isSuccess) { format = f; save.launch("${folderLabel(folder).replace(Regex("[^\\p{L}0-9 _-]"), "")} ${if (polygon) "poligono" else "pontos"}.${f.extension}") }
        }
    }
    Glass(Modifier.fillMaxWidth()) {
        Title("${folderLabel(folder)} · ${spots.size} pontos")
        Text("Posição pelo GPS do drone, com erro de alguns metros. Não substitui GPS de precisão (RTK).", color = Soft, style = MaterialTheme.typography.bodySmall)
        spots.forEach { p ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(p.name, color = Ink)
                    Text("%.6f, %.6f".format(Locale.US, p.point.lat, p.point.lon) + (p.heightM?.let { " · ${num(it, 0)} m" } ?: ""), color = Soft, style = MaterialTheme.typography.bodySmall)
                }
                GlassButton("Editar") { editing = p }
            }
        }
        GlassButton("Mudar nome da pasta", Modifier.fillMaxWidth().padding(top = 8.dp)) { naming = true }
        GlassButton(if (clear) "Confirmar: apagar pasta e pontos" else "Apagar esta pasta", Modifier.fillMaxWidth().padding(top = 8.dp), color = Danger) { if (clear) { vm.deleteFolder(); clear = false } else clear = true }
    }
    }
    if (naming) NameDialog("Mudar nome da pasta", "Nome da fazenda ou do serviço", s.folder.orEmpty(), { naming = false }) { vm.renameFolder(it) }
    editing?.let { p ->
        Panel({ editing = null }) {
            var name by remember(p.id) { mutableStateOf(p.name) }
            OutlinedTextField(name, { name = it }, label = { Text("Nome do ponto") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton("Salvar nome", active = true) { vm.renameSpot(p.id, name); editing = null }
                GlassButton("Excluir ponto", color = Danger) { vm.deleteSpot(p.id); editing = null }
            }
        }
    }
}
