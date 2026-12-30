package br.com.dennysmapper.gis

import br.com.dennysmapper.geo.Crs
import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.GeoPolygon
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.text.Normalizer

/** Leitura e escrita de Shapefile (ESRI, 1998) em ZIP: .shp, .shx, .dbf, .prj e .cpg. */
internal object Shapefile {
    // ---------- Leitura ----------

    fun readZip(bytes: ByteArray): GisData {
        val files = unzip(bytes) { n -> n.substringAfterLast('.').lowercase() in setOf("shp", "dbf", "prj", "cpg") }.mapKeys { it.key.lowercase() }
        val layers = files.keys.filter { it.endsWith(".shp") }
        if (layers.isEmpty()) throw GisFormatException("O ZIP não contém arquivo .shp")
        val features = ArrayList<Feature>(); val warnings = ArrayList<String>(); val crsNames = LinkedHashSet<String>()
        for (l in layers) {
            val base = l.removeSuffix(".shp")
            val prj = files["$base.prj"]
                ?: throw GisFormatException("Falta o .prj de \"${base.substringAfterLast('/')}\": sem ele não dá para saber o sistema de coordenadas")
            val crs = Crs.fromWkt(String(prj, Charsets.UTF_8).removePrefix("\uFEFF"))
            crsNames += crs.name
            val cpg = files["$base.cpg"]?.let { String(it).trim() }
            val rows = files["$base.dbf"]?.let { readDbf(it, charset(cpg)) }
            if (rows == null) warnings += "Sem .dbf: a camada \"$base\" veio sem atributos"
            val geoms = readShp(files.getValue(l), crs)
            if (rows != null && rows.size != geoms.size) warnings += "Número de atributos (${rows.size}) difere do de geometrias (${geoms.size})"
            geoms.forEachIndexed { i, g ->
                val row = rows?.getOrNull(i).orEmpty()
                if (g == null) warnings += "Registro ${i + 1} sem geometria ignorado"
                else {
                    val key = row.keys.firstOrNull { it.lowercase() in setOf("name", "nome") }
                    val name = key?.let { row[it] } as? String
                    features += Feature(g, name, if (name != null) row - key else row)
                }
            }
        }
        return GisData(features, warnings, crsNames.joinToString())
    }

    private fun charset(cpg: String?): Charset = when {
        cpg == null -> Charsets.ISO_8859_1
        cpg.all { it.isDigit() } -> runCatching { Charset.forName(if (cpg == "65001") "UTF-8" else if (cpg.startsWith("8859")) "ISO-8859-${cpg.drop(4)}" else "windows-$cpg") }.getOrDefault(Charsets.ISO_8859_1)
        else -> runCatching { Charset.forName(cpg) }.getOrDefault(Charsets.ISO_8859_1)
    }

    private fun readShp(bytes: ByteArray, crs: Crs): List<Geometry?> {
        val b = ByteBuffer.wrap(bytes)
        if (bytes.size < 100 || b.getInt(0) != 9994) throw GisFormatException("Arquivo .shp inválido")
        val out = ArrayList<Geometry?>()
        var pos = 100
        while (pos + 8 <= bytes.size) {
            val len = b.order(ByteOrder.BIG_ENDIAN).getInt(pos + 4).toLong() * 2
            if (len < 4 || pos + 8 + len > bytes.size) throw GisFormatException("Registro .shp truncado")
            out += record(ByteBuffer.wrap(bytes, pos + 8, len.toInt()).slice().order(ByteOrder.LITTLE_ENDIAN), crs)
            pos += 8 + len.toInt()
        }
        return out
    }

