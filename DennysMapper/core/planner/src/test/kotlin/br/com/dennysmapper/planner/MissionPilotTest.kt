package br.com.dennysmapper.planner

import br.com.dennysmapper.geo.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*
import kotlin.random.Random

class MissionPilotTest {
    private val f = LocalFrame(GeoPoint(-15.8, -47.9))
    private fun poly(vararg v: Pair<Int, Int>) = GeoPolygon(v.map { f.toGeo(Vec2(it.first.toDouble(), it.second.toDouble())) })
    private val rect = poly(0 to 0, 200 to 0, 200 to 150, 0 to 150)
    private val u = poly(0 to 0, 300 to 0, 300 to 300, 210 to 300, 210 to 90, 90 to 90, 90 to 300, 0 to 300)

    /** Drone simulado: responde com atraso, sofre vento e lê posição com erro. Recebe o comando em frente/direita, como o real. */
    private class Drone(var p: Vec2, var h: Double, var heading: Double, val r: Random, val wind: Vec2 = Vec2(0.0, 0.0), val noise: Double = 0.0, val swapAxes: Boolean = false) {
        var v = Vec2(0.0, 0.0); var vz = 0.0; var bias = Vec2(0.0, 0.0)
        fun move(c: PilotCommand, dt: Double) {
            val (fw, rt) = MissionPilot.toBody(c, heading).let { if (swapAxes) it.second to it.first else it }
            val a = heading * PI / 180
            val want = Vec2(fw * sin(a) + rt * cos(a), fw * cos(a) - rt * sin(a)) + wind * 0.15
            v += (want - v) * (dt / 0.6).coerceAtMost(1.0)
            vz += (c.vUp - vz) * (dt / 0.5)
            p += v * dt; h += vz * dt; heading = (heading + c.yawRateDeg * dt + 360) % 360
            bias = bias * 0.98 + Vec2(r.nextDouble(-1.0, 1.0), r.nextDouble(-1.0, 1.0)) * (noise * 0.2)
        }
    }

    private class Flight(val steps: List<Pair<Vec2, PilotStep>>, val drone: Drone, val pilot: MissionPilot, val headings: List<Double>) {
        val last get() = steps.last().second
        val photos get() = steps.filter { it.second.photo }.map { it.first }
    }

    private fun fly(plan: SurveyPlan, params: SurveyParams, d: Drone, block: FlightBlock = plan.blocks[0], stopAtPhoto: Int = Int.MAX_VALUE, slow: Boolean = false, maxS: Double = 4000.0): Flight {
        val pilot = MissionPilot(block, params.heightM, params.speedMs, plan.geometry.photoSpacingM)
        val log = ArrayList<Pair<Vec2, PilotStep>>(); val headings = ArrayList<Double>()
        val dt = 0.1
        var t = 0.0
        var seen = d.p; var seenV = d.v; var tick = 0
        while (t < maxS) {
            // Telemetria lenta, como no Mini 3: posição 5 vezes e velocidade 1 vez por segundo.
            if (!slow || tick % 2 == 0) seen = d.p + d.bias
            if (!slow || tick % 10 == 0) seenV = d.v
            tick++
            val s = pilot.step(PilotInput(f.toGeo(seen), d.h, d.heading, seenV.y, seenV.x, dt))
            log += d.p to s
            headings += d.heading
            assertTrue(abs(s.command.vUp) <= 3.0 && hypot(s.command.vNorth, s.command.vEast) <= params.speedMs + 2.1 && abs(s.command.yawRateDeg) <= 40.0)
            if (log.count { it.second.photo } >= stopAtPhoto) break
            if (s.phase == PilotPhase.DONE || s.phase == PilotPhase.FAULT) break
            d.move(s.command, dt); t += dt
        }
        return Flight(log, d, pilot, headings)
    }

