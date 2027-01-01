package br.com.dennysmapper.app

import android.graphics.Bitmap
import br.com.dennysmapper.gis.InpeImagery
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.maplibre.android.module.http.HttpRequestUtil
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Entrega ao mapa as imagens de 2 m do INPE. O servidor público só tem os arquivos inteiros, então os blocos
 * são montados aqui, baixando apenas os pedaços que aparecem na tela. O resto do mapa segue o caminho normal.
 */
object InpeTiles {
    private const val HOST = "inpe.skymap.invalid"
    const val URL_TEMPLATE = "https://$HOST/v1/{z}/{x}/{y}"
    private var ready = false

    /** Chamar depois de iniciar o MapLibre e antes do primeiro mapa. */
    @Synchronized
    fun install(journal: Journal) {
        if (ready) return
        ready = true
        val source = InpeImagery(::range, ::text) { journal.add("Mapa", it) }
        val own = Interceptor { chain ->
            val request = chain.request()
            if (request.url.host != HOST) return@Interceptor chain.proceed(request)
            fun answer(code: Int, body: ByteArray, type: String) = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message(if (code == 200) "OK" else "Sem imagem")
                // O mapa guarda o bloco pronto no banco dele e não repete o trabalho.
                .header("Cache-Control", if (code == 200) "max-age=5184000" else "max-age=60").body(body.toResponseBody(type.toMediaType())).build()
            try {
                val (z, x, y) = request.url.pathSegments.takeLast(3).map { it.toInt() }
                val pixels = source.render(z, x, y)
                if (pixels == null) answer(404, ByteArray(0), "text/plain") else {
                    val clear = pixels.any { it == 0 }
                    val image = Bitmap.createBitmap(pixels, InpeImagery.SIZE, InpeImagery.SIZE, Bitmap.Config.ARGB_8888)
                    val out = ByteArrayOutputStream()
                    image.compress(if (clear) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, out)
                    image.recycle()
                    answer(200, out.toByteArray(), if (clear) "image/png" else "image/jpeg")
                }
            } catch (e: Exception) {
                journal.add("Mapa", "INPE: ${e.message ?: e.javaClass.simpleName}")
                answer(503, ByteArray(0), "text/plain")
            }
        }
        HttpRequestUtil.setOkHttpClient(OkHttpClient.Builder().dispatcher(Dispatcher().apply { maxRequestsPerHost = 20 }).addInterceptor(own).build())
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 15_000; readTimeout = 25_000 }

    private fun text(url: String): String {
        val c = open(url)
        try {
            check(c.responseCode == 200) { "a busca respondeu ${c.responseCode}" }
            return c.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8)
        } finally { c.disconnect() }
    }

    private fun range(url: String, from: Long, length: Int): ByteArray {
        val c = open(url)
        c.setRequestProperty("Range", "bytes=$from-${from + length - 1}")
        // Sem isto o Android pede gzip, e a faixa perderia o sentido.
        c.setRequestProperty("Accept-Encoding", "identity")
        // Sem 206 viria o arquivo inteiro, de gigabytes.
        if (c.responseCode != 206) { val code = c.responseCode; c.disconnect(); error("o servidor respondeu $code") }
        return c.inputStream.use { it.readBytes() }
    }
}