    private fun record(b: ByteBuffer, crs: Crs): Geometry? {
        val type = b.getInt(0)
        if (type == 0) return null
        val hasZ = type in 11..18
        fun pt(off: Int, zOff: Int?) = crs.toWgs84(b.getDouble(off), b.getDouble(off + 8)).copy(alt = zOff?.let { b.getDouble(it) })
        return when (type % 10) {
            1 -> Geometry.Point(pt(4, if (hasZ) 20 else null))
            8 -> {
                val n = count(b, 36, 16)
                val z = 40 + 16 * n + 16
                Geometry.Multi((0 until n).map { Geometry.Point(pt(40 + 16 * it, if (hasZ) z + 8 * it else null)) })
            }
            3, 5 -> {
                val parts = count(b, 36, 4); val n = count(b, 40, 16)
                val p0 = 44 + 4 * parts
                val z = p0 + 16 * n + 16
                val starts = (0 until parts).map { b.getInt(44 + 4 * it) } + n
                val rings = starts.zipWithNext { s, e -> (s until e).map { pt(p0 + 16 * it, if (hasZ) z + 8 * it else null) } }
                val g = if (type % 10 == 3) rings.filter { it.size >= 2 }.map { Geometry.Line(it) }
                else polygons(rings.filter { r -> r.distinctBy { it.lat to it.lon }.size >= 3 }).map { Geometry.Polygon(it) }
                if (g.isEmpty()) null else g.singleOrNull() ?: Geometry.Multi(g)
            }
            else -> throw GisFormatException("Tipo de geometria $type não suportado")
        }
    }

    private fun count(b: ByteBuffer, off: Int, size: Int) = b.getInt(off).also {
        if (it < 0 || it.toLong() * size > b.capacity()) throw GisFormatException("Contagem inválida no .shp")
    }

    /** No Shapefile o anel externo é horário e os furos, anti-horários. */
    private fun polygons(rings: List<List<GeoPoint>>): List<GeoPolygon> {
        fun area(r: List<GeoPoint>): Double { val o = r[0]; return r.indices.sumOf { i -> val a = r[i]; val c = r[(i + 1) % r.size]; (a.lon - o.lon) * (c.lat - o.lat) - (c.lon - o.lon) * (a.lat - o.lat) } }
        fun contains(r: List<GeoPoint>, p: GeoPoint): Boolean {
            var c = false
            for (i in r.indices) { val a = r[i]; val q = r[(i + 1) % r.size]
                if ((a.lat > p.lat) != (q.lat > p.lat) && p.lon < (q.lon - a.lon) * (p.lat - a.lat) / (q.lat - a.lat) + a.lon) c = !c }
            return c
        }
        val outers = rings.filter { area(it) < 0 }
        if (outers.isEmpty()) return rings.map { GeoPolygon(it) }
        val holes = outers.map { ArrayList<List<GeoPoint>>() }
        val orphans = ArrayList<List<GeoPoint>>()
        for (h in rings.filter { area(it) >= 0 }) {
            // Menor externo que contém a maioria dos vértices: um furo pode tocar a borda.
            val i = outers.indices.filter { o -> h.count { contains(outers[o], it) } * 2 > h.size }.maxByOrNull { area(outers[it]) }
            if (i != null) holes[i] += h else orphans += h
        }
        return outers.mapIndexed { i, o -> GeoPolygon(o, holes[i]) } + orphans.map { GeoPolygon(it) }
    }

    /** Linhas marcadas como excluídas são mantidas para não desalinhar a relação com o .shp. */
    private fun readDbf(bytes: ByteArray, cs: Charset): List<Map<String, Any?>> {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val rows = b.getInt(4); val head = b.getShort(8).toInt() and 0xFFFF; val size = b.getShort(10).toInt() and 0xFFFF
        class Col(val name: String, val type: Char, val off: Int, val len: Int, val dec: Int)
        val cols = ArrayList<Col>()
        var off = 1; var p = 32
        while (p + 32 <= head && bytes[p] != 0x0D.toByte()) {
            val len = bytes[p + 16].toInt() and 0xFF
            val end = (p until p + 11).firstOrNull { bytes[it] == 0.toByte() } ?: (p + 11)
            cols += Col(String(bytes, p, end - p, cs).trim(), bytes[p + 11].toInt().toChar(), off, len, bytes[p + 17].toInt())
            off += len; p += 32
        }
        if (rows < 0 || size < off || head.toLong() + rows.toLong() * size > bytes.size + 1L) throw GisFormatException("Arquivo .dbf truncado")
        return (0 until rows).map { r ->
            cols.associate { c ->
                val s = String(bytes, head + r * size + c.off, c.len, cs).trim { it == ' ' || it == '\u0000' }
                c.name to when (c.type) {
                    'N', 'F' -> if (c.dec == 0) s.toLongOrNull() ?: s.toDoubleOrNull() else s.toDoubleOrNull()
                    'L' -> when (s.uppercase()) { "T", "Y" -> true; "F", "N" -> false; else -> null }
                    'D' -> s.takeIf { it.length == 8 }?.let { "${it.take(4)}-${it.substring(4, 6)}-${it.drop(6)}" }
                    else -> s.ifEmpty { null }
                }
            }
        }
    }

