package br.com.dennysmapper.planner

import br.com.dennysmapper.geo.Measure
import br.com.dennysmapper.geo.Vec2
import java.util.PriorityQueue
import kotlin.math.*

internal class Edge(val a: Vec2, val b: Vec2)

internal fun distPointSeg(p: Vec2, a: Vec2, b: Vec2): Double {
    val d = b - a
    val l2 = d.dot(d)
    val t = if (l2 == 0.0) 0.0 else ((p - a).dot(d) / l2).coerceIn(0.0, 1.0)
    return p.distanceTo(a + d * t)
}

internal fun segmentsCross(a: Vec2, b: Vec2, c: Vec2, d: Vec2): Boolean {
    val d1 = (b - a).cross(c - a); val d2 = (b - a).cross(d - a)
    val d3 = (d - c).cross(a - c); val d4 = (d - c).cross(b - c)
    return ((d1 > 0) != (d2 > 0)) && ((d3 > 0) != (d4 > 0)) && d1 != 0.0 && d2 != 0.0 && d3 != 0.0 && d4 != 0.0
}

internal fun distSegSeg(a: Vec2, b: Vec2, c: Vec2, d: Vec2): Double =
    if (segmentsCross(a, b, c, d)) 0.0
    else min(min(distPointSeg(a, c, d), distPointSeg(b, c, d)), min(distPointSeg(c, a, b), distPointSeg(d, a, b)))

/**
 * Área voável: pontos dentro do polígono (fora dos furos) a pelo menos [margin] metros de
 * qualquer borda. A margem é tratada de forma exata, sem gerar um polígono "encolhido",
 * o que mantém o resultado correto em áreas côncavas.
 */
internal class Region(rings: List<List<Vec2>>, val margin: Double) {
    /** Área sempre à esquerda da aresta: externo anti-horário, furos horários. */
    private val rings = rings.mapIndexed { i, r -> if ((Measure.signedArea(r) > 0) == (i == 0)) r else r.reversed() }
    val edges: List<Edge> = this.rings.flatMap { r -> r.indices.map { Edge(r[it], r[(it + 1) % r.size]) } }

    fun selfIntersects(): Boolean {
        for (i in edges.indices) for (j in i + 1 until edges.size) {
            val e = edges[i]; val g = edges[j]
            if (e.a == g.a || e.a == g.b || e.b == g.a || e.b == g.b) continue
            if (distSegSeg(e.a, e.b, g.a, g.b) < 1e-9) return true
        }
        return false
    }

    fun inside(p: Vec2): Boolean {
        var c = false
        for (e in edges) if ((e.a.y > p.y) != (e.b.y > p.y) &&
            p.x < (e.b.x - e.a.x) * (p.y - e.a.y) / (e.b.y - e.a.y) + e.a.x
        ) c = !c
        return c
    }

    fun segmentIsClear(a: Vec2, b: Vec2) = inside(a) && edges.all { distSegSeg(a, b, it.a, it.b) >= margin - EPS }

    /** Trechos voáveis da reta horizontal y = [y]. */
    fun scan(y: Double): List<ClosedFloatingPointRange<Double>> {
        val xs = edges.filter { (it.a.y > y) != (it.b.y > y) }
            .map { it.a.x + (y - it.a.y) * (it.b.x - it.a.x) / (it.b.y - it.a.y) }.sorted()
        var free = xs.chunked(2).filter { it.size == 2 }.map { it[0] to it[1] }
        for (e in edges) {
            val (lo, hi) = blocked(e, y) ?: continue
            free = free.flatMap { (s, t) ->
                if (hi <= s || lo >= t) listOf(s to t)
                else listOfNotNull((s to lo).takeIf { lo > s }, (hi to t).takeIf { hi < t })
            }
        }
        return free.filter { it.second - it.first >= MIN_LINE }.map { it.first..it.second }
    }

    /** Intervalo da reta y a menos de [margin] da aresta (reta ∩ cápsula, que é convexa). */
    private fun blocked(e: Edge, y: Double): Pair<Double, Double>? {
        if (y < min(e.a.y, e.b.y) - margin || y > max(e.a.y, e.b.y) + margin) return null
        var lo = Double.POSITIVE_INFINITY
        var hi = Double.NEGATIVE_INFINITY
        fun add(x: Double) { lo = min(lo, x); hi = max(hi, x) }
        for (p in listOf(e.a, e.b)) {
            val h = margin * margin - (y - p.y).pow(2)
            if (h > 0) { add(p.x - sqrt(h)); add(p.x + sqrt(h)) }
        }
        val d = e.b - e.a
        val len = hypot(d.x, d.y)
        val n = Vec2(-d.y, d.x) * (margin / len)
        val q = listOf(e.a + n, e.b + n, e.b - n, e.a - n)
        for (i in 0..3) {
            val s = q[i]; val t = q[(i + 1) % 4]
            if ((s.y > y) != (t.y > y)) add(s.x + (y - s.y) * (t.x - s.x) / (t.y - s.y))
        }
        return if (lo < hi) lo to hi else null
    }

