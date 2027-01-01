package br.com.dennysmapper.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import br.com.dennysmapper.app.AppViewModel
import br.com.dennysmapper.app.BaseMap
import br.com.dennysmapper.app.R
import br.com.dennysmapper.app.UiState
import br.com.dennysmapper.geo.GeoPoint

/** Dois botões no canto do mapa: camadas e localização. Cada um se expande ao toque e recolhe ao escolher. */
@Composable
fun MapButtons(vm: AppViewModel, s: UiState, base: BaseMap, onBase: (BaseMap) -> Unit, places: List<Pair<String, GeoPoint?>>, modifier: Modifier = Modifier, following: Boolean = false, layers: Boolean = true, extra: @Composable () -> Unit = {}, go: (String, GeoPoint) -> Unit) {
    var open by remember { mutableStateOf(0) }
    var askKey by remember { mutableStateOf(false) }
    // Com a câmera na tela grande não há camada para trocar.
    LaunchedEffect(layers) { if (!layers && open == 1) open = 0 }
    // As opções abrem ao lado e rolam, para caber na altura do celular deitado.
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (open != 0 && (layers || open != 1)) Column(Modifier.heightIn(max = 230.dp).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (open == 1) BaseMap.entries.forEach { b ->
                GlassButton(b.label, active = b == base) { open = 0; if (b == BaseMap.CUSTOM && s.customTiles.isBlank()) askKey = true else onBase(b) }
            } else places.forEach { (label, p) -> GlassButton(label, enabled = p != null, color = if (p != null) Ink else Soft) { open = 0; p?.let { go(label, it) } } }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (layers) RoundButton(R.drawable.dennys_layers, "Camadas do mapa", open == 1) { open = if (open == 1) 0 else 1 }
            RoundButton(R.drawable.dennys_target, "Localização", open == 2 || following) { open = if (open == 2) 0 else 2 }
            extra()
        }
    }
    if (askKey) AlertDialog(
        onDismissRequest = { askKey = false },
        title = { Text("Satélite HD") },
        text = { Column { HdSetup(vm, s) { askKey = false; onBase(BaseMap.HYBRID) } } },
        confirmButton = { TextButton({ askKey = false }) { Text("Fechar") } },
    )
}

@Composable
fun RoundButton(@DrawableRes icon: Int, description: String, active: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(Modifier.size(46.dp).clip(shape).background(if (active) Mint else Color(0xD811181C)).border(1.dp, Color(0x55FFFFFF), shape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), contentDescription = description, tint = if (active) Night else Ink, modifier = Modifier.size(24.dp))
    }
}

/** Passo a passo da chave do satélite nítido, com botão de colar. */
@Composable
fun HdSetup(vm: AppViewModel, s: UiState, saved: () -> Unit = {}) {
    val uri = LocalUriHandler.current
    val context = LocalContext.current
    var url by remember(s.customTiles) { mutableStateOf(s.customTiles) }
    Text("A imagem incluída, do INPE, tem 2 m por ponto e não pede chave. Para ver nítido ainda mais de perto, use uma chave sua da Esri, com cota grátis por mês. Ela vale também para o Híbrido:", color = Soft)
    Text("1. Abra o site, crie a conta e toque em My portal.\n2. Content, My content, New item, Developer credentials, API key credentials.\n3. Escolha Public application e No item access.\n4. Em Privileges, marque Basemaps.\n5. Em Expiration date, escolha até 1 ano. Deixe Referrers vazio.\n6. Dê um título, escolha Generate the API key e copie. Ela só aparece uma vez.\n7. Volte aqui e toque em Colar.", modifier = Modifier.padding(vertical = 8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassButton("Abrir o site", Modifier.weight(1f)) { runCatching { uri.openUri("https://location.arcgis.com/sign-up/") } }
        GlassButton("Colar", Modifier.weight(1f), active = true) {
            val text = context.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.trim()
            if (text.isNullOrEmpty()) vm.say("Nada copiado ainda") else url = text
        }
    }
    OutlinedTextField(url, { url = it }, label = { Text("Chave ou endereço") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassButton("Salvar", Modifier.weight(1f), enabled = url.isNotBlank(), active = url.isNotBlank() && url != s.customTiles) { if (vm.setTiles(url)) saved() }
        if (s.customTiles.isNotBlank()) GlassButton("Remover", Modifier.weight(1f)) { vm.setTiles("") }
    }
}
