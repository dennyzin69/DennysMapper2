package br.com.dennysmapper.app

import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.GeoPolygon
import org.junit.Assert.*
import org.junit.Test

class CodecTest {
    private val ring = listOf(GeoPoint(-15.8, -47.9), GeoPoint(-15.8, -47.89), GeoPoint(-15.79, -47.89), GeoPoint(-15.79, -47.9))
    private val hole = listOf(GeoPoint(-15.796, -47.896), GeoPoint(-15.794, -47.896), GeoPoint(-15.794, -47.894))
    private val area = Area("Talhão 7", GeoPolygon(ring, listOf(hole)), "João", "Água Boa", AREA_COLORS[2])

    @Test fun areasSobrevivemAoArquivo() {
        val r = Codec.decodeAreas(Codec.encodeAreas(listOf(area, area.copy(id = "b", name = "2"))))
        assertEquals(2, r.size)
        assertEquals(area.copy(polygon = r[0].polygon), r[0])
        assertEquals(ring.toSet(), r[0].polygon.outer.toSet())
        assertEquals(hole.toSet(), r[0].polygon.holes[0].toSet())
        assertEquals(0, Codec.decodeAreas(Codec.encodeAreas(emptyList())).size)
    }

    @Test fun missaoGuardaTodosOsParametros() {
        val m = Mission("x", "Voo 1", 1798557815000, area, Form("80,5", "6", "80", "75", "10", "35", raw = true, reverse = true, gimbal = "-70", batteries = "5"))
        val r = Codec.decodeMissions(Codec.encodeMissions(listOf(m)))[0]
        assertEquals(m.copy(area = r.area), r)
        assertEquals(80.5, r.form.toParams().heightM, 1e-9)
    }

    @Test fun missaoDeVersaoAntigaAindaAbre() {
        val old = String(Codec.encodeMissions(listOf(Mission("x", "Voo 1", 1L, area, Form()))))
            .replace(Regex(",\"(gimbal|autonomia|reserva|deslocamento|parada_foto|baterias)\":\"[^\"]*\""), "")
        assertTrue(!old.contains("autonomia"))
        assertEquals(Form(), Codec.decodeMissions(old.toByteArray())[0].form)
    }
}
