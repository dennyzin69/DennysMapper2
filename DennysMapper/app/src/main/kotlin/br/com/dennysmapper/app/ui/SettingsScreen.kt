package br.com.dennysmapper.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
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
            "Bateria" to (d.batteryPercent?.let { "$it%" } ?: "—"),
            "Satélites" to (d.satellites?.toString() ?: "—"),
            "Sinal" to (d.signalPercent?.let { "$it%" } ?: "—"),
            "Modo de voo" to (d.flightMode ?: "—"),
        ))
        if (d.sdk == SdkPhase.FAILED) GlassButton("Tentar registrar de novo", Modifier.padding(top = 12.dp)) { vm.drone.reconnect() }
    }
    Glass(Modifier.fillMaxWidth()) {
        Title("Como conectar")
        Text(
            "1. Force a parada do DJI Fly: só um app por vez usa o controle.\n2. Ligue o controle RC-N1 e depois o drone.\n3. Conecte o celular ao controle pelo cabo.\n" +
                "4. Quando o Android perguntar, escolha Dennys Mapper.\n5. Na primeira vez, deixe a internet ligada para registrar a SDK na DJI.",
            color = Soft, modifier = Modifier.padding(top = 8.dp),
        )
    }
    Glass(Modifier.fillMaxWidth()) {
        Title("Limites de segurança")
        Text("O app avisa ao passar destes valores. Eles não alteram os limites gravados no drone.", color = Soft, modifier = Modifier.padding(vertical = 8.dp))
        var h by remember(s.maxHeight) { mutableStateOf(num(s.maxHeight, 0).replace(".", "")) }
        var r by remember(s.maxDistance) { mutableStateOf(num(s.maxDistance, 0).replace(".", "")) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField("Altura (m)", h, Modifier.weight(1f)) { h = it }
            NumberField("Distância (m)", r, Modifier.weight(1f)) { r = it }
        }
        val hv = h.replace(',', '.').toDoubleOrNull()
        val rv = r.replace(',', '.').toDoubleOrNull()
        GlassButton("Salvar limites", Modifier.padding(top = 10.dp), enabled = hv != null && hv > 0 && rv != null && rv > 0) { vm.setLimits(hv!!, rv!!) }
    }
    Glass(Modifier.fillMaxWidth()) {
        Title("Satélite de alta resolução")
        Text("O satélite incluído tem 10 m de resolução. Para ver detalhes, crie uma conta gratuita no MapTiler e cole aqui a sua chave, ou o endereço XYZ de outro provedor que você possa usar. O plano gratuito do MapTiler é para uso não comercial. Essa camada precisa de internet.", color = Soft, modifier = Modifier.padding(vertical = 8.dp))
        var url by remember(s.customTiles) { mutableStateOf(s.customTiles) }
        OutlinedTextField(url, { url = it }, label = { Text("Chave do MapTiler ou endereço") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        GlassButton("Salvar fonte", Modifier.padding(top = 10.dp)) { vm.setTiles(url) }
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
