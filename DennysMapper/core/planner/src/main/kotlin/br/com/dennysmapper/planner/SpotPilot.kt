package br.com.dennysmapper.planner

import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.LocalFrame
import br.com.dennysmapper.geo.Vec2
import kotlin.math.*

/** Ponto coletado: lugar e altura em relação à decolagem. */
data class SpotTarget(val point: GeoPoint, val heightM: Double)

/** O que fazer em cada ponto. */
enum class SpotAction(val label: String) { PASS("Passar direto"), STOP("Parar"), PHOTO("Parar e foto") }

/**
 * Passa pelos pontos na ordem, cada um na sua altura. O trecho entre dois pontos é voado na maior das duas alturas:
 * sobe antes de andar e só desce em cima do ponto. Devolve comandos como o [MissionPilot] e não conhece a SDK.
 */
class SpotPilot(private val targets: List<SpotTarget>, private val speedMs: Double, private val action: SpotAction, first: Int = 0) {
    init {
        require(targets.isNotEmpty() && first in targets.indices) { "Nenhum ponto para seguir" }
        require(speedMs > 0 && targets.all { it.heightM > 0 }) { "Parâmetros de voo inválidos" }
    }

    private enum class Stage { LIFT, TURN, PROBE, GO, SETTLE, HOLD }

    private val frame = LocalFrame.around(targets.map { it.point })
    private val points = targets.map { frame.toLocal(it.point) }
    private val turner = Turner()
    private var target = first
    private var stage = Stage.LIFT
    private var from: Vec2? = null
    private var cruise = 0.0
    private var course: Double? = null
    private var probed = false
    private var heldS = 0.0
    private var asked = false
    private var shot = false
    private var phase = PilotPhase.CLIMB
    private var fault: String? = null
    private var best = Double.MAX_VALUE
    private var stalledS = 0.0
    private var wrongWayS = 0.0

    /** Ponto que falta alcançar; igual à quantidade quando terminou. */
    val next: Int get() = if (phase == PilotPhase.DONE) targets.size else target
    /** Está em cima do ponto, acertando a altura, esperando ou fotografando. */
    val atSpot: Boolean get() = stage == Stage.SETTLE || stage == Stage.HOLD

    /** A câmera confirmou a foto deste ponto. */
    fun photoTaken() { shot = true }

