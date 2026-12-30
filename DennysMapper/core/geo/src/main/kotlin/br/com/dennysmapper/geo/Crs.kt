package br.com.dennysmapper.geo

import kotlin.math.*

data class Ellipsoid(val a: Double, val invF: Double) {
    companion object {
        val WGS84 = Ellipsoid(6378137.0, 298.257223563)
        val GRS80 = Ellipsoid(6378137.0, 298.257222101)
    }
}

/** Transversa de Mercator pela série de Krüger (4ª ordem): erro submilimétrico dentro de um fuso UTM. */
class TransverseMercator(
    private val lon0: Double,
    lat0: Double = 0.0,
    private val k0: Double = 1.0,
    private val falseEasting: Double = 0.0,
    private val falseNorthing: Double = 0.0,
    ell: Ellipsoid = Ellipsoid.WGS84,
) {
    private val f = 1 / ell.invF
    private val e = sqrt(f * (2 - f))
    private val e2 = e * e
    private val n = f / (2 - f)
    private val bigA = ell.a / (1 + n) * (1 + n.pow(2) / 4 + n.pow(4) / 64)
    private val alpha = doubleArrayOf(
        n / 2 - 2 * n.pow(2) / 3 + 5 * n.pow(3) / 16 + 41 * n.pow(4) / 180,
        13 * n.pow(2) / 48 - 3 * n.pow(3) / 5 + 557 * n.pow(4) / 1440,
        61 * n.pow(3) / 240 - 103 * n.pow(4) / 140,
        49561 * n.pow(4) / 161280,
    )
    private val beta = doubleArrayOf(
        n / 2 - 2 * n.pow(2) / 3 + 37 * n.pow(3) / 96 - n.pow(4) / 360,
        n.pow(2) / 48 + n.pow(3) / 15 - 437 * n.pow(4) / 1440,
        17 * n.pow(3) / 480 - 37 * n.pow(4) / 840,
        4397 * n.pow(4) / 161280,
    )
    private val xi0 = raw(lat0, lon0).y

    private fun raw(lat: Double, lon: Double): Vec2 {
        val s = sin(lat * DEG)
        val t = sinh(atanh(s) - e * atanh(e * s))
        val l = (lon - lon0) * DEG
        val xiP = atan2(t, cos(l))
        val etaP = atanh(sin(l) / sqrt(1 + t * t))
        var xi = xiP
        var eta = etaP
        for (j in 1..4) {
            xi += alpha[j - 1] * sin(2 * j * xiP) * cosh(2 * j * etaP)
            eta += alpha[j - 1] * cos(2 * j * xiP) * sinh(2 * j * etaP)
        }
        return Vec2(eta, xi)
    }

    fun forward(lat: Double, lon: Double): Vec2 {
        require(abs(lon - lon0) < 45) { "Ponto distante demais do meridiano central" }
        val r = raw(lat, lon)
        return Vec2(falseEasting + k0 * bigA * r.x, falseNorthing + k0 * bigA * (r.y - xi0))
    }

    fun inverse(v: Vec2): GeoPoint {
        val xi = (v.y - falseNorthing) / (k0 * bigA) + xi0
        val eta = (v.x - falseEasting) / (k0 * bigA)
        var xiP = xi
        var etaP = eta
        for (j in 1..4) {
            xiP -= beta[j - 1] * sin(2 * j * xi) * cosh(2 * j * eta)
            etaP -= beta[j - 1] * cos(2 * j * xi) * sinh(2 * j * eta)
        }
        val tauP = sin(xiP) / hypot(sinh(etaP), cos(xiP))
        // Newton (Karney 2011): latitude conforme -> geodésica
        var tau = tauP / (1 - e2)
        repeat(6) {
            val s = sinh(e * atanh(e * tau / sqrt(1 + tau * tau)))
            val ti = tau * sqrt(1 + s * s) - s * sqrt(1 + tau * tau)
            tau += (tauP - ti) / sqrt(1 + ti * ti) * (1 + (1 - e2) * tau * tau) / ((1 - e2) * sqrt(1 + tau * tau))
        }
        return GeoPoint(atan(tau) / DEG, lon0 + atan2(sinh(etaP), cos(xiP)) / DEG)
    }
}

class UnsupportedCrsException(message: String) : Exception(message)

/**
 * Sistema de referência de um arquivo. Só entram datums compatíveis com WGS84
 * (WGS84 e SIRGAS 2000, que coincidem em nível centimétrico). SAD69, Córrego Alegre
 * etc. exigem transformação de datum e são RECUSADOS, para nunca deslocar um talhão em silêncio.
 */
class Crs private constructor(val name: String, val epsg: Int?, private val tm: TransverseMercator?) {
    val isGeographic get() = tm == null

