package br.com.dennysmapper.app.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import br.com.dennysmapper.app.App
import br.com.dennysmapper.app.Area
import br.com.dennysmapper.app.BaseMap
import br.com.dennysmapper.app.MapProbe
import br.com.dennysmapper.app.InpeTiles
import br.com.dennysmapper.app.MapStyles
import br.com.dennysmapper.app.PhoneFix
import br.com.dennysmapper.app.Spot
import br.com.dennysmapper.app.route
import br.com.dennysmapper.drone.DroneState
import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.GeoPolygon
import br.com.dennysmapper.geo.Handle
import br.com.dennysmapper.geo.Measure
import br.com.dennysmapper.geo.PolygonEditor
import br.com.dennysmapper.gis.Feature
import br.com.dennysmapper.gis.Geometry
import br.com.dennysmapper.gis.Gis
import br.com.dennysmapper.gis.GisFormat
import br.com.dennysmapper.planner.CoverageReport
import br.com.dennysmapper.geo.LocalFrame
import br.com.dennysmapper.geo.Vec2
import br.com.dennysmapper.planner.Strip
import br.com.dennysmapper.planner.SurveyPlan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Gestos do desenho. Sem eles o mapa é apenas de consulta. */
class DrawActions(
    val tap: (GeoPoint) -> Unit,
    /** Dedo sobre um vértice ou ponto médio. */
    val grab: (Handle) -> Unit,
    val drag: (GeoPoint) -> Unit,
    val release: (moved: Boolean) -> Unit,
)

class MapHandle {
    var map: MapLibreMap? by mutableStateOf(null)
    /** O mapa acompanha o drone até alguém arrastar o mapa. */
    var following by mutableStateOf(false)
    fun follow(p: GeoPoint) { map?.let { m -> m.easeCamera(CameraUpdateFactory.newLatLngZoom(LatLng(p.lat, p.lon), maxOf(m.cameraPosition.zoom, 16.0)), 250) } }
    fun bounds(): LatLngBounds? = map?.projection?.visibleRegion?.latLngBounds
    fun fit(points: List<GeoPoint>, padding: Int = 120) {
        if (points.isEmpty()) return
        val m = map ?: return
        val (sw, ne) = Measure.boundingBox(points)
        if (ne.lat - sw.lat < 1e-5 && ne.lon - sw.lon < 1e-5) m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(sw.lat, sw.lon), 16.0))
        else m.animateCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.Builder().include(LatLng(sw.lat, sw.lon)).include(LatLng(ne.lat, ne.lon)).build(), padding))
    }
}

private val SOURCES = listOf("dm-areas", "dm-falhas", "dm-fotos", "dm-rotulos", "dm-rota", "dm-trajeto", "dm-desenho", "dm-pontos", "dm-marcas", "dm-precisao", "dm-celular", "dm-casa", "dm-drone", "dm-feito", "dm-coleta", "dm-coleta-l")
private const val EMPTY = "{\"type\":\"FeatureCollection\",\"features\":[]}"
private fun json(f: List<Feature>) = if (f.isEmpty()) EMPTY else String(Gis.write(GisFormat.GEOJSON, f, "mapa").bytes)
private fun line(p: List<GeoPoint>) = if (p.size < 2) emptyList() else listOf(Feature(Geometry.Line(p)))