    // ---------- Escrita ----------

    fun writeZip(data: List<Feature>, name: String): GisExport {
        val base = Normalizer.normalize(name, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("[^A-Za-z0-9_-]+"), "_").trim('_').ifEmpty { "dados" }
        val layers = linkedMapOf<String, ArrayList<Pair<List<Geometry>, Feature>>>()
        for (f in data) f.geometry.flatten().groupBy {
            when (it) { is Geometry.Point -> "pontos"; is Geometry.Line -> "linhas"; else -> "poligonos" }
        }.forEach { (k, parts) ->
            val l = layers.getOrPut(k) { ArrayList() }
            // Ponto simples por registro é o que todo SIG lê; por isso multiponto vira vários registros.
            if (k == "pontos") parts.forEach { l += listOf(it) to f } else l += parts to f
        }
        if (layers.isEmpty()) throw GisFormatException("Nada para exportar")
        val w = LinkedHashSet<String>()
        val files = LinkedHashMap<String, ByteArray>()
        if (layers.size > 1) w += "Shapefile aceita um tipo de geometria por arquivo: foram geradas ${layers.size} camadas"
        for ((k, items) in layers) {
            val n = "${base}_$k"
            val (shp, shx) = writeShp(k, items.map { it.first })
            files["$n.shp"] = shp; files["$n.shx"] = shx
            files["$n.dbf"] = writeDbf(items.map { it.second }, w)
            files["$n.prj"] = Crs.WGS84_WKT.toByteArray(); files["$n.cpg"] = "UTF-8".toByteArray()
        }
        return GisExport(zip(files), w.toList())
    }

    private fun writeShp(kind: String, items: List<List<Geometry>>): Pair<ByteArray, ByteArray> {
        val parts = items.map { gs -> gs.flatMap { g -> when (g) {
            is Geometry.Point -> listOf(listOf(g.p))
            is Geometry.Line -> listOf(g.points)
            is Geometry.Polygon -> listOf(closedRing(g.polygon.outer, false)) + g.polygon.holes.map { closedRing(it, true) }
            is Geometry.Multi -> error("geometria não achatada")
        } } }
        val all = parts.flatten().flatten()
        val z = all.any { it.alt != null }
        val type = (when (kind) { "pontos" -> 1; "linhas" -> 3; else -> 5 }) + if (z) 10 else 0
        val recs = parts.map { rings ->
            val pts = rings.flatten()
            val alts = pts.map { it.alt ?: 0.0 }
            if (kind == "pontos") le(if (z) 36 else 20) { putInt(type); putDouble(pts[0].lon); putDouble(pts[0].lat); if (z) { putDouble(alts[0]); putDouble(0.0) } }
            else le(44 + 4 * rings.size + 16 * pts.size + if (z) 16 + 8 * pts.size else 0) {
                putInt(type); bbox(pts); putInt(rings.size); putInt(pts.size)
                var s = 0
                rings.forEach { putInt(s); s += it.size }
                pts.forEach { putDouble(it.lon); putDouble(it.lat) }
                if (z) { putDouble(alts.minOf { it }); putDouble(alts.maxOf { it }); alts.forEach { putDouble(it) } }
            }
        }
        fun header(size: Int) = ByteBuffer.allocate(100).apply {
            putInt(0, 9994); putInt(24, size / 2)
            order(ByteOrder.LITTLE_ENDIAN); position(28); putInt(1000); putInt(type); bbox(all)
            if (z) { putDouble(all.minOf { it.alt ?: 0.0 }); putDouble(all.maxOf { it.alt ?: 0.0 }) }
        }.array()
        val shp = ByteArrayOutputStream(); val shx = ByteArrayOutputStream()
        shp.write(header(100 + recs.sumOf { 8 + it.size })); shx.write(header(100 + 8 * recs.size))
        recs.forEachIndexed { i, r ->
            shx.write(ByteBuffer.allocate(8).putInt(shp.size() / 2).putInt(r.size / 2).array())
            shp.write(ByteBuffer.allocate(8).putInt(i + 1).putInt(r.size / 2).array()); shp.write(r)
        }
        return shp.toByteArray() to shx.toByteArray()
    }

