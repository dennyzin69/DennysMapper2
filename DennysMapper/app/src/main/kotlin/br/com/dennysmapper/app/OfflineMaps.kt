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
    /** Satélite com ruas, rios, limites e nomes por cima. Usa o HD, se houver chave. */
    HYBRID("Híbrido", 14, true),
    /** Sentinel-2 sem nuvens (EOX, 2016, CC BY 4.0). Resolução de 10 m: mostra talhões, não detalhes. */
    SATELLITE("Satélite", 14, true),
    STREETS("Ruas", 14, true),
    TERRAIN("Terreno", 14, true),
    /** Endereço informado pelo usuário, sob a licença que ele contratou; por isso não há download em massa. */
    CUSTOM("Satélite HD", 19, false);

    /** Zoom mais fundo que o download alcança: as camadas de satélite incluem os blocos do INPE. */
    val deepest get() = if (this == HYBRID || this == SATELLITE) 16 else maxZoom
    /** A imagem gratuita, de 2 m, é a mais nítida que esta camada tem? */
    fun coarse(customTiles: String) = this == SATELLITE || (this == HYBRID && customTiles.isBlank())
}

object MapStyles {
    const val STREETS_URL = "https://tiles.openfreemap.org/styles/liberty"
    /** Endereço simbólico: o conteúdo é gravado no banco do mapa antes do download. */
    const val SATELLITE_URL = "https://dennysmapper.invalid/satelite-v4.json"
    private const val TERRAIN_URL = "https://dennysmapper.invalid/terreno-v2.json"
    const val SATELLITE_TILES = "https://tiles.maps.eox.at/wmts/1.0.0/s2cloudless_3857/default/g/{z}/{y}/{x}.jpg"
    const val TERRAIN_TILES = "https://tiles.maps.eox.at/wmts/1.0.0/terrain-light_3857/default/g/{z}/{y}/{x}.jpg"
    private const val HYBRID_URL = "https://dennysmapper.invalid/hibrido-v2.json"
    private const val SENTINEL = "Sentinel-2 cloudless https://s2maps.eu por EOX IT Services GmbH (contém dados Copernicus Sentinel modificados 2016 e 2017)"
    /** Ruas, rios e nomes em vetor: não perdem nitidez ao aproximar. */
    const val ROADS_URL = "https://tiles.openfreemap.org/planet"
    const val FONTS_URL = "https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf"
    /** De longe, o mosaico sem nuvens de 10 m; de perto, a imagem de 2 m do INPE por cima. */
    val satellite get() = """{"version":8,"sources":{"base":${source(SATELLITE_TILES, BaseMap.SATELLITE.maxZoom, SENTINEL)},"inpe":$INPE},
"layers":[{"id":"fundo","type":"background","paint":{"background-color":"#0B1013"}},{"id":"base","type":"raster","source":"base"},{"id":"inpe","type":"raster","source":"inpe"}]}"""
    private const val INPE = """{"type":"raster","tiles":["${InpeTiles.URL_TEMPLATE}"],"tileSize":128,"minzoom":14,"maxzoom":16,"attribution":"CBERS-4A WPM: INPE / Brazil Data Cube, CC BY 4.0"}"""
    val terrain = raster(TERRAIN_TILES, BaseMap.TERRAIN.maxZoom, "Terrain Light: dados © OpenStreetMap e outros, renderização © EOX")

    /** Endereço do estilo e, se ele for montado pelo app, o conteúdo. */
    fun offlineStyle(base: BaseMap): Pair<String, String?> = when (base) {
        BaseMap.HYBRID -> HYBRID_URL to hybrid("")
        BaseMap.SATELLITE -> SATELLITE_URL to satellite
        BaseMap.TERRAIN -> TERRAIN_URL to terrain
        else -> STREETS_URL to null
    }

    fun custom(url: String) = raster(url, BaseMap.CUSTOM.maxZoom, credit(url))

    private fun credit(url: String) = when {
        "arcgis.com" in url -> "Powered by Esri. Fontes: Esri, Vantor, Earthstar Geographics e comunidade GIS"
        "maptiler.com" in url -> "© MapTiler © colaboradores do OpenStreetMap"
        else -> "Fonte do usuário"
    }

    /** Aceita só a chave da Esri ou do MapTiler e monta o endereço do satélite do provedor. */
    fun fromKey(typed: String): String = when {
        // Sem blankTile=false, a Esri devolve um aviso cinza onde não há imagem; com ele, fica o zoom anterior.
        Regex("AAP[A-Za-z0-9._-]{30,}").matches(typed) -> "https://ibasemaps-api.arcgis.com/arcgis/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}?blankTile=false&token=$typed"
        Regex("[A-Za-z0-9_]{16,}").matches(typed) -> "https://api.maptiler.com/tiles/satellite-v2/{z}/{x}/{y}.jpg?key=$typed"
        else -> typed
    }

    /** O satélite embutido fica por baixo do HD: aparece onde o HD não tem imagem e nas regiões baixadas. */
    fun hybrid(hd: String): String {
        val sources = listOfNotNull(
            "\"base\":" + source(SATELLITE_TILES, BaseMap.SATELLITE.maxZoom, SENTINEL),
            if (hd.isBlank()) "\"inpe\":$INPE" else "\"hd\":" + source(hd, BaseMap.CUSTOM.maxZoom, credit(hd)),
            """"ruas":{"type":"vector","url":"$ROADS_URL","attribution":"OpenFreeMap © OpenMapTiles, dados © OpenStreetMap"}""",
        )
        val images = """{"id":"base","type":"raster","source":"base"}""" + if (hd.isBlank()) """,{"id":"inpe","type":"raster","source":"inpe"}""" else """,{"id":"hd","type":"raster","source":"hd"}"""
        return """{"version":8,"glyphs":"$FONTS_URL","sources":{${sources.joinToString(",")}},
"layers":[{"id":"fundo","type":"background","paint":{"background-color":"#0B1013"}},$images,$OVERLAY]}"""
    }

