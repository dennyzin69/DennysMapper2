package br.com.dennysmapper.planner

import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.GeoPolygon
import br.com.dennysmapper.geo.LocalFrame
import br.com.dennysmapper.geo.Vec2
import kotlin.math.*

/** Enquadramento de uma foto no chão, supondo terreno plano. */
object Footprint {
    /**
     * Cantos (em metros) do enquadramento: raios da câmera cruzados com o chão.
     * [azimuthDeg] é a direção do nariz do drone e [gimbalPitchDeg] vai de -90 (para baixo) a 0 (horizonte).
     * null se algum canto da foto aponta para o horizonte ou acima dele.
     */
    fun corners(center: Vec2, camera: CameraProfile, heightM: Double, azimuthDeg: Double, gimbalPitchDeg: Double = -90.0): List<Vec2>? {
        require(heightM > 0) { "Altura deve ser positiva" }
        val tilt = (gimbalPitchDeg + 90) * PI / 180 // 0 = vertical
        val a = azimuthDeg * PI / 180
        val forward = Vec2(sin(a), cos(a))
        val right = Vec2(cos(a), -sin(a))
        val w = camera.sensorWidthMm / 2 / camera.focalMm
        val h = camera.sensorHeightMm / 2 / camera.focalMm
        return listOf(-w to -h, w to -h, w to h, -w to h).map { (x, y) ->
            val down = cos(tilt) - y * sin(tilt)
            if (down <= 0.05) return null
            center + right * (x / down * heightM) + forward * ((sin(tilt) + y * cos(tilt)) / down * heightM)
        }
    }
}

/** Quadrado da grade de análise com menos fotos que o necessário. */
data class CoverageCell(val corners: List<GeoPoint>, val photos: Int)

data class CoverageReport(
    /** Cantos de cada foto, na ordem do voo. */
    val footprints: List<List<GeoPoint>>,
    /** Fração da área vista em ao menos uma foto. */
    val covered: Double,
    /** Fração vista em ao menos [Coverage.MIN_VIEWS] fotos, o necessário para reconstruir em 3D com segurança. */
    val reconstructable: Double,
    val uncoveredHa: Double,
    val weakHa: Double,
    val weakCells: List<CoverageCell>,
    val cellM: Double,
)

/** Foto tirada: lugar, altura e direção do nariz do drone. */
data class PhotoShot(val point: GeoPoint, val heightM: Double, val azimuthDeg: Double)

/** Diferença entre o previsto e o que foi fotografado. */
data class CoverageGaps(val seen: Double, val expected: Double, val cells: List<CoverageCell>, val hectares: Double)

object Coverage {
    const val MIN_VIEWS = 3
    /** Trecho que o plano mostrava com folga: se ficou fraco, faltou foto. Evita acusar a borda por 1 m de GPS. */
    private const val SURE_VIEWS = 5

    fun compare(area: GeoPolygon, planned: List<PhotoShot>, real: List<PhotoShot>, camera: CameraProfile): CoverageGaps {
        val frame = LocalFrame.around(area.outer)
        val rings = area.rings.map { r -> r.map(frame::toLocal) }
        val x0 = rings[0].minOf { it.x }; val y0 = rings[0].minOf { it.y }
        val w = rings[0].maxOf { it.x } - x0; val h = rings[0].maxOf { it.y } - y0
        val cell = max(2.0, sqrt(w * h / MAX_CELLS))
        val nx = ceil(w / cell).toInt().coerceAtLeast(1); val ny = ceil(h / cell).toInt().coerceAtLeast(1)
        fun center(i: Int, j: Int) = Vec2(x0 + (i + 0.5) * cell, y0 + (j + 0.5) * cell)
        fun count(shots: List<PhotoShot>): IntArray {
            val views = IntArray(nx * ny)
            for (s in shots) {
                if (s.heightM <= 0) continue
                val q = Footprint.corners(frame.toLocal(s.point), camera, s.heightM, s.azimuthDeg) ?: continue
                val i0 = floor((q.minOf { it.x } - x0) / cell).toInt().coerceAtLeast(0); val i1 = floor((q.maxOf { it.x } - x0) / cell).toInt().coerceAtMost(nx - 1)
                val j0 = floor((q.minOf { it.y } - y0) / cell).toInt().coerceAtLeast(0); val j1 = floor((q.maxOf { it.y } - y0) / cell).toInt().coerceAtMost(ny - 1)
                for (j in j0..j1) for (i in i0..i1) if (inside(q, center(i, j))) views[j * nx + i]++
            }
            return views
        }
        val want = count(planned); val got = count(real)
        var total = 0; var seen = 0; var expected = 0
        val cells = ArrayList<CoverageCell>()
        for (j in 0 until ny) for (i in 0 until nx) {
            val c = center(i, j)
            if (!inside(rings[0], c) || rings.drop(1).any { inside(it, c) }) continue
            total++
            val a = want[j * nx + i]; val b = got[j * nx + i]
            if (a >= MIN_VIEWS) expected++
            if (b >= MIN_VIEWS) seen++
            if ((a >= SURE_VIEWS && b < MIN_VIEWS) || (a >= MIN_VIEWS && b == 0)) {
                val r = cell / 2
                cells += CoverageCell(listOf(Vec2(-r, -r), Vec2(r, -r), Vec2(r, r), Vec2(-r, r)).map { frame.toGeo(c + it) }, b)
            }
        }
        val t = max(total, 1).toDouble()
        return CoverageGaps(seen / t, expected / t, cells, cells.size * cell * cell / 10_000)
    }
    private const val MAX_CELLS = 40_000

