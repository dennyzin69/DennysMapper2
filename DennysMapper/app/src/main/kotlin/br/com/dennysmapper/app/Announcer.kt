package br.com.dennysmapper.app

import br.com.dennysmapper.drone.DroneState
import kotlin.math.roundToInt

/** Cada aviso tem volume próprio, de 0 (desligado) a 100. */
enum class Sound(val label: String, val sample: String, val initial: Int = 100) {
    MISSION("Missão iniciada, pausada e concluída", "Missão iniciada"),
    PROGRESS("Andamento da missão", "Metade da missão concluída"),
    RETURN("Drone voltando para casa", "Drone voltando para casa"),
    FLIGHT("Decolagem e pouso", "Decolando"),
    MOTORS("Motores ligados e desligados", "Motores ligados"),
    PHOTO("Som de foto", ""),
    BATTERY("Bateria do drone e do controle", "Bateria do drone em 30 por cento"),
    WIND("Alerta de vento", "Alerta de vento forte"),
    SIGNAL("GPS e sinal do controle", "Sinal do controle fraco"),
    CONNECTION("Drone conectado e desconectado", "Drone conectado"),
    FAULT("Erro na bússola e cartão cheio", "Cartão quase cheio"),
    POINT("Ponto coletado", "Ponto 1 coletado"),
    CALIBRATION("Passos da calibração", "Bússola calibrada"),
    TELEMETRY("Altura, velocidade, bateria e vento a cada 30 s", "Altura 60 metros, velocidade 6 metros por segundo", 0),
}

data class Phrase(val text: String, val urgent: Boolean, val sound: Sound)
data class Announcement(val phrases: List<Phrase>, val photo: Boolean)

/**
 * Decide o que falar comparando o estado novo com o anterior. Não depende do Android.
 * Só fala o que o drone informou; o que oscila (vento, sinal, satélites) respeita um intervalo.
 */
class Announcer {
    private var d: DroneState? = null
    private var a = AutoStatus()
    private val last = HashMap<String, Long>()
    private var lastTelemetry = 0L
    private var half = false