    private fun distanceOutside(g: GeoPolygon, q: Vec2): Double {
        val r = g.outer.map(f::toLocal); var inside = false; var d = Double.MAX_VALUE
        for (k in r.indices) {
            val a = r[k]; val c = r[(k + 1) % r.size]
            if ((a.y > q.y) != (c.y > q.y) && q.x < (c.x - a.x) * (q.y - a.y) / (c.y - a.y) + a.x) inside = !inside
            val e = c - a; val t = ((q - a).dot(e) / e.dot(e)).coerceIn(0.0, 1.0); d = min(d, q.distanceTo(a + e * t))
        }
        return if (inside) 0.0 else d
    }

    @Test fun giraPeloLadoMaisCurto() {
        val params = SurveyParams(heightM = 50.0, speedMs = 6.0)
        val plan = SurveyPlanner.plan(rect, params)
        val goal = f.toLocal(plan.blocks[0].waypoints[0].point)
        val p = Vec2(goal.x - 60, goal.y - 60) // o início fica a 45° do norte
        for ((heading, side) in listOf(315.0 to 1, 135.0 to -1, 0.0 to 1, 90.0 to -1)) {
            val run = fly(plan, params, Drone(p, 50.0, heading, Random(1)), maxS = 12.0)
            val rates = run.steps.map { it.second.command.yawRateDeg }.takeWhile { true }.filter { abs(it) > 5 }
            assertTrue("proa $heading", rates.isNotEmpty() && rates.all { it * side > 0 })
        }
        // Com a bússola oscilando em volta de meia-volta, não muda de lado.
        val t = Turner(); val first = t.turn(180.0, 1.0)
        repeat(50) { assertTrue(t.turn(180.0, if (it % 2 == 0) 359.0 else 1.0) * first > 0) }
    }

    @Test fun completaAMissaoESemSairDaArea() {
        for (area in listOf(rect, u)) for (az in listOf(null, 33.0)) {
            val params = SurveyParams(heightM = 60.0, speedMs = 6.0, azimuthDeg = az, marginM = 5.0)
            val plan = SurveyPlanner.plan(area, params)
            val run = fly(plan, params, Drone(Vec2(-40.0, -30.0), 5.0, 200.0, Random(1)))
            assertEquals(run.last.fault ?: "", PilotPhase.DONE, run.last.phase)
            assertEquals(plan.blocks[0].photos.size, run.photos.size)
            // Cada foto saiu a menos de 2,5 m do lugar planejado.
            run.photos.zip(plan.blocks[0].photos.map(f::toLocal)).forEach { (a, b) -> assertTrue("${a.distanceTo(b)}", a.distanceTo(b) < 2.5) }
            val first = run.steps.indexOfFirst { it.second.target > 0 }
            run.steps.drop(first).forEach { (q, _) -> assertEquals(0.0, distanceOutside(area, q), 1e-9) }
        }
    }

    @Test fun voaSempreDeFrente() {
        for (area in listOf(rect, u)) for (az in listOf(0.0, 33.0, 140.0)) {
            val params = SurveyParams(heightM = 60.0, speedMs = 6.0, azimuthDeg = az); val plan = SurveyPlanner.plan(area, params)
            val run = fly(plan, params, Drone(Vec2(-40.0, -30.0), 5.0, 200.0, Random(1)))
            assertEquals(PilotPhase.DONE, run.last.phase)
            var moving = 0
            run.steps.zip(run.headings).forEach { (s, h) ->
                val c = s.second.command
                if (s.second.phase == PilotPhase.FLY && hypot(c.vNorth, c.vEast) > 3) {
                    moving++
                    assertTrue("andando de lado ou de ré", abs(MissionPilot.angle(atan2(c.vEast, c.vNorth) * 180 / PI - h)) < 30)
                }
            }
            assertTrue(moving > 100)
        }
    }

    @Test fun sobeAntesDeAndar() {
        val params = SurveyParams(heightM = 80.0); val plan = SurveyPlanner.plan(rect, params)
        val run = fly(plan, params, Drone(Vec2(-100.0, 0.0), 3.0, 0.0, Random(1)))
        run.steps.filter { it.second.phase == PilotPhase.CLIMB }.forEach { (_, s) -> assertEquals(0.0, hypot(s.command.vNorth, s.command.vEast), 0.0) }
        assertTrue(abs(run.drone.h - 80) < 1.5)
    }

