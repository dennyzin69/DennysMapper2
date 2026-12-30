package br.com.dennysmapper.planner

import br.com.dennysmapper.geo.*
import kotlin.math.*

data class SurveyParams(
    val camera: CameraProfile = CameraProfile.MINI3_12MP,
    /** Altura acima do ponto de decolagem. Não acompanha o relevo. */
    val heightM: Double = 100.0,
    val speedMs: Double = 8.0,
    val frontalOverlap: Double = 0.75,
    val sideOverlap: Double = 0.70,
    /** Azimute das linhas (0 = norte, 90 = leste). null = escolher automaticamente. */
    val azimuthDeg: Double? = null,
    /** Distância mínima entre a rota e a borda. Nunca menor que [SurveyPlanner.MIN_MARGIN_M]. */
    val marginM: Double = 5.0,
    /** Percorre a mesma rota no sentido contrário. */
    val reverse: Boolean = false,
    /** A rota começa no extremo mais próximo deste ponto (com [reverse], termina nele). */
    val startNear: GeoPoint? = null,
    /** Tempo de missão que se aceita gastar por bateria. Depende de vento, bateria e reserva. */
    val usableBatteryMin: Double = 20.0,
)

enum class WaypointKind { LINE_START, LINE_END, TRANSIT }
data class Waypoint(val point: GeoPoint, val kind: WaypointKind)

/** Trecho contínuo e inteiramente contido na área. */
data class FlightBlock(val waypoints: List<Waypoint>, val photos: List<GeoPoint>, val lineCount: Int, val distanceM: Double)

data class SurveyPlan(
    val blocks: List<FlightBlock>,
    val geometry: PhotoGeometry,
    val azimuthDeg: Double,
    val lineSpacingM: Double,
    val areaHa: Double,
    val lineCount: Int,
    val photoCount: Int,
    val distanceM: Double,
    /** Estimativa: não inclui decolagem, ida, volta nem vento. */
    val estimatedTimeS: Double,
    val photoIntervalS: Double,
    val estimatedBatteries: Int,
    val warnings: List<String>,
)

class PlanningException(message: String) : Exception(message)

object SurveyPlanner {
    const val MIN_MARGIN_M = 0.5
    private const val MAX_VERTICES = 2000
    private const val MAX_LINES = 2000
    private const val ACCEL = 2.0
    private const val TURN_S = 2.0

    private class Seg(val line: Int, val a: Vec2, val b: Vec2)

