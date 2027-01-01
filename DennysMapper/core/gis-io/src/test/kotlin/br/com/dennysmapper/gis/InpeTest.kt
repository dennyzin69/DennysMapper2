package br.com.dennysmapper.gis

import org.junit.Assert.*
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import javax.imageio.ImageIO
import kotlin.math.abs

class InpeTest {
    private val file = (javaClass.getResource("/cog.tif")?.readBytes() ?: File("core/gis-io/src/test/resources/cog.tif").readBytes())
    private fun item(id: String, west: Double) = """{"id":"CBERS4A_WPM_PCA_RGB321_$id","bbox":[$west,-3.95,-38.4,-3.7],"assets":{"tci":{"href":"https://data.inpe.br/$id.tif"}}}"""
    private val json = """{"features":[${item("20260801", -38.7)},${item("20270101", -38.7)},${item("20270102", 0.0)}]}"""

    @Test fun lePosicaoECoresDoArquivo() {
        val c = Cog("x") { _, from, n -> file.copyOfRange(from.toInt(), minOf(file.size, from.toInt() + n)) }
        assertEquals(32724, c.epsg); assertEquals(540000.0, c.originX, 1e-6); assertEquals(2.0, c.pixelX, 1e-9)
        val l = c.levels.first(); assertEquals(1200, l.width); assertTrue(c.levels.size > 1)
        val t = c.tile(l, 1, 1)!!; val p = (10 * l.tileW + 20) * 3
        assertEquals((512 + 20) / 8 + 20, t[p].toInt() and 255); assertEquals((512 + 10) / 8 + 30, t[p + 1].toInt() and 255); assertEquals(90, t[p + 2].toInt())
        assertNull(c.tile(l, 9, 0))
    }

    @Test fun montaOBlocoNoLugarCertoEPulaCenaComDefeito() {
        val asked = ArrayList<String>()
        val m = InpeImagery({ u, from, n -> if ("20270101" in u) error("fora do ar"); synchronized(asked) { asked += u }; file.copyOfRange(from.toInt(), minOf(file.size, from.toInt() + n)) }, { json })
        // Centro da imagem de teste: UTM 24S 541200 E, 9578900 N.
        val g = br.com.dennysmapper.geo.Crs.fromEpsg(32724).toWgs84(541200.0, 9578900.0)
        val n = 1 shl 16
        val fx = (g.lon + 180) / 360 * n; val s = kotlin.math.sin(Math.toRadians(g.lat)); val fy = (0.5 - kotlin.math.ln((1 + s) / (1 - s)) / (4 * Math.PI)) * n
        val px = m.render(16, fx.toInt(), fy.toInt())!!
        val c = px[((fy % 1) * 256).toInt() * 256 + ((fx % 1) * 256).toInt()]
        assertTrue("${c shr 16 and 255}", abs((c shr 16 and 255) - (600 / 8 + 20)) <= 1); assertTrue(abs((c shr 8 and 255) - (550 / 8 + 30)) <= 1)
        assertTrue(asked.all { "20260801" in it })
        assertNull(m.render(16, fx.toInt() - 40, fy.toInt()))
    }

    /** Só no GitHub: baixa do servidor de verdade e deixa a imagem no relatório. Servidor fora do ar não reprova a compilação. */
    @Test fun servidorDeVerdade() {
        val out = File(System.getenv("INPE_OUT") ?: return).apply { mkdirs() }
        val note = StringBuilder()
        fun open(u: String) = (URL(u).openConnection() as HttpURLConnection).apply { connectTimeout = 15_000; readTimeout = 30_000 }
        var bytes = 0L; var calls = 0
        val m = InpeImagery({ u, from, n ->
            val c = open(u); c.setRequestProperty("Range", "bytes=$from-${from + n - 1}"); check(c.responseCode == 206) { "resposta ${c.responseCode}" }
            c.inputStream.use { it.readBytes() }.also { synchronized(note) { bytes += it.size; calls++ } }
        }, { open(it).inputStream.use { s -> s.readBytes() }.toString(Charsets.UTF_8) }, { synchronized(note) { note.appendLine(it) } })
        for ((name, lat, lon) in listOf(Triple("ceara", -4.93, -37.97), Triple("maranhao", -2.75, -44.05), Triple("goias", -17.79, -50.92))) for (z in listOf(14, 16)) runCatching {
            val n = 1 shl z; val s = kotlin.math.sin(Math.toRadians(lat))
            val x0 = ((lon + 180) / 360 * n).toInt(); val y0 = ((0.5 - kotlin.math.ln((1 + s) / (1 - s)) / (4 * Math.PI)) * n).toInt()
            val start = System.currentTimeMillis(); bytes = 0; calls = 0
            val image = BufferedImage(768, 768, BufferedImage.TYPE_INT_RGB)
            val jobs = (0 until 9).map { k -> Thread { runCatching { m.render(z, x0 + k % 3, y0 + k / 3)?.let { p -> synchronized(image) { image.setRGB(k % 3 * 256, k / 3 * 256, 256, 256, p, 0, 256) } } }.onFailure { e -> synchronized(note) { note.appendLine("$name $z: $e") } } }.apply { start() } }
            jobs.forEach { it.join(120_000) }
            ImageIO.write(image, "jpg", File(out, "$name-$z.jpg"))
            synchronized(note) { note.appendLine("$name zoom $z: ${m.sceneAt(z, x0, y0)}, ${System.currentTimeMillis() - start} ms, $calls pedidos, ${bytes / 1000} kB") }
        }.onFailure { e -> synchronized(note) { note.appendLine("$name $z: $e") } }
        File(out, "inpe.txt").writeText(note.toString())
    }
}
