package br.com.dennysmapper.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import br.com.dennysmapper.app.*
import br.com.dennysmapper.drone.DroneState
import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.Measure
import br.com.dennysmapper.gis.GisFormat

private const val FLIGHT = "Linha do voo"
private enum class Sheet { NONE, AREA, OFFLINE, EXPORT }

@Composable
fun MapsScreen(vm: AppViewModel, s: UiState, d: DroneState, toMissions: () -> Unit) {
    val handle = remember { MapHandle() }
    var base by rememberSaveable { mutableStateOf(BaseMap.HYBRID) }
    var sheet by rememberSaveable { mutableStateOf(Sheet.NONE) }
    var picked by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var fresh by rememberSaveable { mutableStateOf(false) }
    var askClear by remember { mutableStateOf(false) }
    val editor = s.editor
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.importFile(it) } }

    LaunchedEffect(handle.map, s.selectedId) { if (editor == null) (s.area?.polygon?.outer ?: s.track.takeIf { it.size > 1 })?.let { handle.fit(it) } }

    // Estado do gesto: o primeiro movimento grava no histórico; os demais só atualizam.
    val actions = remember(editor == null) {
        if (editor == null) null else {
            var ring = 0
            var index = 0
            var pending: br.com.dennysmapper.geo.Handle? = null
            var first = true
            DrawActions(
                tap = { p -> if (vm.state.value.editor?.draft?.open == true) vm.edit { add(p) } else picked = null },
                grab = { h -> ring = h.ring; index = h.index; first = true; pending = h.takeIf { it.isMidpoint } },
                drag = { p ->
                    if (pending != null) {
                        val after = index
                        vm.edit { insert(ring, after, p) }
                        index = after + 1; pending = null; first = false
                    } else { val record = first; first = false; vm.edit { move(ring, index, p, record) } }
                    picked = ring to index
                },
                release = { moved ->
                    val d = vm.state.value.editor?.draft
                    val mid = pending
                    if (!moved && d != null) {
                        val growing = d.open && ring == d.rings.lastIndex
                        when {
                            mid != null -> { vm.edit { insert(mid.ring, mid.index, mid.point) }; picked = mid.ring to mid.index + 1 }
                            growing && index == 0 && d.rings.last().size >= 3 -> { vm.edit { close() }; picked = null }
                            else -> picked = ring to index
                        }
                    }
                    pending = null
                },
            )
        }
    }
    LaunchedEffect(editor?.draft?.rings?.map { it.size }) {
        val p = picked ?: return@LaunchedEffect
        if ((editor?.draft?.rings?.getOrNull(p.first)?.size ?: 0) <= p.second) picked = null
    }

    PanelLayout(main = {
        MapCanvas(handle, base, s.customTiles, if (s.area == null && editor == null) s.areas else listOfNotNull(s.area), s.selectedId, null, Modifier.fillMaxSize(), drone = d, editor = editor, editingId = s.editingId, picked = picked, track = s.track, draw = actions, phone = s.phone,
            onTap = { p -> vm.select(s.areas.lastOrNull { contains(it.polygon.outer, p) }?.id) })
        MapButtons(vm, s, base, { base = it }, listOf("Controle" to s.phone?.point, "Talhão" to s.area?.polygon?.outer?.firstOrNull(), FLIGHT to s.track.lastOrNull()), Modifier.align(Alignment.TopEnd).padding(8.dp)) { label, p -> handle.fit(if (label == FLIGHT) s.track else listOf(p)) }
    }) {
        if (editor != null) {
            DrawingInfo(s, picked)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton("Desfazer", Modifier.weight(1f), enabled = editor.canUndo) { vm.edit { undo() } }
                GlassButton("Refazer", Modifier.weight(1f), enabled = editor.canRedo) { vm.edit { redo() } }
            }
            if (editor.draft.open) GlassButton("Fechar contorno", Modifier.fillMaxWidth(), enabled = editor.canClose) { vm.edit { close() } }
            else GlassButton("Criar furo", Modifier.fillMaxWidth()) { picked = null; vm.edit { startHole() } }
            picked?.let { (r, i) -> GlassButton("Excluir vértice", Modifier.fillMaxWidth(), color = Danger) { vm.edit { delete(r, i) }; picked = null } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton("Cancelar", Modifier.weight(1f)) { picked = null; vm.cancelDrawing() }
                GlassButton("Salvar área", Modifier.weight(1f), active = true) {
                    picked = null
                    val new = s.editingId == null
                    if (vm.finishDrawing() && new) { fresh = true; sheet = Sheet.AREA }
                }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton("Desenhar área", Modifier.weight(1f)) { vm.startDrawing() }
                GlassButton("Importar KML ou outro", Modifier.weight(1f)) { open.launch(arrayOf("*/*")) }
            }
            s.area?.let { a ->
                Glass(Modifier.fillMaxWidth()) {
                    Title(a.name)
                    Text("${num(Measure.hectares(a.polygon), 2)} ha · perímetro ${num(Measure.perimeterM(a.polygon), 0)} m", color = Soft, modifier = Modifier.padding(bottom = 10.dp))
                    GlassButton("Abrir plano de voo", Modifier.fillMaxWidth().padding(bottom = 8.dp), active = true) { toMissions() }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassButton("Editar", Modifier.weight(1f)) { vm.editSelected() }
                        GlassButton("Dados", Modifier.weight(1f)) { fresh = false; sheet = Sheet.AREA }
                    }
                    GlassButton("Exportar", Modifier.fillMaxWidth().padding(top = 8.dp)) { sheet = Sheet.EXPORT }
                }
            } ?: Text("Toque num talhão do mapa para ver os dados dele.", color = Soft)
        }
        if (editor == null && s.track.isNotEmpty()) GlassButton("Apagar linha do voo", Modifier.fillMaxWidth()) { askClear = true }
        if (editor == null) GlassButton("Baixar para usar offline", Modifier.fillMaxWidth()) { sheet = Sheet.OFFLINE }
    }

    if (askClear) AlertDialog(
        onDismissRequest = { askClear = false },
        title = { Text("Apagar a linha do voo?") },
        text = { Text("A linha rosa por onde o drone passou some do mapa. Talhões e missões continuam.") },
        confirmButton = { TextButton({ askClear = false; vm.clearTrack() }) { Text("Apagar") } },
        dismissButton = { TextButton({ askClear = false }) { Text("Cancelar") } },
    )

    when (sheet) {
        Sheet.AREA -> s.area?.let { AreaSheet(vm, s, it, fresh, { if (fresh) { fresh = false; toMissions() } }) { sheet = Sheet.NONE } }
        Sheet.EXPORT -> s.area?.let { ExportSheet(vm, it, false) { sheet = Sheet.NONE } }
        Sheet.OFFLINE -> OfflineSheet(vm, base, handle) { sheet = Sheet.NONE }
        Sheet.NONE -> Unit
    }
}

