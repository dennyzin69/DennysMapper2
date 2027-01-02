package br.com.dennysmapper.planner

import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.LocalFrame
import br.com.dennysmapper.geo.Vec2
import kotlin.math.*

/** O que o drone informou neste instante. Velocidades em m/s, com norte, leste e subida positivos. */
data class PilotInput(val position: GeoPoint, val heightM: Double, val headingDeg: Double, val vNorth: Double, val vEast: Double, val dtS: Double)

/** Velocidades a comandar. Tudo zero significa pairar. */
data class PilotCommand(val vNorth: Double = 0.0, val vEast: Double = 0.0, val vUp: Double = 0.0, val yawRateDeg: Double = 0.0) {
    companion object { val HOVER = PilotCommand() }
}

enum class PilotPhase(val label: String) { CLIMB("Ajustando a altura"), ALIGN("Alinhando a direção"), PROBE("Conferindo a direção do voo"), FLY("Voando a rota"), DONE("Rota concluída"), FAULT("Interrompida") }

data class PilotStep(
    val command: PilotCommand,
    val phase: PilotPhase,
    /** Tirar uma foto agora. */
    val photo: Boolean = false,
    /** Ponto da rota para onde o drone está indo. */
    val target: Int = 0,
    val total: Int = 0,
    val fault: String? = null,
    val turning: Boolean = false,
    /** Lugar da linha previsto para a foto. */
    val photoAt: GeoPoint? = null,
)

/**
 * Voa um bloco da missão por comandos de velocidade. Não conhece a SDK: recebe a telemetria e devolve o comando.
 * Quem chama é responsável por bateria, conexão, limites e pela retomada do piloto.
 */