@SuppressLint("ClickableViewAccessibility")
@Composable
fun MapCanvas(
    handle: MapHandle,
    base: BaseMap,
    customTiles: String,
    areas: List<Area>,
    selectedId: String?,
    plan: SurveyPlan?,
    modifier: Modifier = Modifier,
    editor: PolygonEditor? = null,
    editingId: String? = null,
    picked: Pair<Int, Int>? = null,
    track: List<GeoPoint> = emptyList(),
    drone: DroneState? = null,
    next: GeoPoint? = null,
    coverage: CoverageReport? = null,
    draw: DrawActions? = null,
    phone: PhoneFix? = null,
    done: List<Strip> = emptyList(),
    spots: List<Spot> = emptyList(),
    /** Os pontos são uma rota, e não o contorno de uma área. */
    following: Boolean = false,
    onTap: (GeoPoint) -> Unit = {},
) {
    val context = LocalContext.current
    val density = context.resources.displayMetrics.density
    val latestEditor by rememberUpdatedState(editor)
    val latestDraw by rememberUpdatedState(draw)
    val latestTap by rememberUpdatedState(onTap)
    var style by remember { mutableStateOf<Style?>(null) }
    var close by remember { mutableStateOf(false) }
    // O aviso some sozinho: por cima do talhão, atrapalharia o desenho.
    var told by remember { mutableStateOf(false) }
    LaunchedEffect(close) { if (close) { delay(6_000); told = true } }
    val view = remember {
        MapLibre.getInstance(context)
        InpeTiles.install((context.applicationContext as App).journal)
        // TextureView: permite cantos arredondados e a janela flutuante sobre o vídeo.
        MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true).logoEnabled(false)).apply { onCreate(null) }
    }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        var started = false
        var resumed = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> { view.onStart(); started = true }
                Lifecycle.Event.ON_RESUME -> { view.onResume(); resumed = true }
                Lifecycle.Event.ON_PAUSE -> { view.onPause(); resumed = false }
                Lifecycle.Event.ON_STOP -> { view.onStop(); started = false }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            if (resumed) view.onPause()
            if (started) view.onStop()
            handle.map = null
            view.onDestroy()
        }
    }

    LaunchedEffect(view) {
        view.getMapAsync { m ->
            m.uiSettings.isTiltGesturesEnabled = false
            // Embaixo ficam a janela pequena, a bússola e o botão do painel.
            m.uiSettings.attributionGravity = Gravity.TOP or Gravity.START
            m.uiSettings.compassGravity = Gravity.TOP or Gravity.START
            m.uiSettings.setAttributionMargins((6 * density).toInt(), (72 * density).toInt(), 0, 0)
            m.uiSettings.setCompassMargins((8 * density).toInt(), (104 * density).toInt(), 0, 0)
            m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(-14.2, -51.9), 3.4))
            m.addOnCameraMoveStartedListener { why -> if (why == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) handle.following = false }
            m.addOnMapClickListener { p ->
                val g = GeoPoint(p.latitude, p.longitude)
                latestDraw?.tap?.invoke(g) ?: latestTap(g)
                true
            }
            m.addOnCameraIdleListener { close = m.cameraPosition.zoom > 17.3 }
            handle.map = m
        }
        var grabbed = false
        var moved = false
        var startX = 0f
        var startY = 0f
        view.setOnTouchListener { _, e ->
            val m = handle.map
            val actions = latestDraw
            if (m == null || actions == null) {
                if (e.actionMasked == MotionEvent.ACTION_DOWN) view.parent?.requestDisallowInterceptTouchEvent(true)
                return@setOnTouchListener false
            }
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val hit = latestEditor?.draft?.handles.orEmpty()
                        // Enquanto o anel cresce, tocar perto de uma aresta deve criar ponto novo, não dividir a aresta.
                        .filter { !(it.isMidpoint && latestEditor?.draft?.open == true) }
                        .map { h -> val q: PointF = m.projection.toScreenLocation(LatLng(h.point.lat, h.point.lon)); h to hypot(q.x - e.x, q.y - e.y) / density }
                        .filter { (h, d) -> d < if (h.isMidpoint) 18 else 26 }
                        .minByOrNull { (h, d) -> d + if (h.isMidpoint) 8 else 0 }?.first
                    // Dentro de telas roláveis, o gesto sobre o mapa pertence ao mapa.
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                    grabbed = hit != null
                    moved = false
                    startX = e.x; startY = e.y
                    if (hit != null) actions.grab(hit)
                    grabbed
                }
                MotionEvent.ACTION_MOVE -> {
                    if (grabbed && (moved || hypot(e.x - startX, e.y - startY) > 6 * density)) {
                        moved = true
                        val p = m.projection.fromScreenLocation(PointF(e.x, e.y))
                        actions.drag(GeoPoint(p.latitude, p.longitude))
                    }
                    grabbed
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val was = grabbed
                    if (was) actions.release(moved)
                    grabbed = false
                    was
                }
                else -> grabbed
            }
        }
    }

    LaunchedEffect(handle.map, base, customTiles) {
        val m = handle.map ?: return@LaunchedEffect
        style = null
        val builder = when (base) {
            BaseMap.HYBRID -> Style.Builder().fromJson(MapStyles.hybrid(customTiles))
            BaseMap.STREETS -> Style.Builder().fromUri(MapStyles.STREETS_URL)
            BaseMap.CUSTOM -> Style.Builder().fromJson(MapStyles.custom(customTiles))
            BaseMap.SATELLITE -> Style.Builder().fromJson(MapStyles.satellite)
            BaseMap.TERRAIN -> Style.Builder().fromJson(MapStyles.terrain)
        }
        m.setStyle(builder) { s -> addLayers(s, density); style = s }
    }

    fun put(source: String, features: List<Feature>) { style?.takeIf { it.isFullyLoaded }?.getSourceAs<GeoJsonSource>(source)?.setGeoJson(json(features)) }

    // Em voo o nome do talhão cobriria a rota e o drone.
    val inFlight = drone?.flying == true
    LaunchedEffect(style, areas, selectedId, editingId, inFlight) {
        val s = style ?: return@LaunchedEffect
        val shown = areas.filter { it.id != editingId }
        put("dm-areas", shown.map { Feature(Geometry.Polygon(it.polygon), null, mapOf("cor" to it.color, "larg" to if (it.id == selectedId) 3.5 else 1.8, "opac" to if (it.id == selectedId) 0.28 else 0.14)) })
        // Rótulos viram imagem: assim aparecem offline, sem baixar fontes.
        put("dm-rotulos", (if (inFlight) emptyList() else shown.take(300)).map { a ->
            val image = "rotulo-${a.id}-${a.name.hashCode()}-${a.polygon.hashCode()}"
            if (s.isFullyLoaded) s.addImage(image, label(a.name, "${num(Measure.hectares(a.polygon), 2)} ha", density))
            Feature(Geometry.Point(Measure.centroid(a.polygon)), null, mapOf("img" to image))
        })
    }
    LaunchedEffect(style, plan) { put("dm-rota", plan?.blocks.orEmpty().flatMap { b -> line(b.waypoints.map { it.point.copy(alt = null) }) }) }
    LaunchedEffect(style, coverage) {
        // Contornos de milhares de fotos deixariam o mapa lento e ilegível; a análise continua usando todas.
        put("dm-fotos", coverage?.footprints.orEmpty().take(1500).map { Feature(Geometry.Line(it + it.first())) })
        put("dm-falhas", coverage?.weakCells.orEmpty().take(8000).map { Feature(Geometry.Polygon(GeoPolygon(it.corners)), null, mapOf("cor" to if (it.photos == 0) "#FF3B3B" else "#FFB000")) })
    }
    LaunchedEffect(style, track) { put("dm-trajeto", line(track.map { it.copy(alt = null) })) }
    LaunchedEffect(style, editor, picked) {
        val d = editor?.draft
        put("dm-desenho", d?.rings.orEmpty().flatMapIndexed { i, r -> line(if (d!!.open && i == d.rings.lastIndex || r.size < 3) r else r + r.first()) })
        put("dm-pontos", d?.handles.orEmpty().filter { !(it.isMidpoint && d!!.open) }.map { h ->
            val on = !h.isMidpoint && picked == h.ring to h.index
            Feature(Geometry.Point(h.point), null, mapOf("raio" to if (h.isMidpoint) 5.0 else 8.0, "cor" to if (on) "#FF6B6B" else if (h.isMidpoint) "#B4C0BE" else "#FFFFFF"))
        })
    }
    val start = plan?.route()?.firstOrNull()
    LaunchedEffect(style, start, next, drone?.homeLat, drone?.homeLon) {
        fun mark(p: GeoPoint, color: String) = Feature(Geometry.Point(p.copy(alt = null)), null, mapOf("cor" to color))
        val home = drone?.let { d -> if (d.homeLat != null && d.homeLon != null) GeoPoint(d.homeLat!!, d.homeLon!!) else null }
        put("dm-casa", listOfNotNull(home?.let { Feature(Geometry.Point(it)) }))
        put("dm-marcas", listOfNotNull(start?.let { mark(it, "#5BD6A8") }, next?.let { mark(it, "#FFD23F") }))
    }
    LaunchedEffect(style, done) { put("dm-feito", done.flatMap { line(listOf(it.a.copy(alt = null), it.b.copy(alt = null))) }) }
    LaunchedEffect(style, spots, following) {
        val s = style ?: return@LaunchedEffect
        put("dm-coleta-l", if (spots.size < 2) emptyList() else line(spots.map { it.point } + if (spots.size > 2 && !following) listOf(spots[0].point) else emptyList()))
        put("dm-coleta", spots.mapIndexed { i, p ->
            val tall = p.heightM?.takeIf { following }?.let { "${num(it, 0)} m" }
            val image = "coleta-${i + 1}-${tall.orEmpty()}"
            if (s.isFullyLoaded) s.addImage(image, badge("${i + 1}", 0xFFC8F05A.toInt(), 0xFF0B1013.toInt(), 26, density).let { b -> if (tall == null) b else under(b, tall, density) })
            Feature(Geometry.Point(p.point), null, mapOf("img" to image))
        })
    }
    LaunchedEffect(style, phone) {
        put("dm-celular", listOfNotNull(phone?.let { Feature(Geometry.Point(it.point)) }))
        put("dm-precisao", listOfNotNull(phone?.takeIf { it.accuracyM in 3.0..500.0 }?.let { f ->
            val frame = LocalFrame(f.point)
            Feature(Geometry.Polygon(GeoPolygon((0 until 32).map { k -> frame.toGeo(Vec2(cos(k * PI / 16), sin(k * PI / 16)) * f.accuracyM) })))
        }))
    }
    LaunchedEffect(style, drone?.lat, drone?.lon, drone?.headingDeg) {
        put("dm-drone", if (drone?.lat != null && drone.lon != null) listOf(Feature(Geometry.Point(GeoPoint(drone.lat!!, drone.lon!!)), null, mapOf("rumo" to (drone.headingDeg ?: 0.0)))) else emptyList())
    }

    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(handle.map, base, customTiles) {
        problem = null
        val m = handle.map ?: return@LaunchedEffect
        while (true) {
            val at = m.cameraPosition.target
            problem = withContext(Dispatchers.IO) { MapProbe.problem(context.applicationContext, base, customTiles, at?.latitude ?: -14.2, at?.longitude ?: -51.9) }
            delay(if (problem == null) 120_000L else 15_000L)
        }
    }
    BoxWithConstraints(modifier) {
        val roomy = maxWidth > 240.dp
        AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
        // Explica a imagem embaçada em vez de parecer defeito. Em voo, a tela fica livre.
        val hint = "A imagem gratuita do INPE vai até aqui: 2 m por ponto. Para ver nítido mais de perto: botão de camadas, Satélite HD.".takeIf { close && !told && drone?.flying != true && base.coarse(customTiles) }
        if (roomy) (problem ?: hint)?.let { Glass(Modifier.align(Alignment.TopCenter).padding(top = 76.dp, start = 60.dp, end = 60.dp).widthIn(max = 420.dp), padding = 10.dp, fill = Color(0xF0151C20)) { Text(it, color = Amber, style = MaterialTheme.typography.bodySmall) } }
    }
}