@Composable
private fun DrawingInfo(s: UiState, picked: Pair<Int, Int>?) {
    val d = s.editor!!.draft
    Text(
        when {
            d.open && d.rings.size > 1 -> "Toque dentro da área para marcar o furo"
            d.open && d.rings[0].isEmpty() -> "Toque no mapa para marcar o primeiro vértice"
            d.open -> "Continue tocando. Toque no primeiro ponto para fechar"
            else -> "Arraste os pontos brancos. Os menores criam novos vértices"
        }, color = Ink,
    )
    val outer = d.rings[0]
    if (outer.size >= 3) {
        val poly = remember(d) { runCatching { s.editor.toPolygon() } }
        Text(poly.fold({ "${num(Measure.hectares(it), 2)} ha · ${num(Measure.perimeterM(it), 0)} m" }, { it.message.orEmpty() }), color = if (poly.isSuccess) Mint else Amber)
    }
    picked?.let { (r, i) -> d.rings.getOrNull(r)?.getOrNull(i)?.let { Text("Vértice ${i + 1}: ${coord(it)}", color = Soft, style = MaterialTheme.typography.bodySmall) } }
}

private fun coord(p: GeoPoint) = "%.6f, %.6f".format(java.util.Locale.US, p.lat, p.lon)

private fun contains(r: List<GeoPoint>, p: GeoPoint): Boolean {
    var c = false
    for (i in r.indices) {
        val a = r[i]; val b = r[(i + 1) % r.size]
        if ((a.lat > p.lat) != (b.lat > p.lat) && p.lon < (b.lon - a.lon) * (p.lat - a.lat) / (b.lat - a.lat) + a.lon) c = !c
    }
    return c
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Panel(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Color(0xF2151C20), contentColor = Ink) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }

