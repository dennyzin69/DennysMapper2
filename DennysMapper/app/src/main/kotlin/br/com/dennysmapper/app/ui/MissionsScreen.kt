package br.com.dennysmapper.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
    val handle = remember { MapHandle() }
    LaunchedEffect(handle.map, area?.id, area?.polygon) { handle.fit(area?.polygon?.outer ?: s.areas.flatMap { it.polygon.outer }, 60) }
    PanelLayout(main = {
        MapCanvas(handle, base, s.customTiles, if (area == null) s.areas else listOf(area), area?.id, s.plan, Modifier.fillMaxSize(), coverage = s.coverage)
    }) {
        if (s.areas.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            s.areas.take(100).forEach { a -> GlassButton(a.name, active = a.id == s.selectedId) { vm.select(a.id) } }
        }
        if (area == null) Glass(Modifier.fillMaxWidth()) {
            Title("Escolha uma área")
            Text("Selecione uma área acima, ou desenhe e importe em Mapas.", color = Soft, modifier = Modifier.padding(vertical = 8.dp))
            GlassButton("Abrir mapas") { go(Tab.MAPS) }
        } else {
            Glass(Modifier.fillMaxWidth()) {
                val angle = s.plan?.azimuthDeg ?: s.form.azimuth.replace(',', '.').toDoubleOrNull() ?: 0.0
                Text("Direção das linhas: ${num(angle % 180, 0)}°")
                Slider(value = (angle % 180).toFloat(), onValueChange = { vm.edit(s.form.copy(azimuth = it.toInt().toString())) }, valueRange = 0f..179f)
                GlassButton("Escolher a melhor direção", Modifier.fillMaxWidth(), active = s.form.azimuth.isBlank()) { vm.edit(s.form.copy(azimuth = "")) }
            }
            s.planError?.let { Text(it, color = Danger) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton("Salvar missão", Modifier.weight(1f), enabled = s.plan != null, active = s.plan != null) { vm.saveMission() }
                GlassButton("Exportar", Modifier.weight(1f), enabled = s.plan != null) { exporting = true }
            }
            GlassButton("Ir para o voo", Modifier.fillMaxWidth(), enabled = s.plan != null) { go(Tab.FLY) }
            s.plan?.let { Results(it) }
            CoveragePanel(vm, s)
            Fields(s.form, vm::edit)
            s.plan?.let { AutonomyPanel(s.form, it, vm::edit) }
            Glass(Modifier.fillMaxWidth()) {
                Title("Execução no DJI Mini 3")
                Text("Navegação assistida: o app mostra o próximo ponto, o desvio e dispara as fotos, e você pilota. O Mini 3 não aceita missão Waypoint automática.", color = Soft, modifier = Modifier.padding(top = 6.dp))
            }
        }
        Title("Camada do mapa")
        LayerPicker(base, s.customTiles) { base = it }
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
        "Velocidade máxima" to "${num(p.geometry.maxSpeedMs)} m/s",
    ))
    p.warnings.forEach { Text(it, color = Amber, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
}

@Composable
private fun CoveragePanel(vm: AppViewModel, s: UiState) = Glass(Modifier.fillMaxWidth()) {
    Title("Cobertura das fotos")
    GlassButton(if (s.showCoverage) "Esconder cobertura" else "Ver cobertura no mapa", Modifier.fillMaxWidth().padding(vertical = 8.dp), enabled = s.plan != null, active = s.showCoverage) { vm.toggleCoverage() }
    if (s.showCoverage) {
        NumberField("Inclinação do gimbal (°)", s.form.gimbal, Modifier.fillMaxWidth()) { vm.edit(s.form.copy(gimbal = it)) }
        val c = s.coverage
        if (c == null) Text("Calculando…", color = Soft, modifier = Modifier.padding(top = 8.dp)) else {
            Spacer(Modifier.height(10.dp))
            MetricGrid(listOf(
                "Coberta por foto" to "${num(c.covered * 100)}%", "Com 3 fotos ou mais" to "${num(c.reconstructable * 100)}%",
                "Sem foto" to "${num(c.uncoveredHa, 2)} ha", "Com menos de 3" to "${num(c.weakHa, 2)} ha",
            ))
            Text(
                when {
                    c.uncoveredHa > 0 -> "Os trechos em vermelho não aparecem em nenhuma foto e precisam de novas linhas. Reduza a margem ou aumente a sobreposição lateral."
                    c.weakHa > 0 -> "Em amarelo, trechos com menos de 3 fotos: podem sair com falhas no ortomosaico."
                    else -> "Toda a área aparece em 3 fotos ou mais."
                }, color = if (c.weakHa > 0) Amber else Mint, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp),
            )
            if (c.footprints.size > 1500) Text("O mapa desenha as primeiras 1.500 fotos; a conta usa todas.", color = Soft, style = MaterialTheme.typography.bodySmall)
            Text("Estimativa para terreno plano.", color = Soft, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun AutonomyPanel(f: Form, p: SurveyPlan, edit: (Form) -> Unit) = Glass(Modifier.fillMaxWidth()) {
    Title("Baterias")
    val r = remember(f, p) { runCatching { f.autonomy(p) } }
    r.onSuccess { a ->
        Text(
            when {
                a.batteries == null -> "Uma bateria não chega para ir até a área e voltar com essa reserva."
                a.enough -> "Estimativa: ${a.batteries} bateria(s). Você tem o suficiente."
                else -> "Estimativa: ${a.batteries} baterias. Faltam ${a.batteries!! - (f.batteries.toIntOrNull() ?: 0)}."
            }, color = if (a.enough) Mint else Amber, modifier = Modifier.padding(vertical = 8.dp),
        )
        MetricGrid(listOf("Mapeamento total" to "${num(a.workTimeS / 60, 0)} min", "Útil por bateria" to "${num(a.usefulPerBatteryS / 60, 0)} min"))
    }.onFailure { Text(it.message.orEmpty(), color = Danger, modifier = Modifier.padding(vertical = 8.dp)) }
    FieldRow("Autonomia real (min)", f.batteryMin, { edit(f.copy(batteryMin = it)) }, "Reserva (%)", f.reserve, { edit(f.copy(reserve = it)) })
    FieldRow("Até a área (m)", f.ferry, { edit(f.copy(ferry = it)) }, "Parada por foto (s)", f.photoStop, { edit(f.copy(photoStop = it)) })
    NumberField("Baterias que você tem", f.batteries, Modifier.fillMaxWidth()) { edit(f.copy(batteries = it)) }
    Text("É uma estimativa, não uma garantia: vento, calor e bateria gasta reduzem o tempo. Volte sempre com reserva.", color = Soft, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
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
