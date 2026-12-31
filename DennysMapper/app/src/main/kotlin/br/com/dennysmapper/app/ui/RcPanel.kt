package br.com.dennysmapper.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import br.com.dennysmapper.app.AppViewModel
import br.com.dennysmapper.app.Gesture
import br.com.dennysmapper.app.RcAction
import br.com.dennysmapper.app.UiState
import br.com.dennysmapper.drone.RcButton

/** O que cada botão do controle faz, por tipo de toque. */
@Composable
fun RcPanel(vm: AppViewModel, s: UiState) = Glass(Modifier.fillMaxWidth()) {
    var open by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Pair<RcButton, Gesture>?>(null) }
    Title("Botões do controle")
    Text("Aperte um botão do controle para ver qual é: ${s.lastButton ?: "nenhum apertado ainda"}.", color = if (s.lastButton != null) Mint else Soft, modifier = Modifier.padding(vertical = 8.dp))
    GlassButton(if (open) "Recolher" else "Personalizar", Modifier.fillMaxWidth()) { open = !open; editing = null }
    if (!open) return@Glass
    Text("O RC-N1 tem só alguns destes. A função que a DJI já dá ao botão continua valendo junto.", color = Soft, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
    RcButton.entries.forEach { b ->
        Text(b.label, color = Ink, modifier = Modifier.padding(top = 12.dp))
        Gesture.entries.forEach { g ->
            val key = b to g
            val now = s.rc[key] ?: RcAction.NONE
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(g.label, Modifier.weight(1f), color = Soft)
                GlassButton(now.label, active = editing == key) { editing = if (editing == key) null else key }
            }
            if (editing == key) Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RcAction.entries.forEach { a -> GlassButton(a.label, active = a == now) { vm.setRc(b, g, a); editing = null } }
            }
        }
    }
}