    fun analyze(area: GeoPolygon, plan: SurveyPlan, camera: CameraProfile, heightM: Double, gimbalPitchDeg: Double = -90.0): CoverageReport {
        val frame = LocalFrame.around(area.outer)
        val rings = area.rings.map { r -> r.map(frame::toLocal) }
        val photos = plan.blocks.flatMap { it.photos }.map(frame::toLocal)
        val prints = photos.map { Footprint.corners(it, camera, heightM, plan.azimuthDeg, gimbalPitchDeg) ?: throw PlanningException("Com essa inclinação a foto mostra o horizonte: aproxime o gimbal de -90°") }

        val x0 = rings[0].minOf { it.x }; val y0 = rings[0].minOf { it.y }
        val w = rings[0].maxOf { it.x } - x0; val h = rings[0].maxOf { it.y } - y0
        val cell = max(2.0, sqrt(w * h / MAX_CELLS))
        val nx = ceil(w / cell).toInt().coerceAtLeast(1); val ny = ceil(h / cell).toInt().coerceAtLeast(1)
        val views = IntArray(nx * ny)
        fun center(i: Int, j: Int) = Vec2(x0 + (i + 0.5) * cell, y0 + (j + 0.5) * cell)

        for (q in prints) {
            val i0 = floor((q.minOf { it.x } - x0) / cell).toInt().coerceAtLeast(0); val i1 = floor((q.maxOf { it.x } - x0) / cell).toInt().coerceAtMost(nx - 1)
            val j0 = floor((q.minOf { it.y } - y0) / cell).toInt().coerceAtLeast(0); val j1 = floor((q.maxOf { it.y } - y0) / cell).toInt().coerceAtMost(ny - 1)
            for (j in j0..j1) for (i in i0..i1) if (inside(q, center(i, j))) views[j * nx + i]++
        }

        var total = 0; var none = 0; var weak = 0
        val cells = ArrayList<CoverageCell>()
        for (j in 0 until ny) for (i in 0 until nx) {
            val c = center(i, j)
            if (!inside(rings[0], c) || rings.drop(1).any { inside(it, c) }) continue
            total++
            val v = views[j * nx + i]
            if (v == 0) none++
            if (v < MIN_VIEWS) {
                weak++
                val r = cell / 2
                cells += CoverageCell(listOf(Vec2(-r, -r), Vec2(r, -r), Vec2(r, r), Vec2(-r, r)).map { frame.toGeo(c + it) }, v)
            }
        }
        val ha = cell * cell / 10_000
        return CoverageReport(
            prints.map { q -> q.map { frame.toGeo(it) } },
            if (total == 0) 0.0 else 1 - none.toDouble() / total, if (total == 0) 0.0 else 1 - weak.toDouble() / total,
            none * ha, weak * ha, cells, cell,
        )
    }

    private fun inside(r: List<Vec2>, p: Vec2): Boolean {
        var c = false
        for (i in r.indices) {
            val a = r[i]; val b = r[(i + 1) % r.size]
            if ((a.y > p.y) != (b.y > p.y) && p.x < (b.x - a.x) * (p.y - a.y) / (b.y - a.y) + a.x) c = !c
        }
        return c
    }
}