    fun toWgs84(x: Double, y: Double): GeoPoint = tm?.inverse(Vec2(x, y)) ?: GeoPoint(y, x)
    fun fromWgs84(p: GeoPoint): Vec2 = tm?.forward(p.lat, p.lon) ?: Vec2(p.lon, p.lat)
    override fun toString() = name

    companion object {
        val WGS84 = Crs("WGS 84", 4326, null)
        val SIRGAS2000 = Crs("SIRGAS 2000", 4674, null)

        fun utm(zone: Int, south: Boolean, sirgas: Boolean = false): Crs {
            require(zone in 1..60) { "Fuso UTM inválido: $zone" }
            val epsg = when {
                !sirgas -> (if (south) 32700 else 32600) + zone
                south && zone in 17..25 -> 31960 + zone
                !south && zone in 11..22 -> 31954 + zone
                else -> null
            }
            val ell = if (sirgas) Ellipsoid.GRS80 else Ellipsoid.WGS84
            return Crs(
                "${if (sirgas) "SIRGAS 2000" else "WGS 84"} / UTM $zone${if (south) "S" else "N"}", epsg,
                TransverseMercator(zone * 6.0 - 183, 0.0, 0.9996, 500_000.0, if (south) 10_000_000.0 else 0.0, ell),
            )
        }

        fun utmFor(p: GeoPoint, sirgas: Boolean = false) =
            utm((floor((p.lon + 180) / 6).toInt() + 1).coerceAtMost(60), p.lat < 0, sirgas)

        fun fromEpsg(code: Int): Crs = when (code) {
            4326 -> WGS84
            4674 -> SIRGAS2000
            in 32601..32660 -> utm(code - 32600, false)
            in 32701..32760 -> utm(code - 32700, true)
            in 31965..31976 -> utm(code - 31954, false, true)
            in 31977..31985 -> utm(code - 31960, true, true)
            else -> throw UnsupportedCrsException("EPSG:$code ainda não é suportado")
        }

        /** Interpreta o WKT de um arquivo .prj. */
        fun fromWkt(wkt: String): Crs {
            val datum = Regex("""DATUM\s*\[\s*"([^"]+)"""", RegexOption.IGNORE_CASE).find(wkt)?.groupValues?.get(1)
                ?: throw UnsupportedCrsException("Arquivo .prj sem DATUM reconhecível")
            val key = datum.uppercase().filter { it.isLetterOrDigit() }.removePrefix("D")
            val sirgas = key.startsWith("SIRGAS2000") || key.startsWith("SISTEMADEREFERENCIAGEOCENTRICOPARA")
            if (!sirgas && key !in setOf("WGS1984", "WGS84", "WORLDGEODETICSYSTEM1984"))
                throw UnsupportedCrsException("Datum \"$datum\" não suportado: converta para SIRGAS 2000 ou WGS84 no QGIS antes de importar")
            if (!wkt.trimStart().startsWith("PROJCS", true)) {
                if (!wkt.trimStart().startsWith("GEOGCS", true)) throw UnsupportedCrsException("Tipo de sistema não suportado no .prj")
                return if (sirgas) SIRGAS2000 else WGS84
            }
            val proj = Regex("""PROJECTION\s*\[\s*"([^"]+)"""", RegexOption.IGNORE_CASE).find(wkt)?.groupValues?.get(1)
            if (proj?.lowercase() !in setOf("transverse_mercator", "gauss_kruger"))
                throw UnsupportedCrsException("Projeção \"$proj\" ainda não é suportada")
            // A unidade linear é a última UNIT de nível superior; graus aparecem dentro do GEOGCS.
            val metre = Regex("""UNIT\s*\[\s*"(m|met[a-z]*)"\s*,\s*1(\.0*)?\s*[,\]]""", RegexOption.IGNORE_CASE).containsMatchIn(wkt)
            if (!metre) throw UnsupportedCrsException("Unidade linear do .prj não é metro")
            fun param(name: String, default: Double) =
                Regex("""PARAMETER\s*\[\s*"$name"\s*,\s*([-+0-9.eE]+)""", RegexOption.IGNORE_CASE)
                    .find(wkt)?.groupValues?.get(1)?.toDouble() ?: default
            val title = Regex(""""([^"]+)"""").find(wkt)!!.groupValues[1]
            return Crs(
                title, null,
                TransverseMercator(
                    param("central_meridian", 0.0), param("latitude_of_origin", 0.0), param("scale_factor", 1.0),
                    param("false_easting", 0.0), param("false_northing", 0.0),
                    if (sirgas) Ellipsoid.GRS80 else Ellipsoid.WGS84,
                ),
            )
        }

        const val WGS84_WKT =
            "GEOGCS[\"GCS_WGS_1984\",DATUM[\"D_WGS_1984\",SPHEROID[\"WGS_1984\",6378137.0,298.257223563]]," +
                "PRIMEM[\"Greenwich\",0.0],UNIT[\"Degree\",0.0174532925199433]]"
    }
}
