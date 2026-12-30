package br.com.dennysmapper.app

import android.content.Context
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.tan

enum class BaseMap(val label: String, val maxZoom: Int, val offline: Boolean) {
    /** Sentinel-2 sem nuvens (EOX, 2016, CC BY 4.0). Resolução de 10 m: mostra talhões, não detalhes. */
    SATELLITE("Satélite", 14, true),
    STREETS("Ruas", 14, true),
    /** Endereço informado pelo usuário, sob a licença que ele contratou; por isso não há download em massa. */
    CUSTOM("Minha fonte", 20, false),
}

object MapStyles {
    const val STREETS_URL = "https://tiles.openfreemap.org/styles/liberty"
    /** Endereço simbólico: o conteúdo é gravado no banco do mapa antes do download. */
    const val SATELLITE_URL = "https://dennysmapper.invalid/satelite.json"
    val satellite = raster(
        "https://tiles.maps.eox.at/wmts/1.0.0/s2cloudless-2016_3857/default/g/{z}/{y}/{x}.jpg", BaseMap.SATELLITE.maxZoom,
        "Sentinel-2 cloudless 2016 por EOX (dados Copernicus modificados)",
    )

    fun custom(url: String) = raster(url, BaseMap.CUSTOM.maxZoom, "Fonte do usuário")

    private fun raster(url: String, maxZoom: Int, credit: String): String {
        val safe = url.replace("\\", "").replace("\"", "")
        return """{"version":8,"sources":{"base":{"type":"raster","tiles":["$safe"],"tileSize":256,"maxzoom":$maxZoom,"attribution":"$credit"}},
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
        val url = if (base == BaseMap.STREETS) MapStyles.STREETS_URL else MapStyles.SATELLITE_URL
        if (base == BaseMap.SATELLITE) {
            val now = System.currentTimeMillis() / 1000
            manager.putResourceWithUrl(url, MapStyles.satellite.toByteArray(), now, now + 10L * 365 * 86400, null, false)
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
