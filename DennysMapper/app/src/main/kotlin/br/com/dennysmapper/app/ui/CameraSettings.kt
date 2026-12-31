package br.com.dennysmapper.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import br.com.dennysmapper.app.AppViewModel
import br.com.dennysmapper.app.imuText
import br.com.dennysmapper.drone.CameraSetting
import br.com.dennysmapper.drone.DroneState
import br.com.dennysmapper.drone.RATIO_4_3
import br.com.dennysmapper.drone.cameraLabel

/** Só mostra as opções que a própria câmera informa aceitar. */
@Composable
fun CameraSettings(vm: AppViewModel, d: DroneState) = Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Title("Foto")
    val ratio = d.camera[CameraSetting.RATIO]
    if (ratio != null && ratio != RATIO_4_3) Text("Para mapear, use 4:3. A missão automática muda sozinha.", color = Amber, style = MaterialTheme.typography.bodySmall)
    val auto = d.camera[CameraSetting.EXPOSURE] != "MANUAL"
    CameraSetting.entries.forEach { c ->
        val now = d.camera[c]
        // Obturador e ISO só valem no manual; a compensação, só no automático.
        val usable = when (c) { CameraSetting.SHUTTER, CameraSetting.ISO -> !auto; CameraSetting.EV -> auto; else -> true }
        val options = d.cameraOptions[c].orEmpty().filter { c != CameraSetting.SHUTTER || (it.startsWith("SHUTTER_SPEED1_") && (it.removePrefix("SHUTTER_SPEED1_").toIntOrNull() ?: 0) in 100..8000) }
        Text("${c.label}: ${now?.let(::cameraLabel) ?: "não informado"}", color = Soft, style = MaterialTheme.typography.bodySmall)
        if (usable && options.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { v -> GlassButton(cameraLabel(v), enabled = d.cameraConnected && !d.recording, active = v == now) { vm.command("${c.label}: ${cameraLabel(v)}") { setCamera(c, v, it) } } }
        }
    }
    if (!auto) Text("No manual, 1/800 ou mais rápido evita foto tremida em movimento.", color = Soft, style = MaterialTheme.typography.bodySmall)
}

@Composable
fun CalibrationPanel(vm: AppViewModel, d: DroneState) = Glass(Modifier.fillMaxWidth()) {
    val ready = d.aircraftConnected && d.flying == false && d.motorsOn != true
    Title("Calibração")
    Text("O GPS não precisa de calibração. O que se calibra é a bússola, que dá a direção, e a IMU, que mede a inclinação. Faça com o drone ligado e os motores parados.", color = Soft, modifier = Modifier.padding(vertical = 8.dp))
    if (!ready) Text(if (d.aircraftConnected) "Pouse o drone e desligue os motores para calibrar." else "Conecte o drone para calibrar.", color = Amber)

    val compass = d.compassStep
    val turning = compass == "HORIZONTAL" || compass == "VERTICAL"
    Text("Bússola", color = Ink, modifier = Modifier.padding(top = 10.dp))
    Text(
        when (compass) {
            "HORIZONTAL" -> "1 de 2: segure o drone na horizontal, a 1,5 m do chão, e gire uma volta completa."
            "VERTICAL" -> "2 de 2: segure com a frente para baixo e gire uma volta completa."
            "SUCCEEDED" -> "Calibrada."
            "FAILED" -> "Falhou. Afaste-se de carros, ferro e celular e tente de novo."
            else -> if (d.compassError) "O drone informa erro na bússola." else "Faça ao ar livre, longe de metal."
        }, color = if (turning) Mint else if (compass == "FAILED" || d.compassError) Amber else Soft,
    )
    GlassButton(if (turning) "Cancelar" else "Calibrar bússola", Modifier.fillMaxWidth().padding(top = 6.dp), enabled = ready) {
        if (turning) vm.command("Calibração cancelada") { calibrateCompass(false, it) } else vm.command("Calibração da bússola iniciada") { calibrateCompass(true, it) }
    }

    val running = d.imuStep == "CALIBRATING"
    Text("IMU", color = Ink, modifier = Modifier.padding(top = 12.dp))
    Text(
        when {
            running -> "${d.imuDone} de ${d.imuDone + d.imuPending.size} posições. ${d.imuPending.firstOrNull()?.let(::imuText) ?: "Finalizando"}. Não mexa até o app avisar."
            d.imuStep == "SUCCESSFUL" -> "Calibrada. Reinicie o drone antes de voar."
            d.imuStep == "FAILED" -> "Falhou. Deixe o drone esfriar numa mesa firme e plana e tente de novo."
            else -> "Tire as hélices e use uma mesa firme e plana. O app diz cada posição."
        }, color = if (running) Mint else if (d.imuStep == "FAILED") Amber else Soft,
    )
    GlassButton("Calibrar IMU", Modifier.fillMaxWidth().padding(top = 6.dp), enabled = ready && !running) { vm.command("Calibração da IMU iniciada") { calibrateImu(it) } }
}
