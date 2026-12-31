package br.com.dennysmapper.app

import android.content.Context
import android.net.ConnectivityManager
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.tan

enum class BaseMap(val label: String, val maxZoom: Int, val offline: Boolean) {
    /** Sentinel-2 sem nuvens (EOX, 2016, CC BY 4.0). Resolução de 10 m: mostra talhões, não detalhes. */
    SATELLITE("Satélite", 14, true),
    STREETS("Ruas", 14, true),
    TERRAIN("Terreno", 14, true),
    /** Endereço informado pelo usuário, sob a licença que ele contratou; por isso não há download em massa. */
    CUSTOM("Satélite HD", 19, false);

    companion object { fun best(customTiles: String) = if (customTiles.isBlank()) SATELLITE else CUSTOM }
}

object MapStyles {
    const val STREETS_URL = "https://tiles.openfreemap.org/styles/liberty"
    /** Endereço simbólico: o conteúdo é gravado no banco do mapa antes do download. */
    const val SATELLITE_URL = "https://dennysmapper.invalid/satelite-v3.json"
    private const val TERRAIN_URL = "https://dennysmapper.invalid/terreno-v2.json"
    const val SATELLITE_TILES = "https://tiles.maps.eox.at/wmts/1.0.0/s2cloudless_3857/default/g/{z}/{y}/{x}.jpg"
    const val TERRAIN_TILES = "https://tiles.maps.eox.at/wmts/1.0.0/terrain-light_3857/default/g/{z}/{y}/{x}.jpg"
    val satellite = raster(
        SATELLITE_TILES, BaseMap.SATELLITE.maxZoom,
        "Sentinel-2 cloudless https://s2maps.eu por EOX IT Services GmbH (contém dados Copernicus Sentinel modificados 2016 e 2017)",
    )
    val terrain = raster(TERRAIN_TILES, BaseMap.TERRAIN.maxZoom, "Terrain Light: dados © OpenStreetMap e outros, renderização © EOX")

    /** Endereço do estilo e, se ele for montado pelo app, o conteúdo. */
    fun offlineStyle(base: BaseMap): Pair<String, String?> = when (base) {
        BaseMap.SATELLITE -> SATELLITE_URL to satellite
        BaseMap.TERRAIN -> TERRAIN_URL to terrain
        else -> STREETS_URL to null
    }

    fun custom(url: String) = raster(url, BaseMap.CUSTOM.maxZoom, when {
        "arcgis.com" in url -> "Powered by Esri. Fontes: Esri, Vantor, Earthstar Geographics e comunidade GIS"
        "maptiler.com" in url -> "© MapTiler © colaboradores do OpenStreetMap"
        else -> "Fonte do usuário"
    })

    /** Aceita só a chave da Esri ou do MapTiler e monta o endereço do satélite do provedor. */
    fun fromKey(typed: String): String = when {
        // Sem blankTile=false, a Esri devolve um aviso cinza onde não há imagem; com ele, fica o zoom anterior.
        Regex("AAP[A-Za-z0-9._-]{30,}").matches(typed) -> "https://ibasemaps-api.arcgis.com/arcgis/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}?blankTile=false&token=$typed"
        Regex("[A-Za-z0-9_]{16,}").matches(typed) -> "https://api.maptiler.com/tiles/satellite-v2/{z}/{x}/{y}.jpg?key=$typed"
        else -> typed
    }

    // Blocos de 256 pontos desenhados em 128: em telas densas a imagem fica nítida em vez de ampliada.
    private fun raster(url: String, maxZoom: Int, credit: String): String {
        val safe = url.replace("\\", "").replace("\"", "")
        return """{"version":8,"sources":{"base":{"type":"raster","tiles":["$safe"],"tileSize":128,"maxzoom":$maxZoom,"attribution":"$credit"}},
"layers":[{"id":"fundo","type":"background","paint":{"background-color":"#0B1013"}},{"id":"base","type":"raster","source":"base"}]}"""
    }
}

data class OfflineItem(val region: OfflineRegion, val name: String, val bytes: Long, val complete: Boolean)

/** Regiões baixadas. O MapLibre usa os blocos salvos sozinho quando não há internet. */
class OfflineMaps(private val context: Context) {
    private val manager get() = OfflineManager.getInstance(context)

    companion object {
        const val MIN_ZOOM = 8
        const val MAX_TILES = 4000L

        fun tileCount(south: Double, west: Double, north: Double, east: Double, maxZoom: Int): Long = (MIN_ZOOM..maxZoom).sumOf { z ->
            val n = 2.0.pow(z)
            fun x(lon: Double) = floor((lon + 180) / 360 * n).toLong()
            fun y(lat: Double) = floor((1 - asinh(tan(lat.coerceIn(-85.0, 85.0) * PI / 180)) / PI) / 2 * n).toLong()
            (x(east) - x(west) + 1) * (y(south) - y(north) + 1)
        }
    }