private fun addLayers(s: Style, density: Float) {
    SOURCES.forEach { s.addSource(GeoJsonSource(it, EMPTY)) }
    s.addImage("dm-seta", arrow(density))
    s.addImage("dm-h", badge("H", 0xFFE86A17.toInt(), android.graphics.Color.WHITE, 34, density))
    fun color() = Expression.toColor(Expression.get("cor"))
    s.addLayer(FillLayer("dm-areas-f", "dm-areas").withProperties(fillColor(color()), fillOpacity(Expression.get("opac"))))
    s.addLayer(LineLayer("dm-areas-l", "dm-areas").withProperties(lineColor(color()), lineWidth(Expression.get("larg"))))
    s.addLayer(FillLayer("dm-falhas-f", "dm-falhas").withProperties(fillColor(color()), fillOpacity(0.45f)))
    s.addLayer(LineLayer("dm-fotos-l", "dm-fotos").withProperties(lineColor("#7DB3FF"), lineWidth(0.8f), lineOpacity(0.55f)))
    s.addLayer(LineLayer("dm-feito-l", "dm-feito").withProperties(lineColor("#7DB3FF"), lineWidth(6f), lineOpacity(0.75f)))
    s.addLayer(LineLayer("dm-rota-l", "dm-rota").withProperties(lineColor("#5BD6A8"), lineWidth(2f), lineJoin("round")))
    s.addLayer(LineLayer("dm-trajeto-l", "dm-trajeto").withProperties(lineColor("#FF6B8B"), lineWidth(3f), lineJoin("round")))
    s.addLayer(LineLayer("dm-desenho-l", "dm-desenho").withProperties(lineColor("#FFFFFF"), lineWidth(2.5f), lineJoin("round")))
    s.addLayer(SymbolLayer("dm-rotulos-s", "dm-rotulos").withProperties(iconImage(Expression.get("img")), iconAllowOverlap(false)))
    s.addLayer(CircleLayer("dm-pontos-c", "dm-pontos").withProperties(circleColor(color()), circleRadius(Expression.get("raio")), circleStrokeColor("#0B1013"), circleStrokeWidth(2f)))
    s.addLayer(CircleLayer("dm-marcas-c", "dm-marcas").withProperties(circleColor(color()), circleRadius(8f), circleStrokeColor("#0B1013"), circleStrokeWidth(2.5f)))
    s.addLayer(FillLayer("dm-precisao-f", "dm-precisao").withProperties(fillColor("#3B8BFF"), fillOpacity(0.18f)))
    s.addLayer(CircleLayer("dm-celular-c", "dm-celular").withProperties(circleColor("#3B8BFF"), circleRadius(8f), circleStrokeColor("#FFFFFF"), circleStrokeWidth(3f)))
    s.addLayer(LineLayer("dm-coleta-ls", "dm-coleta-l").withProperties(lineColor("#C8F05A"), lineWidth(1.8f), lineOpacity(0.8f)))
    s.addLayer(SymbolLayer("dm-coleta-s", "dm-coleta").withProperties(iconImage(Expression.get("img")), iconAllowOverlap(true), iconIgnorePlacement(true)))
    s.addLayer(SymbolLayer("dm-casa-s", "dm-casa").withProperties(iconImage("dm-h"), iconAllowOverlap(true), iconIgnorePlacement(true)))
    s.addLayer(SymbolLayer("dm-drone-s", "dm-drone").withProperties(iconImage("dm-seta"), iconRotate(Expression.get("rumo")), iconRotationAlignment("map"), iconAllowOverlap(true), iconIgnorePlacement(true)))
}