    fun step(i: PilotInput): PilotStep {
        if (phase == PilotPhase.DONE || phase == PilotPhase.FAULT) return out(PilotCommand.HOVER)
        val p = frame.toLocal(i.position)
        val goal = points[target]
        val start = from ?: p.also { from = it; cruise = max(i.heightM, targets[target].heightM); course = if (p.distanceTo(goal) < SHORT) null else bearing(p, goal) }
        val turn = course?.let { turner.turn(it, i.headingDeg) } ?: 0.0
        val yaw = if (abs(turn) < 1) 0.0 else (turn * 1.2).coerceIn(-MissionPilot.MAX_YAW, MissionPilot.MAX_YAW)
        fun up(h: Double) = ((h - i.heightM) * 0.8).coerceIn(-1.5, MissionPilot.MAX_UP)

        when (stage) {
            Stage.LIFT -> {
                phase = PilotPhase.CLIMB
                val left = cruise - i.heightM
                if (left < 0.6) go(Stage.TURN) else if (!progress(left, i.dtS, 0.4)) return fail("O drone não está chegando à altura do ponto")
                return out(hold(p, start, up(cruise)))
            }
            Stage.TURN -> {
                phase = PilotPhase.ALIGN
                if (course == null || abs(turn) < 5) go(if (course != null && !probed && p.distanceTo(goal) > 2 * PROBE_M) Stage.PROBE else Stage.GO)
                else if (!progress(abs(turn), i.dtS, 2.0)) return fail("O drone não está girando para a direção do ponto")
                return out(hold(p, start, up(cruise)).copy(yawRateDeg = yaw), turning = true)
            }
            // Avança alguns metros devagar e confere se foi mesmo para a frente.
            Stage.PROBE -> {
                phase = PilotPhase.PROBE
                val moved = p - start
                val a = course!! * PI / 180
                val ahead = Vec2(sin(a), cos(a))
                val d = hypot(moved.x, moved.y)
                if (d >= PROBE_M) { if (moved.dot(ahead) / d < 0.6) return fail("O drone foi para o lado errado do comando"); probed = true; go(Stage.GO) }
                else if (!progress(PROBE_M - d, i.dtS, 0.5)) return fail("O drone não respondeu ao comando de avançar")
                return out(PilotCommand(ahead.y * 2.5, ahead.x * 2.5, up(cruise), yaw))
            }
            Stage.GO -> {
                phase = PilotPhase.FLY
                val dist = p.distanceTo(goal)
                if (dist < 1.0) { go(Stage.SETTLE); return out(PilotCommand(vUp = up(cruise))) }
                if (!progress(dist, i.dtS, 1.0)) return fail("O drone não avança para o próximo ponto. Pode ser vento forte ou obstáculo")
                val leg = goal - start
                val len = hypot(leg.x, leg.y)
                val v = min(speedMs, sqrt(2 * dist)).coerceAtLeast(0.4)
                // Longe, corrige o desvio lateral e segue a reta entre os pontos; perto, mira no ponto.
                val want = if (len < SHORT || dist < 4) (goal - p) * (v / dist) else {
                    val u = leg * (1 / len)
                    u * v + Vec2(-u.y, u.x) * ((p - start).cross(u) * 0.5).coerceIn(-2.0, 2.0)
                }
                val real = Vec2(i.vEast, i.vNorth)
                val w = hypot(want.x, want.y); val r = hypot(real.x, real.y)
                wrongWayS = if (r > 1.5 && w > 0.3 && want.dot(real) / (w * r) < 0.5) wrongWayS + i.dtS else 0.0
                if (wrongWayS > 2) return fail("O drone foi para o lado errado do comando")
                return out(PilotCommand(want.y, want.x, up(cruise), if (dist < 3) 0.0 else yaw))
            }
            Stage.SETTLE -> {
                val h = targets[target].heightM
                val left = abs(h - i.heightM)
                if (left < 0.5) go(Stage.HOLD) else if (!progress(left, i.dtS, 0.4)) return fail("O drone não está chegando à altura do ponto")
                return out(hold(p, goal, up(h)))
            }
            Stage.HOLD -> {
                val still = hypot(i.vNorth, i.vEast) < 0.5
                heldS = if (still || asked) heldS + i.dtS else 0.0
                val c = hold(p, goal, up(targets[target].heightM))
                val ready = when (action) { SpotAction.PASS -> true; SpotAction.STOP -> heldS >= STOP_S; SpotAction.PHOTO -> shot && heldS >= 1 }
                if (ready) {
                    if (target == targets.lastIndex) { phase = PilotPhase.DONE; return out(PilotCommand.HOVER) }
                    target++; from = null; course = null; shot = false; asked = false
                    go(Stage.LIFT)
                    return out(c)
                }
                if (action == SpotAction.PHOTO && !asked && heldS >= 1.2) { asked = true; heldS = 0.0; return out(c, photo = true) }
                if (action == SpotAction.PHOTO && asked && !shot && heldS > 10) return fail("A câmera não confirmou a foto")
                if (!asked && !progress(0.0, i.dtS, 0.0) && !still) return fail("O drone não consegue ficar parado no ponto. Pode ser vento forte")
                return out(c)
            }
        }
    }

    private fun hold(p: Vec2, at: Vec2, up: Double): PilotCommand {
        val back = at - p
        val m = hypot(back.x, back.y)
        val v = if (m < 0.3) Vec2(0.0, 0.0) else back * (min(m * 0.5, 1.5) / m)
        return PilotCommand(v.y, v.x, up)
    }

    private fun bearing(a: Vec2, b: Vec2) = (atan2(b.x - a.x, b.y - a.y) * 180 / PI + 360) % 360
    private fun go(s: Stage) { stage = s; best = Double.MAX_VALUE; stalledS = 0.0; wrongWayS = 0.0; heldS = 0.0; if (s == Stage.TURN) turner.reset() }
    private fun progress(left: Double, dt: Double, step: Double): Boolean { if (left < best - step) { best = left; stalledS = 0.0 } else stalledS += dt; return stalledS < 15 }
    private fun fail(why: String): PilotStep { phase = PilotPhase.FAULT; fault = why; return out(PilotCommand.HOVER) }
    private fun out(c: PilotCommand, photo: Boolean = false, turning: Boolean = false) = PilotStep(c, phase, photo, target, targets.size, fault, turning)

    private companion object { const val SHORT = 2.0; const val PROBE_M = 6.0; const val STOP_S = 3.0 }
}

/**
 * Gira sempre pelo lado mais curto. Perto de meia-volta os dois lados são quase iguais e o erro da bússola
 * faria o drone mudar de ideia: por isso o lado escolhido fica travado até o fim do giro.
 */
class Turner {
    private var side = 0
    fun reset() { side = 0 }
    /** Graus que faltam: positivo para a direita. */
    fun turn(courseDeg: Double, headingDeg: Double): Double {
        val a = MissionPilot.angle(courseDeg - headingDeg)
        if (abs(a) < 90) { side = 0; return a }
        if (side == 0) side = if (a < 0) -1 else 1
        return if (a * side < 0) a + 360 * side else a
    }
}