    fun list(done: (List<OfflineItem>) -> Unit, failed: (String) -> Unit) = manager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
        override fun onList(offlineRegions: Array<OfflineRegion>?) {
            val regions = offlineRegions.orEmpty()
            if (regions.isEmpty()) return done(emptyList())
            val items = ArrayList<OfflineItem>()
            var left = regions.size
            fun finish() { if (--left == 0) done(items.sortedBy { it.name }) }
            regions.forEach { r ->
                r.getStatus(object : OfflineRegion.OfflineRegionStatusCallback {
                    override fun onStatus(status: OfflineRegionStatus?) {
                        items += OfflineItem(r, String(r.metadata), status?.completedResourceSize ?: 0, status?.isComplete == true)
                        finish()
                    }

                    override fun onError(error: String?) { items += OfflineItem(r, String(r.metadata), 0, false); finish() }
                })
            }
        }

        override fun onError(error: String) = failed(error)
    })

    fun download(base: BaseMap, bounds: LatLngBounds, name: String, progress: (Int) -> Unit, done: () -> Unit, failed: (String) -> Unit) {
        val (url, content) = MapStyles.offlineStyle(base)
        if (content != null) {
            val now = System.currentTimeMillis() / 1000
            manager.putResourceWithUrl(url, content.toByteArray(), now, now + 10L * 365 * 86400, null, false)
        }
        val area = OfflineTilePyramidRegionDefinition(url, bounds, MIN_ZOOM.toDouble(), base.maxZoom.toDouble(), context.resources.displayMetrics.density)
        manager.createOfflineRegion(area, name.toByteArray(), object : OfflineManager.CreateOfflineRegionCallback {
            override fun onCreate(offlineRegion: OfflineRegion) {
                offlineRegion.setObserver(object : OfflineRegion.OfflineRegionObserver {
                    override fun onStatusChanged(status: OfflineRegionStatus) {
                        if (status.requiredResourceCount > 0) progress((100 * status.completedResourceCount / status.requiredResourceCount).toInt())
                        if (status.isComplete && status.isRequiredResourceCountPrecise) { offlineRegion.setDownloadState(OfflineRegion.STATE_INACTIVE); offlineRegion.setObserver(null); done() }
                    }

                    override fun onError(error: OfflineRegionError) = failed(error.message)
                    override fun mapboxTileCountLimitExceeded(limit: Long) = failed("Limite de blocos atingido")
                })
                offlineRegion.setDownloadState(OfflineRegion.STATE_ACTIVE)
            }

            override fun onError(error: String) = failed(error)
        })
    }

    fun delete(item: OfflineItem, done: () -> Unit, failed: (String) -> Unit) = item.region.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
        override fun onDelete() = done()
        override fun onError(error: String) = failed(error)
    })
}

/** Pede um bloco real ao servidor para explicar um mapa vazio em vez de mostrar tela escura. */
object MapProbe {
    /** Bloqueia: chamar fora da thread principal. Devolve o problema, ou null se o mapa responde. */
    fun problem(context: Context, base: BaseMap, customTiles: String, lat: Double, lon: Double): String? {
        if (context.getSystemService(ConnectivityManager::class.java).activeNetwork == null)
            return "Sem internet. Só aparecem as regiões que você baixou em Mapas."
        val template = when (base) {
            BaseMap.SATELLITE -> MapStyles.SATELLITE_TILES
            BaseMap.TERRAIN -> MapStyles.TERRAIN_TILES
            BaseMap.STREETS -> MapStyles.STREETS_URL
            BaseMap.CUSTOM -> customTiles
        }
        val z = 10
        val n = 2.0.pow(z)
        val x = floor((lon + 180) / 360 * n).toInt()
        val y = floor((1 - asinh(tan(lat.coerceIn(-85.0, 85.0) * PI / 180)) / PI) / 2 * n).toInt()
        return try {
            val c = URL(template.replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$y")).openConnection() as HttpURLConnection
            c.connectTimeout = 10_000; c.readTimeout = 10_000
            try {
                when {
                    c.responseCode == 401 || c.responseCode == 403 -> "O provedor recusou o acesso (${c.responseCode}). Confira a chave da fonte de mapa em Ajustes."
                    c.responseCode == 429 -> "O provedor limitou o uso por excesso de pedidos. Tente mais tarde ou use Ruas."
                    c.responseCode != 200 -> "O servidor de ${base.label} respondeu com erro ${c.responseCode}. Use outra camada por enquanto."
                    base != BaseMap.STREETS && c.contentType?.startsWith("image/") != true -> "O servidor de ${base.label} não devolveu uma imagem."
                    else -> null
                }
            } finally { c.disconnect() }
        } catch (e: java.io.IOException) {
            "Não consegui falar com o servidor de ${base.label}. Só aparecem as regiões baixadas."
        }
    }
}