private fun arrow(k: Float): Bitmap {
    val size = (40 * k).toInt()
    val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val path = Path().apply { moveTo(20 * k, 4 * k); lineTo(33 * k, 35 * k); lineTo(20 * k, 28 * k); lineTo(7 * k, 35 * k); close() }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    Canvas(b).apply {
        paint.color = android.graphics.Color.WHITE; paint.style = Paint.Style.FILL; drawPath(path, paint)
        paint.color = 0xFF0B1013.toInt(); paint.style = Paint.Style.STROKE; paint.strokeWidth = 2.5f * k; paint.strokeJoin = Paint.Join.ROUND; drawPath(path, paint)
    }
    return b
}

/** Círculo com borda branca e um texto curto: a base "H" e os pontos numerados. */
private fun badge(text: String, fill: Int, ink: Int, dp: Int, k: Float): Bitmap {
    val size = (dp * k).toInt()
    val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val c = size / 2f
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    Canvas(b).apply {
        paint.color = android.graphics.Color.WHITE; drawCircle(c, c, c * 0.96f, paint)
        paint.color = fill; drawCircle(c, c, c * 0.8f, paint)
        paint.color = ink; paint.textSize = c * if (text.length > 2) 0.8f else 1.1f; paint.isFakeBoldText = true; paint.textAlign = Paint.Align.CENTER
        drawText(text, c, c - (paint.ascent() + paint.descent()) / 2, paint)
    }
    return b
}