    private fun road(id: String, classes: String, minZoom: Int, color: String, widths: String, extra: String = "") =
        """{"id":"$id","type":"line","source":"ruas","source-layer":"transportation","minzoom":$minZoom,"filter":["match",["get","class"],[$classes],true,false],"layout":{"line-cap":"round","line-join":"round"},"paint":{"line-color":"$color","line-width":["interpolate",["exponential",1.5],["zoom"],$widths]$extra}}"""

    private fun text(id: String, layer: String, minZoom: Int, filter: String, field: String, size: String, more: String = "", color: String = "#FFFFFF") =
        """{"id":"$id","type":"symbol","source":"ruas","source-layer":"$layer","minzoom":$minZoom,"filter":$filter,"layout":{"text-field":$field,"text-font":["Noto Sans Regular"],"text-size":$size$more},"paint":{"text-color":"$color","text-halo-color":"#0B1013","text-halo-width":1.6}}"""

    private const val NAME = """["coalesce",["get","name:pt"],["get","name"]]"""
    private const val ANY = """["has","name"]"""
    private const val ALONG = ""","symbol-placement":"line""""
    private val OVERLAY = listOf(
        """{"id":"rios","type":"line","source":"ruas","source-layer":"waterway","minzoom":9,"paint":{"line-color":"#7CC4FF","line-width":["interpolate",["linear"],["zoom"],9,0.6,14,1.6,18,3],"line-opacity":0.8}}""",
        """{"id":"limites","type":"line","source":"ruas","source-layer":"boundary","filter":["<=",["get","admin_level"],6],"paint":{"line-color":"#FFFFFF","line-width":1,"line-opacity":0.55,"line-dasharray":[4,3]}}""",
        road("caminhos", "\"track\",\"path\"", 13, "#FFE9B8", "13,0.8,18,3", ""","line-opacity":0.85,"line-dasharray":[3,2]"""),
        road("ruas-borda", "\"minor\",\"service\",\"tertiary\",\"secondary\"", 12, "#0B1013", "12,1.6,18,9", ""","line-opacity":0.5"""),
        road("ruas-menores", "\"minor\",\"service\"", 12, "#FFFFFF", "12,0.7,18,5", ""","line-opacity":0.85"""),
        road("ruas-medias", "\"tertiary\",\"secondary\"", 9, "#FFF3C4", "9,0.7,18,7"),
        road("rodovias-borda", "\"primary\",\"trunk\",\"motorway\"", 6, "#0B1013", "6,1.6,18,13", ""","line-opacity":0.5"""),
        road("rodovias", "\"primary\",\"trunk\",\"motorway\"", 5, "#FFC95C", "5,0.6,18,10"),
        text("nome-rio", "waterway", 13, ANY, NAME, "12", ALONG, "#BFE3FF"),
        text("nome-rua", "transportation_name", 13, ANY, NAME, """["interpolate",["linear"],["zoom"],13,11,18,15]""", ALONG),
        text("numero-rodovia", "transportation_name", 8, """["has","ref"]""", """["get","ref"]""", "12", ""","symbol-placement":"line","symbol-spacing":400,"text-rotation-alignment":"viewport"""", "#FFE08A"),
        text("nome-agua", "water_name", 10, ANY, NAME, "12", "", "#BFE3FF"),
        text("nome-lugar", "place", 9, """["match",["get","class"],["village","hamlet","suburb","neighbourhood","quarter","isolated_dwelling","farm","locality"],true,false]""", NAME, "13"),
        text("nome-cidade", "place", 4, """["match",["get","class"],["city","town"],true,false]""", NAME, """["interpolate",["linear"],["zoom"],4,12,12,18]"""),
        text("nome-estado", "place", 3, """["match",["get","class"],["state"],true,false]""", NAME, "13", ""","text-transform":"uppercase""""),
    ).joinToString(",")

    private fun source(url: String, maxZoom: Int, credit: String): String {
        val safe = url.replace("\\", "").replace("\"", "")
        return """{"type":"raster","tiles":["$safe"],"tileSize":128,"maxzoom":$maxZoom,"attribution":"$credit"}"""
    }

    // Blocos de 256 pontos desenhados em 128: em telas densas a imagem fica nítida em vez de ampliada.
    private fun raster(url: String, maxZoom: Int, credit: String): String {
        return """{"version":8,"sources":{"base":${source(url, maxZoom, credit)}},
"layers":[{"id":"fundo","type":"background","paint":{"background-color":"#0B1013"}},{"id":"base","type":"raster","source":"base"}]}"""
    }
}

data class OfflineItem(val region: OfflineRegion, val name: String, val bytes: Long, val complete: Boolean)

/** Regiões baixadas. O MapLibre usa os blocos salvos sozinho quando não há internet. */
class OfflineMaps(private val context: Context) {
    private val manager get() = OfflineManager.getInstance(context)

    companion object {
        const val MIN_ZOOM = 8
        /** Limite por download pedido pelo OpenFreeMap. */
        const val MAX_TILES = 3000L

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
            BaseMap.HYBRID -> customTiles.ifBlank { MapStyles.SATELLITE_TILES }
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
