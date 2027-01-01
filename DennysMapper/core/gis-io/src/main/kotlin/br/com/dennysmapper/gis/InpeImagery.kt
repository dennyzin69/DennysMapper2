package br.com.dennysmapper.gis

import br.com.dennysmapper.geo.Crs
import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.Vec2
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Collections
import java.util.LinkedHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.floor
import kotlin.math.sinh

/** Uma passagem do satélite sobre uma região. */
data class Scene(val id: String, val url: String, val west: Double, val south: Double, val east: Double, val north: Double)

/**
 * Mapa em blocos de 256 pontos montado das imagens públicas do CBERS-4A (INPE, CC BY 4.0), de 2 m por ponto.
 * As cenas vêm com nuvens e falhas: para cada região de uns 10 km, compara as mais recentes e fica com a mais limpa.
 */
class InpeImagery(private val fetch: RangeFetcher, private val search: (String) -> String, private val log: (String) -> Unit = {}) {
    private class Open(val scene: Scene, val cog: Cog, val crs: Crs)

    private val found = Once<String, List<Scene>>(64)
    private val opened = Once<String, Open>(24)
    private val chosen = Once<String, List<Open>>(256)
    private val blocks = Once<String, ByteArray?>(28)

    /** Cores ARGB, transparente onde não há imagem. Nulo se o bloco inteiro está vazio. */
    fun render(z: Int, x: Int, y: Int): IntArray? {
        require(z in MIN_ZOOM..MAX_ZOOM)
        val down = z - CHOICE_ZOOM
        val out = IntArray(SIZE * SIZE)
        var missing = out.size
        // A segunda cena completa a borda da primeira.
        for (o in best(x shr down, y shr down)) {
            missing = paint(o, z, x, y, out)
            if (missing == 0) break
        }
        return if (missing == out.size) null else out
    }

    /** Nome da cena usada numa região, para os testes e o registro. */
    fun sceneAt(z: Int, x: Int, y: Int) = best(x shr (z - CHOICE_ZOOM), y shr (z - CHOICE_ZOOM)).firstOrNull()?.scene?.id

    private fun best(bx: Int, by: Int): List<Open> = chosen.get("$bx/$by") {
        val mid = geo(CHOICE_ZOOM, bx + 0.5, by + 0.5)
        val around = scenes(mid).filter { mid.lon in it.west..it.east && mid.lat in it.south..it.north }.take(CANDIDATES)
        val scored = ArrayList<Pair<Open, Double>>()
        for (s in around) {
            val r = runCatching { val o = open(s); o to dirt(o, bx, by) }.onFailure { log("INPE ${s.id}: ${it.message}") }.getOrNull() ?: continue
            scored += r
            // Limpa o bastante: não vale baixar mais para comparar.
            if (r.second < 0.03) break
        }
        if (scored.isEmpty() && around.isNotEmpty()) error("Nenhuma cena do INPE abriu")
        scored.sortedBy { it.second }.take(2).map { it.first }
    }

    private fun scenes(p: GeoPoint): List<Scene> {
        val a = floor(p.lon * 2) / 2; val b = floor(p.lat * 2) / 2
        return found.get("$a/$b") {
            val text = search("$SEARCH&bbox=$a,$b,${a + 0.5},${b + 0.5}&limit=100")
            parse(text).sortedByDescending { it.id.substringAfter("RGB321_") }
        }
    }

    private fun open(s: Scene) = opened.get(s.url) { val c = Cog(s.url, fetch); Open(s, c, Crs.fromEpsg(c.epsg)) }

    /** Fração da região sem imagem (peso maior) ou com branco de nuvem, medida numa visão reduzida. */
    private fun dirt(o: Open, bx: Int, by: Int): Double {
        val level = o.cog.levels.last { it === o.cog.levels.first() || o.cog.levels.first().width.toDouble() / it.width * 2 <= 70 }
        var empty = 0; var white = 0
        for (j in 0 until GRID) for (i in 0 until GRID) {
            val v = place(o, level, geo(CHOICE_ZOOM, bx + (i + 0.5) / GRID, by + (j + 0.5) / GRID))
            val c = sample(o, level, floor(v.x).toInt(), floor(v.y).toInt())
            if (c == 0) empty++ else if (minOf(c shr 16 and 0xFF, c shr 8 and 0xFF, c and 0xFF) > 205) white++
        }
        return (empty * 2.0 + white) / (GRID * GRID)
    }

    private fun paint(o: Open, z: Int, x: Int, y: Int, out: IntArray): Int {
        val full = o.cog.levels.first()
        val metres = 40_075_016.7 * kotlin.math.cos(geo(z, x + 0.5, y + 0.5).lat * PI / 180) / (1 shl z) / SIZE
        val level = o.cog.levels.last { it === full || full.width.toDouble() / it.width * 2 <= metres * 1.3 }
        // A conta exata é cara: faz numa malha de 32 em 32 pontos e interpola. Num bloco, o desvio é de milímetros.
        val n = SIZE / STEP
        val mesh = Array((n + 1) * (n + 1)) { k -> place(o, level, geo(z, x + (k % (n + 1)).toDouble() / n, y + (k / (n + 1)).toDouble() / n)) }
        var missing = 0
        for (r in 0 until SIZE) for (c in 0 until SIZE) {
            val at = r * SIZE + c
            if (out[at] != 0) continue
            val i = c / STEP; val j = r / STEP
            val u = (c % STEP + 0.5) / STEP; val v = (r % STEP + 0.5) / STEP
            val a = mesh[j * (n + 1) + i]; val b = mesh[j * (n + 1) + i + 1]; val d = mesh[(j + 1) * (n + 1) + i]; val e = mesh[(j + 1) * (n + 1) + i + 1]
            val px = (a.x * (1 - u) + b.x * u) * (1 - v) + (d.x * (1 - u) + e.x * u) * v
            val py = (a.y * (1 - u) + b.y * u) * (1 - v) + (d.y * (1 - u) + e.y * u) * v
            out[at] = smooth(o, level, px - 0.5, py - 0.5)
            if (out[at] == 0) missing++
        }
        return missing
    }

