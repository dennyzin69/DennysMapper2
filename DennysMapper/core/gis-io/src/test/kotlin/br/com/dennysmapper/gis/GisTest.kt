package br.com.dennysmapper.gis

import br.com.dennysmapper.geo.Crs
import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.GeoPolygon
import org.junit.Assert.*
import org.junit.Test

class GisTest {
    private fun sq(s: Double, w: Double, d: Double) = listOf(GeoPoint(s, w), GeoPoint(s, w + d), GeoPoint(s + d, w + d), GeoPoint(s + d, w))
    private val field = Feature(Geometry.Polygon(GeoPolygon(sq(-15.8, -47.9, 0.02), listOf(sq(-15.795, -47.895, 0.005)))), "Talhão São João & <1>",
        mapOf("cultura" to "Café", "area_ha" to 475.25, "plantas" to 1200L, "irrigado" to true))
    private val two = Feature(Geometry.Multi(listOf(Geometry.Polygon(GeoPolygon(sq(-15.7, -47.9, 0.01))), Geometry.Polygon(GeoPolygon(sq(-15.6, -47.9, 0.01))))), "Dupla", emptyMap())
    private val road = Feature(Geometry.Line(listOf(GeoPoint(-15.8, -47.9, 100.0), GeoPoint(-15.81, -47.91, 101.5))), "Estrada")
    private val gate = Feature(Geometry.Point(GeoPoint(-15.8, -47.9)), "Porteira", mapOf("descricao_longa" to "x"))

    private fun trip(fmt: GisFormat, vararg f: Feature) = Gis.read(fmt, Gis.write(fmt, f.toList(), "Fazenda Água Boa").bytes.inputStream()).features
    private fun assertPoly(a: GeoPolygon, b: GeoPolygon) {
        assertEquals(a.rings.size, b.rings.size)
        a.rings.zip(b.rings).forEach { (x, y) -> assertEquals(x.map { it.lat to it.lon }.toSet(), y.map { it.lat to it.lon }.toSet()); assertEquals(x.size, y.size) }
    }

    @Test fun idaEVoltaPreservaGeometriaENome() {
        for (fmt in listOf(GisFormat.KML, GisFormat.KMZ, GisFormat.GEOJSON, GisFormat.SHP_ZIP)) {
            val r = trip(fmt, field, two, road, gate).associateBy { it.name }
            assertEquals("$fmt", 4, r.size)
            assertPoly((field.geometry as Geometry.Polygon).polygon, (r.getValue(field.name).geometry as Geometry.Polygon).polygon)
            assertEquals(2, r.getValue("Dupla").geometry.flatten().size)
            assertEquals(road.geometry, r.getValue("Estrada").geometry)
            assertEquals(gate.geometry, r.getValue("Porteira").geometry)
            assertEquals("Café", r.getValue(field.name).properties["cultura"])
        }
    }

    @Test fun tiposDosAtributos() {
        assertEquals(field.properties, trip(GisFormat.GEOJSON, field)[0].properties)
        assertEquals(field.properties, trip(GisFormat.SHP_ZIP, field)[0].properties)
    }

    @Test fun gpxAvisaOQuePerde() {
        val e = Gis.write(GisFormat.GPX, listOf(field, road, gate), "x")
        assertTrue(e.warnings.any { it.contains("polígonos") })
        val r = Gis.read(GisFormat.GPX, e.bytes.inputStream()).features
        assertEquals(road.geometry, r.first { it.name == "Estrada" }.geometry)
        assertEquals(gate.geometry, r.first { it.name == "Porteira" }.geometry)
    }

    @Test fun shpSemPrjEhRecusado() = rejects(GisFormat.SHP_ZIP, zip(unzip(Gis.write(GisFormat.SHP_ZIP, listOf(field), "a").bytes) { !it.endsWith("prj") }), ".prj")
    @Test fun xmlComDtdEhRecusado() = rejects(GisFormat.KML, "<!DOCTYPE k [<!ENTITY a \"b\">]><kml/>".toByteArray(), "DTD")
    @Test fun arquivosCorrompidosDaoErroClaro() {
        for (f in GisFormat.values()) rejects(f, byteArrayOf(1, 2, 3), "")
        val ok = unzip(Gis.write(GisFormat.SHP_ZIP, listOf(field), "a").bytes) { true }
        rejects(GisFormat.SHP_ZIP, zip(ok.mapValues { (k, v) -> if (k.endsWith("shp")) v.copyOf(v.size - 9) else v }), "truncado")
    }

    @Test fun nomesRepetidosNoDbf() {
        val f = gate.copy(properties = mapOf("produtividade_2024" to 1L, "produtividade_2025" to 2L))
        val e = Gis.write(GisFormat.SHP_ZIP, listOf(f), "a")
        assertEquals(2, e.warnings.size)
        assertEquals(setOf<Any?>(1L, 2L), Gis.read(GisFormat.SHP_ZIP, e.bytes.inputStream()).features[0].properties.values.toSet())
    }

    @Test fun geojsonComCrsAntigo() {
        val u = Crs.utm(23, true, true).fromWgs84(GeoPoint(-15.8, -47.9))
        val j = """{"type":"FeatureCollection","crs":{"type":"name","properties":{"name":"urn:ogc:def:crs:EPSG::31983"}},"features":[{"type":"Feature","properties":null,"geometry":{"type":"Point","coordinates":[${u.x},${u.y}]}}]}"""
        val p = (Gis.read(GisFormat.GEOJSON, j.byteInputStream()).features[0].geometry as Geometry.Point).p
        assertEquals(-15.8, p.lat, 1e-9); assertEquals(-47.9, p.lon, 1e-9)
    }

    private fun rejects(f: GisFormat, b: ByteArray, text: String) {
        try { Gis.read(f, b.inputStream()) } catch (e: GisFormatException) { assertTrue("${e.message}", e.message!!.contains(text)); return }
        fail("$f deveria ser recusado")
    }
}