    @Test fun ventoEErroDeGpsEmMuitosVoos() {
        val r = Random(7)
        repeat(150) { n ->
            val params = SurveyParams(heightM = r.nextDouble(30.0, 110.0), speedMs = r.nextDouble(3.0, 10.0), azimuthDeg = r.nextDouble(0.0, 360.0), marginM = 6.0, reverse = r.nextBoolean())
            val plan = SurveyPlanner.plan(if (n % 2 == 0) rect else u, params)
            val a = r.nextDouble(0.0, 2 * PI); val w = r.nextDouble(0.0, 8.0)
            val run = fly(plan, params, Drone(Vec2(r.nextDouble(-80.0, 280.0), r.nextDouble(-80.0, 300.0)), 4.0, r.nextDouble(0.0, 360.0), r, Vec2(cos(a) * w, sin(a) * w), noise = 1.0), slow = n % 3 != 0)
            assertEquals("voo $n: ${run.last.fault}", PilotPhase.DONE, run.last.phase)
            assertEquals("voo $n", plan.blocks[0].photos.size, run.photos.size)
            val first = run.steps.indexOfFirst { it.second.target > 0 }
            run.steps.drop(first).forEach { (q, _) -> assertTrue("voo $n saiu ${distanceOutside(if (n % 2 == 0) rect else u, q)} m", distanceOutside(if (n % 2 == 0) rect else u, q) < 1.0) }
        }
    }

    @Test fun eixoTrocadoInterrompeEmPoucosMetros() {
        for (az in 0 until 360 step 15) {
            val params = SurveyParams(heightM = 50.0, azimuthDeg = az.toDouble()); val plan = SurveyPlanner.plan(rect, params)
            val d = Drone(Vec2(-60.0, -60.0), 50.0, plan.azimuthDeg, Random(1), swapAxes = true)
            val p0 = d.p
            val run = fly(plan, params, d)
            assertEquals(PilotPhase.FAULT, run.last.phase)
            assertEquals(PilotCommand.HOVER, run.last.command)
            assertTrue("andou ${d.p.distanceTo(p0)} m", d.p.distanceTo(p0) < 9)
        }
    }

    @Test fun dronePresoInterrompe() {
        val params = SurveyParams(heightM = 50.0); val plan = SurveyPlanner.plan(rect, params)
        val pilot = MissionPilot(plan.blocks[0], 50.0, 6.0, 20.0)
        var s = PilotStep(PilotCommand.HOVER, PilotPhase.CLIMB)
        var t = 0.0
        while (s.phase != PilotPhase.FAULT && t < 60) { s = pilot.step(PilotInput(f.toGeo(Vec2(-50.0, 0.0)), 50.0, plan.azimuthDeg, 0.0, 0.0, 0.1)); t += 0.1 }
        assertEquals(PilotPhase.FAULT, s.phase); assertTrue(t < 20)
        // Depois de interromper, nunca volta a comandar.
        assertEquals(PilotCommand.HOVER, pilot.step(PilotInput(f.toGeo(Vec2(0.0, 0.0)), 10.0, 0.0, 0.0, 0.0, 0.1)).command)
    }

    /** Interrompe em cada foto possível, troca a bateria e continua: nada pode faltar nem repetir demais. */
    @Test fun continuaDeOndeParou() {
        val params = SurveyParams(heightM = 60.0, speedMs = 6.0, azimuthDeg = 33.0); val plan = SurveyPlanner.plan(u, params)
        val all = plan.blocks[0].photos.map(f::toLocal)
        for (stop in 1..all.size step 3) {
            val first = fly(plan, params, Drone(Vec2(-20.0, -20.0), 3.0, 0.0, Random(1)), stopAtPhoto = stop)
            val rest = SurveyPlanner.summarize(u, params, plan.azimuthDeg, plan.lineSpacingM, listOf(first.pilot.remainder()))
            val second = if (rest.blocks.isEmpty()) emptyList() else fly(rest, params, Drone(Vec2(-20.0, -20.0), 0.5, 90.0, Random(2))).also { assertEquals(PilotPhase.DONE, it.last.phase) }.photos
            val shots = first.photos + second
            val spacing = plan.geometry.photoSpacingM
            all.forEach { p -> assertTrue("parou em $stop", shots.minOf { it.distanceTo(p) } < spacing / 2 + 2.5) }
            assertTrue("$stop: ${shots.size} de ${all.size}", shots.size <= all.size + 2)
        }
    }

