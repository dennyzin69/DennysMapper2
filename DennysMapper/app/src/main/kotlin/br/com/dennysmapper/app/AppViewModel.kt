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
import br.com.dennysmapper.drone.RcButton
import br.com.dennysmapper.drone.SafetyGate
import br.com.dennysmapper.drone.SafetyLimits
import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.Measure
import br.com.dennysmapper.geo.PolygonEditor
import br.com.dennysmapper.gis.Feature
import br.com.dennysmapper.gis.Geometry
import br.com.dennysmapper.gis.Gis
import br.com.dennysmapper.gis.GisFormat
import br.com.dennysmapper.planner.SpotAction
import br.com.dennysmapper.planner.Coverage
import br.com.dennysmapper.planner.CoverageReport
import br.com.dennysmapper.planner.Guidance
import br.com.dennysmapper.planner.RouteGuide
import br.com.dennysmapper.planner.SurveyPlan
import br.com.dennysmapper.planner.Strip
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

/** Pontos guardados da linha do voo, um a cada metro ou mais. */
private const val TRACK_MAX = 20_000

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
    val message: String? = null,
    val auto: AutoStatus = AutoStatus(),
    /** Missões começadas, pela área. */
    val sessions: Map<String, Session> = emptyMap(),
    /** O que impede o voo automático agora. */
    val obstacles: List<String> = emptyList(),
    val returnBattery: Int = 30,
    val phone: PhoneFix? = null,
    val spots: List<Spot> = emptyList(),
    val clients: List<Client> = emptyList(),
    /** Dono da área que está sendo desenhada, quando o desenho começou no cadastro: cliente e propriedade. */
    val owner: Pair<String, String>? = null,
    /** A linha apagada pela borracha ainda pode voltar. */
    val erased: Boolean = false,
    val spotAction: SpotAction = SpotAction.PASS,
    /** Pasta e ponto em que o voo pelos pontos parou. */
    val spotStop: Pair<String, Int>? = null,
    /** Segundos das partes já gravadas, quando a gravação foi pausada. */
    val recBase: Int = 0,
    val recPaused: Boolean = false,
    val recStart: Long = 0L,
    /** Pasta de pontos aberta no mapa. Nula: nenhuma. */
    val folder: String? = null,
    val folders: Set<String> = emptySet(),
    val records: List<FlightRecord> = emptyList(),
    val check: FlightCheck? = null,
    val checking: Boolean = false,
    val collecting: Boolean = false,
    val rc: RcMap = DEFAULT_RC,
    /** Último botão do controle percebido, para o piloto descobrir quais o controle dele tem. */
    val lastButton: String? = null,
    /** Mudam a cada pedido vindo do controle; a tela de voo reage. */
    val swapView: Int = 0,
    val centerDrone: Int = 0,
    val voice: Boolean = true,
    val volumes: Map<Sound, Int> = Sound.entries.associateWith { it.initial },
) {
    val session: Session? get() = sessions[selectedId]
    val done: List<Strip> get() = session?.done.orEmpty()
    val everyClient: List<Client> get() = allClients(clients, areas)
    val folderSpots: List<Spot> get() = if (folder == null) emptyList() else spots.filter { it.folder == folder }
    val allFolders: List<String> get() = (folders + spots.map { it.folder }).distinct().sortedWith(compareBy({ it.isEmpty() }, { it.lowercase() }))
    /** Falhas da última conferência, no formato que o mapa desenha. */
    val gaps: CoverageReport? get() = check?.takeIf { it.gaps.isNotEmpty() }?.let { CoverageReport(emptyList(), it.seen, it.seen, 0.0, it.gapsHa, it.gaps, 0.0) }

    val area: Area? get() = areas.firstOrNull { it.id == selectedId }
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val _state = MutableStateFlow(UiState())
    val state = _state.asStateFlow()
    val drone: DroneLink = (app as App).drone
    val journal: Journal = (app as App).journal
    private val prefs = app.getSharedPreferences("ajustes", Context.MODE_PRIVATE)
    private val areasFile = SafeFile(File(app.filesDir, "areas.geojson"))
    private val missionsFile = SafeFile(File(app.filesDir, "missoes.geojson"))
    private val saving = Mutex()
    private var planning: Job? = null
    private var guide: RouteGuide? = null
    private var loaded = false
    private val sessionsFile = SafeFile(File(app.filesDir, "andamento.geojson"))
    private val auto = AutoFlight(drone)
    private val spotsFile = SafeFile(File(app.filesDir, "pontos.geojson"))
    private val trackFile = SafeFile(File(app.filesDir, "trajeto.txt"))
    private var trackLoaded = false
    private val voice = Voice(app) { say(it) }
    private val announcer = Announcer()
    private val gps = PhoneGps(app) { fix -> _state.update { it.copy(phone = fix) } }
    /** Missão que está no ar e o que já estava pronto antes desta bateria. */
    private var flying: Session? = null

    // Tudo o que as rotinas do init usam precisa ser declarado antes dele.
    private var savedRevision = 0
    private var trackSaved = 0
    private var linkState = ""
    private val clientsFile = SafeFile(File(app.filesDir, "clientes.txt"))
    private var clientsLoaded = false
    private var wasRecording = false
    private var lastRecord = 0
    @Volatile private var pausing = false
    private val recent = ArrayDeque<Fix>()
    private val recordsFile = SafeFile(File(app.filesDir, "voos.geojson"))
    private var recordsLoaded = false
    /** Registro do voo que está no ar, com as fotos das baterias anteriores. */
    @Volatile private var recording: FlightRecord? = null
    private var recordSaved = 0
    private val gestures = ButtonGestures()
    /** Linha do voo que a borracha tirou, enquanto dá para desfazer. */
    private var oldTrack: List<GeoPoint> = emptyList()
    private var forget: Job? = null
    @Volatile private var spotFolder: String? = null

    init {
        _state.update {
            it.copy(maxHeight = prefs.getFloat("altura", 120f).toDouble(), maxDistance = prefs.getFloat("distancia", 500f).toDouble(), customTiles = prefs.getString("mapa", "").orEmpty(), folders = prefs.getStringSet("pastas", null).orEmpty().toSet(), returnBattery = prefs.getInt("bateria_retorno", 30), voice = prefs.getBoolean("voz", true), rc = loadRc(), form = Form(drone = DroneModel.entries.firstOrNull { it.name == prefs.getString("drone", null) } ?: DroneModel.MINI_3), volumes = Sound.entries.associateWith { k -> prefs.getInt("som_${k.name}", k.initial) })
        }
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching { (areasFile.read()?.let(Codec::decodeAreas) ?: emptyList()) to (missionsFile.read()?.let(Codec::decodeMissions) ?: emptyList()) }
            }
            r.onSuccess { (a, m) -> loaded = true; _state.update { it.copy(areas = a + it.areas, missions = m + it.missions) } }
                .onFailure { e -> say("Não foi possível ler os dados salvos: ${e.message}. Nada será sobrescrito.") }
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { sessionsFile.read()?.let(Codec::decodeSessions).orEmpty() } }
                .onSuccess { list -> _state.update { s -> s.copy(sessions = list.associateBy { it.area.id } + s.sessions) } }
                .onFailure { e -> say("Não foi possível ler a missão em andamento: ${e.message}") }
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { spotsFile.read()?.let(Codec::decodeSpots).orEmpty() } }
                .onSuccess { l -> _state.update { it.copy(spots = l + it.spots) } }.onFailure { e -> say("Não foi possível ler os pontos: ${e.message}") }
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { trackFile.read()?.let(::decodeTrack).orEmpty() } }
                .onSuccess { l -> trackLoaded = true; _state.update { it.copy(track = (l + it.track).takeLast(TRACK_MAX)) } }.onFailure { e -> say("Não foi possível ler a linha do voo: ${e.message}") }
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { clientsFile.read()?.let(ClientCodec::decode).orEmpty() } }
                .onSuccess { l -> clientsLoaded = true; _state.update { s -> s.copy(clients = l.filter { o -> s.clients.none { it.name == o.name } } + s.clients) } }.onFailure { e -> say("Não foi possível ler os clientes: ${e.message}. Nada será sobrescrito.") }
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { recordsFile.read()?.let(RecordCodec::decode).orEmpty() } }
                .onSuccess { l -> recordsLoaded = true; _state.update { s -> s.copy(records = l.filter { o -> s.records.none { it.id == o.id } } + s.records) } }.onFailure { e -> say("Não foi possível ler os voos feitos: ${e.message}. Nada será sobrescrito.") }
        }
        // Fora da linha principal, para a tela ocupada não atrasar os comandos do drone.
        viewModelScope.launch(Dispatchers.Default) {
            while (isActive) {
                autoTick()
                // Voz e botões são acessórios: uma falha neles não pode derrubar o app nem o voo.
                try { announce(); buttons() } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; say("Falha nos avisos: ${e.message}") }
                delay(100)
            }
        }
        viewModelScope.launch { drone.state.collect(::onDrone) }
        viewModelScope.launch { while (isActive) { checkSafety(); delay(1000) } }
    }

    fun say(text: String?) { if (text != null) journal.add("Aviso", text); _state.update { it.copy(message = text) } }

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

    /** Durante o voo automático a rota não pode mudar por baixo do drone. */
    private fun locked(): Boolean {
        if (!auto.status.phase.active) return false
        say("Pause a missão antes de editar")
        return true
    }

    fun select(id: String?) {
        if (id == _state.value.selectedId && _state.value.plan != null && auto.status.phase.active) return
        if (locked()) return
        stopGuide(); auto.reset()
        _state.update { it.copy(selectedId = id, folder = if (id != null) null else it.folder, plan = null, planError = null, coverage = null, check = null, form = it.sessions[id]?.form ?: it.form) }
        replan()
    }
    fun startDrawing() = _state.update { it.copy(editor = PolygonEditor(), editingId = null, owner = null) }
    fun editSelected() = _state.update { s -> s.area?.let { s.copy(editor = PolygonEditor.of(it.polygon), editingId = it.id) } ?: s }
    fun edit(change: PolygonEditor.() -> PolygonEditor) = _state.update { s -> s.copy(editor = s.editor?.change()) }
    fun cancelDrawing() = _state.update { it.copy(editor = null, editingId = null, owner = null) }

    /** Devolve true se a área foi salva. */
    fun finishDrawing(): Boolean {
        if (locked()) return false
        val s = _state.value
        val polygon = try { s.editor?.toPolygon() ?: return false } catch (e: IllegalArgumentException) { say(e.message); return false }
        val old = s.areas.firstOrNull { it.id == s.editingId }
        val area = old?.copy(polygon = polygon) ?: Area("Área ${s.areas.size + 1}", polygon, s.owner?.first.orEmpty(), s.owner?.second.orEmpty(), AREA_COLORS[s.areas.size % AREA_COLORS.size])
        _state.update { it.copy(areas = if (old == null) it.areas + area else it.areas.map { a -> if (a.id == area.id) area else a }, editor = null, editingId = null, owner = null) }
        select(area.id)
        persist()
        return true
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
        if (locked()) return
        _state.update { s -> s.copy(areas = s.areas.filter { it.id != id }, sessions = s.sessions - id) }
        select(null); persist(); saveSessions()
    }

    // ---------- Arquivos ----------

    fun importFile(uri: Uri) = viewModelScope.launch {
        try {
            val (areas, warnings) = withContext(Dispatchers.IO) {
                val cr = getApplication<Application>().contentResolver
                val name = cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: uri.lastPathSegment.orEmpty()
                val bytes = cr.openInputStream(uri)?.use { Gis.load(it) } ?: error("Não foi possível abrir o arquivo")
                val data = Gis.read(Gis.detect(name, bytes), bytes.inputStream())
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

    fun edit(form: Form) { if (locked()) return; stopGuide(); _state.update { it.copy(form = form) }; replan() }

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
        if (locked()) return
        if (m.area.id in _state.value.sessions && _state.value.areas.any { it.id == m.area.id }) {
            say("Esta área tem uma missão começada. Para abrir a original, recomece do zero na tela Voar")
            return select(m.area.id)
        }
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
            // Missão começada: o que foi feito fica, e só o que falta é replanejado.
            val old = s.sessions[area.id]
            val r = withContext(Dispatchers.Default) {
                runCatching { if (old == null) null to SurveyPlanner.plan(area.polygon, s.form.toParams()) else old.changed(area, s.form).let { it to it.plan() } }
            }
            val session = r.getOrNull()?.first
            _state.update { it.copy(plan = r.getOrNull()?.second, planError = r.exceptionOrNull()?.message, coverage = null, sessions = if (session != null) it.sessions + (area.id to session) else it.sessions) }
            if (session != null && session != old) saveSessions()
            val plan = r.getOrNull()?.second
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

    private fun saveTrack() {
        if (!trackLoaded) return
        viewModelScope.launch {
            saving.withLock {
                val list = _state.value.track
                withContext(Dispatchers.IO) { runCatching { trackFile.write(encodeTrack(list)) } }.onFailure { say("Falha ao salvar a linha do voo: ${it.message}") }
            }
        }
    }

    fun clearTrack() { _state.update { it.copy(track = emptyList()) }; saveTrack() }

    /** Borracha: apaga a linha do voo, com alguns segundos para desfazer. Área, rota e fotos não mudam. */
    fun eraseTrack() {
        val t = _state.value.track
        if (t.isEmpty()) return say("Não há linha para apagar")
        oldTrack = t
        clearTrack()
        _state.update { it.copy(erased = true) }
        forget?.cancel()
        forget = viewModelScope.launch { delay(8_000); oldTrack = emptyList(); _state.update { it.copy(erased = false) } }
    }

    fun restoreTrack() {
        forget?.cancel()
        _state.update { it.copy(track = (oldTrack + it.track).takeLast(TRACK_MAX), erased = false) }
        oldTrack = emptyList()
        saveTrack()
    }

    private fun onDrone(d: DroneState) {
        val link = "controle=${d.controllerConnected} drone=${d.aircraftConnected} modelo=${d.aircraftModel ?: "-"} câmera=${d.cameraConnected} sdk=${d.sdk} ${d.sdkMessage.orEmpty()}"
        trackRecording(d)
        if (link != linkState) { linkState = link; journal.add("Conexão", link) }
        val p = position(d)
        // Os parâmetros seguem o drone ligado. Missão começada mantém o drone com que começou.
        DroneModel.of(d.aircraftModel)?.let { m ->
            val s = _state.value
            if (s.form.drone != m && s.session == null && !auto.status.phase.active) {
                prefs.edit().putString("drone", m.name).apply()
                edit(s.form.copy(drone = m))
            }
        }
        if (!d.aircraftConnected && _state.value.intervalOn) _state.update { it.copy(intervalOn = false) }
        if (p == null) { if (_state.value.guidance != null) _state.update { it.copy(guidance = null) }; return }
        val at = SystemClock.elapsedRealtime()
        recent.addLast(Fix(at, p.lat, p.lon, d.heightM))
        while (recent.isNotEmpty() && at - recent.first().atMs > 1500) recent.removeFirst()
        val g = runCatching { guide?.update(p) }.getOrNull()
        _state.update { s ->
            val moved = d.flying == true && (s.track.isEmpty() || Measure.distanceM(s.track.last(), p) >= 1.0)
            s.copy(track = if (moved) (s.track + p).takeLast(TRACK_MAX) else s.track, guidance = g ?: s.guidance)
        }
        // A linha do voo fica guardada para desenhar talhões depois, mesmo com o app fechado.
        val n = _state.value.track.size
        if (n - trackSaved >= 50 || n < trackSaved || (d.flying != true && n != trackSaved)) { trackSaved = n; saveTrack() }
    }

    private fun checkSafety() {
        val s = _state.value
        val d = drone.state.value
        val limits = limits(s)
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
        val o = if (s.auto.phase.active) emptyList() else auto.obstacles(runCatching { job(s) }.getOrNull(), d, limits, SystemClock.elapsedRealtime())
        if (b != s.blockers || o != s.obstacles) _state.update { it.copy(blockers = b, obstacles = o) }
    }

    // ---------- Voo automático ----------

    private fun limits(s: UiState) = SafetyLimits(maxHeightM = s.maxHeight, maxDistanceM = s.maxDistance, minBatteryInFlight = s.returnBattery, minBatteryToStart = s.returnBattery + 10)

    private fun job(s: UiState): AutoJob? {
        val p = s.plan ?: return null
        val f = s.form.toParams()
        return AutoJob(p.blocks, f.heightM, f.speedMs, p.geometry.photoSpacingM, p.lineSpacingM, s.form.gimbalPitch(), s.form.drone, s.form.raw)
    }

    /** Começa a missão ou continua de onde ela parou. Só é chamado depois da confirmação do piloto. */
    fun startAuto() {
        val s = _state.value
        val area = s.area ?: return
        val plan = s.plan ?: return say("Gere uma missão antes de voar")
        val job = try { job(s) ?: return } catch (e: IllegalArgumentException) { return say(e.message) }
        if (job.speedMs > plan.geometry.maxSpeedMs + 1e-9) return say("Velocidade alta demais para a câmera: use no máximo ${"%.1f".format(plan.geometry.maxSpeedMs)} m/s")
        if (s.intervalOn) toggleInterval(0.0)
        stopGuide()
        flying = s.session?.copy(form = s.form) ?: Session(area, s.form, plan.azimuthDeg, plan.lineSpacingM, emptyList(), plan.paths())
        // Continuar depois da bateria ou das falhas soma no mesmo registro.
        val open = s.records.lastOrNull { it.area.id == area.id }?.takeIf { s.session != null }
        val clock = System.currentTimeMillis()
        recording = open?.copy(area = area, form = s.form, planned = open.shots.size + plan.photoCount, finished = false) ?: FlightRecord(UUID.randomUUID().toString(), area, s.form, clock, clock, plan.photoCount, 0, false, emptyList())
        // Voo simulado não vira registro: não há foto de verdade.
        if (drone.state.value.simulator) recording = null
        recordSaved = 0
        _state.update { it.copy(check = null) }
        auto.start(job, SystemClock.elapsedRealtime(), limits(s))?.let { say(it) }
    }

    fun pauseAuto() = auto.pause()

    fun setSpotAction(a: SpotAction) = _state.update { it.copy(spotAction = a) }

    private fun spotJob(s: UiState, first: Int): SpotJob { require(s.folderSpots.isNotEmpty()) { "A pasta não tem pontos" }; return SpotJob(spotTargets(s.folderSpots), s.spotAction, first.coerceIn(s.folderSpots.indices)) }

    /** Avisa o que falta para seguir os pontos da pasta aberta. Devolve true se pode. */
    fun canFollow(): Boolean {
        val s = _state.value
        val why = try { auto.spotObstacles(spotJob(s, 0), drone.state.value, limits(s), SystemClock.elapsedRealtime()).firstOrNull() } catch (e: IllegalArgumentException) { e.message } ?: return true
        say("Ainda não dá para seguir os pontos: $why")
        return false
    }

    /** Só é chamado depois de o piloto arrastar o dedo. */
    fun followSpots(first: Int) {
        val s = _state.value
        val job = try { spotJob(s, first) } catch (e: IllegalArgumentException) { return say(e.message) }
        if (s.intervalOn) toggleInterval(0.0)
        stopGuide()
        spotFolder = s.folder
        _state.update { it.copy(spotStop = null) }
        auto.follow(job, SystemClock.elapsedRealtime(), limits(s))?.let { say(it) }
    }

    /** Avisa o que falta para decolar. Devolve true se pode. */
    fun canLift(): Boolean { val why = auto.liftObstacles(drone.state.value, limits(_state.value), SystemClock.elapsedRealtime()).firstOrNull() ?: return true; say("Ainda não dá para decolar: $why"); return false }

    /** Só é chamado depois de o piloto arrastar o dedo. */
    fun lift() { stopGuide(); auto.lift(SystemClock.elapsedRealtime(), limits(_state.value))?.let { say(it) } }

    fun returnHome() {
        if (auto.status.phase.active) auto.returnHome() else command("Retorno iniciado") { startReturnHome(it) }
    }

    /** Fora da tela o Android pode congelar o app: melhor devolver o comando antes. */
    fun onBackground() { gps.stop(); saveTrack(); auto.pause("O app saiu da tela, então a missão foi pausada") }
    fun onForeground() = gps.start()

    override fun onCleared() { gps.stop(); voice.close(); auto.pause("O app foi fechado") }

    /** Esquece o que já foi feito nesta área e volta à missão inteira. */
    fun restartMission() {
        val id = _state.value.selectedId ?: return
        if (locked()) return
        auto.reset()
        _state.update { it.copy(sessions = it.sessions - id, plan = null) }
        saveSessions(); replan()
    }


    private fun autoTick() {
        val s = _state.value
        try { auto.tick(SystemClock.elapsedRealtime(), limits(s)) } catch (e: Exception) { auto.pause("Erro no voo automático: ${e.message}") }
        val now = auto.status
        if (now == s.auto) return
        if (now.phase != s.auto.phase || now.message != s.auto.message) journal.add("Missão", "${now.phase.name} ${now.step} fotos=${now.photos}/${now.total} recusadas=${now.photoFailures} ${now.message.orEmpty()}")
        // Sem missão, o que aconteceu na decolagem aparece como aviso.
        if (s.auto.spots && !now.phase.active) { val at = auto.nextSpot(); _state.update { it.copy(spotStop = if (at == null || spotFolder == null) null else spotFolder!! to at) } }
        if (now.phase == AutoPhase.IDLE && now.message != null && (now.message != s.auto.message || now.revision != s.auto.revision)) say(now.message)
        val base = flying
        if (base != null && now.revision != savedRevision) {
            savedRevision = now.revision
            val (done, rest) = auto.progress()
            val x = base.copy(done = base.done + done, remaining = rest)
            val id = base.area.id
            // Só vira missão começada depois da primeira faixa pronta.
            _state.update { it.copy(auto = now, sessions = if (rest.isEmpty()) it.sessions - id else if (x.done.isEmpty()) it.sessions else it.sessions + (id to x)) }
            saveSessions()
            record(now)
            if (!now.phase.active) { flying = null; viewModelScope.launch { replan() } }
        } else _state.update { it.copy(auto = now) }
    }

    /** Guarda as fotos do voo. Grava de 20 em 20 e ao parar, para não escrever o arquivo inteiro a cada foto. */
    private fun record(now: AutoStatus) {
        val base = recording ?: return
        val shots = auto.shots()
        if (!now.phase.active) recording = null
        if (shots.isEmpty()) return
        val r = base.copy(shots = base.shots + shots, refused = base.refused + now.photoFailures, finished = now.phase == AutoPhase.DONE, endedAt = shots.last().takenAt)
        _state.update { s -> s.copy(records = (s.records.filter { it.id != r.id } + r).takeLast(RecordCodec.KEEP)) }
        if (!now.phase.active || shots.size - recordSaved >= 20) { recordSaved = shots.size; saveRecords() }
        if (!now.phase.active) check(r)
    }

    private fun saveRecords() {
        if (!recordsLoaded) return
        viewModelScope.launch {
            saving.withLock {
                val list = _state.value.records
                withContext(Dispatchers.IO) { runCatching { recordsFile.write(RecordCodec.encode(list)) } }.onFailure { say("Falha ao salvar o registro do voo: ${it.message}") }
            }
        }
    }

    /** Compara as fotos tiradas com o plano. */
    fun check(r: FlightRecord) = viewModelScope.launch {
        _state.update { it.copy(checking = true) }
        val c = withContext(Dispatchers.Default) { runCatching { r.check() } }
        _state.update { it.copy(checking = false, check = c.getOrNull().takeIf { _ -> it.selectedId == r.area.id }) }
        c.onFailure { say("Não foi possível conferir as fotos: ${it.message}") }
    }

    /** Deixa pronta uma missão só com as falhas. O voo continua dependendo da confirmação do piloto. */
    fun repair(r: FlightRecord) {
        if (locked()) return
        viewModelScope.launch {
            withContext(Dispatchers.Default) { runCatching { r.repair() } }
                .onSuccess { x ->
                    auto.reset()
                    _state.update { s -> s.copy(form = r.form, sessions = s.sessions + (r.area.id to x), records = s.records.filter { it.id != r.id } + r) }
                    saveSessions(); replan(); say("Missão das falhas pronta. Confira no mapa e toque em Continuar de onde parou")
                }.onFailure { say("Não foi possível preparar o voo das falhas: ${it.message}") }
        }
    }

    fun saveReport(uri: Uri, r: FlightRecord) = viewModelScope.launch {
        val e = withContext(Dispatchers.IO) { runCatching { val c = r.check(); output(uri) { Report.write(r, c, it) } } }.exceptionOrNull()
        say(if (e == null) "Relatório salvo" else "O relatório falhou: ${e.message}")
    }

    private fun output(uri: Uri, write: (java.io.OutputStream) -> Unit) = (getApplication<Application>().contentResolver.openOutputStream(uri, "wt") ?: error("Destino indisponível")).use(write)

    fun saveJournal(uri: Uri) = viewModelScope.launch {
        val e = withContext(Dispatchers.IO) { runCatching { output(uri) { it.write(journal.read().toByteArray()) } } }.exceptionOrNull()
        say(if (e == null) "Registro salvo" else "O registro não foi salvo: ${e.message}")
    }

    // ---------- Cópia de segurança ----------

    fun saveBackup(uri: Uri) = viewModelScope.launch {
        val s = _state.value
        val e = withContext(Dispatchers.IO) {
            runCatching {
                val files = mapOf("areas.geojson" to Codec.encodeAreas(s.areas), "missoes.geojson" to Codec.encodeMissions(s.missions), "andamento.geojson" to Codec.encodeSessions(s.sessions.values),
                    "pontos.geojson" to Codec.encodeSpots(s.spots), "trajeto.txt" to encodeTrack(s.track), "voos.geojson" to RecordCodec.encode(s.records), "clientes.txt" to ClientCodec.encode(s.clients))
                output(uri) { it.write(Backup.pack(files, BuildConfig.VERSION_NAME)) }
            }
        }.exceptionOrNull()
        say(if (e == null) "Backup salvo: ${s.areas.size} talhões, ${s.missions.size} missões, ${s.records.size} voos e ${s.spots.size} pontos" else "O backup falhou: ${e.message}")
    }

    /** Lê tudo antes de mexer em qualquer coisa e só acrescenta o que falta. */
    fun restoreBackup(uri: Uri) {
        if (locked()) return
        if (!loaded || !recordsLoaded || !trackLoaded || !clientsLoaded) return say("Os dados do app ainda estão abrindo. Tente de novo")
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    val f = Backup.unpack(getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Não foi possível abrir o arquivo"))
                    fun <T> read(name: String, decode: (ByteArray) -> List<T>) = f[name]?.let(decode).orEmpty()
                    val areas = read("areas.geojson", Codec::decodeAreas); val missions = read("missoes.geojson", Codec::decodeMissions); val sessions = read("andamento.geojson", Codec::decodeSessions)
                    val spots = read("pontos.geojson", Codec::decodeSpots); val track = read("trajeto.txt", ::decodeTrack); val records = read("voos.geojson", RecordCodec::decode); val clients = read("clientes.txt", ClientCodec::decode)
                    val merge: (UiState) -> UiState = { s ->
                        s.copy(
                            areas = s.areas + areas.filter { a -> s.areas.none { it.id == a.id } }, missions = s.missions + missions.filter { m -> s.missions.none { it.id == m.id } },
                            sessions = sessions.associateBy { it.area.id } + s.sessions, spots = s.spots + spots.filter { p -> s.spots.none { it.id == p.id } },
                            clients = s.clients + clients.filter { c -> s.clients.none { it.name == c.name } },
                            track = s.track.ifEmpty { track }, records = (records.filter { r -> s.records.none { it.id == r.id } } + s.records).takeLast(RecordCodec.KEEP),
                        )
                    }
                    merge
                }
            }.onSuccess { merge ->
                val before = _state.value.areas.size
                _state.update(merge)
                persist(); saveSessions(); saveSpots(); saveTrack(); saveRecords(); saveClients()
                say("Backup restaurado: ${_state.value.areas.size - before} talhões acrescentados")
            }.onFailure { say("O backup não foi restaurado: ${it.message}") }
        }
    }

    private fun saveSessions() {
        viewModelScope.launch {
            saving.withLock {
                val list = _state.value.sessions.values
                withContext(Dispatchers.IO) { runCatching { sessionsFile.write(Codec.encodeSessions(list)) } }.onFailure { say("Falha ao salvar o andamento: ${it.message}") }
            }
        }
    }

    // ---------- Voz ----------

    private fun volume(k: Sound) = _state.value.run { if (voice) volumes[k] ?: k.initial else 0 }

    private fun announce() {
        val s = _state.value
        val out = announcer.update(drone.state.value, s.auto, SystemClock.elapsedRealtime())
        if (out.photo) voice.shutter(volume(Sound.PHOTO))
        // Avisos desligados saem antes, para não interromper os ligados.
        out.phrases.filter { volume(it.sound) > 0 }.forEach { voice.speak(it.text, it.urgent, volume(it.sound)) }
    }

    fun setVoice(on: Boolean) { prefs.edit().putBoolean("voz", on).apply(); _state.update { it.copy(voice = on) } }

    fun setVolume(k: Sound, volume: Int) { prefs.edit().putInt("som_${k.name}", volume).apply(); _state.update { it.copy(volumes = it.volumes + (k to volume)) } }

    fun testSound(k: Sound) { if (k == Sound.PHOTO) voice.shutter(volume(k)) else voice.speak(k.sample, true, volume(k)) }

    // ---------- Botões do controle ----------


    private fun loadRc(): RcMap = RcButton.entries.flatMap { b -> Gesture.entries.map { g -> b to g } }
        .associateWith { k -> RcAction.entries.firstOrNull { it.name == prefs.getString("rc_${k.first.name}_${k.second.name}", null) } ?: DEFAULT_RC[k] ?: RcAction.NONE }

    fun setRc(b: RcButton, g: Gesture, a: RcAction) {
        prefs.edit().putString("rc_${b.name}_${g.name}", a.name).apply()
        _state.update { it.copy(rc = it.rc + ((b to g) to a)) }
    }

    private fun buttons() {
        for ((b, g) in gestures.update(drone.state.value, SystemClock.elapsedRealtime())) {
            _state.update { it.copy(lastButton = "${b.label}, ${g.label.lowercase()}") }
            val a = _state.value.rc[b to g] ?: RcAction.NONE
            if (auto.status.phase.active && !a.inMission) { say("${a.label}: não disponível durante a missão"); continue }
            viewModelScope.launch { act(a) }
        }
    }

    private fun act(a: RcAction) {
        val d = drone.state.value
        when (a) {
            RcAction.NONE -> Unit
            RcAction.VIEW -> _state.update { it.copy(swapView = it.swapView + 1) }
            RcAction.CENTER -> _state.update { it.copy(centerDrone = it.centerDrone + 1) }
            RcAction.COLLECT -> collectSpot()
            RcAction.PHOTO -> command("Foto enviada") { takePhoto(it) }
            RcAction.RECORD -> toggleRecording()
            RcAction.PHOTO_VIDEO -> setVideoMode(d.videoMode != true)
            RcAction.GIMBAL -> if ((d.gimbalPitch ?: 0.0) < -45) command("Câmera no horizonte") { setGimbalPitch(0.0, it) } else command("Câmera para baixo") { setGimbalPitch(-90.0, it) }
            RcAction.SPEAK -> announcer.summary(d)?.let { voice.speak(it, true, 100) }
            RcAction.PAUSE -> pauseAuto()
        }
    }

    /** Com a gravação pausada, o botão encerra de vez; continuar é em [resumeRecording]. */
    fun toggleRecording() {
        if (_state.value.recPaused) { _state.update { it.copy(recPaused = false, recBase = 0) }; return say("Gravação encerrada") }
        val on = !drone.state.value.recording
        command(if (on) "Gravando" else "Gravação encerrada") { setRecording(on, it) }
    }

    /** O drone não pausa vídeo: o arquivo atual é fechado, e continuar começa outro. */
    fun pauseRecording() {
        if (!drone.state.value.recording) return
        pausing = true
        command("Gravação pausada. Ao continuar, começa um novo arquivo") { done -> setRecording(false) { e -> if (e != null) pausing = false; done(e) } }
    }

    fun resumeRecording() { if (_state.value.recPaused) command("Gravando de novo") { setRecording(true, it) } }

    private fun trackRecording(d: DroneState) {
        val now = SystemClock.elapsedRealtime()
        if (!d.aircraftConnected) { if (wasRecording || _state.value.recPaused) _state.update { it.copy(recPaused = false, recBase = 0) }; wasRecording = false; pausing = false; return }
        if (d.recording) {
            if (!wasRecording) { lastRecord = 0; _state.update { it.copy(recStart = now, recBase = if (it.recPaused) it.recBase else 0, recPaused = false) } }
            lastRecord = maxOf(d.recordSeconds ?: 0, ((now - _state.value.recStart) / 1000).toInt())
        } else if (wasRecording) {
            val pause = pausing
            pausing = false
            _state.update { it.copy(recPaused = pause, recBase = if (pause) it.recBase + lastRecord else 0) }
        }
        wasRecording = d.recording
    }

    // ---------- Pouso ----------

    /** Pousa onde o drone está. Com a missão no ar, primeiro devolve o comando. */
    fun land() = viewModelScope.launch {
        if (auto.status.phase.active) { auto.pause("Missão pausada para pousar"); delay(1500) }
        command("Pousando") { startLanding(it) }
    }

    fun confirmLanding() = command("Pouso confirmado") { confirmLanding(it) }

    /** Interrompe a missão, o retorno ou o pouso. O drone fica parado no ar. */
    fun holdHere() {
        val d = drone.state.value
        when {
            auto.status.phase.active -> auto.pause("Missão pausada")
            d.landing -> command("Pouso interrompido. O drone está parado no ar") { stopLanding(it) }
            else -> command("Retorno interrompido. O drone está parado no ar") { stopReturnHome(it) }
        }
    }

    // ---------- Clientes ----------

    private fun saveClients() {
        if (!clientsLoaded) return
        viewModelScope.launch {
            saving.withLock {
                val list = _state.value.clients
                withContext(Dispatchers.IO) { runCatching { clientsFile.write(ClientCodec.encode(list)) } }.onFailure { say("Falha ao salvar os clientes: ${it.message}") }
            }
        }
    }

    private fun putClient(c: Client) { _state.update { s -> s.copy(clients = s.clients.filter { it.name != c.name } + c) }; saveClients() }

    /** [old] é o nome anterior, ou nulo para um cliente novo. Mudar o nome acompanha áreas, missões e voos. */
    fun saveClient(old: String?, c: Client): Boolean {
        val s = _state.value
        if (c.name.isBlank()) { say("Informe o nome do cliente"); return false }
        if (c.name != old && s.everyClient.any { it.name.equals(c.name, ignoreCase = true) && it.name != old }) { say("Já existe um cliente com esse nome"); return false }
        if (old != null && old != c.name) {
            fun Area.moved() = if (client == old) copy(client = c.name) else this
            _state.update { x -> x.copy(clients = x.clients.filter { it.name != old }, areas = x.areas.map { it.moved() }, missions = x.missions.map { it.copy(area = it.area.moved()) }, records = x.records.map { it.copy(area = it.area.moved()) }, sessions = x.sessions.mapValues { (_, v) -> v.copy(area = v.area.moved()) }) }
            persist(); saveRecords(); saveSessions()
        }
        putClient(c)
        return true
    }

    /** Tira o cadastro. As áreas continuam, em "Sem cliente". */
    fun deleteClient(name: String) {
        _state.update { s -> s.copy(clients = s.clients.filter { it.name != name }, areas = s.areas.map { if (it.client == name) it.copy(client = "") else it }) }
        saveClients(); persist()
    }

    fun addFarm(client: Client, farm: String) { if (farm.isNotBlank() && farm !in client.farms) putClient(client.copy(farms = client.farms + farm)) }

    /** Uma pasta pertence a um cliente só. */
    fun linkFolder(client: Client, folder: String, on: Boolean) {
        _state.update { s -> s.copy(clients = s.clients.map { it.copy(folders = it.folders - folder) }) }
        putClient((_state.value.clients.firstOrNull { it.name == client.name } ?: client).let { if (on) it.copy(folders = it.folders + folder) else it })
    }

    /** Começa a desenhar uma área já com dono. */
    fun drawFor(client: String, farm: String) {
        if (locked()) return
        if (_state.value.editor != null) return say("Termine ou cancele o desenho que está aberto")
        select(null); startDrawing()
        _state.update { it.copy(owner = client to farm) }
    }
    fun setVideoMode(on: Boolean) { if (drone.state.value.recording) say("Pare a gravação antes de trocar") else command(if (on) "Modo vídeo" else "Modo foto") { setVideoMode(on, it) } }

    // ---------- Pontos coletados ----------

    /** Com o drone parado marca na hora, pela média do último segundo. Em movimento, espera ele parar e marca sozinho. */
    fun collectSpot() {
        if (_state.value.collecting) return
        if (locked()) return
        _state.update { it.copy(collecting = true) }
        viewModelScope.launch {
            val limit = SystemClock.elapsedRealtime() + 5_000
            var d = drone.state.value
            while (spotProblem(d) == null && (d.horizontalSpeed ?: 0.0) > 0.5 && SystemClock.elapsedRealtime() < limit) { delay(50); d = drone.state.value }
            val problem = spotProblem(d) ?: if ((d.horizontalSpeed ?: 0.0) > 0.5) "Pare o drone sobre o local e tente de novo" else null
            if (problem != null) { _state.update { it.copy(collecting = false) }; say(problem); return@launch }
            val f = steadyFix(recent.toList(), Fix(SystemClock.elapsedRealtime(), d.lat!!, d.lon!!, d.heightM))
            // Sem pasta aberta (pelo botão do controle), o ponto não se mistura com os de nenhuma fazenda.
            val folder = _state.value.folder.orEmpty()
            val spot = Spot(nextSpotName(_state.value.spots.filter { it.folder == folder }), GeoPoint(f.lat, f.lon), f.heightM, d.satellites, System.currentTimeMillis(), folder = folder)
            _state.update { it.copy(collecting = false, folder = folder, spots = it.spots + spot) }
            voice.speak("${spot.name} coletado", false, volume(Sound.POINT))
            saveSpots()
        }
    }

    private fun spotProblem(d: DroneState) = when {
        !d.aircraftConnected || d.lat == null || d.lon == null -> "O drone não informou a posição"
        (d.satellites ?: 0) < 10 -> "Poucos satélites para marcar um ponto confiável"
        else -> null
    }

    fun renameSpot(id: String, name: String) { if (name.isNotBlank()) { _state.update { s -> s.copy(spots = s.spots.map { if (it.id == id) it.copy(name = name.trim()) else it }) }; saveSpots() } }
    fun deleteSpot(id: String) { _state.update { s -> s.copy(spots = s.spots.filter { it.id != id }) }; saveSpots() }
    /** Apaga só os pontos da pasta aberta. */
    fun clearSpots() { _state.update { s -> s.copy(spots = s.spots.filter { it.folder != s.folder }) }; saveSpots() }

    /** Pontos e mapa não aparecem juntos: abrir uma pasta tira o talhão da tela. */
    fun openFolder(name: String?) {
        if (name != null) { if (locked()) return; select(null) }
        _state.update { it.copy(folder = name) }
    }

    fun createFolder(name: String) {
        if (locked()) return
        setFolders(_state.value.folders + name); openFolder(name)
    }

    fun renameFolder(name: String) {
        val old = _state.value.folder ?: return
        if (name in _state.value.allFolders) return say("Já existe uma pasta com esse nome")
        _state.update { s -> s.copy(folder = name, spots = s.spots.map { if (it.folder == old) it.copy(folder = name) else it }) }
        setFolders(_state.value.folders - old + name); saveSpots()
        if (_state.value.clients.any { old in it.folders }) { _state.update { s -> s.copy(clients = s.clients.map { c -> c.copy(folders = c.folders.map { if (it == old) name else it }) }) }; saveClients() }
    }

    fun deleteFolder() {
        val old = _state.value.folder ?: return
        clearSpots(); _state.update { it.copy(folder = null, clients = it.clients.map { c -> c.copy(folders = c.folders - old) }) }; setFolders(_state.value.folders - old); saveClients()
    }

    private fun setFolders(f: Set<String>) { _state.update { it.copy(folders = f) }; prefs.edit().putStringSet("pastas", f).apply() }

    private fun saveSpots() {
        viewModelScope.launch {
            saving.withLock {
                val list = _state.value.spots
                withContext(Dispatchers.IO) { runCatching { spotsFile.write(Codec.encodeSpots(list)) } }.onFailure { say("Falha ao salvar os pontos: ${it.message}") }
            }
        }
    }

    /** Transforma os pontos num talhão. Devolve true se deu certo. */
    fun spotsToArea(): Boolean {
        if (locked()) return false
        val polygon = try { spotsPolygon(_state.value.folderSpots) } catch (e: IllegalArgumentException) { say("${e.message}. Os pontos são ligados na ordem da coleta"); return false }
        val n = _state.value.areas.size
        val area = Area(_state.value.folder?.ifBlank { null } ?: "Área ${n + 1}", polygon, color = AREA_COLORS[n % AREA_COLORS.size])
        _state.update { it.copy(areas = it.areas + area) }
        select(area.id); persist()
        return true
    }

    fun exportSpots(uri: Uri, format: GisFormat, polygon: Boolean) {
        val spots = _state.value.folderSpots
        viewModelScope.launch {
            val r = runCatching {
                withContext(Dispatchers.IO) {
                    val features = if (polygon) spotsPolygon(spots).let { listOf(Feature(Geometry.Polygon(it), "Pontos coletados", mapOf("hectares" to Measure.hectares(it)))) } else Codec.spotFeatures(spots)
                    val out = Gis.write(format, features, "Pontos coletados")
                    (getApplication<Application>().contentResolver.openOutputStream(uri, "wt") ?: error("Destino indisponível")).use { it.write(out.bytes) }
                    out.warnings
                }
            }
            say(r.fold({ (listOf("Arquivo exportado") + it).joinToString("\n") }, { "Exportação falhou: ${it.message}" }))
        }
    }

    // ---------- Simulador do drone ----------

    fun startSimulator() {
        val s = _state.value
        val at = s.plan?.blocks?.firstOrNull()?.waypoints?.firstOrNull()?.point ?: return say("Abra uma missão primeiro: o simulador começa perto dela")
        command("Simulador ligado. Nada voa de verdade") { startSimulator(at.lat, at.lon, it) }
    }

    fun stopSimulator() = command("Simulador desligado. Reinicie o drone e o app antes de voar de verdade") { stopSimulator(it) }

    /** Envia o comando e mostra a recusa do equipamento, se houver. */
    fun command(ok: String, send: DroneLink.((String?) -> Unit) -> Unit) = drone.send { error -> say(error?.let { "Comando recusado: $it" } ?: ok) }

    fun toggleInterval(seconds: Double) {
        val turnOn = !_state.value.intervalOn
        val done: (String?) -> Unit = { e -> if (e == null) _state.update { it.copy(intervalOn = turnOn) }; say(e?.let { "Comando recusado: $it" } ?: if (turnOn) "Disparo automático ligado" else "Disparo automático desligado") }
        if (turnOn) drone.startInterval(seconds, done) else drone.stopInterval(done)
    }

    // ---------- Ajustes ----------

    fun setReturnBattery(percent: Int) { prefs.edit().putInt("bateria_retorno", percent).apply(); _state.update { it.copy(returnBattery = percent, message = "Salvo") } }

    /** Os mesmos limites valem no app e, com o drone ligado, são gravados nele. */
    fun setFlightLimits(height: Int, distance: Int, returnHeight: Int) {
        if (auto.status.phase.active) return say("Pause a missão antes de mudar os limites")
        val d = drone.state.value
        if (returnHeight > height) return say("A altura do RTH não pode passar da altura máxima")
        if (d.flying == true && (d.heightM ?: 0.0) > height) return say("O drone está acima dessa altura. Desça antes de diminuir o limite")
        fun keep() {
            prefs.edit().putFloat("altura", height.toFloat()).putFloat("distancia", distance.toFloat()).apply()
            _state.update { it.copy(maxHeight = height.toDouble(), maxDistance = distance.toDouble()) }
        }
        if (!d.aircraftConnected) { keep(); return say("Limites salvos no app. A altura do RTH só é gravada com o drone ligado") }
        drone.setFlightLimits(height, distance, returnHeight) { e -> if (e == null) { keep(); say("Limites gravados no drone") } else say("O drone não aceitou: $e") }
    }


    /** Devolve true se a fonte foi aceita. */
    fun setTiles(url: String): Boolean {
        val u = MapStyles.fromKey(url.trim())
        if (u.isNotEmpty() && !(u.startsWith("https://") && listOf("{x}", "{y}", "{z}").all { it in u })) { say("Isto não parece uma chave. Um endereço precisa começar com https:// e conter {z}, {x} e {y}"); return false }
        prefs.edit().putString("mapa", u).apply()
        _state.update { it.copy(customTiles = u, message = if (u.isEmpty()) "Satélite HD removido" else "Satélite HD salvo") }
        return true
    }
}
