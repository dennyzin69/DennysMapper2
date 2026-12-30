package br.com.dennysmapper.geo

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

/** Coordenada geográfica WGS84 (EPSG:4326), em graus decimais. Altitude em metros, se houver. */
data class GeoPoint(val lat: Double, val lon: Double, val alt: Double? = null) {
    init {
        require(lat.isFinite() && lat in -90.0..90.0) { "Latitude inválida: $lat" }
        require(lon.isFinite() && lon in -180.0..180.0) { "Longitude inválida: $lon" }
    }

    fun samePlace(o: GeoPoint) = lat == o.lat && lon == o.lon
}

/** Vetor/ponto plano, em metros. */
data class Vec2(val x: Double, val y: Double) {
    operator fun plus(o: Vec2) = Vec2(x + o.x, y + o.y)
    operator fun minus(o: Vec2) = Vec2(x - o.x, y - o.y)
    operator fun times(k: Double) = Vec2(x * k, y * k)
    fun dot(o: Vec2) = x * o.x + y * o.y
    fun cross(o: Vec2) = x * o.y - y * o.x
    fun distanceTo(o: Vec2) = hypot(x - o.x, y - o.y)
}

/**
 * Polígono com furos opcionais. Os anéis são guardados "abertos":
 * o último ponto não repete o primeiro.
 */
class GeoPolygon(outer: List<GeoPoint>, holes: List<List<GeoPoint>> = emptyList()) {
    val outer: List<GeoPoint> = open(outer)
    val holes: List<List<GeoPoint>> = holes.map(::open)
    val rings: List<List<GeoPoint>> get() = listOf(outer) + holes

    private fun open(ring: List<GeoPoint>): List<GeoPoint> {
        val r = ArrayList<GeoPoint>()
        for (p in ring) if (r.isEmpty() || !r.last().samePlace(p)) r.add(p)
        while (r.size > 1 && r.first().samePlace(r.last())) r.removeAt(r.size - 1)
        require(r.size >= 3) { "Um anel de polígono precisa de ao menos 3 pontos distintos" }
        return r
    }

    override fun equals(other: Any?) = other is GeoPolygon && other.outer == outer && other.holes == holes
    override fun hashCode() = 31 * outer.hashCode() + holes.hashCode()
    override fun toString() = "GeoPolygon(outer=$outer, holes=$holes)"
}

/**
 * Plano métrico local: Transversa de Mercator centrada na área (escala 1 no centro).
 * Para áreas de até dezenas de km a distorção é desprezível frente ao erro do GNSS.
 */
class LocalFrame(val origin: GeoPoint) {
    private val tm = TransverseMercator(origin.lon, origin.lat)
    fun toLocal(p: GeoPoint): Vec2 = tm.forward(p.lat, p.lon)
    fun toGeo(v: Vec2, alt: Double? = null): GeoPoint = tm.inverse(v).copy(alt = alt)

    companion object {
        fun around(points: List<GeoPoint>): LocalFrame {
            require(points.isNotEmpty()) { "Sem pontos para definir o plano local" }
            val minLon = points.minOf { it.lon }
            val maxLon = points.maxOf { it.lon }
            require(maxLon - minLon < 6.0) { "Área extensa demais (ou cruza o antimeridiano) para o plano local" }
            return LocalFrame(GeoPoint((points.minOf { it.lat } + points.maxOf { it.lat }) / 2, (minLon + maxLon) / 2))
        }
    }
}

object Measure {
    /** Área em m², descontando furos. */
    fun areaM2(poly: GeoPolygon): Double {
        val f = LocalFrame.around(poly.outer)
        fun area(r: List<GeoPoint>) = abs(signedArea(r.map(f::toLocal)))
        return area(poly.outer) - poly.holes.sumOf(::area)
    }

    fun hectares(poly: GeoPolygon) = areaM2(poly) / 10_000.0

    /** Perímetro do anel externo, em metros. */
    fun perimeterM(poly: GeoPolygon) = lengthM(poly.outer + poly.outer.first())

    fun lengthM(line: List<GeoPoint>) = line.zipWithNext { a, b -> distanceM(a, b) }.sum()

    /** Distância horizontal, em metros. Adequada a distâncias de operação (até ~100 km). */
    fun distanceM(a: GeoPoint, b: GeoPoint): Double {
        if (a.samePlace(b)) return 0.0
        val f = LocalFrame.around(listOf(a, b))
        return f.toLocal(a).distanceTo(f.toLocal(b))
    }

    /** Centro geométrico (centroide) do anel externo. Em áreas muito recortadas pode cair fora delas. */
    fun centroid(poly: GeoPolygon): GeoPoint {
        val f = LocalFrame.around(poly.outer)
        val r = poly.outer.map(f::toLocal)
        val o = r[0]
        var sum = 0.0; var x = 0.0; var y = 0.0
        for (i in r.indices) {
            val a = r[i] - o; val b = r[(i + 1) % r.size] - o
            val c = a.cross(b)
            sum += c; x += (a.x + b.x) * c; y += (a.y + b.y) * c
        }
        return if (sum == 0.0) poly.outer[0].copy(alt = null) else f.toGeo(o + Vec2(x, y) * (1 / (3 * sum)))
    }

    /** Cantos sudoeste e nordeste. */
    fun boundingBox(points: List<GeoPoint>): Pair<GeoPoint, GeoPoint> =
        GeoPoint(points.minOf { it.lat }, points.minOf { it.lon }) to GeoPoint(points.maxOf { it.lat }, points.maxOf { it.lon })

    /** Área com sinal: positiva se o anel é anti-horário. */
    fun signedArea(r: List<Vec2>): Double {
        val o = r[0]
        var s = 0.0
        for (i in r.indices) s += (r[i] - o).cross(r[(i + 1) % r.size] - o)
        return s / 2
    }
}

internal const val DEG = PI / 180
