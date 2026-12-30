package br.com.dennysmapper.geo

/** Vértice ou ponto médio de um anel. Num ponto médio, [index] é o vértice anterior. */
data class Handle(val ring: Int, val index: Int, val isMidpoint: Boolean, val point: GeoPoint)

/**
 * Desenho em andamento. O anel 0 é o contorno e os demais são furos.
 * [open] indica que o último anel ainda recebe pontos.
 */
data class Draft(val rings: List<List<GeoPoint>> = listOf(emptyList()), val open: Boolean = true) {
    val handles: List<Handle>
        get() = rings.flatMapIndexed { r, ring ->
            val vertices = ring.mapIndexed { i, p -> Handle(r, i, false, p) }
            val last = if (open && r == rings.lastIndex) ring.size - 1 else ring.size
            val mids = if (ring.size < 2) emptyList() else (0 until last).map { i ->
                val a = ring[i]; val b = ring[(i + 1) % ring.size]
                Handle(r, i, true, GeoPoint((a.lat + b.lat) / 2, (a.lon + b.lon) / 2))
            }
            vertices + mids
        }
}

/** Editor de polígonos com desfazer e refazer. Imutável: cada operação devolve um novo editor. */
data class PolygonEditor(
    val draft: Draft = Draft(),
    private val past: List<Draft> = emptyList(),
    private val future: List<Draft> = emptyList(),
) {
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()
    val canClose get() = draft.open && draft.rings.last().size >= 3

    private fun push(d: Draft) = PolygonEditor(d, (past + draft).takeLast(MAX_HISTORY), emptyList())
    private fun ring(r: Int, change: (MutableList<GeoPoint>) -> Unit) =
        draft.copy(rings = draft.rings.mapIndexed { i, ring -> if (i == r) ring.toMutableList().also(change) else ring })

    fun add(p: GeoPoint) = if (draft.open) push(ring(draft.rings.lastIndex) { it += p }) else this
    fun close() = if (canClose) push(draft.copy(open = false)) else this
    fun startHole() = if (!draft.open) push(Draft(draft.rings + listOf(emptyList()), true)) else this
    fun insert(r: Int, after: Int, p: GeoPoint) = push(ring(r) { it.add(after + 1, p) })

    /** Durante o arraste use [record] = false depois do primeiro movimento, para desfazer o gesto inteiro de uma vez. */
    fun move(r: Int, i: Int, p: GeoPoint, record: Boolean = true): PolygonEditor {
        val d = ring(r) { it[i] = p }
        return if (record) push(d) else copy(draft = d)
    }

    /** Um anel fechado nunca fica com menos de 3 pontos: excluir o contorno é outra operação. */
    fun delete(r: Int, i: Int): PolygonEditor {
        val growing = draft.open && r == draft.rings.lastIndex
        if (growing || draft.rings[r].size > 3) return push(ring(r) { it.removeAt(i) })
        return if (r > 0) push(draft.copy(rings = draft.rings.filterIndexed { k, _ -> k != r })) else this
    }

    fun undo() = if (canUndo) PolygonEditor(past.last(), past.dropLast(1), future + draft) else this
    fun redo() = if (canRedo) PolygonEditor(future.last(), past + draft, future.dropLast(1)) else this

    /** Valida e converte. Um furo aberto e vazio é descartado. */
    fun toPolygon(): GeoPolygon {
        val rings = if (draft.open && draft.rings.size > 1 && draft.rings.last().isEmpty()) draft.rings.dropLast(1) else draft.rings
        require(rings.all { it.size >= 3 }) { "Marque ao menos 3 pontos" }
        val poly = GeoPolygon(rings[0], rings.drop(1))
        val f = LocalFrame.around(poly.outer)
        val local = poly.rings.map { r -> r.map(f::toLocal) }
        val edges = local.flatMap { r -> r.indices.map { r[it] to r[(it + 1) % r.size] } }
        for (i in edges.indices) for (j in i + 1 until edges.size)
            require(!cross(edges[i], edges[j])) { "As linhas da área se cruzam: ajuste os vértices" }
        for (h in local.drop(1)) require(contains(local[0], h[0])) { "O furo precisa ficar dentro da área" }
        require(Measure.areaM2(poly) >= 1) { "A área é pequena demais" }
        return poly
    }

    private fun cross(e: Pair<Vec2, Vec2>, g: Pair<Vec2, Vec2>): Boolean {
        val (a, b) = e; val (c, d) = g
        val d1 = (b - a).cross(c - a); val d2 = (b - a).cross(d - a)
        val d3 = (d - c).cross(a - c); val d4 = (d - c).cross(b - c)
        return d1 * d2 < 0 && d3 * d4 < 0
    }

    private fun contains(r: List<Vec2>, p: Vec2): Boolean {
        var c = false
        for (i in r.indices) {
            val a = r[i]; val b = r[(i + 1) % r.size]
            if ((a.y > p.y) != (b.y > p.y) && p.x < (b.x - a.x) * (p.y - a.y) / (b.y - a.y) + a.x) c = !c
        }
        return c
    }

    companion object {
        private const val MAX_HISTORY = 200
        fun of(p: GeoPolygon) = PolygonEditor(Draft(p.rings, open = false))
    }
}
