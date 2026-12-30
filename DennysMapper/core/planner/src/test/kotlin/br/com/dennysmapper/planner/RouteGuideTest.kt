package br.com.dennysmapper.planner

import br.com.dennysmapper.geo.*
import org.junit.Assert.*
import org.junit.Test

class RouteGuideTest {
    private val f = LocalFrame(GeoPoint(-15.8, -47.9))
    private fun g(x: Double, y: Double) = f.toGeo(Vec2(x, y))

    @Test fun percorreARotaEmOrdem() {
        val r = RouteGuide(listOf(g(0.0, 0.0), g(0.0, 100.0), g(50.0, 100.0)))
        val a = r.update(g(0.0, -30.0))
        assertEquals(0, a.nextIndex); assertEquals(30.0, a.distanceM, 0.01); assertEquals(null, a.offsetM)
        val b = r.update(g(1.0, 1.0))
        assertEquals(1, b.nextIndex)
        val c = r.update(g(10.0, 40.0)) // rumo norte, drone 10 m a leste
        assertEquals(10.0, c.offsetM!!, 0.01); assertEquals(350.54, c.bearingDeg, 0.1)
        assertEquals(1, r.update(g(48.0, 98.0)).nextIndex) // não pula pontos
        assertEquals(2, r.update(g(0.0, 99.0)).nextIndex)
        assertTrue(r.update(g(50.0, 100.0)).finished)
    }
}
