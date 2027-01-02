package br.com.dennys.skylive.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import br.com.dennys.skylive.LiveViewModel

/** Registro do que aconteceu no app, para descobrir a causa de um problema depois. */
@Composable
fun JournalPanel(vm: LiveViewModel) = Glass(Modifier.fillMaxWidth()) {
    val context = LocalContext.current
    var shown by remember { mutableStateOf<String?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri -> uri?.let { vm.saveJournal(it) } }
    Title("Registro de erros")
    Text("O app anota sozinho erros, avisos, conexões e lives, com data e hora. Se algo der errado, copie e envie ao Claude. As chaves das lives nunca são anotadas. Nada sai do celular sem você mandar.", color = Soft, modifier = Modifier.padding(vertical = 8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassButton("Copiar", Modifier.weight(1f), active = true) {
            // A área de transferência do Android não aceita textos enormes: vão os mais recentes.
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Registro do SkyLive", vm.journal.read().takeLast(60_000)))
            vm.say("Registro copiado")
        }
        GlassButton("Salvar arquivo", Modifier.weight(1f)) { save.launch("SkyLive registro.txt") }
    }
    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassButton(if (shown == null) "Ver os últimos" else "Esconder", Modifier.weight(1f)) { shown = if (shown == null) vm.journal.read().trim().lines().takeLast(40).reversed().joinToString("\n").ifBlank { "Nada anotado ainda." } else null }
        GlassButton("Limpar", Modifier.weight(1f)) { vm.journal.clear(); shown = null }
    }
    shown?.let { Text(it, color = Soft, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 10.dp)) }
}
