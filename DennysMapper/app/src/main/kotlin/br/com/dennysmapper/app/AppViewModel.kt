package br.com.dennysmapper.app

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import br.com.dennysmapper.drone.Blocker
import br.com.dennysmapper.drone.DroneLink
import br.com.dennysmapper.drone.DroneState
import br.com.dennysmapper.drone.MissionEnvelope
import br.com.dennysmapper.drone.SafetyGate
import br.com.dennysmapper.drone.SafetyLimits
import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.Measure
import br.com.dennysmapper.geo.PolygonEditor
import br.com.dennysmapper.gis.Feature
import br.com.dennysmapper.gis.Geometry
import br.com.dennysmapper.gis.Gis
import br.com.dennysmapper.gis.GisFormat
import br.com.dennysmapper.planner.Coverage
import br.com.dennysmapper.planner.CoverageReport
import br.com.dennysmapper.planner.Guidance
import br.com.dennysmapper.planner.RouteGuide
import br.com.dennysmapper.planner.SurveyPlan
import br.com.dennysmapper.planner.SurveyPlanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class UiState(
    val areas: List<Area> = emptyList(),
    val missions: List<Mission> = emptyList(),
    val selectedId: String? = null,
    val form: Form = Form(),
    val plan: SurveyPlan? = null,
    val planError: String? = null,
    val showCoverage: Boolean = false,
    val coverage: CoverageReport? = null,
    /** Desenho em andamento; [editingId] é a área sendo editada, ou null para uma nova. */
    val editor: PolygonEditor? = null,
    val editingId: String? = null,
    val guidance: Guidance? = null,
    val guiding: Boolean = false,
    val blockers: Set<Blocker> = emptySet(),
    val track: List<GeoPoint> = emptyList(),
    val intervalOn: Boolean = false,
    val maxHeight: Double = 120.0,
    val maxDistance: Double = 500.0,
    val customTiles: String = "",
    val landscape: Boolean = false,
    val message: String? = null,
) {
    val area: Area? get() = areas.firstOrNull { it.id == selectedId }
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val _state = MutableStateFlow(UiState())
    val state = _state.asStateFlow()
    val drone: DroneLink = (app as App).drone
    private val prefs = app.getSharedPreferences("ajustes", Context.MODE_PRIVATE)
    private val areasFile = SafeFile(File(app.filesDir, "areas.geojson"))
    private val missionsFile = SafeFile(File(app.filesDir, "missoes.geojson"))
    private val saving = Mutex()
    private var planning: Job? = null
    private var guide: RouteGuide? = null
    private var loaded = false

    init {
        _state.update {
            it.copy(maxHeight = prefs.getFloat("altura", 120f).toDouble(), maxDistance = prefs.getFloat("distancia", 500f).toDouble(), customTiles = prefs.getString("mapa", "").orEmpty(), landscape = prefs.getBoolean("horizontal", false))
        }
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching { (areasFile.read()?.let(Codec::decodeAreas) ?: emptyList()) to (missionsFile.read()?.let(Codec::decodeMissions) ?: emptyList()) }
            }
            r.onSuccess { (a, m) -> loaded = true; _state.update { it.copy(areas = a + it.areas, missions = m + it.missions) } }
                .onFailure { e -> say("Não foi possível ler os dados salvos: ${e.message}. Nada será sobrescrito.") }
        }
        viewModelScope.launch { drone.state.collect(::onDrone) }
        viewModelScope.launch { while (isActive) { checkSafety(); delay(1000) } }
    }

    fun say(text: String?) = _state.update { it.copy(message = text) }

    private fun persist() {
        if (!loaded) return
        viewModelScope.launch {
            saving.withLock {
                val s = _state.value
                withContext(Dispatchers.IO) { runCatching { areasFile.write(Codec.encodeAreas(s.areas)); missionsFile.write(Codec.encodeMissions(s.missions)) } }
                    .onFailure { say("Falha ao salvar: ${it.message}") }
            }
        }
    }

    // ---------- Áreas e desenho ----------

    fun select(id: String?) { stopGuide(); _state.update { it.copy(selectedId = id, plan = null, planError = null, coverage = null) }; replan() }
    fun startDrawing() = _state.update { it.copy(editor = PolygonEditor(), editingId = null) }
    fun editSelected() = _state.update { s -> s.area?.let { s.copy(editor = PolygonEditor.of(it.polygon), editingId = it.id) } ?: s }
    fun edit(change: PolygonEditor.() -> PolygonEditor) = _state.update { s -> s.copy(editor = s.editor?.change()) }
    fun cancelDrawing() = _state.update { it.copy(editor = null, editingId = null) }

    fun finishDrawing() {
        val s = _state.value
        val polygon = try { s.editor?.toPolygon() ?: return } catch (e: IllegalArgumentException) { return say(e.message) }
        val old = s.areas.firstOrNull { it.id == s.editingId }
        val area = old?.copy(polygon = polygon) ?: Area("Área ${s.areas.size + 1}", polygon, color = AREA_COLORS[s.areas.size % AREA_COLORS.size])
        _state.update { it.copy(areas = if (old == null) it.areas + area else it.areas.map { a -> if (a.id == area.id) area else a }, editor = null, editingId = null) }
        select(area.id)
        persist()
    }

    fun updateArea(area: Area) { _state.update { s -> s.copy(areas = s.areas.map { if (it.id == area.id) area else it }) }; persist() }

    fun duplicateArea() {
        val a = _state.value.area ?: return
        val copy = a.copy(name = "${a.name} (cópia)", id = UUID.randomUUID().toString())
        _state.update { it.copy(areas = it.areas + copy) }
        select(copy.id); persist()
    }

    fun deleteArea() {
        val id = _state.value.selectedId ?: return
        _state.update { s -> s.copy(areas = s.areas.filter { it.id != id }) }
        select(null); persist()
    }

    // ---------- Arquivos ----------

    fun importFile(uri: Uri) = viewModelScope.launch {
        try {
            val (areas, warnings) = withContext(Dispatchers.IO) {
                val cr = getApplication<Application>().contentResolver
                val name = cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: uri.lastPathSegment.orEmpty()
                val data = cr.openInputStream(uri)?.use { Gis.read(Gis.formatOf(name), it) } ?: error("Não foi possível abrir o arquivo")
                val list = data.features.flatMap { f -> f.geometry.flatten().filterIsInstance<Geometry.Polygon>().map { f.name to it.polygon } }
                    .mapIndexed { i, (n, p) -> Area(n ?: "Área ${i + 1}", p, color = AREA_COLORS[i % AREA_COLORS.size]) }
                require(list.isNotEmpty()) { "O arquivo não contém polígonos" }
                list to data.warnings
            }
            _state.update { it.copy(areas = it.areas + areas) }
            select(areas[0].id)
            say((listOf("${areas.size} área(s) importada(s)") + warnings).joinToString("\n"))
            persist()
        } catch (e: Exception) {
            say("Importação falhou: ${e.message}")
        }
    }

    /** Exporta a área selecionada e, se houver, as linhas de voo. */
    fun export(uri: Uri, format: GisFormat, withRoute: Boolean) {
        val s = _state.value
        val area = s.area ?: return
        val plan = s.plan.takeIf { withRoute }
        viewModelScope.launch {
            val r = runCatching {
                withContext(Dispatchers.IO) {
                    val features = listOf(Feature(Geometry.Polygon(area.polygon), area.name, mapOf("cliente" to area.client, "fazenda" to area.farm, "hectares" to Measure.hectares(area.polygon)))) +
                        plan?.blocks.orEmpty().mapIndexed { i, b ->
                            Feature(Geometry.Line(b.waypoints.map { it.point }), "Rota ${i + 1}", mapOf("fotos" to b.photos.size.toLong(), "gsd_cm" to plan!!.geometry.gsdCm, "azimute" to plan.azimuthDeg))
                        }
                    val out = Gis.write(format, features, area.name)
                    (getApplication<Application>().contentResolver.openOutputStream(uri, "wt") ?: error("Destino indisponível")).use { it.write(out.bytes) }
                    out.warnings
                }
            }
            say(r.fold({ (listOf("Arquivo exportado") + it).joinToString("\n") }, { "Exportação falhou: ${it.message}" }))
        }
    }

    // ---------- Missões ----------

    fun edit(form: Form) { stopGuide(); _state.update { it.copy(form = form) }; replan() }

    fun saveMission() {
        val s = _state.value
        val area = s.area ?: return
        if (s.plan == null) return say("Corrija os parâmetros antes de salvar")
        val m = Mission(UUID.randomUUID().toString(), "${area.name} · ${s.form.height} m", System.currentTimeMillis(), area, s.form)
        _state.update { it.copy(missions = listOf(m) + it.missions, message = "Missão salva") }
        persist()
    }

    /** Reabre a missão com o contorno que ela tinha quando foi salva. */
    fun openMission(m: Mission) {
        _state.update { s -> s.copy(areas = if (s.areas.any { it.id == m.area.id }) s.areas.map { if (it.id == m.area.id) it.copy(polygon = m.area.polygon) else it } else s.areas + m.area, form = m.form) }
        select(m.area.id); persist()
    }

    fun duplicateMission(m: Mission) {
        _state.update { it.copy(missions = listOf(m.copy(id = UUID.randomUUID().toString(), name = "${m.name} (cópia)", createdAt = System.currentTimeMillis())) + it.missions) }
        persist()
    }

    fun deleteMission(m: Mission) { _state.update { s -> s.copy(missions = s.missions.filter { it.id != m.id }) }; persist() }

    private fun replan() {
        planning?.cancel()
        val s = _state.value
        val area = s.area ?: return
        planning = viewModelScope.launch {
            val r = withContext(Dispatchers.Default) { runCatching { SurveyPlanner.plan(area.polygon, s.form.toParams()) } }
            _state.update { it.copy(plan = r.getOrNull(), planError = r.exceptionOrNull()?.message, coverage = null) }
            val plan = r.getOrNull()
            if (plan != null && _state.value.showCoverage) cover(area, plan, s.form)
        }
    }

    private suspend fun cover(area: Area, plan: SurveyPlan, form: Form) {
        val r = withContext(Dispatchers.Default) { runCatching { val p = form.toParams(); Coverage.analyze(area.polygon, plan, p.camera, p.heightM, form.gimbalPitch()) } }
        _state.update { it.copy(coverage = r.getOrNull(), message = r.exceptionOrNull()?.message ?: it.message) }
    }

    fun toggleCoverage() {
        _state.update { it.copy(showCoverage = !it.showCoverage, coverage = null) }
        if (_state.value.showCoverage) replan()
    }

    // ---------- Voo assistido ----------

    fun startGuide() {
        val plan = _state.value.plan ?: return say("Gere uma missão antes de iniciar a navegação")
        guide = RouteGuide(plan.route())
        _state.update { it.copy(guiding = true, guidance = null, track = emptyList()) }
        onDrone(drone.state.value)
    }

    fun stopGuide() { guide = null; _state.update { it.copy(guiding = false, guidance = null) } }

    private fun position(d: DroneState) = if (d.lat != null && d.lon != null) GeoPoint(d.lat!!, d.lon!!, d.heightM) else null

    private fun onDrone(d: DroneState) {
        val p = position(d)
        if (!d.aircraftConnected && _state.value.intervalOn) _state.update { it.copy(intervalOn = false) }
        if (p == null) { if (_state.value.guidance != null) _state.update { it.copy(guidance = null) }; return }
        val g = runCatching { guide?.update(p) }.getOrNull()
        _state.update { s ->
            val moved = d.flying == true && (s.track.isEmpty() || Measure.distanceM(s.track.last(), p) >= 1.0)
            s.copy(track = if (moved) (s.track + p).takeLast(20_000) else s.track, guidance = g ?: s.guidance)
        }
    }

    private fun checkSafety() {
        val s = _state.value
        val d = drone.state.value
        val limits = SafetyLimits(maxHeightM = s.maxHeight, maxDistanceM = s.maxDistance)
        val home = if (d.homeLat != null && d.homeLon != null) GeoPoint(d.homeLat!!, d.homeLon!!) else null
        val t = d.telemetry(SystemClock.elapsedRealtime())
        val b = if (d.flying == true) {
            val p = position(d)
            SafetyGate.inFlight(t, if (home != null && p != null) Measure.distanceM(home, p) else null, limits)
        } else {
            val plan = s.plan
            val far = if (home != null && plan != null) plan.route().maxOf { runCatching { Measure.distanceM(home, it) }.getOrDefault(Double.MAX_VALUE) } else 0.0
            SafetyGate.beforeStart(t, MissionEnvelope(plan?.blocks?.first()?.waypoints?.first()?.point?.alt ?: 0.0, far), limits, pilotConfirmed = true)
        }
        if (b != s.blockers) _state.update { it.copy(blockers = b) }
    }

    /** Envia o comando e mostra a recusa do equipamento, se houver. */
    fun command(ok: String, send: DroneLink.((String?) -> Unit) -> Unit) = drone.send { error -> say(error?.let { "Comando recusado: $it" } ?: ok) }

    fun toggleInterval(seconds: Double) {
        val turnOn = !_state.value.intervalOn
        val done: (String?) -> Unit = { e -> if (e == null) _state.update { it.copy(intervalOn = turnOn) }; say(e?.let { "Comando recusado: $it" } ?: if (turnOn) "Disparo automático ligado" else "Disparo automático desligado") }
        if (turnOn) drone.startInterval(seconds, done) else drone.stopInterval(done)
    }

    // ---------- Ajustes ----------

    fun setLimits(height: Double, distance: Double) {
        prefs.edit().putFloat("altura", height.toFloat()).putFloat("distancia", distance.toFloat()).apply()
        _state.update { it.copy(maxHeight = height, maxDistance = distance, message = "Limites salvos") }
    }

    fun setLandscape(on: Boolean) { prefs.edit().putBoolean("horizontal", on).apply(); _state.update { it.copy(landscape = on) } }

    fun setTiles(url: String) {
        val typed = url.trim()
        // Só a chave do MapTiler também serve: o app monta o endereço do satélite dele.
        val u = if (Regex("[A-Za-z0-9_]{16,}").matches(typed)) "https://api.maptiler.com/tiles/satellite-v2/{z}/{x}/{y}.jpg?key=$typed" else typed
        if (u.isNotEmpty() && !(u.startsWith("https://") && listOf("{x}", "{y}", "{z}").all { it in u })) return say("O endereço precisa começar com https:// e conter {z}, {x} e {y}")
        prefs.edit().putString("mapa", u).apply()
        _state.update { it.copy(customTiles = u, message = "Fonte de mapa salva") }
    }
}