    fun update(now: DroneState, auto: AutoStatus, timeMs: Long): Announcement {
        val old = d
        val was = a
        d = now; a = auto
        if (old == null) return Announcement(emptyList(), false)
        val out = ArrayList<Phrase>()
        fun say(sound: Sound, text: String, urgent: Boolean = false) { out += Phrase(text, urgent, sound) }
        fun every(sound: Sound, key: String, seconds: Int, active: Boolean, text: String) {
            if (!active) return
            val t = last[key]
            if (t == null || timeMs - t >= seconds * 1000L) { last[key] = timeMs; say(sound, text, true) }
        }
        fun crossed(before: Int?, after: Int?, limits: List<Int>): Int? {
            if (after == null) return null
            val hit = limits.filter { after <= it }.minOrNull() ?: return null
            return hit.takeIf { before == null || before > it }
        }

        if (!old.aircraftConnected && now.aircraftConnected) { last.clear(); say(Sound.CONNECTION, "Drone conectado") }
        if (old.aircraftConnected && !now.aircraftConnected) say(Sound.CONNECTION, "Atenção. Drone desconectado", true)

        // Missão automática
        if (auto.phase != was.phase) when (auto.phase) {
            AutoPhase.TAKEOFF -> { half = false; say(Sound.FLIGHT, "Decolando") }
            AutoPhase.HANDOVER -> half = false
            AutoPhase.FLYING -> if (auto.spots) say(Sound.MISSION, "Seguindo os pontos", true) else if (!auto.lift) say(Sound.MISSION, "Missão iniciada", true)
            AutoPhase.PAUSED -> say(Sound.MISSION, if (auto.returning || auto.message.orEmpty().contains("oltando para casa")) "Missão pausada" else "Missão pausada. ${auto.message.orEmpty().lineSequence().first()}", true)
            AutoPhase.DONE -> say(Sound.MISSION, "Missão concluída. ${auto.photos} fotos", true)
            AutoPhase.IDLE -> if (was.lift || was.spots) auto.message?.let { say(Sound.FLIGHT, it, true) }
        }
        if (auto.phase == AutoPhase.FLYING && !half && auto.total >= 10 && auto.photos * 2 >= auto.total) { half = true; say(Sound.PROGRESS, "Metade da missão concluída") }

        // Voo
        if (old.motorsOn == false && now.motorsOn == true) say(Sound.MOTORS, "Motores ligados")
        if (old.motorsOn == true && now.motorsOn == false) say(Sound.MOTORS, "Motores desligados")
        if (old.flying == false && now.flying == true && auto.phase != AutoPhase.TAKEOFF) say(Sound.FLIGHT, "Drone no ar")
        if (old.flying == true && now.flying == false) say(Sound.FLIGHT, "Drone no chão")
        if ((auto.returning && !was.returning) || (now.goingHome && !old.goingHome && !auto.returning)) say(Sound.RETURN, "Drone voltando para casa", true)

        if (now.aircraftConnected && now.flying == true) {
            crossed(old.batteryPercent, now.batteryPercent, listOf(50, 40, 30, 20, 15, 10))?.let { l -> if (old.batteryPercent != null) say(Sound.BATTERY, "Bateria do drone em $l por cento", l <= 30) }
            if (now.windLevel != old.windLevel || now.windLevel == 2) {
                every(Sound.WIND, "vento1", 60, now.windLevel == 1, "Alerta de vento forte")
                every(Sound.WIND, "vento2", 30, now.windLevel == 2, "Vento muito forte. Volte com o drone")
            }
            every(Sound.SIGNAL, "gps", 40, (now.satellites ?: 99) < 10, "Sinal de GPS fraco")
            every(Sound.SIGNAL, "sinal", 40, (now.signalPercent ?: 100) in 1..30, "Sinal do controle fraco")
            if (timeMs - lastTelemetry >= 30_000) { lastTelemetry = timeMs; summary(now)?.let { say(Sound.TELEMETRY, it) } }
        }
        crossed(old.controllerBattery, now.controllerBattery, listOf(20, 10))?.let { l -> if (old.controllerBattery != null) say(Sound.BATTERY, "Bateria do controle em $l por cento", true) }
        every(Sound.FAULT, "bussola", 60, now.compassError && now.aircraftConnected, "Erro na bússola. Afaste o drone de metal")
        if (now.photosLeft != null && old.photosLeft != null && old.photosLeft!! > 20 && now.photosLeft!! <= 20) say(Sound.FAULT, "Cartão quase cheio", true)

        // Calibração
        if (now.compassStep != old.compassStep) when (now.compassStep) {
            "HORIZONTAL" -> say(Sound.CALIBRATION, "Segure o drone na horizontal e gire uma volta completa", true)
            "VERTICAL" -> say(Sound.CALIBRATION, "Agora segure o drone na vertical e gire uma volta completa", true)
            "SUCCEEDED" -> say(Sound.CALIBRATION, "Bússola calibrada", true)
            "FAILED" -> say(Sound.CALIBRATION, "A calibração da bússola falhou", true)
        }
        if (now.imuStep != old.imuStep) when (now.imuStep) {
            "SUCCESSFUL" -> if (old.imuStep == "CALIBRATING") say(Sound.CALIBRATION, "IMU calibrada", true)
            "FAILED" -> say(Sound.CALIBRATION, "A calibração da IMU falhou", true)
        }
        if (now.imuStep == "CALIBRATING" && now.imuPending.firstOrNull() != old.imuPending.firstOrNull()) now.imuPending.firstOrNull()?.let { say(Sound.CALIBRATION, imuText(it), true) }

        return Announcement(out, now.photoCount > old.photoCount)
    }

    fun summary(d: DroneState): String? = listOfNotNull(
        d.heightM?.let { "Altura ${it.roundToInt()} metros" }, d.horizontalSpeed?.let { "velocidade ${it.roundToInt()} metros por segundo" },
        d.batteryPercent?.let { "bateria $it por cento" }, d.windSpeed?.takeIf { it >= 1 }?.let { "vento ${it.roundToInt()} metros por segundo" },
    ).takeIf { it.isNotEmpty() }?.joinToString(", ")
}

fun imuText(orientation: String) = when (orientation) {
    "BOTTOM_DOWN" -> "Deixe o drone em pé, com a barriga para baixo"
    "TOP_DOWN" -> "Vire o drone de cabeça para baixo"
    "LEFT_DOWN" -> "Apoie o drone sobre o lado esquerdo"
    "RIGHT_DOWN" -> "Apoie o drone sobre o lado direito"
    "NOSE_DOWN" -> "Aponte a frente do drone para baixo"
    "TAIL_DOWN" -> "Aponte a traseira do drone para baixo"
    else -> "Siga para a próxima posição"
}
