package br.com.dennysmapper.gis

import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.GeoPolygon
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory

private fun parse(bytes: ByteArray): Element {
    // Sem DTD: impede entidades externas e expansão exponencial, em qualquer parser (Android ou JVM).
    val probe = String(bytes, Charsets.ISO_8859_1).filter { it != '\u0000' }
    if (probe.contains("<!DOCTYPE", true) || probe.contains("<!ENTITY", true))
        throw GisFormatException("XML com DTD não é aceito")
    val f = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
    return f.newDocumentBuilder().parse(ByteArrayInputStream(bytes)).documentElement
}

private val Node.local: String get() = localName ?: nodeName.substringAfter(':')
private val Element.children: List<Element>
    get() = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }
private fun Element.child(n: String) = children.firstOrNull { it.local == n }
private fun Element.all(n: String): List<Element> = children.flatMap { (if (it.local == n) listOf(it) else emptyList()) + it.all(n) }
private val Element.text get() = textContent.trim()

/** Remove caracteres de controle proibidos em XML 1.0 e escapa os demais. */
private fun esc(v: Any?): String = v.toString()
    .filter { it >= ' ' || it == '\n' || it == '\t' }
    .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

internal object Kml {
    fun readKmz(bytes: ByteArray): GisData {
        val docs = unzip(bytes) { it.endsWith(".kml", true) }
        val main = docs["doc.kml"] ?: docs.values.firstOrNull() ?: throw GisFormatException("KMZ sem arquivo KML")
        return read(main)
    }

    fun read(bytes: ByteArray): GisData {
        val warnings = ArrayList<String>()
        val root = parse(bytes)
        if (root.local != "kml") throw GisFormatException("O arquivo não é um KML")
        for (n in listOf("NetworkLink", "GroundOverlay", "Model", "Track"))
            root.all(n).size.takeIf { it > 0 }?.let { warnings += "$it elemento(s) $n ignorado(s)" }
        val features = root.all("Placemark").mapNotNull { pm ->
            val name = pm.child("name")?.text
            val geoms = pm.children.mapNotNull(::geometry)
            if (geoms.isEmpty()) { warnings += "\"${name ?: "sem nome"}\" não tem geometria e foi ignorado"; return@mapNotNull null }
            val props = LinkedHashMap<String, Any?>()
            pm.child("description")?.text?.takeIf { it.isNotEmpty() }?.let { props["description"] = it }
            pm.child("ExtendedData")?.let { x ->
                x.all("Data").forEach { props[it.getAttribute("name")] = it.child("value")?.text.orEmpty() }
                x.all("SimpleData").forEach { props[it.getAttribute("name")] = it.text }
            }
            Feature(geoms.singleOrNull() ?: Geometry.Multi(geoms), name, props)
        }
        return GisData(features, warnings)
    }

    private fun coords(e: Element): List<GeoPoint> = e.child("coordinates")!!.text.split(Regex("\\s+")).filter { it.isNotEmpty() }.map {
        val v = it.split(',')
        GeoPoint(v[1].toDouble(), v[0].toDouble(), v.getOrNull(2)?.toDoubleOrNull())
    }

    private fun geometry(e: Element): Geometry? = when (e.local) {
        "Point" -> Geometry.Point(coords(e).first())
        "LineString" -> Geometry.Line(coords(e))
        "LinearRing" -> Geometry.Line(coords(e))
        "Polygon" -> Geometry.Polygon(GeoPolygon(
            coords(e.child("outerBoundaryIs")!!.child("LinearRing")!!),
            e.children.filter { it.local == "innerBoundaryIs" }.flatMap { it.children }.filter { it.local == "LinearRing" }.map(::coords),
        ))
        "MultiGeometry" -> e.children.mapNotNull(::geometry).takeIf { it.isNotEmpty() }?.let { Geometry.Multi(it) }
        else -> null
    }

    fun write(data: List<Feature>, name: String): GisExport {
        val b = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document>\n<name>${esc(name)}</name>\n")
        for (f in data) {
            b.append("<Placemark>")
            f.name?.let { b.append("<name>${esc(it)}</name>") }
            f.properties["description"]?.let { b.append("<description>${esc(it)}</description>") }
            val extra = f.properties.filterKeys { it != "description" }.filterValues { it != null }
            if (extra.isNotEmpty()) {
                b.append("<ExtendedData>")
                extra.forEach { (k, v) -> b.append("<Data name=\"${esc(k)}\"><value>${esc(v)}</value></Data>") }
                b.append("</ExtendedData>")
            }
            geom(b, f.geometry)
            b.append("</Placemark>\n")
        }
        return GisExport(b.append("</Document></kml>\n").toString().toByteArray())
    }