@Composable
fun AreaSheet(vm: AppViewModel, s: UiState, area: Area, fresh: Boolean, saved: () -> Unit, close: () -> Unit) = Panel(close) {
    var name by remember(area.id) { mutableStateOf(area.name) }
    var client by remember(area.id) { mutableStateOf(area.client) }
    var farm by remember(area.id) { mutableStateOf(area.farm) }
    var confirm by remember { mutableStateOf(false) }
    Title(if (fresh) "Novo talhão" else "Dados do talhão")
    OutlinedTextField(name, { name = it }, label = { Text("Talhão") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(client, { client = it }, label = { Text("Cliente") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Suggestions(s.everyClient.map { it.name }, client) { client = it }
    OutlinedTextField(farm, { farm = it }, label = { Text("Fazenda") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Suggestions(s.everyClient.filter { client.isBlank() || it.name == client.trim() }.flatMap { it.allFarms(s.areas) }, farm) { farm = it }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        AREA_COLORS.forEach { c ->
            val on = c == area.color
            Box(Modifier.size(48.dp).clip(CircleShape).clickable { vm.updateArea(area.copy(color = c)) }.padding(8.dp)
                .background(Color(android.graphics.Color.parseColor(c)), CircleShape).border(if (on) 4.dp else 0.dp, if (on) Mint else Color.Transparent, CircleShape))
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassButton(if (fresh) "Salvar e abrir o plano" else "Salvar dados", active = true) { vm.updateArea(area.copy(name = name.ifBlank { area.name }, client = client.trim(), farm = farm.trim())); close(); saved() }
        if (!fresh) GlassButton("Duplicar") { vm.duplicateArea(); close() }
        if (!fresh) GlassButton(if (confirm) "Confirmar exclusão" else "Excluir", color = Danger) { if (confirm) { vm.deleteArea(); close() } else confirm = true }
    }
    val p = area.polygon
    val (sw, ne) = Measure.boundingBox(p.outer)
    MetricGrid(listOf("Hectares" to num(Measure.hectares(p), 3), "Metros quadrados" to num(Measure.areaM2(p), 0), "Perímetro" to "${num(Measure.perimeterM(p), 1)} m", "Furos" to "${p.holes.size}"))
    MetricGrid(listOf("Centro" to coord(Measure.centroid(p)), "Canto sudoeste" to coord(sw), "Canto nordeste" to coord(ne)), 1)
    Text("Vértices", color = Ink)
    p.outer.take(100).forEachIndexed { i, v -> Text("${i + 1}.  ${coord(v)}", color = Soft, style = MaterialTheme.typography.bodySmall) }
    if (p.outer.size > 100) Text("Mais ${p.outer.size - 100} vértices no arquivo exportado", color = Soft)
}

/** Nomes já usados, para não digitar de novo nem criar o mesmo cliente com duas grafias. */
@Composable
private fun Suggestions(names: List<String>, current: String, pick: (String) -> Unit) {
    val list = names.filter { it.isNotBlank() && it != current }.distinct().sorted().take(12)
    if (list.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { list.forEach { n -> GlassButton(n) { pick(n) } } }
}

@Composable
fun ExportSheet(vm: AppViewModel, area: Area, withRoute: Boolean, close: () -> Unit) = Panel(close) {
    var format by remember { mutableStateOf(GisFormat.KML) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri -> uri?.let { vm.export(it, format, withRoute) }; close() }
    Title(if (withRoute) "Exportar área e rota" else "Exportar área")
    listOf(GisFormat.KML to "KML", GisFormat.KMZ to "KMZ", GisFormat.SHP_ZIP to "Shapefile (ZIP)", GisFormat.GEOJSON to "GeoJSON", GisFormat.GPX to "GPX").forEach { (f, label) ->
        GlassButton(label, Modifier.fillMaxWidth()) { format = f; save.launch("${area.name.replace(Regex("[^\\p{L}0-9 _-]"), "")}.${f.extension}") }
    }
}

@Composable
private fun OfflineSheet(vm: AppViewModel, base: BaseMap, handle: MapHandle, close: () -> Unit) = Panel(close) {
    val context = LocalContext.current
    val maps = remember { OfflineMaps(context.applicationContext) }
    var items by remember { mutableStateOf<List<OfflineItem>?>(null) }
    var progress by remember { mutableStateOf<Int?>(null) }
    fun refresh() = maps.list({ items = it }, { vm.say("Mapas offline: $it") })
    LaunchedEffect(Unit) { refresh() }
    Title("Mapas offline")
    val bounds = remember { handle.bounds() }
    if (!base.offline) Text("O download não é oferecido para a sua fonte de mapa, porque depende da licença contratada. Troque para Híbrido, Satélite ou Ruas.", color = Soft)
    else if (bounds != null) {
        val tiles = OfflineMaps.tileCount(bounds.latitudeSouth, bounds.longitudeWest, bounds.latitudeNorth, bounds.longitudeEast, base.deepest)
        val ok = tiles <= OfflineMaps.MAX_TILES
        Text("Baixa a região visível na camada ${base.label}: $tiles blocos." + if (ok) "" else " Aproxime o mapa para ficar abaixo de ${OfflineMaps.MAX_TILES}.", color = if (ok) Soft else Amber)
        GlassButton(progress?.let { "Baixando: $it%" } ?: "Baixar esta região", Modifier.fillMaxWidth(), enabled = ok && progress == null, active = progress == null && ok) {
            progress = 0
            val name = "${base.label} · " + java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.ROOT).format(java.util.Date())
            maps.download(base, bounds, name, { progress = it }, { progress = null; vm.say("Região disponível offline"); refresh() }, { vm.say("Download: $it"); })
        }
        Text("Mantenha o app aberto até terminar.", color = Soft, style = MaterialTheme.typography.bodySmall)
    }
    items?.forEach { item ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.name)
                Text("${num(item.bytes / 1_048_576.0)} MB" + if (item.complete) "" else " · incompleto", color = Soft, style = MaterialTheme.typography.bodySmall)
            }
            GlassButton("Excluir", color = Danger) { maps.delete(item, { refresh() }, { vm.say(it) }) }
        }
    }
    if (items?.isEmpty() == true) Text("Nenhuma região baixada.", color = Soft)
}
