package br.com.dennysmapper.geo

import org.junit.Assert.*
import org.junit.Test

/** Valores de referência calculados com PROJ (pyproj). */
class GeoTest {
    @Test fun utmConfereComProj() {
        val v = Crs.utm(24, true).fromWgs84(GeoPoint(-3.7319, -38.5267))
        assertEquals(552556.1045, v.x, 0.001)
        assertEquals(9587492.9392, v.y, 0.001)
        val s = Crs.fromEpsg(31982).fromWgs84(GeoPoint(-23.4, -52.1))
        assertEquals(387600.4637, s.x, 0.001)
        assertEquals(7411770.6875, s.y, 0.001)
    }

    @Test fun utmIdaEVolta() {
        for (lat in -80..80 step 7) for (dx in listOf(-3.0, -1.2, 0.0, 2.9)) {
            val p = GeoPoint(lat.toDouble(), -51 + dx)
            val c = Crs.utm(22, lat < 0)
            val q = c.fromWgs84(p).let { c.toWgs84(it.x, it.y) }
            assertEquals(p.lat, q.lat, 1e-9); assertEquals(p.lon, q.lon, 1e-9)
        }
    }

    private fun square(s: Double, w: Double, d: Double) = listOf(GeoPoint(s, w), GeoPoint(s, w + d), GeoPoint(s + d, w + d), GeoPoint(s + d, w))

    @Test fun areaEPerimetroConferemComElipsoide() {
        val p = GeoPolygon(square(-15.80, -47.90, 0.02))
        assertEquals(4742538.6328, Measure.areaM2(p), 4742538.6328 * 1e-5)
        assertEquals(8712.0802, Measure.perimeterM(p), 8712.0802 * 1e-5)
    }

    @Test fun furoEhDescontado() {
        val o = square(-15.80, -47.90, 0.02); val h = square(-15.795, -47.895, 0.005)
        assertEquals(Measure.areaM2(GeoPolygon(o)) - Measure.areaM2(GeoPolygon(h)), Measure.areaM2(GeoPolygon(o, listOf(h))), 0.5)
    }

    @Test fun datumAntigoEhRecusado() {
        try {
            Crs.fromWkt("GEOGCS[\"SAD69\",DATUM[\"South_American_Datum_1969\",SPHEROID[\"GRS_1967\",6378160,298.25]],PRIMEM[\"Greenwich\",0],UNIT[\"degree\",0.0174532925199433]]")
            fail("SAD69 deveria ser recusado")
        } catch (e: UnsupportedCrsException) { assertTrue(e.message!!.contains("South_American")) }
    }
}