    private fun le(size: Int, f: ByteBuffer.() -> Unit) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(f).array()
    private fun ByteBuffer.bbox(p: List<GeoPoint>) { putDouble(p.minOf { it.lon }); putDouble(p.minOf { it.lat }); putDouble(p.maxOf { it.lon }); putDouble(p.maxOf { it.lat }) }

    private fun writeDbf(rows: List<Feature>, w: MutableSet<String>): ByteArray {
        val table = rows.map { f -> (if (f.name != null) mapOf<String, Any?>("name" to f.name) else emptyMap()) + f.properties.filterKeys { it != "name" || f.name == null } }
        val keys = table.flatMap { it.keys }.distinct().ifEmpty { listOf("id") }
        if (keys.size > 255) throw GisFormatException("Shapefile aceita no máximo 255 atributos")
        class Col(val key: String, val field: ByteArray, val type: Char, val len: Int, val dec: Int, val cells: List<ByteArray>)
        val used = HashSet<String>()
        val cols = keys.map { k ->
            val clean = Normalizer.normalize(k, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("[^A-Za-z0-9_]"), "_").ifEmpty { "campo" }
            var field = clean.take(10); var i = 1
            while (!used.add(field.uppercase())) { val s = "_${i++}"; field = clean.take(10 - s.length) + s }
            if (field != k) w += "Atributo \"$k\" renomeado para \"$field\" (limite do Shapefile)"
            val v = if (keys == listOf("id") && table.all { it.isEmpty() }) List(rows.size) { (it + 1).toLong() } else table.map { it[k] }
            val present = v.filterNotNull()
            val isLong = present.isNotEmpty() && present.all { it is Long || it is Int } && present.all { it.toString().length <= 18 }
            val decimals = if (!isLong && present.isNotEmpty() && present.all { it is Number && it.toDouble().isFinite() }) present.map { BigDecimal(it.toString()).stripTrailingZeros() } else null
            val scale = decimals?.maxOf { maxOf(it.scale(), 1) }
            fun ascii(f: (Any) -> String) = v.map { if (it == null) ByteArray(0) else f(it).toByteArray() }
            if (isLong) Col(k, field.toByteArray(), 'N', 18, 0, ascii { it.toString() })
            else if (scale != null && scale <= 15 && decimals.all { it.setScale(scale).toPlainString().length <= 24 })
                Col(k, field.toByteArray(), 'N', 24, scale, ascii { BigDecimal(it.toString()).setScale(scale).toPlainString() })
            else if (present.isNotEmpty() && present.all { it is Boolean }) Col(k, field.toByteArray(), 'L', 1, 0, v.map { (if (it == null) "?" else if (it == true) "T" else "F").toByteArray() })
            else {
                val cells = ascii { x ->
                    var s = x.toString()
                    if (s.toByteArray().size > 254) { w += "Texto longo do atributo \"$k\" cortado em 254 bytes"; while (s.toByteArray().size > 254) s = s.dropLast(if (s.last().isLowSurrogate()) 2 else 1) }
                    s
                }
                Col(k, field.toByteArray(), 'C', maxOf(1, cells.maxOf { it.size }), 0, cells)
            }
        }
        val head = 32 + 32 * cols.size + 1
        val size = 1 + cols.sumOf { it.len }
        if (size > 65535) throw GisFormatException("Atributos demais para um Shapefile")
        return le(head + size * rows.size + 1) {
            put(3); val t = java.util.Calendar.getInstance()
            put((t[java.util.Calendar.YEAR] - 1900).toByte()); put((t[java.util.Calendar.MONTH] + 1).toByte()); put(t[java.util.Calendar.DAY_OF_MONTH].toByte())
            putInt(rows.size); putShort(head.toShort()); putShort(size.toShort())
            cols.forEachIndexed { i, c -> position(32 + 32 * i); put(c.field); position(32 + 32 * i + 11); put(c.type.code.toByte()); position(32 + 32 * i + 16); put(c.len.toByte()); put(c.dec.toByte()) }
            position(head - 1); put(0x0D)
            for (r in rows.indices) {
                put(0x20)
                for (c in cols) { val cell = c.cells[r]; val pad = ByteArray(c.len - cell.size) { 0x20 }; if (c.type == 'N') { put(pad); put(cell) } else { put(cell); put(pad) } }
            }
            put(0x1A)
        }
    }
}
