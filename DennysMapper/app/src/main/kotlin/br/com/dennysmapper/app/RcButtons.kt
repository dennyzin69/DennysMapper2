package br.com.dennysmapper.app

import br.com.dennysmapper.drone.DroneState
import br.com.dennysmapper.drone.RcButton

enum class Gesture(val label: String) { TAP("1 toque"), DOUBLE("2 toques"), HOLD("Segurar") }

/** [inMission] diz se a ação continua permitida durante o voo automático. Nenhuma inicia voo. */
enum class RcAction(val label: String, val inMission: Boolean) {
    NONE("Nada", true), VIEW("Trocar mapa e câmera", true), COLLECT("Coletar ponto", false), PHOTO("Tirar foto", false), RECORD("Gravar ou parar vídeo", false),
    PHOTO_VIDEO("Alternar foto e vídeo", false), GIMBAL("Câmera para baixo ou horizonte", false), CENTER("Centralizar no drone", true), SPEAK("Falar a telemetria", true), PAUSE("Pausar a missão", true),
}

typealias RcMap = Map<Pair<RcButton, Gesture>, RcAction>

val DEFAULT_RC: RcMap = mapOf((RcButton.C1 to Gesture.TAP) to RcAction.VIEW, (RcButton.C1 to Gesture.DOUBLE) to RcAction.COLLECT)

/** Separa um toque, dois toques e segurar. Não depende do Android; [update] deve ser chamado várias vezes por segundo. */
class ButtonGestures {
    private class Track { var seen = -1; var pending = 0; var at = 0L; var held = false }
    private val tracks = RcButton.entries.associateWith { Track() }

    fun update(d: DroneState, now: Long): List<Pair<RcButton, Gesture>> {
        val out = ArrayList<Pair<RcButton, Gesture>>()
        for ((b, t) in tracks) {
            val count = d.buttonPresses[b] ?: 0
            if (t.seen < 0 || count < t.seen) { t.seen = count; t.pending = 0; continue }
            if (count > t.seen) { t.pending += count - t.seen; t.seen = count; t.at = now; t.held = false }
            val down = b in d.buttonsDown
            when {
                t.pending == 0 || t.held -> Unit
                down && now - t.at >= 700 -> { t.held = true; t.pending = 0; out += b to Gesture.HOLD }
                !down && now - t.at >= 400 -> { out += b to if (t.pending >= 2) Gesture.DOUBLE else Gesture.TAP; t.pending = 0 }
            }
        }
        return out
    }
}