    fun plan(polygon: GeoPolygon, params: SurveyParams): SurveyPlan {
        require(params.speedMs.isFinite() && params.speedMs > 0) { "Velocidade deve ser positiva" }
        require(params.marginM.isFinite() && params.marginM >= 0) { "Margem não pode ser negativa" }
        require(params.usableBatteryMin > 0) { "Tempo por bateria deve ser positivo" }
        val geom = Photogrammetry.compute(params.camera, params.heightM, params.frontalOverlap, params.sideOverlap)
        if (polygon.rings.sumOf { it.size } > MAX_VERTICES)
            throw PlanningException("Polígono com mais de $MAX_VERTICES vértices: simplifique antes de planejar")

        val frame = LocalFrame.around(polygon.outer)
        val local = polygon.rings.map { r -> r.map(frame::toLocal) }
        val margin = max(params.marginM, MIN_MARGIN_M)
        if (Region(local, margin).selfIntersects()) throw PlanningException("O polígono se cruza: corrija os vértices")

        val azimuth = ((params.azimuthDeg ?: bestAzimuth(local[0])) % 360 + 360) % 360
        // Eixo x = direção de voo; y = perpendicular à esquerda.
        val ux = Vec2(sin(azimuth * PI / 180), cos(azimuth * PI / 180))
        val uy = Vec2(-ux.y, ux.x)
        fun geo(v: Vec2, alt: Double) = frame.toGeo(ux * v.x + uy * v.y, alt)
        val region = Region(local.map { r -> r.map { Vec2(it.dot(ux), it.dot(uy)) } }, margin)

        val yMin = region.edges.minOf { it.a.y } + margin
        val width = region.edges.maxOf { it.a.y } - margin - yMin
        if (width <= 0) throw PlanningException("A área é estreita demais para a margem de $margin m")
        // Faixas iguais, com espaçamento nunca maior que o exigido pela sobreposição lateral.
        val lines = max(1, ceil(width / geom.lineSpacingM - 1e-9).toInt())
        if (lines > MAX_LINES) throw PlanningException("A missão teria $lines linhas: aumente a altura ou divida a área")
        val spacing = width / lines
        val segs = (0 until lines).map { i ->
            val y = yMin + (i + 0.5) * spacing
            region.scan(y).map { Seg(i, Vec2(it.start, y), Vec2(it.endInclusive, y)) }
        }
        if (segs.all { it.isEmpty() }) throw PlanningException("Nenhuma linha cabe na área com a margem de $margin m")

        val start = params.startNear?.let { frame.toLocal(it) }?.let { Vec2(it.dot(ux), it.dot(uy)) }
        var routes = order(region, chains(segs), start)
        if (params.reverse) routes = routes.reversed().map { r -> r.asReversed().map { it.flipped() } }

        var time = 0.0
        val blocks = routes.map { legs ->
            val wps = ArrayList<Waypoint>()
            val photos = ArrayList<GeoPoint>()
            var dist = 0.0
            for (leg in legs) {
                for ((p, q) in leg.points.zipWithNext()) {
                    val d = p.distanceTo(q)
                    dist += d
                    time += legTime(d, params.speedMs) + TURN_S
                }
                if (leg.survey) {
                    val a = leg.points.first(); val b = leg.points.last()
                    wps += Waypoint(geo(a, params.heightM), WaypointKind.LINE_START)
                    wps += Waypoint(geo(b, params.heightM), WaypointKind.LINE_END)
                    val n = ceil(a.distanceTo(b) / geom.photoSpacingM - 1e-9).toInt().coerceAtLeast(1)
                    for (i in 0..n) photos += geo(a + (b - a) * (i.toDouble() / n), params.heightM)
                } else leg.points.drop(1).dropLast(1).forEach { wps += Waypoint(geo(it, params.heightM), WaypointKind.TRANSIT) }
            }
            FlightBlock(wps, photos, legs.count { it.survey }, dist)
        }

        val warnings = ArrayList<String>()
        val interval = geom.photoSpacingM / params.speedMs
        if (params.speedMs > geom.maxSpeedMs + 1e-9) warnings +=
            "Velocidade alta demais para a câmera: use no máximo ${"%.1f".format(PT, floor(geom.maxSpeedMs * 10) / 10)} m/s ou reduza a sobreposição frontal."
        if (blocks.size > 1) warnings +=
            "A área se divide em ${blocks.size} blocos sem ligação interna segura. O deslocamento entre eles sai do polígono e deve ser feito em modo manual."
        if (params.marginM < MIN_MARGIN_M) warnings += "Foi aplicada a margem mínima de 0,5 m."
        if (params.camera.approximate) warnings += "Dados ópticos aproximados: confira o GSD com uma foto real antes de um trabalho de precisão."
        warnings += "Altura relativa à decolagem: em terreno inclinado, a altura real, o GSD e a sobreposição variam."
        return SurveyPlan(
            blocks, geom, azimuth, spacing, Measure.hectares(polygon), blocks.sumOf { it.lineCount },
            blocks.sumOf { it.photos.size }, blocks.sumOf { it.distanceM }, time, interval,
            ceil(time / (params.usableBatteryMin * 60)).toInt().coerceAtLeast(1), warnings,
        )
    }

    private val PT = java.util.Locale.forLanguageTag("pt-BR")

    /** Direção que minimiza a largura da área e, portanto, o número de curvas. */
    private fun bestAzimuth(ring: List<Vec2>): Double {
        val hull = hull(ring)
        return hull.indices.map { hull[(it + 1) % hull.size] - hull[it] }.minByOrNull { d ->
            val n = Vec2(-d.y, d.x) * (1 / hypot(d.x, d.y))
            hull.maxOf { it.dot(n) } - hull.minOf { it.dot(n) }
        }!!.let { (atan2(it.x, it.y) * 180 / PI + 360) % 180 }
    }

