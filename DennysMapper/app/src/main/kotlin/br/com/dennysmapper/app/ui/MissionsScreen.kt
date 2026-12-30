package br.com.dennysmapper.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import br.com.dennysmapper.app.*
import br.com.dennysmapper.planner.SurveyPlan
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MissionsScreen(vm: AppViewModel, s: UiState, go: (Tab) -> Unit) {
    val area = s.area
    var base by rememberSaveable { mutableStateOf(BaseMap.SATELLITE) }
    var exporting by remember { mutableStateOf(false) }
    ScrollScreen {
        if (s.areas.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            s.areas.take(100).forEach { a -> GlassButton(a.name, active = a.id == s.selectedId) { vm.select(a.id) } }
        }
        if (area == null) Glass(Modifier.fillMaxWidth()) {
            Title("Escolha uma área")
            Text("Selecione uma área acima, ou desenhe e importe em Mapas.", color = Soft, modifier = Modifier.padding(vertical = 8.dp))
            GlassButton("Abrir mapas") { go(Tab.MAPS) }
        } else {
            val handle = remember { MapHandle() }
            LaunchedEffect(handle.map, area.id, area.polygon) { handle.fit(area.polygon.outer, 60) }
            Box(Modifier.fillMaxWidth().height(340.dp).clip(RoundedCornerShape(22.dp))) {
                MapCanvas(handle, base, s.customTiles, listOf(area), area.id, s.plan, Modifier.fillMaxSize())
                GlassButton(if (base == BaseMap.SATELLITE) "Ruas" else "Satélite", Modifier.align(Alignment.TopEnd).padding(10.dp)) { base = if (base == BaseMap.SATELLITE) BaseMap.STREETS else BaseMap.SATELLITE }
            }
            Glass(Modifier.fillMaxWidth()) {
                val angle = s.plan?.azimuthDeg ?: s.form.azimuth.replace(',', '.').toDoubleOrNull() ?: 0.0
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Direção das linhas: ${num(angle % 180, 0)}°", Modifier.weight(1f))
                    GlassButton("Automática", active = s.form.azimuth.isBlank()) { vm.edit(s.form.copy(azimuth = "")) }
                }
                Slider(value = (angle % 180).toFloat(), onValueChange = { vm.edit(s.form.copy(azimuth = it.toInt().toString())) }, valueRange = 0f..179f)
            }
            s.planError?.let { Text(it, color = Danger) }
            s.plan?.let { Results(it) }
            Fields(s.form, vm::edit)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton("Salvar missão", enabled = s.plan != null, active = s.plan != null) { vm.saveMission() }
                GlassButton("Exportar", enabled = s.plan != null) { exporting = true }
                GlassButton("Ir para o voo", enabled = s.plan != null) { go(Tab.FLY) }
            }
            Glass(Modifier.fillMaxWidth()) {
                Title("Execução no DJI Mini 3")
                Text("Navegação assistida: o app mostra o próximo ponto, o desvio e dispara as fotos, e você pilota. O Mini 3 não aceita missão Waypoint automática.", color = Soft, modifier = Modifier.padding(top = 6.dp))
            }
        }
        if (s.missions.isNotEmpty()) Glass(Modifier.fillMaxWidth()) {
            Title("Missões salvas")
            s.missions.forEach { m ->
                var menu by remember(m.id) { mutableStateOf(false) }
                Column(Modifier.fillMaxWidth().clickable { menu = !menu }.padding(vertical = 10.dp)) {
                    Text(m.name)
                    Text(SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ROOT).format(Date(m.createdAt)) + listOf(m.area.client, m.area.farm).filter { it.isNotBlank() }.joinToString("") { " · $it" }, color = Soft, style = MaterialTheme.typography.bodySmall)
                    if (menu) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassButton("Abrir", active = true) { vm.openMission(m); menu = false }
                        GlassButton("Duplicar") { vm.duplicateMission(m); menu = false }
                        GlassButton("Excluir", color = Danger) { vm.deleteMission(m) }
                    }
                }
            }
        }
    }
    if (exporting && area != null) ExportSheet(vm, area, true) { exporting = false }
}

@Composable
private fun Results(p: SurveyPlan) = Glass(Modifier.fillMaxWidth()) {
    MetricGrid(listOf(
        "Área" to "${num(p.areaHa, 2)} ha", "GSD" to "${num(p.geometry.gsdCm, 2)} cm/px",
        "Linhas" to "${p.lineCount}", "Fotos (estimativa)" to "${p.photoCount}",
        "Distância" to "${num(p.distanceM / 1000, 2)} km", "Tempo (estimativa)" to "${num(p.estimatedTimeS / 60, 0)} min",
        "Entre fotos" to "${num(p.geometry.photoSpacingM)} m · ${num(p.photoIntervalS)} s", "Entre linhas" to "${num(p.lineSpacingM)} m",
        "Baterias (estimativa)" to "${p.estimatedBatteries}", "Velocidade máxima" to "${num(p.geometry.maxSpeedMs)} m/s",
    ))
    p.warnings.forEach { Text(it, color = Amber, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
}

@Composable
private fun Fields(f: Form, edit: (Form) -> Unit) = Glass(Modifier.fillMaxWidth()) {
    FieldRow("Altura (m)", f.height, { edit(f.copy(height = it)) }, "Velocidade (m/s)", f.speed, { edit(f.copy(speed = it)) })
    FieldRow("Frontal (%)", f.frontal, { edit(f.copy(frontal = it)) }, "Lateral (%)", f.side, { edit(f.copy(side = it)) })
    FieldRow("Margem (m)", f.margin, { edit(f.copy(margin = it)) }, "Direção (°)", f.azimuth, { edit(f.copy(azimuth = it)) })
    Toggle("Inverter sentido", f.reverse) { edit(f.copy(reverse = it)) }
    Toggle("JPEG + RAW (mínimo de 5 s entre fotos)", f.raw) { edit(f.copy(raw = it)) }
}

@Composable
private fun FieldRow(l1: String, v1: String, c1: (String) -> Unit, l2: String, v2: String, c2: (String) -> Unit) =
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberField(l1, v1, Modifier.weight(1f), c1)
        NumberField(l2, v2, Modifier.weight(1f), c2)
    }

@Composable
fun NumberField(label: String, value: String, modifier: Modifier = Modifier, change: (String) -> Unit) = OutlinedTextField(
    value = value, onValueChange = change, label = { Text(label) }, singleLine = true, modifier = modifier,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
)

@Composable
private fun Toggle(label: String, on: Boolean, change: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = change)
    }
