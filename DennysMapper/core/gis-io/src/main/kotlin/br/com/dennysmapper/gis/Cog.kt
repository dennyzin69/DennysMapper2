package br.com.dennysmapper.gis

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.FutureTask
import java.util.zip.Inflater

/** Busca um pedaço de um arquivo: endereço, início e tamanho. Pode devolver menos no fim do arquivo. */
fun interface RangeFetcher { fun get(url: String, from: Long, length: Int): ByteArray }

/**
 * Leitor de GeoTIFF em blocos com visões reduzidas (COG), RGB de 8 bits. Baixa só os blocos pedidos.
 * Aceita TIFF comum e BigTIFF, sem compressão ou com DEFLATE, com ou sem preditor horizontal.
 */
class Cog(val url: String, private val fetch: RangeFetcher) {
    class Level internal constructor(
        val width: Int, val height: Int, val tileW: Int, val tileH: Int, internal val bands: Int, internal val compression: Int, internal val predictor: Int,
        internal val offsets: Entry, internal val counts: Entry,
    ) {
        val across get() = (width + tileW - 1) / tileW
        val down get() = (height + tileH - 1) / tileH
    }

    internal class Entry(val type: Int, val count: Long, val at: Long)

    private val pages = ConcurrentHashMap<Long, FutureTask<ByteArray>>()
    private var big = false
    private var order = ByteOrder.LITTLE_ENDIAN
    val levels: List<Level>
    val epsg: Int
    val originX: Double
    val originY: Double
    /** Tamanho do ponto na imagem inteira, na unidade do sistema de coordenadas. */
    val pixelX: Double
    val pixelY: Double

    init {
        val head = bytes(0, 16)
        order = when (String(head, 0, 2, Charsets.US_ASCII)) { "II" -> ByteOrder.LITTLE_ENDIAN; "MM" -> ByteOrder.BIG_ENDIAN; else -> error("O arquivo não é TIFF") }
        val b = ByteBuffer.wrap(head).order(order)
        big = when (b.getShort(2).toInt()) { 42 -> false; 43 -> true; else -> error("O arquivo não é TIFF") }
        var next = if (big) b.getLong(8) else b.getInt(4).toLong() and 0xFFFFFFFFL
        val found = ArrayList<Level>()
        var scale: DoubleArray? = null; var tie: DoubleArray? = null; var keys: LongArray? = null
        var guard = 0
        while (next != 0L && guard++ < 40) {
            val n: Int
            val start: Long
            if (big) { n = buffer(next, 8).getLong(0).toInt(); start = next + 8 } else { n = buffer(next, 2).getShort(0).toInt() and 0xFFFF; start = next + 2 }
            require(n in 1..500) { "Cabeçalho TIFF inválido" }
            val size = if (big) 20 else 12
            val t = buffer(start, n * size + if (big) 8 else 4)
            val e = HashMap<Int, Entry>()
            for (i in 0 until n) {
                val p = i * size
                val type = t.getShort(p + 2).toInt()
                val count = if (big) t.getLong(p + 4) else t.getInt(p + 4).toLong() and 0xFFFFFFFFL
                val inline = count * width(type) <= if (big) 8 else 4
                val field = p + if (big) 12 else 8
                e[t.getShort(p).toInt() and 0xFFFF] = Entry(type, count, if (inline) start + field else if (big) t.getLong(field) else t.getInt(field).toLong() and 0xFFFFFFFFL)
            }
            fun one(tag: Int, default: Int) = e[tag]?.let { longs(it, 0, 1)[0].toInt() } ?: default
            // Bit 2 marca máscara de transparência, que não é imagem.
            if (one(254, 0) and 4 == 0 && 324 in e && 325 in e) {
                require(one(284, 1) == 1 && one(258, 8) == 8 && one(277, 1) >= 3) { "Tipo de imagem não aceito" }
                found += Level(one(256, 0), one(257, 0), one(322, 0), one(323, 0), one(277, 3), one(259, 1), one(317, 1), e[324]!!, e[325]!!)
            }
            if (scale == null) scale = e[33550]?.let { doubles(it) }
            if (tie == null) tie = e[33922]?.let { doubles(it) }
            if (keys == null) keys = e[34735]?.let { longs(it, 0, it.count.toInt()) }
            next = if (big) t.getLong(n * size) else t.getInt(n * size).toLong() and 0xFFFFFFFFL
        }
        levels = found.sortedByDescending { it.width }
        require(levels.isNotEmpty() && levels.all { it.width > 0 && it.tileW in 16..4096 && it.tileH in 16..4096 }) { "Imagem sem blocos" }
        val s = scale ?: error("Imagem sem posição"); val o = tie ?: error("Imagem sem posição"); val k = keys ?: error("Imagem sem sistema de coordenadas")
        pixelX = s[0]; pixelY = s[1]
        originX = o[3] - o[0] * s[0]; originY = o[4] + o[1] * s[1]
        val codes = (4 until k.size - 3 step 4).associate { k[it].toInt() to k[it + 3].toInt() }
        epsg = codes[3072] ?: codes[2048] ?: 0
    }

