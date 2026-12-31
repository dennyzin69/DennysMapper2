package br.com.dennysmapper.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import br.com.dennysmapper.app.AppViewModel
import br.com.dennysmapper.app.BuildConfig
import br.com.dennysmapper.app.UiState
import br.com.dennysmapper.drone.DroneState
import br.com.dennysmapper.drone.SdkPhase

@Composable
fun SettingsScreen(vm: AppViewModel, s: UiState, d: DroneState) = ScrollScreen {
    Glass(Modifier.fillMaxWidth()) {
        Title("Conexão DJI")
        Text(connectionText(d), color = if (d.sdk == SdkPhase.FAILED) Amber else Soft, modifier = Modifier.padding(vertical = 8.dp))
        fun yes(b: Boolean) = if (b) "Conectado" else "Desconectado"
        MetricGrid(listOf(
            "SDK" to when (d.sdk) { SdkPhase.REGISTERED -> "Registrada"; SdkPhase.STARTING -> "Iniciando"; SdkPhase.FAILED -> "Falhou"; SdkPhase.OFF -> "Desligada" },
            "Controle" to if (d.controllerConnected) d.controllerModel ?: "Conectado" else "Desconectado",
            "Drone" to if (d.aircraftConnected) d.aircraftModel ?: "Conectado" else "Desconectado",
            "Câmera" to yes(d.cameraConnected),
            "Vídeo" to if (d.videoAvailable) "Disponível" else "Sem sinal",
            "Gimbal" to num(d.gimbalPitch, "°", 0),
            "Bateria do drone" to (d.batteryPercent?.let { "$it%" } ?: "—"),
            "Bateria do controle" to (d.controllerBattery?.let { "$it%" } ?: "—"),
            "Satélites" to (d.satellites?.toString() ?: "—"),
            "Sinal" to (d.signalPercent?.let { "$it%" } ?: "—"),
            "Modo de voo" to (d.flightMode ?: "—"),
        ))
        if (d.sdk == SdkPhase.FAILED) GlassButton("Tentar registrar de novo", Modifier.padding(top = 12.dp)) { vm.drone.reconnect() }
    }
    Glass(Modifier.fillMaxWidth()) {
        Title("Como conectar")
        Text(
            "1. Force a parada do DJI Fly: só um app por vez usa o controle.\n2. Ligue o controle e depois o drone. Mini 3 usa RC-N1; Mini 4 Pro usa RC-N2 ou RC-N3. Controles com tela não funcionam.\n3. Conecte o celular ao controle pelo cabo.\n" +
                "4. Quando o Android perguntar, escolha Dennys Mapper.\n5. Na primeira vez, deixe a internet ligada para registrar a SDK na DJI.",
            color = Soft, modifier = Modifier.padding(top = 8.dp),
        )
    }
    Glass(Modifier.fillMaxWidth()) {
        Title("Limites de segurança")
        Text("O voo automático não começa fora destes valores e para se passar deles. Com a bateria no mínimo, o drone volta para casa. Os limites gravados no drone não mudam.", color = Soft, modifier = Modifier.padding(vertical = 8.dp))
        var h by remember(s.maxHeight) { mutableStateOf(num(s.maxHeight, 0).replace(".", "")) }
        var r by remember(s.maxDistance) { mutableStateOf(num(s.maxDistance, 0).replace(".", "")) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField("Altura (m)", h, Modifier.weight(1f)) { h = it }
            NumberField("Distância (m)", r, Modifier.weight(1f)) { r = it }
        }
        var b by remember(s.returnBattery) { mutableStateOf("${s.returnBattery}") }
        NumberField("Voltar para casa com bateria em (%)", b, Modifier.fillMaxWidth()) { b = it }
        val bv = b.toIntOrNull()?.takeIf { it in 25..60 }
        if (bv == null) Text("Use um valor de 25 a 60.", color = Amber)
        val hv = h.replace(',', '.').toDoubleOrNull()
        val rv = r.replace(',', '.').toDoubleOrNull()
        GlassButton("Salvar limites", Modifier.padding(top = 10.dp), enabled = hv != null && hv > 0 && rv != null && rv > 0 && bv != null) { vm.setLimits(hv!!, rv!!, bv!!) }
    }
    Glass(Modifier.fillMaxWidth()) {
        Title("Satélite HD")
        Text("O satélite incluído mostra 10 m por ponto e fica borrado de perto. Para ver árvores e carreadores, use a imagem da Esri com uma chave gratuita:", color = Soft, modifier = Modifier.padding(top = 8.dp))
        Text("1. Crie a conta em location.arcgis.com.\n2. Em Developer credentials, crie uma API key com o privilégio Basemaps.\n3. Cole a chave aqui.", color = Ink, modifier = Modifier.padding(vertical = 8.dp))
        val uri = LocalUriHandler.current
        GlassButton("Abrir o site da Esri", Modifier.padding(bottom = 8.dp)) { runCatching { uri.openUri("https://location.arcgis.com/") } }
        Text("Também aceita chave do MapTiler ou um endereço XYZ. Precisa de internet.", color = Soft, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        var url by remember(s.customTiles) { mutableStateOf(s.customTiles) }
        OutlinedTextField(url, { url = it }, label = { Text("Chave ou endereço") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        GlassButton("Salvar fonte", Modifier.padding(top = 10.dp)) { vm.setTiles(url) }
    }
    CalibrationPanel(vm, d)
    SoundPanel(vm, s)
    Glass(Modifier.fillMaxWidth()) {
        Title("Simulador do drone")
        Text("O próprio drone finge que voa, sem ligar os motores. Serve para ver a missão inteira no mapa antes do primeiro voo. Tire as hélices, abra um plano e deixe o drone parado no chão.", color = Soft, modifier = Modifier.padding(vertical = 8.dp))
        if (d.simulator) Text("Ligado", color = Mint)
        else if (d.simulatorUsed) Text("Já usado. Reinicie o drone e o app antes de voar de verdade.", color = Amber)
        GlassButton(if (d.simulator) "Desligar simulador" else "Ligar simulador", Modifier.padding(top = 8.dp), enabled = d.aircraftConnected && !s.auto.phase.active, active = d.simulator) { if (d.simulator) vm.stopSimulator() else vm.startSimulator() }
    }
    Glass(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("Manter a tela na horizontal", Modifier.weight(1f))
            androidx.compose.material3.Switch(checked = s.landscape, onCheckedChange = vm::setLandscape)
        }
    }
    Text("Dennys Mapper ${BuildConfig.VERSION_NAME} · compilação ${BuildConfig.VERSION_CODE}", color = Soft)
    Text("Mapas não mostram zonas de restrição aérea. Consulte o DECEA antes de voar.", color = Amber)
}