/** A altura embaixo do número. A imagem cresce igual para os dois lados, para o número continuar em cima do ponto. */
private fun under(mark: Bitmap, text: String, k: Float): Bitmap {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11 * k; isFakeBoldText = true; textAlign = Paint.Align.CENTER }
    val w = maxOf(mark.width.toFloat(), paint.measureText(text) + 12 * k)
    val tag = 16 * k
    val b = Bitmap.createBitmap(w.toInt(), (mark.height + 2 * (tag + 2 * k)).toInt(), Bitmap.Config.ARGB_8888)
    val top = b.height - tag
    Canvas(b).apply {
        drawBitmap(mark, (w - mark.width) / 2, (b.height - mark.height) / 2f, null)
        paint.color = 0xD90B1013.toInt(); drawRoundRect(RectF(0f, top, w, b.height.toFloat()), 5 * k, 5 * k, paint)
        paint.color = android.graphics.Color.WHITE; drawText(text, w / 2, top + tag / 2 - (paint.ascent() + paint.descent()) / 2, paint)
    }
    return b
}

private fun label(name: String, area: String, k: Float): Bitmap {
    val bold = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 13 * k; isFakeBoldText = true }
    val light = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD5DEDC.toInt(); textSize = 12 * k }
    val title = if (name.length > 24) name.take(23) + "…" else name
    val w = maxOf(bold.measureText(title), light.measureText(area)) + 20 * k
    val b = Bitmap.createBitmap(w.toInt(), (42 * k).toInt(), Bitmap.Config.ARGB_8888)
    Canvas(b).apply {
        drawRoundRect(RectF(0f, 0f, w, 42 * k), 11 * k, 11 * k, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB811181C.toInt() })
        drawText(title, 10 * k, 17 * k, bold)
        drawText(area, 10 * k, 34 * k, light)
    }
    return b
}
