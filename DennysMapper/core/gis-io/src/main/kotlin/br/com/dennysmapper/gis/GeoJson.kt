package br.com.dennysmapper.gis

import br.com.dennysmapper.geo.Crs
import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.GeoPolygon
import kotlinx.serialization.json.*

internal object GeoJson {
    fun read(bytes: ByteArray): GisData {
        val root = Json.parseToJsonElement(String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")).jsonObject
        // O membro "crs" saiu do padrão, mas programas antigos ainda o gravam.
        val crsName = root["crs"]?.let { it as? JsonObject }?.get("properties")?.jsonObject?.get("name")?.jsonPrimitive?.content
        val crs = when {
            crsName == null || crsName.endsWith("CRS84") -> Crs.WGS84
            else -> Crs.fromEpsg(crsName.substringAfterLast(':').toIntOrNull() ?: throw GisFormatException("CRS não reconhecido: $crsName"))
        }
        val warnings = ArrayList<String>()
        val items = when (root.type) {
            "FeatureCollection" -> root.getValue("features").jsonArray.map { it.jsonObject }
            else -> listOf(root)
        }
        val features = items.mapNotNull { o ->
            if (o.type != "Feature") return@mapNotNull Feature(geometry(o, crs))
            val g = o["geometry"] as? JsonObject
            if (g == null) { warnings += "Elemento sem geometria ignorado"; return@mapNotNull null }
            val props = (o["properties"] as? JsonObject).orEmpty().mapValues { (_, v) -> value(v) }
            Feature(geometry(g, crs), props["name"]?.toString(), props - "name")
        }
        return GisData(features, warnings, crs.name)
    }

    private val JsonObject.type get() = getValue("type").jsonPrimitive.content
    private fun value(v: JsonElement): Any? = when {
        v is JsonNull -> null
        v is JsonPrimitive -> if (v.isString) v.content else v.booleanOrNull ?: v.longOrNull ?: v.double
        else -> v.toString()
    }

    private fun geometry(o: JsonObject, crs: Crs): Geometry {
        fun pt(e: JsonElement) = e.jsonArray.let { a -> crs.toWgs84(a[0].jsonPrimitive.double, a[1].jsonPrimitive.double).copy(alt = a.getOrNull(2)?.jsonPrimitive?.double) }
        fun pts(e: JsonElement) = e.jsonArray.map(::pt)
        fun poly(e: JsonElement) = e.jsonArray.map(::pts).let { Geometry.Polygon(GeoPolygon(it[0], it.drop(1))) }
        fun c() = o.getValue("coordinates")
        return when (val t = o.type) {
            "Point" -> Geometry.Point(pt(c()))
            "LineString" -> Geometry.Line(pts(c()))
            "Polygon" -> poly(c())
            "MultiPoint" -> Geometry.Multi(pts(c()).map { Geometry.Point(it) })
            "MultiLineString" -> Geometry.Multi(c().jsonArray.map { Geometry.Line(pts(it)) })
            "MultiPolygon" -> Geometry.Multi(c().jsonArray.map(::poly))
            "GeometryCollection" -> Geometry.Multi(o.getValue("geometries").jsonArray.map { geometry(it.jsonObject, crs) })
            else -> throw GisFormatException("Geometria desconhecida: $t")
        }
    }

    fun write(data: List<Feature>): GisExport {
        val root = buildJsonObject {
            put("type", "FeatureCollection")
            putJsonArray("features") {
                for (f in data) addJsonObject {
                    put("type", "Feature")
                    putJsonObject("properties") {
                        f.name?.let { put("name", it) }
                        f.properties.forEach { (k, v) ->
                            when (v) {
                                null -> put(k, JsonNull)
                                is Boolean -> put(k, v)
                                is Double -> if (v.isFinite()) put(k, v) else put(k, JsonNull)
                                is Number -> put(k, v)
                                else -> put(k, v.toString())
                            }
                        }
                    }
                    put("geometry", geom(f.geometry))
                }
            }
        }
        return GisExport(root.toString().toByteArray())
    }

    private fun pos(p: GeoPoint) = buildJsonArray { add(p.lon); add(p.lat); p.alt?.let { add(it) } }
    private fun line(l: List<GeoPoint>) = JsonArray(l.map(::pos))
    private fun rings(p: GeoPolygon) = JsonArray(listOf(line(closedRing(p.outer, true))) + p.holes.map { line(closedRing(it, false)) })

    private fun geom(g: Geometry): JsonObject = buildJsonObject {
        when (g) {
            is Geometry.Point -> { put("type", "Point"); put("coordinates", pos(g.p)) }
            is Geometry.Line -> { put("type", "LineString"); put("coordinates", line(g.points)) }
            is Geometry.Polygon -> { put("type", "Polygon"); put("coordinates", rings(g.polygon)) }
            is Geometry.Multi -> when {
                g.parts.isNotEmpty() && g.parts.all { it is Geometry.Polygon } -> {
                    put("type", "MultiPolygon"); put("coordinates", JsonArray(g.parts.map { rings((it as Geometry.Polygon).polygon) }))
                }
                g.parts.isNotEmpty() && g.parts.all { it is Geometry.Line } -> {
                    put("type", "MultiLineString"); put("coordinates", JsonArray(g.parts.map { line((it as Geometry.Line).points) }))
                }
                g.parts.isNotEmpty() && g.parts.all { it is Geometry.Point } -> {
                    put("type", "MultiPoint"); put("coordinates", JsonArray(g.parts.map { pos((it as Geometry.Point).p) }))
                }
                else -> { put("type", "GeometryCollection"); put("geometries", JsonArray(g.parts.map(::geom))) }
            }
        }
    }
}