    /** Bloco em RGB, 3 bytes por ponto. Nulo onde o arquivo não guarda nada. */
    fun tile(level: Level, x: Int, y: Int): ByteArray? {
        if (x !in 0 until level.across || y !in 0 until level.down) return null
        val i = y.toLong() * level.across + x
        val at = longs(level.offsets, i, 1)[0]
        val size = longs(level.counts, i, 1)[0].toInt()
        if (at == 0L || size <= 0) return null
        require(size < 40_000_000) { "Bloco grande demais" }
        val raw = fetch.get(url, at, size)
        require(raw.size == size) { "Bloco incompleto" }
        val n = level.bands
        val data = when (level.compression) {
            1 -> raw
            8, 32946 -> inflate(raw, level.tileW * level.tileH * n)
            else -> error("Compressão ${level.compression} não aceita")
        }
        if (level.predictor == 2) for (r in 0 until level.tileH) {
            val row = r * level.tileW * n
            for (c in row + n until row + level.tileW * n) data[c] = (data[c] + data[c - n]).toByte()
        }
        if (n == 3) return data
        val out = ByteArray(level.tileW * level.tileH * 3)
        for (p in 0 until level.tileW * level.tileH) { out[p * 3] = data[p * n]; out[p * 3 + 1] = data[p * n + 1]; out[p * 3 + 2] = data[p * n + 2] }
        return out
    }

    private fun inflate(raw: ByteArray, size: Int): ByteArray {
        val out = ByteArray(size)
        val z = Inflater()
        try {
            z.setInput(raw)
            var n = 0
            while (n < size) { val k = z.inflate(out, n, size - n); if (k == 0) break; n += k }
            require(n == size) { "Bloco corrompido" }
        } finally { z.end() }
        return out
    }

    private fun width(type: Int) = when (type) { 1, 2, 6, 7 -> 1; 3, 8 -> 2; 4, 9, 11, 13 -> 4; else -> 8 }

    private fun longs(e: Entry, first: Long, n: Int): LongArray {
        val w = width(e.type)
        val b = buffer(e.at + first * w, n * w)
        return LongArray(n) { when (w) { 1 -> b.get(it).toLong() and 0xFF; 2 -> b.getShort(it * 2).toLong() and 0xFFFF; 4 -> b.getInt(it * 4).toLong() and 0xFFFFFFFFL; else -> b.getLong(it * 8) } }
    }

    private fun doubles(e: Entry) = buffer(e.at, e.count.toInt() * 8).let { b -> DoubleArray(e.count.toInt()) { b.getDouble(it * 8) } }
    private fun buffer(at: Long, n: Int) = ByteBuffer.wrap(bytes(at, n)).order(order)

    /** O cabeçalho e as tabelas vêm em páginas guardadas, para não pedir o mesmo pedaço duas vezes. */
    private fun bytes(at: Long, n: Int): ByteArray {
        val out = ByteArray(n)
        var done = 0
        while (done < n) {
            val page = (at + done) / PAGE
            val task = pages.computeIfAbsent(page) { FutureTask { fetch.get(url, page * PAGE, PAGE) } }
            task.run()
            val p = try { task.get() } catch (e: java.util.concurrent.ExecutionException) { pages.remove(page, task); throw e.cause ?: e }
            val from = ((at + done) % PAGE).toInt()
            val k = minOf(n - done, p.size - from)
            require(k > 0) { "Arquivo menor que o esperado" }
            p.copyInto(out, done, from, from + k)
            done += k
        }
        return out
    }

    private companion object { const val PAGE = 65_536 }
}