    /** Coluna e linha do lugar na visão escolhida. */
    private fun place(o: Open, level: Cog.Level, p: GeoPoint): Vec2 {
        val full = o.cog.levels.first()
        val m = o.crs.fromWgs84(p)
        return Vec2((m.x - o.cog.originX) / o.cog.pixelX * level.width / full.width, (o.cog.originY - m.y) / o.cog.pixelY * level.height / full.height)
    }

    private fun smooth(o: Open, level: Cog.Level, x: Double, y: Double): Int {
        val i = floor(x).toInt(); val j = floor(y).toInt()
        val a = sample(o, level, i, j); val b = sample(o, level, i + 1, j); val c = sample(o, level, i, j + 1); val d = sample(o, level, i + 1, j + 1)
        // Na borda da imagem não mistura cor com vazio.
        if (a == 0 || b == 0 || c == 0 || d == 0) return sample(o, level, floor(x + 0.5).toInt(), floor(y + 0.5).toInt())
        val u = x - i; val v = y - j
        fun mix(s: Int) = (((a shr s and 0xFF) * (1 - u) + (b shr s and 0xFF) * u) * (1 - v) + ((c shr s and 0xFF) * (1 - u) + (d shr s and 0xFF) * u) * v + 0.5).toInt()
        return (0xFF shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    private val recent = ThreadLocal<Pair<String, ByteArray?>>()

    private fun sample(o: Open, level: Cog.Level, x: Int, y: Int): Int {
        if (x < 0 || y < 0 || x >= level.width || y >= level.height) return 0
        val tx = x / level.tileW; val ty = y / level.tileH
        val last = recent.get()
        // Pontos vizinhos quase sempre estão no mesmo bloco.
        val code = tx.toLong() * 100_003 + ty
        val hit = lastCode.get()
        val t = if (last != null && hit != null && hit[0] == code && hit[1] == level.width.toLong() && last.first === o.scene.url) last.second
        else blocks.get("${o.scene.id}/${level.width}/$tx/$ty") { o.cog.tile(level, tx, ty) }.also { recent.set(o.scene.url to it); lastCode.set(longArrayOf(code, level.width.toLong())) }
        if (t == null) return 0
        val p = ((y % level.tileH) * level.tileW + x % level.tileW) * 3
        val r = t[p].toInt() and 0xFF; val g = t[p + 1].toInt() and 0xFF; val b = t[p + 2].toInt() and 0xFF
        return if (r or g or b == 0) 0 else (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private val lastCode = ThreadLocal<LongArray>()

    private fun geo(z: Int, x: Double, y: Double): GeoPoint {
        val n = (1 shl z).toDouble()
        return GeoPoint(atan(sinh(PI * (1 - 2 * y / n))) * 180 / PI, x / n * 360 - 180)
    }

    /** Guarda os últimos resultados e faz cada trabalho uma vez só, mesmo com vários pedidos ao mesmo tempo. Erro não fica guardado. */
    private class Once<K : Any, V>(private val max: Int) {
        private val done = Collections.synchronizedMap(object : LinkedHashMap<K, FutureTask<V>>(16, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<K, FutureTask<V>>) = size > max })
        fun get(k: K, make: () -> V): V {
            val t = synchronized(done) { done.getOrPut(k) { FutureTask(make) } }
            t.run()
            try { return t.get() } catch (e: ExecutionException) { synchronized(done) { if (done[k] === t) done.remove(k) }; throw e.cause ?: e }
        }
    }

    companion object {
        const val SIZE = 256
        const val MIN_ZOOM = 13
        /** No zoom 16 cada ponto do bloco já tem perto de 2 m. */
        const val MAX_ZOOM = 16
        private const val CHOICE_ZOOM = 12
        private const val CANDIDATES = 8
        private const val GRID = 24
        private const val STEP = 32
        private const val SEARCH = "https://data.inpe.br/bdc/stac/v1/search?collections=CB4A-WPM-PCA-FUSED-1"

        fun parse(text: String): List<Scene> = Json.parseToJsonElement(text).jsonObject["features"]?.jsonArray.orEmpty().mapNotNull { f ->
            runCatching {
                val o = f.jsonObject
                val b = o["bbox"]!!.jsonArray.map { it.jsonPrimitive.double }
                val url = o["assets"]!!.jsonObject["tci"]!!.jsonObject["href"]!!.jsonPrimitive.contentOrNull!!
                require(url.startsWith("https://data.inpe.br/"))
                Scene(o["id"]!!.jsonPrimitive.contentOrNull!!, url, b[0], b[1], b[2], b[3])
            }.getOrNull()
        }
    }
}