    private fun geom(b: StringBuilder, g: Geometry) {
        fun c(pts: List<GeoPoint>) = "<coordinates>" + pts.joinToString(" ") { "${it.lon},${it.lat}" + (it.alt?.let { a -> ",$a" } ?: "") } + "</coordinates>"
        fun ring(r: List<GeoPoint>, ccw: Boolean) = "<LinearRing>${c(closedRing(r, ccw))}</LinearRing>"
        // Alturas de voo são relativas à decolagem; sem isso o Google Earth as leria como presas ao solo.
        fun mode(pts: List<GeoPoint>) = if (pts.any { it.alt != null }) "<altitudeMode>relativeToGround</altitudeMode>" else ""
        when (g) {
            is Geometry.Point -> b.append("<Point>${mode(listOf(g.p))}${c(listOf(g.p))}</Point>")
            is Geometry.Line -> b.append("<LineString>${mode(g.points)}${c(g.points)}</LineString>")
            is Geometry.Polygon -> {
                b.append("<Polygon><outerBoundaryIs>${ring(g.polygon.outer, true)}</outerBoundaryIs>")
                g.polygon.holes.forEach { b.append("<innerBoundaryIs>${ring(it, false)}</innerBoundaryIs>") }
                b.append("</Polygon>")
            }
            is Geometry.Multi -> { b.append("<MultiGeometry>"); g.parts.forEach { geom(b, it) }; b.append("</MultiGeometry>") }
        }
    }
}

internal object Gpx {
    private fun pt(e: Element) = GeoPoint(e.getAttribute("lat").toDouble(), e.getAttribute("lon").toDouble(), e.child("ele")?.text?.toDoubleOrNull())
    private fun props(e: Element) = listOf("desc", "cmt", "time", "sym", "type")
        .mapNotNull { k -> e.child(k)?.text?.takeIf { it.isNotEmpty() }?.let { k to it } }.toMap()

    fun read(bytes: ByteArray): GisData {
        val root = parse(bytes)
        if (root.local != "gpx") throw GisFormatException("O arquivo não é um GPX")
        val warnings = ArrayList<String>()
        val out = ArrayList<Feature>()
        fun line(p: List<GeoPoint>) = if (p.size >= 2) Geometry.Line(p) else { warnings += "Trecho com menos de 2 pontos ignorado"; null }
        for (e in root.children) when (e.local) {
            "wpt" -> out += Feature(Geometry.Point(pt(e)), e.child("name")?.text, props(e))
            "rte" -> line(e.children.filter { it.local == "rtept" }.map(::pt))?.let { out += Feature(it, e.child("name")?.text, props(e)) }
            "trk" -> {
                val parts = e.children.filter { it.local == "trkseg" }.mapNotNull { s -> line(s.children.filter { it.local == "trkpt" }.map(::pt)) }
                if (parts.isNotEmpty()) out += Feature(parts.singleOrNull() ?: Geometry.Multi(parts), e.child("name")?.text, props(e))
            }
        }
        return GisData(out, warnings)
    }

    fun write(data: List<Feature>, name: String): GisExport {
        val w = LinkedHashSet<String>()
        fun tag(t: String, p: GeoPoint, inner: String = "") = "<$t lat=\"${p.lat}\" lon=\"${p.lon}\">${p.alt?.let { "<ele>$it</ele>" }.orEmpty()}$inner</$t>"
        val wpts = StringBuilder(); val trks = StringBuilder()
        for (f in data) {
            // O esquema GPX exige esta ordem: ele, name, cmt, desc.
            val desc = f.properties["desc"] ?: f.properties["description"]
            val meta = f.name?.let { "<name>${esc(it)}</name>" }.orEmpty() + desc?.let { "<desc>${esc(it)}</desc>" }.orEmpty()
            if (f.properties.keys.any { it != "desc" && it != "description" }) w += "GPX não guarda atributos: só nome e descrição foram exportados"
            val segs = ArrayList<List<GeoPoint>>()
            for (g in f.geometry.flatten()) when (g) {
                is Geometry.Point -> wpts.append(tag("wpt", g.p, meta)).append('\n')
                is Geometry.Line -> segs += g.points
                is Geometry.Polygon -> { w += "GPX não tem polígonos: os contornos viraram trilhas fechadas"; g.polygon.rings.forEach { segs += it + it.first() } }
                is Geometry.Multi -> Unit
            }
            if (segs.isNotEmpty()) trks.append("<trk>$meta").append(segs.joinToString("") { s -> "<trkseg>" + s.joinToString("") { tag("trkpt", it) } + "</trkseg>" }).append("</trk>\n")
        }
        val xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"Dennys Mapper\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n" +
            "<metadata><name>${esc(name)}</name></metadata>\n$wpts$trks</gpx>\n"
        return GisExport(xml.toByteArray(), w.toList())
    }
}
