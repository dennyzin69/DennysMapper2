package br.com.dennysmapper.planner

import br.com.dennysmapper.geo.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*
import kotlin.random.Random

class PlannerTest {
    private val f = LocalFrame(GeoPoint(-15.8, -47.9))
    private fun poly(vararg v: Pair<Int, Int>) = GeoPolygon(v.map { f.toGeo(Vec2(it.first.toDouble(), it.second.toDouble())) })
    private val rect = poly(0 to 0, 600 to 0, 600 to 300, 0 to 300)

    @Test fun fotogrametriaMini3A100m() {
        val g = Photogrammetry.compute(CameraProfile.MINI3_12MP, 100.0, 0.75, 0.70)
        assertEquals(3.571, g.gsdCm, 0.001)
        assertEquals(142.857, g.footprintAcrossM, 0.001)
        assertEquals(107.143, g.footprintAlongM, 0.001)
        assertEquals(26.786, g.photoSpacingM, 0.001)
        assertEquals(42.857, g.lineSpacingM, 0.001)
        assertEquals(13.393, g.maxSpeedMs, 0.001)
        assertEquals(100.0, Photogrammetry.heightForGsd(CameraProfile.MINI3_12MP, g.gsdCm), 1e-9)
    }

    @Test fun retanguloEscolheOLadoLongo() {
        val p = SurveyPlanner.plan(rect, SurveyParams())
        assertEquals(90.0, p.azimuthDeg, 0.01)
        assertEquals(18.0, p.areaHa, 0.001)
        assertEquals(7, p.lineCount) // (300 - 10) / 42,86 = 6,8
        assertTrue(p.lineSpacingM <= p.geometry.lineSpacingM + 1e-9)
        assertEquals(7 * 590.0 + 290.0 * 6 / 7, p.distanceM, 0.5)
        assertEquals(7 * 24, p.photoCount) // 590 / 26,79 -> 23 vãos
    }

    @Test fun inverterMantemARota() {
        val a = SurveyPlanner.plan(rect, SurveyParams()); val b = SurveyPlanner.plan(rect, SurveyParams(reverse = true))
        assertEquals(a.distanceM, b.distanceM, 1e-6)
        assertEquals(a.blocks[0].waypoints.map { it.point }, b.blocks[0].waypoints.map { it.point }.reversed())
        assertEquals(WaypointKind.LINE_START, b.blocks[0].waypoints[0].kind)
        assertEquals(a.blocks[0].photos.size, b.blocks[0].photos.size)
    }

    @Test fun pontoInicialEhRespeitado() {
        for (c in rect.outer) {
            val s = SurveyPlanner.plan(rect, SurveyParams(startNear = c)).blocks[0].waypoints[0].point
            assertTrue(Measure.distanceM(s, c) < 40)
        }
    }

    @Test fun areaEmUContornaPorDentro() {
        val u = poly(0 to 0, 500 to 0, 500 to 500, 350 to 500, 350 to 150, 150 to 150, 150 to 500, 0 to 500)
        for (az in listOf(0.0, 45.0, 90.0)) {
            val p = SurveyPlanner.plan(u, SurveyParams(azimuthDeg = az, marginM = 10.0))
            assertEquals(1, p.blocks.size)
            assertContained(u, p, 10.0)
        }
    }

    @Test fun partesIsoladasViramBlocos() {
        // Dois talhões ligados por um corredor de 10 m, estreito demais para a margem de 10 m.
        val h = poly(0 to 0, 200 to 0, 200 to 95, 400 to 95, 400 to 0, 600 to 0, 600 to 200, 400 to 200, 400 to 105, 200 to 105, 200 to 200, 0 to 200)
        val p = SurveyPlanner.plan(h, SurveyParams(marginM = 10.0))
        assertEquals(2, p.blocks.size)
        assertTrue(p.warnings.any { it.contains("2 blocos") })
        assertContained(h, p, 10.0)
    }

    @Test fun poligonosAleatoriosNuncaSaemDaArea() {
        val r = Random(42)
        var concave = 0
        repeat(300) {
            val n = r.nextInt(3, 14)
            val ring = (0 until n).map { i ->
                val a = 2 * PI * (i + r.nextDouble(0.0, 0.8)) / n; val d = r.nextDouble(80.0, 600.0)
                f.toGeo(Vec2(cos(a) * d, sin(a) * d))
            }
            // Todo anel estrelado em torno da origem com vãos < 180° contém a origem; o furo a envolve.
            val hole = if (n > 8 && r.nextBoolean()) listOf((0 until 5).map { i -> f.toGeo(Vec2(cos(i * 1.2566) * 15, sin(i * 1.2566) * 15)) }) else emptyList()
            val g = GeoPolygon(ring, hole)
            val m = r.nextDouble(0.0, 20.0)
            val p = try { SurveyPlanner.plan(g, SurveyParams(heightM = r.nextDouble(30.0, 120.0), azimuthDeg = if (r.nextBoolean()) r.nextDouble(0.0, 360.0) else null, marginM = m)) } catch (e: PlanningException) { return@repeat }
            if (p.blocks.any { b -> b.waypoints.any { it.kind == WaypointKind.TRANSIT } }) concave++
            assertContained(g, p, max(m, SurveyPlanner.MIN_MARGIN_M))
        }
        assertTrue("poucos casos com desvio interno: $concave", concave > 20)
    }

    @Test fun poligonoCruzadoEhRecusado() {
        try { SurveyPlanner.plan(poly(0 to 0, 200 to 200, 200 to 0, 0 to 200), SurveyParams()); fail() } catch (e: PlanningException) { assertTrue(e.message!!.contains("cruza")) }
    }

    @Test fun velocidadeAcimaDaCameraAvisa() {
        val p = SurveyPlanner.plan(rect, SurveyParams(heightM = 40.0, frontalOverlap = 0.8, speedMs = 8.0))
        assertTrue(p.warnings.first().contains("4,2 m/s"))
    }

    /** Verificação independente do planejador: amostra a rota a cada 2 m. */
    private fun assertContained(g: GeoPolygon, p: SurveyPlan, margin: Double) {
        val rings = g.rings.map { r -> r.map(f::toLocal) }
        for (b in p.blocks) b.waypoints.map { f.toLocal(it.point) }.zipWithNext { s, t ->
            val n = ceil(s.distanceTo(t) / 2).toInt().coerceAtLeast(1)
            for (i in 0..n) {
                val q = s + (t - s) * (i.toDouble() / n)
                var inside = false; var d = Double.MAX_VALUE
                for (r in rings) for (k in r.indices) {
                    val a = r[k]; val c = r[(k + 1) % r.size]
                    if ((a.y > q.y) != (c.y > q.y) && q.x < (c.x - a.x) * (q.y - a.y) / (c.y - a.y) + a.x) inside = !inside
                    val e = c - a; val u = ((q - a).dot(e) / e.dot(e)).coerceIn(0.0, 1.0)
                    d = min(d, q.distanceTo(a + e * u))
                }
                assertTrue("rota fora da área", inside)
                assertTrue("margem violada: $d < $margin", d >= margin - 0.01)
            }
        }
    }
}
