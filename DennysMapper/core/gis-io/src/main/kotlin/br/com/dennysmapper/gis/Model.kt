package br.com.dennysmapper.gis

import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.GeoPolygon
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

sealed interface Geometry {
    data class Point(val p: GeoPoint) : Geometry
    data class Line(val points: List<GeoPoint>) : Geometry {
        init { require(points.size >= 2) { "Uma linha precisa de ao menos 2 pontos" } }
    }
    data class Polygon(val polygon: GeoPolygon) : Geometry
    data class Multi(val parts: List<Geometry>) : Geometry

    fun flatten(): List<Geometry> = if (this is Multi) parts.flatMap { it.flatten() } else listOf(this)
}

/** Valores de [properties]: String, Long, Double, Boolean ou null. Coordenadas sempre em WGS84. */
data class Feature(val geometry: Geometry, val name: String? = null, val properties: Map<String, Any?> = emptyMap())

/** [warnings] lista tudo o que o formato não conseguiu representar. */
data class GisData(val features: List<Feature>, val warnings: List<String> = emptyList(), val sourceCrs: String = "WGS 84")
data class GisExport(val bytes: ByteArray, val warnings: List<String> = emptyList())

class GisFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

enum class GisFormat(val extension: String) { KML("kml"), KMZ("kmz"), SHP_ZIP("zip"), GEOJSON("geojson"), GPX("gpx") }

object Gis {
    const val MAX_BYTES = 100 * 1024 * 1024

    fun formatOf(fileName: String): GisFormat = when (fileName.substringAfterLast('.', "").lowercase()) {
        "kml" -> GisFormat.KML
        "kmz" -> GisFormat.KMZ
        "zip" -> GisFormat.SHP_ZIP
        "geojson", "json" -> GisFormat.GEOJSON
        "gpx" -> GisFormat.GPX
        "shp" -> throw GisFormatException("Compacte o .shp junto com .shx, .dbf e .prj em um .zip")
        else -> throw GisFormatException("Formato não reconhecido: $fileName")
    }

    fun load(input: InputStream): ByteArray = input.readLimited()

    /** Usa o nome; se ele não ajudar, como em arquivos vindos do WhatsApp, olha o conteúdo. */
    fun detect(fileName: String, bytes: ByteArray): GisFormat {
        if (fileName.lowercase().endsWith(".shp")) return formatOf(fileName)
        if (bytes.size > 3 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            val names = unzip(bytes) { true }.keys.map { it.lowercase() }
            if (names.any { it.endsWith(".shp") }) return GisFormat.SHP_ZIP
            if (names.any { it.endsWith(".kml") }) return GisFormat.KMZ
        }
        val head = String(bytes, 0, minOf(bytes.size, 4096), Charsets.UTF_8).trimStart('\uFEFF', ' ', '\n', '\r', '\t').lowercase()
        return when {
            head.startsWith("{") -> GisFormat.GEOJSON
            head.startsWith("<") && "<gpx" in head -> GisFormat.GPX
            head.startsWith("<") && ("<kml" in head || "<document" in head || "<placemark" in head) -> GisFormat.KML
            else -> formatOf(fileName)
        }
    }

    fun read(format: GisFormat, input: InputStream): GisData {
        val bytes = input.readLimited()
        return try {
            when (format) {
                GisFormat.KML -> Kml.read(bytes)
                GisFormat.KMZ -> Kml.readKmz(bytes)
                GisFormat.SHP_ZIP -> Shapefile.readZip(bytes)
                GisFormat.GEOJSON -> GeoJson.read(bytes)
                GisFormat.GPX -> Gpx.read(bytes)
            }
        } catch (e: GisFormatException) { throw e
        } catch (e: br.com.dennysmapper.geo.UnsupportedCrsException) { throw GisFormatException(e.message!!, e)
        } catch (e: Exception) { throw GisFormatException("Arquivo inválido ou corrompido: ${e.message}", e) }
    }

    fun write(format: GisFormat, data: List<Feature>, name: String): GisExport = when (format) {
        GisFormat.KML -> Kml.write(data, name)
        GisFormat.KMZ -> Kml.write(data, name).let { it.copy(bytes = zip(mapOf("doc.kml" to it.bytes))) }
        GisFormat.SHP_ZIP -> Shapefile.writeZip(data, name)
        GisFormat.GEOJSON -> GeoJson.write(data)
        GisFormat.GPX -> Gpx.write(data, name)
    }
}

internal fun InputStream.readLimited(limit: Int = Gis.MAX_BYTES): ByteArray {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(64 * 1024)
    while (true) {
        val n = read(buf)
        if (n < 0) return out.toByteArray()
        if (out.size() + n > limit) throw GisFormatException("Arquivo grande demais")
        out.write(buf, 0, n)
    }
}

internal fun unzip(bytes: ByteArray, keep: (String) -> Boolean): Map<String, ByteArray> {
    val out = LinkedHashMap<String, ByteArray>()
    var total = 0
    ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
        while (true) {
            val e = z.nextEntry ?: break
            if (e.isDirectory || e.name.startsWith("__MACOSX") || !keep(e.name)) continue
            val b = z.readLimited(Gis.MAX_BYTES - total)
            total += b.size
            out[e.name] = b
        }
    }
    return out
}

internal fun zip(files: Map<String, ByteArray>): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { z -> for ((n, b) in files) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
    return out.toByteArray()
}

/** Anel fechado e na orientação pedida, como exigem os formatos de arquivo. */
internal fun closedRing(r: List<GeoPoint>, ccw: Boolean): List<GeoPoint> {
    var s = 0.0
    for (i in r.indices) { val a = r[i]; val b = r[(i + 1) % r.size]; s += (a.lon - r[0].lon) * (b.lat - r[0].lat) - (b.lon - r[0].lon) * (a.lat - r[0].lat) }
    val o = if ((s > 0) == ccw) r else r.reversed()
    return o + o.first()
}
