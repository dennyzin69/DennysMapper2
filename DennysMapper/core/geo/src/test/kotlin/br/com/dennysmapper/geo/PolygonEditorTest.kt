package br.com.dennysmapper.geo

import org.junit.Assert.*
import org.junit.Test

class PolygonEditorTest {
    private fun p(x: Int, y: Int) = GeoPoint(-15.8 + y * 1e-5, -47.9 + x * 1e-5)
    private fun draw(vararg v: Pair<Int, Int>) = v.fold(PolygonEditor()) { e, q -> e.add(p(q.first, q.second)) }
    private val square = draw(0 to 0, 100 to 0, 100 to 100, 0 to 100).close()

    @Test fun desenhaFechaEMede() {
        val poly = square.toPolygon()
        assertEquals(4, poly.outer.size)
        assertEquals(1.185, Measure.hectares(poly), 0.01)
        val c = Measure.centroid(poly)
        assertEquals(p(50, 50).lat, c.lat, 1e-9); assertEquals(p(50, 50).lon, c.lon, 1e-9)
        assertEquals(p(0, 0) to p(100, 100), Measure.boundingBox(poly.outer))
    }

    @Test fun desfazERefaz() {
        var e = square
        val states = arrayListOf(e.draft)
        while (e.canUndo) { e = e.undo(); states += e.draft }
        assertEquals(Draft(), e.draft)
        for (s in states.reversed().drop(1)) { e = e.redo(); assertEquals(s, e.draft) }
        assertTrue(!e.canRedo)
        assertTrue(!square.undo().add(p(5, 5)).canRedo)
    }

    @Test fun arrasteDesfazDeUmaVez() {
        val e = square.move(0, 2, p(110, 110)).move(0, 2, p(120, 120), record = false).move(0, 2, p(130, 130), record = false)
        assertEquals(p(130, 130), e.draft.rings[0][2])
        assertEquals(square.draft, e.undo().draft)
    }

    @Test fun insereEExcluiVertice() {
        assertEquals(8, square.draft.handles.size)
        val m = square.draft.handles.last { it.isMidpoint } // entre o último e o primeiro
        val e = square.insert(m.ring, m.index, p(-20, 50))
        assertEquals(p(-20, 50), e.draft.rings[0][4])
        assertEquals(square.draft.rings, e.delete(0, 4).draft.rings)
        val tri = square.delete(0, 0)
        assertEquals(3, tri.delete(0, 0).draft.rings[0].size) // nunca menos de 3
    }

    @Test fun furo() {
        val open = square.startHole()
        assertEquals(1, open.toPolygon().rings.size) // furo vazio é ignorado
        val h = listOf(p(40, 40), p(60, 40), p(60, 60), p(40, 60)).fold(open) { e, q -> e.add(q) }.close()
        assertEquals(2, h.toPolygon().rings.size)
        assertTrue(Measure.areaM2(h.toPolygon()) < Measure.areaM2(square.toPolygon()))
        val out = listOf(p(200, 40), p(220, 40), p(220, 60)).fold(open) { e, q -> e.add(q) }.close()
        rejects(out, "dentro")
        assertEquals(h, PolygonEditor(h.draft).let { h })
        assertEquals(h.draft, PolygonEditor.of(h.toPolygon()).draft)
    }

    @Test fun recusaCruzadoEIncompleto() {
        rejects(draw(0 to 0, 100 to 100, 100 to 0, 0 to 100).close(), "cruzam")
        rejects(draw(0 to 0, 100 to 100), "3 pontos")
    }

    private fun rejects(e: PolygonEditor, text: String) {
        try { e.toPolygon() } catch (x: IllegalArgumentException) { assertTrue("${x.message}", x.message!!.contains(text)); return }
        fail("deveria recusar")
    }
}