    private fun hull(pts: List<Vec2>): List<Vec2> {
        val s = pts.distinct().sortedWith(compareBy({ it.x }, { it.y }))
        fun half(p: List<Vec2>): List<Vec2> {
            val h = ArrayList<Vec2>()
            for (v in p) {
                while (h.size >= 2 && (h[h.size - 1] - h[h.size - 2]).cross(v - h[h.size - 1]) <= 0) h.removeAt(h.size - 1)
                h.add(v)
            }
            return h.dropLast(1)
        }
        return half(s) + half(s.reversed())
    }

    /** Agrupa trechos vizinhos em faixas que podem ser voadas em zigue-zague. */
    private fun chains(lines: List<List<Seg>>): List<List<Seg>> {
        fun touch(p: Seg, q: Seg) = p.a.x < q.b.x && q.a.x < p.b.x
        val done = ArrayList<MutableList<Seg>>()
        var open = HashMap<Seg, MutableList<Seg>>()
        for ((i, line) in lines.withIndex()) {
            val before = if (i == 0) emptyList() else lines[i - 1]
            val next = HashMap<Seg, MutableList<Seg>>()
            for (s in line) {
                val up = before.filter { touch(it, s) }
                val chain = if (up.size == 1 && line.count { touch(it, up[0]) } == 1) open[up[0]]!!
                else ArrayList<Seg>().also { done += it }
                chain += s
                next[s] = chain
            }
            open = next
        }
        return done
    }

    private class Leg(val points: List<Vec2>, val survey: Boolean) { fun flipped() = Leg(points.reversed(), survey) }

    /** As quatro formas de percorrer uma faixa. */
    private fun variants(c: List<Seg>) = listOf(c, c.reversed()).flatMap { o ->
        listOf(0, 1).map { k -> o.mapIndexed { i, s -> if ((i + k) % 2 == 0) s.a to s.b else s.b to s.a } }
    }

    /** Heurística do vizinho mais próximo, sempre por caminhos internos à área. */
    private fun order(region: Region, chains: List<List<Seg>>, start: Vec2?): List<List<Leg>> {
        val left = chains.toMutableList()
        val routes = ArrayList<MutableList<Leg>>()
        var last: Pair<Vec2, Vec2>? = null
        while (left.isNotEmpty()) {
            var pick: Triple<List<Seg>, List<Pair<Vec2, Vec2>>, List<Vec2>?>? = null
            last?.let { line ->
                val from = line.second
                var best = Double.POSITIVE_INFINITY
                for (c in left) for (v in variants(c)) {
                    if (from.distanceTo(v[0].first) >= best) continue
                    val p = region.connect(line, v[0]) ?: continue
                    val d = p.zipWithNext { a, b -> a.distanceTo(b) }.sum()
                    if (d < best) { best = d; pick = Triple(c, v, p) }
                }
            }
            if (pick == null) {
                val opts = left.flatMap { c -> variants(c).map { c to it } }
                val (c, v) = if (start == null) opts[0] else opts.minByOrNull { start.distanceTo(it.second[0].first) }!!
                pick = Triple(c, v, null)
                routes += ArrayList<Leg>()
            }
            val (c, v, p) = pick!!
            left.remove(c)
            val route = routes.last()
            if (p != null) route += Leg(p, false)
            v.forEachIndexed { i, (a, b) ->
                if (i > 0) {
                    val path = region.connect(last!!, a to b)
                    // Trechos vizinhos podem ficar separados por um estreitamento menor que a margem.
                    if (path == null) routes += ArrayList<Leg>() else routes.last() += Leg(path, false)
                }
                routes.last() += Leg(listOf(a, b), true)
                last = a to b
            }
        }
        return routes
    }

    /** Perfil trapezoidal: acelera, mantém e para em cada vértice. */
    private fun legTime(d: Double, v: Double) = if (d >= v * v / ACCEL) d / v + v / ACCEL else 2 * sqrt(d / ACCEL)
}