    // ---- Menor caminho interno (grafo de visibilidade nos vértices reentrantes) ----

    private val nodes: List<Vec2> by lazy {
        rings.flatMap { r ->
            r.indices.flatMap { i ->
                val v = r[i]
                val d1 = v - r[(i + r.size - 1) % r.size]
                val d2 = r[(i + 1) % r.size] - v
                val turn = atan2(d1.cross(d2), d1.dot(d2))
                if (turn >= 0) emptyList() else {
                    val k = ceil(-turn / (PI / 6)).toInt()
                    val step = turn / k
                    val start = atan2(d1.y, d1.x) + PI / 2
                    val radius = margin / cos(step / 2) * (1 + 1e-9)
                    (0 until k).map { j -> (start + step * (j + 0.5)).let { v + Vec2(cos(it), sin(it)) * radius } }
                }
            }
        }.filter { p -> segmentIsClear(p, p) }
    }
    private val neighbours = HashMap<Int, List<Int>>()
    private fun visible(i: Int) = neighbours.getOrPut(i) {
        nodes.indices.filter { it != i && segmentIsClear(nodes[i], nodes[it]) }
    }

    /**
     * Liga o fim da linha [from] ao início da linha [to] sem sair da área voável, ou devolve
     * null se não houver ligação. Se o extremo da linha estiver num estreitamento, a rota pode
     * recuar sobre a própria linha antes de desviar.
     */
    fun connect(from: Pair<Vec2, Vec2>, to: Pair<Vec2, Vec2>): List<Vec2>? {
        val a = from.second
        val b = to.first
        if (segmentIsClear(a, b)) return listOf(a, b)
        fun samples(p: Vec2, q: Vec2) = (1..15).map { p + (q - p) * (it / 16.0) }
        return search(a, b, listOf(a), listOf(b)) ?: search(a, b, listOf(a) + samples(a, from.first), listOf(b) + samples(b, to.second))
    }

    /** Dijkstra de [a] a [b], saindo por um dos pontos [exits] e chegando por um dos [entries]. */
    private fun search(a: Vec2, b: Vec2, exits: List<Vec2>, entries: List<Vec2>): List<Vec2>? {
        val n = nodes.size
        val dist = DoubleArray(n) { Double.POSITIVE_INFINITY }
        val prev = IntArray(n) { -1 }
        val exit = arrayOfNulls<Vec2>(n)
        val pq = PriorityQueue<Pair<Double, Int>>(compareBy { it.first })
        var best = Double.POSITIVE_INFINITY
        var path: List<Vec2>? = null
        for (s in exits) for (t in entries) {
            val d = a.distanceTo(s) + s.distanceTo(t) + t.distanceTo(b)
            if (d < best && segmentIsClear(s, t)) { best = d; path = listOf(a, s, t, b) }
        }
        for (i in 0 until n) for (s in exits) {
            val d = a.distanceTo(s) + s.distanceTo(nodes[i])
            if (d < dist[i] && segmentIsClear(s, nodes[i])) { dist[i] = d; exit[i] = s }
        }
        for (i in 0 until n) if (dist[i].isFinite()) pq.add(dist[i] to i)
        while (pq.isNotEmpty()) {
            val (d, i) = pq.poll()
            if (d > dist[i]) continue
            if (d >= best) break
            for (t in entries) {
                val total = d + nodes[i].distanceTo(t) + t.distanceTo(b)
                if (total < best && segmentIsClear(nodes[i], t)) {
                    best = total
                    val chain = generateSequence(i) { prev[it].takeIf { p -> p >= 0 } }.toList().reversed()
                    path = listOf(a, exit[chain[0]]!!) + chain.map { nodes[it] } + t + b
                }
            }
            for (j in visible(i)) {
                val nd = d + nodes[i].distanceTo(nodes[j])
                if (nd < dist[j]) { dist[j] = nd; prev[j] = i; pq.add(nd to j) }
            }
        }
        return path?.let { p -> p.filterIndexed { i, v -> i == 0 || v != p[i - 1] } }
    }

    companion object {
        const val EPS = 1e-4
        const val MIN_LINE = 1.0
    }
}
