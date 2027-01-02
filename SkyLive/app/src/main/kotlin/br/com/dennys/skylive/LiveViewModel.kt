package br.com.dennys.skylive

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import br.com.dennys.drone.DroneLink
import br.com.dennys.drone.DroneState
import br.com.dennys.drone.VideoFormat
import br.com.dennys.live.Chat
import br.com.dennys.live.ChatMessage
import br.com.dennys.live.Platform
import br.com.dennys.live.Quality
import br.com.dennys.live.Target
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class UiState(
    val targets: List<Target> = emptyList(),
    val quality: Quality = Quality.GOOD,
    val recordWithLive: Boolean = false,
    val grid: Boolean = false,
    val showChat: Boolean = true,
    val twitch: List<ChatMessage> = emptyList(),
    val twitchOn: Boolean = false,
    val phone: PhoneFix? = null,
    val message: String? = null,
) {
    fun chatOf(p: Platform) = targets.firstOrNull { it.platform == p && it.chat.isNotBlank() } ?: targets.firstOrNull { it.platform == p }
}

class LiveViewModel(app: Application) : AndroidViewModel(app) {
    private val owner = app as App
    val drone: DroneLink = owner.drone
    val live = owner.live
    val journal = owner.journal
    private val prefs = app.getSharedPreferences("skylive", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(
        UiState(
            targets = Target.decode(prefs.getString("destinos", "").orEmpty()),
            quality = Quality.entries.firstOrNull { it.name == prefs.getString("qualidade", null) } ?: Quality.GOOD,
            recordWithLive = prefs.getBoolean("gravar_junto", false), grid = prefs.getBoolean("grade", false), showChat = prefs.getBoolean("comentarios", true),
        ),
    )
    val state = _state.asStateFlow()
    private val gps = PhoneGps(app) { fix -> _state.update { it.copy(phone = fix) } }
    private var chat: Job? = null
    private var chatChannel: String? = null
    /** A gravação começou junto com a live, então termina com ela. */
    private var recordedWithLive = false

    init {
        viewModelScope.launch {
            live.state.map { it.active to it.ended }.distinctUntilChanged().collect { (active, ended) ->
                if (active) LiveService.start(app) else {
                    LiveService.stop(app)
                    if (recordedWithLive) { recordedWithLive = false; if (drone.state.value.recording) command("Gravação encerrada com a live") { setRecording(false, it) } }
                    if (ended != null) say(ended)
                }
            }
        }
        viewModelScope.launch { live.state.map { it.micProblem }.distinctUntilChanged().collect { if (it != null) say(it) } }
        viewModelScope.launch {
            drone.state.map { d -> listOf(d.sdkMessage ?: d.sdk.name, if (d.controllerConnected) d.controllerModel ?: "controle" else "sem controle", if (d.aircraftConnected) d.aircraftModel ?: "drone" else "sem drone").joinToString(" · ") }
                .distinctUntilChanged().collect { journal.add("Conexão", it) }
        }
        followTwitch()
    }

    fun say(text: String?) { if (text != null) journal.add("Aviso", text); _state.update { it.copy(message = text) } }
    fun command(ok: String, send: DroneLink.((String?) -> Unit) -> Unit) = drone.send { error -> say(error?.let { "Comando recusado: $it" } ?: ok) }

    fun onForeground() { gps.start(); refreshMic() }
    fun onBackground() = gps.stop()
    override fun onCleared() = gps.stop()

    // ---------- Live ----------

    /** Confere de novo sempre que a tela volta: a permissão pode ter mudado nas configurações do Android. */
    fun refreshMic(): Boolean {
        val ok = getApplication<Application>().checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (ok && !live.micAllowed && live.state.value.active) LiveService.start(getApplication())
        live.micAllowed = ok
        return ok
    }

    /** O que falta para entrar ao vivo, ou null. */
    fun liveProblem(d: DroneState): String? {
        val on = _state.value.targets.filter { it.on }
        return when {
            _state.value.targets.isEmpty() -> "Adicione um destino: YouTube, Twitch ou outro"
            on.isEmpty() -> "Ligue pelo menos um destino"
            on.any { it.problem() != null } -> on.first { it.problem() != null }.let { "${it.name}: ${it.problem()}" }
            !d.videoAvailable -> "Espere a imagem do drone aparecer"
            else -> null
        }
    }

    fun goLive() {
        val d = drone.state.value
        liveProblem(d)?.let { return say(it) }
        val s = _state.value
        refreshMic()
        live.start(s.targets.filter { it.on }, s.quality)
        // No modo de foto a imagem é mais quadrada e iria com faixas pretas dos lados.
        if (s.recordWithLive && !d.recording) { recordedWithLive = true; command("Ao vivo e gravando no cartão") { done -> setRecording(true) { e -> if (e != null) recordedWithLive = false; done(e) } } }
        else if (d.videoMode == false) command("Conectando a live") { setVideoMode(true, it) }
    }

    fun endLive() = live.stop()

    fun setMic(on: Boolean) { live.setMic(on); say(if (on) "Microfone ligado na live" else "Microfone mudo na live") }

    fun setQuality(q: Quality) { prefs.edit().putString("qualidade", q.name).apply(); _state.update { it.copy(quality = q) } }
    fun setRecordWithLive(on: Boolean) { prefs.edit().putBoolean("gravar_junto", on).apply(); _state.update { it.copy(recordWithLive = on) } }
    fun setGrid(on: Boolean) { prefs.edit().putBoolean("grade", on).apply(); _state.update { it.copy(grid = on) } }
    fun setShowChat(on: Boolean) { prefs.edit().putBoolean("comentarios", on).apply(); _state.update { it.copy(showChat = on) } }

    // ---------- Destinos ----------

    private fun save(list: List<Target>) {
        prefs.edit().putString("destinos", Target.encode(list)).apply()
        _state.update { it.copy(targets = list) }
        followTwitch()
    }

    fun saveTarget(t: Target) { val all = _state.value.targets; save(if (all.any { it.id == t.id }) all.map { if (it.id == t.id) t else it } else all + t) }
    fun deleteTarget(id: String) = save(_state.value.targets.filter { it.id != id })
    fun switchTarget(t: Target) = save(_state.value.targets.map { if (it.id == t.id) it.copy(on = !it.on) else it })

    // ---------- Comentários ----------

    private fun followTwitch() {
        val channel = _state.value.targets.filter { it.platform == Platform.TWITCH }.firstNotNullOfOrNull { t -> t.chat.takeIf { it.isNotBlank() }?.let(Chat::twitchChannel) }
        if (channel == chatChannel) return
        chatChannel = channel
        chat?.cancel()
        _state.update { it.copy(twitch = emptyList(), twitchOn = false) }
        chat = channel?.let { c ->
            viewModelScope.launch { TwitchChat.messages(c) { on -> _state.update { it.copy(twitchOn = on) } }.collect { m -> _state.update { it.copy(twitch = (it.twitch + m).takeLast(150)) } } }
        }
    }

    // ---------- Câmera ----------

    fun toggleRecording() {
        val on = !drone.state.value.recording
        if (!on) recordedWithLive = false
        command(if (on) "Gravando no cartão do drone" else "Gravação encerrada") { setRecording(on, it) }
    }

    /** A câmera só fotografa no modo de foto; logo depois volta ao de vídeo, que é o deste app. */
    fun photo() {
        if (drone.state.value.recording) return say("Pare a gravação para tirar foto")
        drone.takePhoto { e ->
            say(e?.let { "A foto não saiu: $it" } ?: "Foto salva no cartão do drone")
            viewModelScope.launch {
                delay(1_500)
                var waited = 0
                while (drone.state.value.shooting && waited < 20) { delay(250); waited++ }
                if (!drone.state.value.recording) drone.setVideoMode(true) { err -> if (err != null) say("A câmera continuou no modo de foto: $err") }
            }
        }
    }

    fun setVideo(f: VideoFormat) { if (drone.state.value.recording) say("Pare a gravação para mudar") else command("Gravação em ${br.com.dennys.drone.resolutionLabel(f.resolution)} ${br.com.dennys.drone.rateLabel(f.rate)}") { setVideoFormat(f, it) } }

    /** Ao abrir a tela de voo com a câmera em foto, passa para vídeo. */
    fun ensureVideo() { val d = drone.state.value; if (d.cameraConnected && d.videoMode == false && !d.recording) drone.setVideoMode(true) { e -> if (e != null) say("A câmera não mudou para vídeo: $e") } }

    // ---------- Voo ----------

    fun returnHome() = command("Retorno iniciado") { startReturnHome(it) }
    fun land() = command("Pousando") { startLanding(it) }
    fun confirmLanding() = command("Pouso confirmado") { confirmLanding(it) }

    /** Interrompe o retorno ou o pouso. O drone fica parado no ar. */
    fun holdHere() = if (drone.state.value.landing) command("Pouso interrompido. O drone está parado no ar") { stopLanding(it) } else command("Retorno interrompido. O drone está parado no ar") { stopReturnHome(it) }

    fun setFlightLimits(height: Int, distance: Int, returnHeight: Int) {
        val d = drone.state.value
        if (returnHeight > height) return say("A altura do RTH não pode passar da altura máxima")
        if (d.flying == true && (d.heightM ?: 0.0) > height) return say("O drone está acima dessa altura. Desça antes de diminuir o limite")
        command("Limites gravados no drone") { setFlightLimits(height, distance, returnHeight, it) }
    }

    fun saveJournal(uri: Uri) = viewModelScope.launch {
        val ok = withContext(Dispatchers.IO) { runCatching { (getApplication<Application>().contentResolver.openOutputStream(uri, "wt") ?: error("Destino indisponível")).use { it.write(journal.read().toByteArray()) } } }
        say(ok.fold({ "Registro salvo" }, { "Não foi possível salvar: ${it.message}" }))
    }

    fun newTargetId() = "d${System.currentTimeMillis()}"
}
