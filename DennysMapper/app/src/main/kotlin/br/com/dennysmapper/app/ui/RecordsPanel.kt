package br.com.dennysmapper.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import br.com.dennysmapper.app.AppViewModel
import br.com.dennysmapper.app.FlightRecord
import br.com.dennysmapper.app.UiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Conferência das fotos de cada voo do talhão aberto. [onlyLast] mostra só o mais recente. */
@Composable
fun RecordsPanel(vm: AppViewModel, s: UiState, onlyLast: Boolean) {
    val mine = s.records.filter { it.area.id == s.selectedId }.sortedByDescending { it.startedAt }.let { if (onlyLast) it.take(1) else it }
    if (mine.isEmpty()) return
    var saving by remember { mutableStateOf<FlightRecord?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri -> val r = saving; if (uri != null && r != null) vm.saveReport(uri, r) }
    Glass(Modifier.fillMaxWidth()) {
        Title(if (onlyLast) "Conferência das fotos" else "Voos feitos")
        mine.forEach { r ->
            val c = s.check?.takeIf { it.recordId == r.id }
            Column(Modifier.fillMaxWidth().padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ROOT).format(Date(r.startedAt)) + if (r.finished) "" else " · incompleto", color = if (r.finished) Ink else Amber)
                Text("${r.shots.size} de ${r.planned} fotos" + if (r.refused > 0) " · ${r.refused} recusadas pela câmera" else "", color = Soft)
                if (c == null) GlassButton(if (s.checking) "Conferindo…" else "Conferir fotos", Modifier.fillMaxWidth(), enabled = !s.checking) { vm.check(r) }
                else {
                    Text("Área em 3 fotos ou mais: ${num(c.seen * 100)}%. O plano previa ${num(c.expected * 100)}%.", color = Ink)
                    if (c.gaps.isEmpty()) Text("Nenhuma falha de cobertura.", color = Mint)
                    else {
                        Text("Faltou cobertura em ${num(c.gapsHa, 2)} ha. Está marcado no mapa.", color = Danger)
                        GlassButton("Preparar voo só das falhas", Modifier.fillMaxWidth(), active = true, enabled = !s.auto.phase.active) { vm.repair(r) }
                    }
                    Text("Conta as fotos que a câmera aceitou. Não avalia foco nem nitidez.", color = Soft, style = MaterialTheme.typography.bodySmall)
                    GlassButton("Salvar relatório em PDF", Modifier.fillMaxWidth()) { saving = r; save.launch("Voo ${r.area.name.replace(Regex("[^\\p{L}0-9 _-]"), "")} ${SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(r.startedAt))}.pdf") }
                }
            }
        }
    }
}

@Composable
fun BackupPanel(vm: AppViewModel) = Glass(Modifier.fillMaxWidth()) {
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> uri?.let { vm.saveBackup(it) } }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.restoreBackup(it) } }
    Title("Cópia de segurança")
    Text("Guarda talhões, missões, voos, pontos e a linha do voo num arquivo. Salve no Drive ou envie pelo WhatsApp. Restaurar só acrescenta o que falta: nada do que está no app é apagado.", color = Soft, modifier = Modifier.padding(vertical = 8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassButton("Fazer backup", Modifier.weight(1f), active = true) { save.launch("SkyMap backup ${SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())}.zip") }
        GlassButton("Restaurar", Modifier.weight(1f)) { open.launch(arrayOf("*/*")) }
    }
    Text("As fotos ficam no cartão do drone e não entram no arquivo.", color = Soft, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
}