    /** Muda a direção no meio: só o que falta é replanejado, sem deixar buraco. */
    @Test fun mudaADirecaoSoDoQueFalta() {
        val r = Random(5)
        for (area in listOf(rect, u)) repeat(60) {
            val params = SurveyParams(heightM = 50.0, speedMs = 6.0, azimuthDeg = r.nextDouble(0.0, 180.0)); val plan = SurveyPlanner.plan(area, params)
            val run = fly(plan, params, Drone(Vec2(0.0, 0.0), 50.0, plan.azimuthDeg, Random(1)), stopAtPhoto = r.nextInt(2, plan.blocks[0].photos.size - 4))
            val half = plan.lineSpacingM / 2
            val done = run.pilot.flown().map { Strip(it.first, it.second, half) }
            val next = params.copy(azimuthDeg = r.nextDouble(0.0, 180.0))
            val rest = try { SurveyPlanner.plan(area, next, done) } catch (e: PlanningException) { null }
            val full = SurveyPlanner.plan(area, next)
            val lines = rest?.blocks.orEmpty().flatMap { b -> b.waypoints.zipWithNext().filter { it.first.kind == WaypointKind.LINE_START && it.second.kind == WaypointKind.LINE_END }.map { f.toLocal(it.first.point) to f.toLocal(it.second.point) } }
            val old = done.map { f.toLocal(it.a) to f.toLocal(it.b) }
            // Todo ponto das linhas da missão inteira está perto de uma linha antiga ou de uma nova.
            full.blocks[0].photos.map(f::toLocal).forEach { p ->
                val d = (lines + old).minOf { distPointSeg(p, it.first, it.second) }
                assertTrue("a $d m, faixa ${half * 2}", d < half * 1.6 + 1)
            }
            rest?.let { assertTrue(it.distanceM < full.distanceM * 1.35) }
        }
    }

    @Test fun naoSobraNadaDepoisDeTudoPronto() {
        val params = SurveyParams(heightM = 50.0); val plan = SurveyPlanner.plan(rect, params)
        val run = fly(plan, params, Drone(Vec2(0.0, 0.0), 50.0, plan.azimuthDeg, Random(1)))
        assertTrue(run.pilot.remainder().isEmpty())
        val done = run.pilot.flown().map { Strip(it.first, it.second, plan.lineSpacingM / 2) }
        assertEquals(plan.lineCount, done.size)
        try { SurveyPlanner.plan(rect, params, done); fail("ainda sobrou rota") } catch (e: PlanningException) { assertTrue(e.message!!.contains("Não falta nada")) }
    }

    @Test fun conversaoParaOsEixosDoDrone() {
        fun near(e: Pair<Double, Double>, a: Pair<Double, Double>) { assertEquals(e.first, a.first, 1e-9); assertEquals(e.second, a.second, 1e-9) }
        near(5.0 to 0.0, MissionPilot.toBody(PilotCommand(5.0, 0.0), 0.0))   // norte, olhando para o norte: frente
        near(0.0 to 5.0, MissionPilot.toBody(PilotCommand(0.0, 5.0), 0.0))   // leste, olhando para o norte: direita
        near(5.0 to 0.0, MissionPilot.toBody(PilotCommand(0.0, 5.0), 90.0))  // leste, olhando para o leste: frente
        near(0.0 to -5.0, MissionPilot.toBody(PilotCommand(5.0, 0.0), 90.0)) // norte, olhando para o leste: esquerda
    }
}
