package br.com.dennysmapper.planner

import br.com.dennysmapper.geo.*
import org.junit.Assert.*
import org.junit.Test

class CoverageTest {
    private val f = LocalFrame(GeoPoint(-15.8, -47.9))
    private val cam = CameraProfile.MINI3_12MP
    private fun poly(vararg v: Pair<Int, Int>) = GeoPolygon(v.map { f.toGeo(Vec2(it.first.toDouble(), it.second.toDouble())) })
    private val rect = poly(0 to 0, 600 to 0, 600 to 300, 0 to 300)
    private fun d(a: Vec2, b: Vec2) = a.distanceTo(b)

    @Test fun enquadramentoVerticalBateComAFotogrametria() {
        val g = Photogrammetry.compute(cam, 100.0, 0.7, 0.7)
        for (az in listOf(0.0, 37.0, 90.0, 215.0)) {
            val q = Footprint.corners(Vec2(5.0, 9.0), cam, 100.0, az)!!
            assertEquals(g.footprintAcrossM, d(q[0], q[1]), 1e-9)
            assertEquals(g.footprintAlongM, d(q[1], q[2]), 1e-9)
            assertEquals(5.0, q.sumOf { it.x } / 4, 1e-9); assertEquals(9.0, q.sumOf { it.y } / 4, 1e-9)
        }
        // Voando para o norte, o lado largo fica leste-oeste.
        val n = Footprint.corners(Vec2(0.0, 0.0), cam, 100.0, 0.0)!!
        assertEquals(g.footprintAcrossM, n.maxOf { it.x } - n.minOf { it.x }, 1e-9)
    }

    @Test fun gimbalInclinadoOlhaParaFrente() {
        val q = Footprint.corners(Vec2(0.0, 0.0), cam, 100.0, 0.0, -60.0)!!
        assertEquals(0.0, q.sumOf { it.x }, 1e-9)
        assertTrue(q.all { it.y > 0 })
        assertTrue("longe é mais largo", d(q[2], q[3]) > d(q[0], q[1]))
        assertEquals(null, Footprint.corners(Vec2(0.0, 0.0), cam, 100.0, 0.0, -10.0))
    }

    @Test fun missaoNormalCobreTudo() {
        val p = SurveyPlanner.plan(rect, SurveyParams())
        val r = Coverage.analyze(rect, p, cam, 100.0)
        assertEquals(p.photoCount, r.footprints.size)
        assertEquals(1.0, r.covered, 1e-9)
        assertTrue("${r.reconstructable}", r.reconstructable > 0.98)
    }

    @Test fun margemGrandeDeixaFaltaEEhApontada() {
        val p = SurveyPlanner.plan(rect, SurveyParams(heightM = 40.0, marginM = 60.0))
        val r = Coverage.analyze(rect, p, cam, 40.0)
        assertTrue(r.covered < 0.95)
        assertTrue(r.weakCells.isNotEmpty() && r.weakCells.any { it.photos == 0 })
        // O apontamento bate com a fração informada.
        assertEquals(1 - r.reconstructable, r.weakHa / 18.0, 0.01)
    }

    @Test fun furoNaoContaComoFalha() {
        val holed = GeoPolygon(rect.outer, listOf(poly(200 to 100, 400 to 100, 400 to 200, 200 to 200).outer))
        val p = SurveyPlanner.plan(holed, SurveyParams(heightM = 40.0))
        val r = Coverage.analyze(holed, p, cam, 40.0)
        assertTrue(r.weakCells.none { c -> val v = f.toLocal(c.corners[0]); v.x > 210 && v.x < 380 && v.y > 110 && v.y < 180 })
    }

    @Test fun autonomia() {
        // 25 min com 30% de reserva = 1050 s; menos 90 s e 2 x 200 m a 8 m/s (50 s) = 910 s úteis.
        val a = Autonomy.estimate(AutonomyInput(2640.0, 600, 8.0))
        assertEquals(910.0, a.usefulPerBatteryS, 1e-9)
        assertEquals(3, a.batteries); assertTrue(a.enough)
        assertTrue(!Autonomy.estimate(AutonomyInput(2640.0, 600, 8.0, batteriesAvailable = 2)).enough)
        assertEquals(5, Autonomy.estimate(AutonomyInput(2640.0, 600, 8.0, secondsPerPhoto = 3.0)).batteries)
        assertEquals(null, Autonomy.estimate(AutonomyInput(600.0, 10, 8.0, ferryM = 5000.0)).batteries)
    }
}
