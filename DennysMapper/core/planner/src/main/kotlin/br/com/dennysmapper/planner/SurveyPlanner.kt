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

/** Faixa já fotografada, de [a] a [b], com [halfWidthM] para cada lado. */
data class Strip(val a: GeoPoint, val b: GeoPoint, val halfWidthM: Double)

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

    /**
     * Gera a missão. Com [done], planeja só o que ainda não foi fotografado, avançando uma faixa
     * sobre a parte pronta para as fotos novas emendarem com as antigas.
     */
    fun plan(polygon: GeoPolygon, params: SurveyParams, done: List<Strip> = emptyList()): SurveyPlan {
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
        val strips = done.map { d ->
            fun rot(g: GeoPoint) = frame.toLocal(g).let { Vec2(it.dot(ux), it.dot(uy)) }
            strip(rot(d.a), rot(d.b), d.halfWidthM * 1.05)
        }
        val segs = (0 until lines).map { i ->
            val y = yMin + (i + 0.5) * spacing
            pending(region.scan(y), y, strips, geom.lineSpacingM).map { Seg(i, Vec2(it.start, y), Vec2(it.endInclusive, y)) }
        }
        if (segs.all { it.isEmpty() }) throw if (done.isNotEmpty()) PlanningException("Não falta nada para fotografar nesta área") else PlanningException("Nenhuma linha cabe na área com a margem de $margin m")

        val start = params.startNear?.let { frame.toLocal(it) }?.let { Vec2(it.dot(ux), it.dot(uy)) }
        var routes = order(region, chains(segs), start)
        if (params.reverse) routes = routes.reversed().map { r -> r.asReversed().map { it.flipped() } }

        val paths = routes.map { legs ->
            legs.flatMap { leg ->
                if (leg.survey) listOf(Waypoint(geo(leg.points.first(), params.heightM), WaypointKind.LINE_START), Waypoint(geo(leg.points.last(), params.heightM), WaypointKind.LINE_END))
                else leg.points.drop(1).dropLast(1).map { Waypoint(geo(it, params.heightM), WaypointKind.TRANSIT) }
            }
        }
        return summarize(polygon, params, azimuth, spacing, paths)
    }

    /** Monta o resumo de uma rota já pronta, como a parte que falta de uma missão interrompida. */
    fun summarize(polygon: GeoPolygon, params: SurveyParams, azimuthDeg: Double, lineSpacingM: Double, paths: List<List<Waypoint>>): SurveyPlan {
        val geom = Photogrammetry.compute(params.camera, params.heightM, params.frontalOverlap, params.sideOverlap)
        val frame = LocalFrame.around(polygon.outer)
        var time = 0.0
        val blocks = paths.filter { it.isNotEmpty() }.map { wps ->
            val photos = ArrayList<GeoPoint>()
            var dist = 0.0
            var n = 0
            var course: Double? = null
            for ((p, q) in wps.zipWithNext()) {
                val a = frame.toLocal(p.point); val b = frame.toLocal(q.point)
                val d = a.distanceTo(b)
                dist += d
                // O drone gira parado para voar sempre de frente.
                val dir = atan2(b.x - a.x, b.y - a.y) * 180 / PI
                time += legTime(d, params.speedMs) + TURN_S + (course?.let { abs(MissionPilot.angle(dir - it)) / MissionPilot.MAX_YAW } ?: 0.0)
                course = dir
                if (p.kind == WaypointKind.LINE_START && q.kind == WaypointKind.LINE_END) {
                    n++
                    val k = photoSteps(d, geom.photoSpacingM)
                    for (i in 0..k) photos += frame.toGeo(a + (b - a) * (i.toDouble() / k), params.heightM)
                }
            }
            FlightBlock(wps, photos, n, dist)
        }

        val warnings = ArrayList<String>()
        val interval = geom.photoSpacingM / params.speedMs
        if (params.speedMs > geom.maxSpeedMs + 1e-9) warnings +=
            "Velocidade alta demais para a câmera: use no máximo ${"%.1f".format(PT, floor(geom.maxSpeedMs * 10) / 10)} m/s ou reduza a sobreposição frontal."
        if (blocks.size > 1) warnings +=
            "A área se divide em ${blocks.size} blocos sem ligação interna segura. O deslocamento entre eles sai do polígono: o voo automático para no fim de cada bloco e espera você."
        if (params.marginM < MIN_MARGIN_M) warnings += "Foi aplicada a margem mínima de 0,5 m."
        if (params.camera.approximate) warnings += "Dados ópticos aproximados: confira o GSD com uma foto real antes de um trabalho de precisão."
        warnings += "Altura relativa à decolagem: em terreno inclinado, a altura real, o GSD e a sobreposição variam."
        return SurveyPlan(
            blocks, geom, azimuthDeg, lineSpacingM, Measure.hectares(polygon), blocks.sumOf { it.lineCount },
            blocks.sumOf { it.photos.size }, blocks.sumOf { it.distanceM }, time, interval,
            ceil(time / (params.usableBatteryMin * 60)).toInt().coerceAtLeast(1), warnings,
        )
    }

    /** Intervalos entre fotos numa linha: iguais e nunca maiores que o exigido. */
    internal fun photoSteps(length: Double, spacing: Double) = ceil(length / spacing - 1e-9).toInt().coerceAtLeast(1)

    /** Retângulo da faixa pronta, um pouco além das pontas porque a foto cobre além do ponto em que foi tirada. */
    private fun strip(a: Vec2, b: Vec2, half: Double): List<Vec2> {
        val d = b - a
        val len = hypot(d.x, d.y)
        val u = if (len < 1e-6) Vec2(1.0, 0.0) else d * (1 / len)
        val n = Vec2(-u.y, u.x) * half
        val p = a - u * half; val q = b + u * half
        return listOf(p + n, q + n, q - n, p - n)
    }

    /** Tira da reta y o que já foi feito e devolve o resto, estendido em [overlap] sobre a parte pronta. */
    private fun pending(free: List<ClosedFloatingPointRange<Double>>, y: Double, strips: List<List<Vec2>>, overlap: Double): List<ClosedFloatingPointRange<Double>> {
        if (strips.isEmpty()) return free
        val done = strips.mapNotNull { q ->
            val xs = q.indices.mapNotNull { i ->
                val s = q[i]; val t = q[(i + 1) % q.size]
                if ((s.y > y) != (t.y > y)) s.x + (y - s.y) * (t.x - s.x) / (t.y - s.y) else null
            }
            if (xs.size < 2) null else xs.min() to xs.max()
        }.sortedBy { it.first }
        return free.flatMap { f ->
            val left = ArrayList<Pair<Double, Double>>()
            var from = f.start
            for ((lo, hi) in done) {
                if (lo > from) left += from to min(lo, f.endInclusive)
                from = max(from, hi)
                if (from >= f.endInclusive) break
            }
            if (from < f.endInclusive) left += from to f.endInclusive
            val grown = ArrayList<Pair<Double, Double>>()
            for ((s, t) in left) if (t - s >= Region.MIN_LINE) {
                val a = max(f.start, s - overlap); val b = min(f.endInclusive, t + overlap)
                if (grown.isNotEmpty() && a <= grown.last().second) grown[grown.lastIndex] = grown.last().first to b else grown += a to b
            }
            grown.map { it.first..it.second }
        }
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