class MissionPilot(
    private val block: FlightBlock,
    private val heightM: Double,
    private val speedMs: Double,
    private val photoSpacingM: Double,
) {
    init {
        require(block.waypoints.isNotEmpty()) { "Bloco sem pontos" }
        require(heightM > 0 && speedMs > 0 && photoSpacingM > 0) { "Parâmetros de voo inválidos" }
    }

    private val frame = LocalFrame.around(block.waypoints.map { it.point })
    private val points = block.waypoints.map { frame.toLocal(it.point) }
    private var target = 0
    /** Ponto do bloco para onde o drone está indo. */
    val next: Int get() = target
    private var from: Vec2? = null
    private var phase = PilotPhase.CLIMB
    private var nextPhoto = 0.0
    private var photoStep = photoSpacingM
    private var wrongWayS = 0.0
    private var bestDistance = Double.MAX_VALUE
    private var stalledS = 0.0
    private var fault: String? = null
    private var probeFrom: Vec2? = null
    private var probeS = 0.0
    /** Direção da frente do drone no trecho atual: ele voa sempre de frente, nunca de ré. */
    private var course = 0.0
    private var aligned = false
    private val turner = Turner()

    private fun bearing(a: Vec2, b: Vec2) = (atan2(b.x - a.x, b.y - a.y) * 180 / PI + 360) % 360

    private fun legCourse(): Double {
        // Trecho curto demais para valer um giro: já aponta para o seguinte.
        var k = target
        while (k < points.lastIndex && points[k].distanceTo(points[k - 1]) < SHORT_LEG) k++
        return bearing(points[k - 1], points[k])
    }
    private val shots = ArrayList<Vec2>()
    private val finished = ArrayList<Pair<Vec2, Vec2>>()
    private var lastSpot: Vec2? = null

    /** Trechos de linha já fotografados, incluindo o da linha atual. */
    fun flown(): List<Pair<GeoPoint, GeoPoint>> =
        (finished + listOfNotNull(if (shots.size > 1) shots.first() to shots.last() else null)).map { (a, b) -> frame.toGeo(a, heightM) to frame.toGeo(b, heightM) }

    /** O que falta voar. Recomeça na última foto tirada, para as fotos de antes e depois emendarem. */
    fun remainder(): List<Waypoint> {
        if (phase == PilotPhase.DONE) return emptyList()
        if (surveying) {
            val last = shots.lastOrNull()
            // Parou depois da última foto da linha: não sobra trecho, segue para a próxima.
            if (last != null && last.distanceTo(points[target]) < 1) return block.waypoints.drop(target + 1).dropWhile { it.kind == WaypointKind.TRANSIT }
            return listOf(Waypoint(frame.toGeo(last ?: points[target - 1], heightM), WaypointKind.LINE_START)) + block.waypoints.drop(target)
        }
        // Fora de uma linha, segue direto para o início da próxima.
        return block.waypoints.drop(target).dropWhile { it.kind == WaypointKind.TRANSIT }
    }

    /** Desconta as últimas [n] fotos da linha atual, que a câmera não tirou. */
    fun undoShots(n: Int) { repeat(n) { if (shots.isNotEmpty()) shots.removeAt(shots.lastIndex) } }

    private val surveying get() = target > 0 && block.waypoints[target].kind == WaypointKind.LINE_END && from != null

    fun step(i: PilotInput): PilotStep {
        if (phase == PilotPhase.DONE || phase == PilotPhase.FAULT) return out(PilotCommand.HOVER)
        val p = frame.toLocal(i.position)
        val up = ((heightM - i.heightM) * 0.8).coerceIn(-MAX_DOWN, MAX_UP)
        if (phase == PilotPhase.CLIMB) course = when {
            p.distanceTo(points[0]) > 10 || points.size < 2 -> bearing(p, points[0])
            else -> bearing(points[0], points[1])
        }
        val turn = turner.turn(course, i.headingDeg)
        val yaw = if (abs(turn) < 1) 0.0 else (turn * 1.2).coerceIn(-MAX_YAW, MAX_YAW)

        when (phase) {
            // Primeiro a altura, parado no lugar: nunca atravessar a área baixo demais.
            PilotPhase.CLIMB -> {
                if (abs(heightM - i.heightM) < HEIGHT_TOLERANCE) { phase = PilotPhase.ALIGN; turner.reset(); reset() }
                else if (!progress(abs(heightM - i.heightM), i.dtS, 0.5)) return fail("O drone não está chegando à altura da missão")
                return out(PilotCommand(vUp = up))
            }
            PilotPhase.ALIGN -> {
                if (abs(turn) < 5) { phase = PilotPhase.PROBE; probeFrom = p; reset() }
                else if (!progress(abs(turn), i.dtS, 2.0)) return fail(NO_TURN)
                return out(PilotCommand(vUp = up, yawRateDeg = yaw))
            }
            // Avança alguns metros devagar e confere se foi mesmo para a frente, antes de voar a rota.
            PilotPhase.PROBE -> {
                val moved = p - (probeFrom ?: p)
                val a = course * PI / 180
                val ahead = Vec2(sin(a), cos(a))
                val d = hypot(moved.x, moved.y)
                probeS += i.dtS
                if (d >= PROBE_M) {
                    if (moved.dot(ahead) / d < 0.6) return fail("O drone foi para o lado errado do comando")
                    phase = PilotPhase.FLY; aligned = true; reset()
                } else if (probeS > PROBE_MAX_S) return fail("O drone não respondeu ao comando de avançar")
                return out(PilotCommand(ahead.y * PROBE_MS, ahead.x * PROBE_MS, up, yaw))
            }
            else -> Unit
        }

        // ---------- Voo ----------
        if (!aligned) {
            if (abs(turn) < 5) { aligned = true; reset() }
            else {
                if (!progress(abs(turn), i.dtS, 2.0)) return fail(NO_TURN)
                // Gira parado, segurando o ponto contra o vento.
                val back = (from ?: p) - p
                val m = hypot(back.x, back.y)
                val hold = if (m < 0.3) Vec2(0.0, 0.0) else back * (min(m * 0.5, 1.5) / m)
                return out(PilotCommand(hold.y, hold.x, up, yaw)).copy(turning = true)
            }
        }
        val goal = points[target]
        val start = from
        var photo = false
        val dist = p.distanceTo(goal)
        val leg = if (start == null) goal - p else goal - start
        val len = hypot(leg.x, leg.y)
        val along = if (start == null || len == 0.0) 0.0 else (p - start).dot(leg) / len

        if (surveying && nextPhoto <= len + 1e-6 && along >= nextPhoto - PHOTO_LEAD) {
            photo = true
            val spot = start!! + leg * (if (len == 0.0) 0.0 else (nextPhoto / len).coerceAtMost(1.0))
            shots += spot
            lastSpot = spot
            nextPhoto += photoStep.coerceAtLeast(0.5)
        }

        val passed = start != null && along >= len - 0.3 && dist < 4
        val pendingPhoto = surveying && nextPhoto <= len + 1e-6
        if ((dist < ARRIVAL || passed) && !pendingPhoto) {
            if (shots.size > 1) finished += shots.first() to shots.last()
            shots.clear()
            if (target == points.lastIndex) { phase = PilotPhase.DONE; return out(PilotCommand.HOVER, photo) }
            from = goal
            target++
            course = legCourse()
            turner.reset()
            aligned = false
            reset()
            if (surveying) {
                val l = points[target].distanceTo(goal)
                photoStep = l / SurveyPlanner.photoSteps(l, photoSpacingM)
                nextPhoto = 0.0
            }
            return out(PilotCommand(vUp = up, yawRateDeg = yaw), photo)
        }
        if (!progress(dist, i.dtS, 1.0)) return fail("O drone não avança para o próximo ponto. Pode ser vento forte ou obstáculo")

        // Freia a tempo de parar no ponto; assim as curvas não saem da área.
        val v = min(speedMs, sqrt(2 * BRAKE * dist)).coerceAtLeast(0.4)
        val want: Vec2 = if (start == null || len < 1) (goal - p) * (v / max(dist, 1e-6)) else {
            val u = leg * (1 / len)
            val side = (p - start).cross(u) // positivo = à direita da linha
            val left = Vec2(-u.y, u.x)
            val fix = (side * 0.5).coerceIn(-2.0, 2.0)
            u * (if (along > len) -min(v, 1.0) else v) + left * fix
        }
        if (runsAway(want, i)) return fail("O drone foi para o lado errado do comando")
        return out(PilotCommand(want.y, want.x, up, yaw), photo)
    }

    /** Compara o que foi mandado com o que o drone faz: protege contra eixo trocado, bússola ruim e perda de controle. */
    private fun runsAway(want: Vec2, i: PilotInput): Boolean {
        val real = Vec2(i.vEast, i.vNorth)
        val w = hypot(want.x, want.y); val r = hypot(real.x, real.y)
        val bad = r > 1.5 && w > 0.3 && want.dot(real) / (w * r) < 0.5
        wrongWayS = if (bad) wrongWayS + i.dtS else 0.0
        return wrongWayS > WRONG_WAY_S
    }

    private fun progress(remaining: Double, dt: Double, step: Double): Boolean {
        if (remaining < bestDistance - step) { bestDistance = remaining; stalledS = 0.0 } else stalledS += dt
        return stalledS < STALL_S
    }

    private fun reset() { bestDistance = Double.MAX_VALUE; stalledS = 0.0; wrongWayS = 0.0 }
    private fun fail(why: String): PilotStep { phase = PilotPhase.FAULT; fault = why; return out(PilotCommand.HOVER) }
    private fun out(c: PilotCommand, photo: Boolean = false) = PilotStep(c, phase, photo, target, points.size, fault, photoAt = lastSpot?.takeIf { photo }?.let { frame.toGeo(it, heightM) })

    companion object {
        const val MAX_UP = 3.0
        const val MAX_DOWN = 2.0
        const val MAX_YAW = 40.0
        private const val SHORT_LEG = 3.0
        private const val NO_TURN = "O drone não está girando para a direção da linha"
        const val HEIGHT_TOLERANCE = 1.0
        private const val PROBE_M = 6.0
        private const val PROBE_MS = 2.5
        private const val PROBE_MAX_S = 10.0
        private const val ARRIVAL = 1.0
        private const val PHOTO_LEAD = 0.5
        private const val BRAKE = 1.0
        private const val WRONG_WAY_S = 2.0
        private const val STALL_S = 15.0

        fun angle(d: Double) = ((d + 180) % 360 + 360) % 360 - 180

        /** Converte norte/leste para frente/direita do drone, que é como o Virtual Stick recebe. */
        fun toBody(c: PilotCommand, headingDeg: Double): Pair<Double, Double> {
            val h = headingDeg * PI / 180
            return (c.vNorth * cos(h) + c.vEast * sin(h)) to (-c.vNorth * sin(h) + c.vEast * cos(h))
        }
    }
}
