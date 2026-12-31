package br.com.dennysmapper.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import br.com.dennysmapper.app.AppViewModel
import br.com.dennysmapper.app.Sound
import br.com.dennysmapper.app.UiState
import kotlin.math.roundToInt

/** Liga, desliga e ajusta o volume de cada aviso, com um botão para ouvir. */
@Composable
fun SoundPanel(vm: AppViewModel, s: UiState) = Glass(Modifier.fillMaxWidth()) {
    var open by rememberSaveable { mutableStateOf(false) }
    Title("Sons e voz")
    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Avisos sonoros", Modifier.weight(1f))
        Switch(checked = s.voice, onCheckedChange = { vm.setVoice(it) })
    }
    Text("O volume geral é o de mídia do celular. Os alertas também continuam escritos na tela.", color = Soft, style = MaterialTheme.typography.bodySmall)
    if (!s.voice) return@Glass
    GlassButton(if (open) "Recolher" else "Escolher cada som", Modifier.fillMaxWidth().padding(top = 8.dp)) { open = !open }
    if (open) Sound.entries.forEach { k ->
        val saved = s.volumes[k] ?: k.initial
        var level by remember(saved) { mutableStateOf(saved.toFloat()) }
        Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(k.label, Modifier.weight(1f), color = if (saved > 0) Ink else Soft)
                Switch(checked = saved > 0, onCheckedChange = { vm.setVolume(k, if (it) 100 else 0) })
            }
            if (saved > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                Slider(level, { level = it }, Modifier.weight(1f), valueRange = 5f..100f, onValueChangeFinished = { vm.setVolume(k, level.roundToInt()) })
                Text("${level.roundToInt()}%", Modifier.width(52.dp).padding(start = 8.dp), color = Soft)
                GlassButton("Ouvir") { vm.testSound(k) }
            }
        }
    }
}
