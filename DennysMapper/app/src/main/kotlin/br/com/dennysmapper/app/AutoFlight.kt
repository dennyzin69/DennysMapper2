package br.com.dennysmapper.app

import br.com.dennysmapper.drone.Blocker
import br.com.dennysmapper.drone.CommandResult
import br.com.dennysmapper.drone.DroneLink
import br.com.dennysmapper.drone.DroneState
import br.com.dennysmapper.drone.MissionEnvelope
import br.com.dennysmapper.drone.SafetyGate
import br.com.dennysmapper.drone.SafetyLimits
import br.com.dennysmapper.drone.StickCommand
import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.Measure
import br.com.dennysmapper.planner.FlightBlock
import br.com.dennysmapper.planner.MissionPilot
import br.com.dennysmapper.planner.PilotCommand
import br.com.dennysmapper.planner.PilotInput
import br.com.dennysmapper.planner.PilotPhase
import br.com.dennysmapper.planner.SpotAction
import br.com.dennysmapper.planner.SpotPilot
import br.com.dennysmapper.planner.SpotTarget
import br.com.dennysmapper.planner.Strip
import br.com.dennysmapper.planner.Waypoint
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class AutoPhase(val active: Boolean) { IDLE(false), TAKEOFF(true), HANDOVER(true), FLYING(true), PAUSED(false), DONE(false) }

data class AutoStatus(
    val phase: AutoPhase = AutoPhase.IDLE,
    val step: String = "",
    /** Por que parou, ou como terminou. */
    val message: String? = null,
    val photos: Int = 0,
    val total: Int = 0,
    val photoFailures: Int = 0,
    val returning: Boolean = false,
    /** Só decolar e pairar, sem missão. */
    val lift: Boolean = false,
    /** Seguindo os pontos coletados, sem missão. */
    val spots: Boolean = false,
    /** O app está usando a câmera: fotos e vídeos do piloto ficam bloqueados. */
    val camera: Boolean = false,
    /** Ponto da rota para onde o drone vai, a partir de 1, e a distância até ele. */
    val next: Int = 0,
    val nextM: Int = 0,
    /** Cresce a cada foto ou parada: sinal para salvar o progresso. */
    val revision: Int = 0,
)

/** Tudo o que o voo precisa saber, já calculado pelo planejador. */
data class AutoJob(
    val blocks: List<FlightBlock>, val heightM: Double, val speedMs: Double,
    val photoSpacingM: Double, val lineSpacingM: Double, val gimbalPitch: Double,
    val model: DroneModel = DroneModel.MINI_3,
    val raw: Boolean = false,
)

/** Pontos coletados para seguir, a partir do [first]. */
data class SpotJob(val targets: List<SpotTarget>, val action: SpotAction, val first: Int = 0, val speedMs: Double = 5.0)

/**
 * Conduz a missão no drone: decolagem, tomada do comando, voo, fotos e devolução ao piloto.
 * Não depende da SDK nem do Android. [tick] deve ser chamado cerca de 10 vezes por segundo.
 *
 * Regra geral: na dúvida, para no ar e devolve o comando. Só a bateria baixa e o fim da missão mandam voltar para casa.
 */
class AutoFlight(private val drone: DroneLink) {
    @Volatile var status = AutoStatus()
        private set
    private var job: AutoJob? = null
    private var spotJob: SpotJob? = null
    private var spotPilot: SpotPilot? = null
    private var block = 0
    private var pilot: MissionPilot? = null
    private val flown = ArrayList<Strip>()
    private val taken = ArrayList<Shot>()
    private var since = 0L
    private var last = 0L
    private var granted = false
    private var asked = 0
    private var modeSeen = false
    private var modeLostAt = 0L
    private var token = 0
    private var badShots = 0
    private var place: GeoPoint? = null
    private var placeAt = 0L
    private var releaseTries = 0
    private var releaseAt = 0L
    private var goHomeAfter = false
    private var doneAt = 0L

    /** Motivos para não começar. Vazio = pode começar. */
    fun obstacles(job: AutoJob?, d: DroneState, limits: SafetyLimits, now: Long): List<String> {
        val out = ArrayList<String>()
        if (job == null || job.blocks.isEmpty()) return listOf("Gere uma missão")
        val home = point(d.homeLat, d.homeLon)
        val far = if (home == null) 0.0 else job.blocks.flatMap { it.waypoints }.maxOf { distance(home, it.point) }
        SafetyGate.beforeStart(d.telemetry(now), MissionEnvelope(job.heightM, far), limits.copy(maxTelemetryAgeMs = 3000), pilotConfirmed = true)
            .forEach { out += if (it == Blocker.TOO_FAR) "A rota chega a ${far.toInt()} m da decolagem. O limite nos Ajustes é ${limits.maxDistanceM.toInt()} m" else it.message }
        d.aircraftModel?.let { m -> if (!job.model.matches(m)) out += "A missão foi calculada para o ${job.model.label}, mas o drone conectado é $m" }
        if (!d.cameraConnected) out += "Câmera desconectada"
        if (d.recording) out += "Pare a gravação de vídeo"
        if (d.headingDeg == null || d.vNorth == null || d.vEast == null || d.flying == null) out += "Faltam dados de voo do drone"
        if (d.simulatorUsed && !d.simulator) out += "O simulador foi usado: desligue e ligue o drone e feche e abra o app"
        if (d.stick > STICK) out += "Solte os manches do controle"
        return out
    }

    @Synchronized
    fun start(job: AutoJob, now: Long, limits: SafetyLimits): String? {
        if (status.phase.active) return "A missão já está em andamento"
        val d = drone.state.value
        obstacles(job, d, limits, now).firstOrNull()?.let { return it }
        this.job = job; spotJob = null; spotPilot = null
        block = 0; flown.clear(); taken.clear(); badShots = 0; granted = false; asked = 0; modeSeen = false; modeLostAt = 0; last = now; goHomeAfter = false; releaseTries = 0; place = null; doneAt = 0
        token++
        newPilot()
        status = AutoStatus(camera = true, total = job.blocks.sumOf { it.photos.size }, revision = status.revision + 1)
        drone.setGimbalPitch(job.gimbalPitch) {}
        val t = token
        drone.preparePhotos(job.raw, guard(t) { e -> if (e != null) stop("A câmera não aceitou o modo de foto: $e") })
        if (!status.phase.active && status.phase == AutoPhase.PAUSED) return status.message
        if (d.flying == true) handover(now) else {
            phase(AutoPhase.TAKEOFF, now, "Decolando")
            drone.takeOff(guard(t) { e -> if (e != null) stop("O drone recusou a decolagem: $e") })
        }
        return null
    }

    /** Motivos para não decolar. Vazio = pode decolar. */
    fun liftObstacles(d: DroneState, limits: SafetyLimits, now: Long): List<String> {
        val out = SafetyGate.beforeStart(d.telemetry(now), MissionEnvelope(LIFT_M, 0.0), limits.copy(maxTelemetryAgeMs = 3000), pilotConfirmed = true).map { it.message }.toMutableList()
        if (d.flying != false) out += if (d.flying == true) "O drone já está no ar" else "Faltam dados de voo do drone"
        if (d.verticalSpeed == null) out += "Faltam dados de voo do drone"
        if (d.compassError) out += "Erro na bússola do drone"
        if (d.simulatorUsed && !d.simulator) out += "O simulador foi usado: desligue e ligue o drone e feche e abra o app"
        if (d.stick > STICK) out += "Solte os manches do controle"
        return out.distinct()
    }

    /** Decola, completa a subida até 1,5 m e devolve o comando, com o drone pairando. */
    @Synchronized
    fun lift(now: Long, limits: SafetyLimits): String? {
        if (status.phase.active) return "A missão está em andamento"
        liftObstacles(drone.state.value, limits, now).firstOrNull()?.let { return it }
        job = null; pilot = null; spotJob = null; spotPilot = null; flown.clear(); taken.clear(); granted = false; asked = 0; last = now; goHomeAfter = false; releaseTries = 0
        token++
        status = AutoStatus(revision = status.revision + 1, lift = true)
        phase(AutoPhase.TAKEOFF, now, "Decolando")
        drone.takeOff(guard(token) { e -> if (e != null) stop("O drone recusou a decolagem: $e") })
        return null
    }

    /** Motivos para não seguir os pontos. Vazio = pode seguir. */
    fun spotObstacles(job: SpotJob, d: DroneState, limits: SafetyLimits, now: Long): List<String> {
        val home = point(d.homeLat, d.homeLon)
        val far = if (home == null) 0.0 else job.targets.maxOf { distance(home, it.point) }
        val out = SafetyGate.beforeStart(d.telemetry(now), MissionEnvelope(job.targets.maxOf { it.heightM }, far), limits.copy(maxTelemetryAgeMs = 3000), pilotConfirmed = true)
            .map { if (it == Blocker.TOO_FAR) "Há ponto a ${far.toInt()} m da base. O limite é ${limits.maxDistanceM.toInt()} m" else it.message }.toMutableList()
        job.targets.indexOfFirst { it.heightM < SPOT_MIN_M }.let { if (it >= 0) out += "O ponto ${it + 1} está baixo demais. O mínimo é ${SPOT_MIN_M.toInt()} m" }
        if (d.headingDeg == null || d.vNorth == null || d.vEast == null || d.flying == null || d.heightM == null) out += "Faltam dados de voo do drone"
        if (d.compassError) out += "Erro na bússola do drone"
        if (d.landing || d.goingHome) out += "O drone está pousando ou voltando para a base"
        if (job.action == SpotAction.PHOTO && !d.cameraConnected) out += "Câmera desconectada"
        if (job.action == SpotAction.PHOTO && d.recording) out += "Pare a gravação de vídeo"
        if (d.simulatorUsed && !d.simulator) out += "O simulador foi usado: desligue e ligue o drone e feche e abra o app"
        if (d.stick > STICK) out += "Solte os manches do controle"
        return out.distinct()
    }

    /** Vai de ponto em ponto, cada um na altura em que foi coletado, e volta para a base no fim. */
    @Synchronized
    fun follow(job: SpotJob, now: Long, limits: SafetyLimits): String? {
        if (status.phase.active) return "A missão está em andamento"
        val d = drone.state.value
        spotObstacles(job, d, limits, now).firstOrNull()?.let { return it }
        this.job = null; pilot = null; flown.clear(); taken.clear(); badShots = 0; granted = false; asked = 0; modeSeen = false; modeLostAt = 0; last = now; goHomeAfter = false; releaseTries = 0; place = null; doneAt = 0
        token++
        spotJob = job
        spotPilot = SpotPilot(job.targets, job.speedMs, job.action, job.first)
        val photo = job.action == SpotAction.PHOTO
        status = AutoStatus(revision = status.revision + 1, spots = true, camera = photo, total = if (photo) job.targets.size - job.first else 0)
        val t = token
        if (photo) drone.preparePhotos(false, guard(t) { e -> if (e != null) stop("A câmera não aceitou o modo de foto: $e") })
        if (!status.phase.active && status.message != null) return status.message
        if (d.flying == true) handover(now) else {
            phase(AutoPhase.TAKEOFF, now, "Decolando")
            drone.takeOff(guard(t) { e -> if (e != null) stop("O drone recusou a decolagem: $e") })
        }
        return null
    }

    /** Ponto que falta alcançar, para continuar depois de uma parada. */
    @Synchronized
    fun nextSpot(): Int? = spotPilot?.next?.takeIf { it < (spotJob?.targets?.size ?: 0) }

    /** Para no ar e devolve o comando ao piloto. */
    @Synchronized
    fun pause(why: String = "Missão pausada") {
        if (!status.phase.active) return
        if (status.phase == AutoPhase.TAKEOFF) drone.stopTakeOff {}
        stop(if (status.lift) "Subida interrompida. O comando é seu" else if (status.spots) "Voo pelos pontos pausado. O comando é seu" else why)
    }

    @Synchronized
    fun returnHome() { if (status.phase.active) stop("Missão pausada. Voltando para casa", home = true) }

    @Synchronized
    fun reset() { if (!status.phase.active) { status = AutoStatus(revision = status.revision); job = null; pilot = null } }

    /** O que já foi fotografado e o que falta desta execução. */
    @Synchronized
    fun progress(): Pair<List<Strip>, List<List<Waypoint>>> {
        val j = job ?: return emptyList<Strip>() to emptyList()
        val p = pilot ?: return flown.toList() to j.blocks.drop(block).map { it.waypoints }
        return (flown + strips(p, j)) to (listOf(p.remainder()) + j.blocks.drop(block + 1).map { it.waypoints }).filter { it.isNotEmpty() }
    }

    /** Fotos aceitas pela câmera nesta execução, na ordem do voo. */
    @Synchronized
    fun shots(): List<Shot> = taken.toList()

    private fun strips(p: MissionPilot, j: AutoJob) = p.flown().map { (a, b) -> Strip(a, b, j.lineSpacingM / 2) }

    private fun newPilot() { pilot = job!!.run { MissionPilot(blocks[block], heightM, speedMs, photoSpacingM) } }

    private fun handover(now: Long) {
        phase(AutoPhase.HANDOVER, now, "Assumindo o comando")
        ask()
    }

    private fun ask() {
        asked++
        drone.takeControl(guard(token) { e -> if (e != null) stop("O drone não entregou o comando ao app: $e") else granted = true })
    }

    /** Ignora respostas que chegam depois de a missão ter parado. */
    private fun guard(t: Int, block: (String?) -> Unit): CommandResult = { e -> synchronized(this) { if (t == token && (status.phase.active || status.phase == AutoPhase.IDLE)) block(e) } }

    private fun phase(p: AutoPhase, now: Long, step: String) { since = now; status = status.copy(phase = p, step = step) }

    private fun stop(why: String, home: Boolean = false, done: Boolean = false) {
        val hadControl = granted || status.phase == AutoPhase.HANDOVER || status.phase == AutoPhase.FLYING
        token++
        status = status.copy(phase = if (status.lift || status.spots) AutoPhase.IDLE else if (done) AutoPhase.DONE else AutoPhase.PAUSED, lift = false, spots = false, camera = false, next = 0, nextM = 0, step = "", message = why, returning = false, revision = status.revision + 1)
        goHomeAfter = home
        releaseTries = 0
        if (hadControl) { if (drone.state.value.appInControl == true) runCatching { drone.send(StickCommand(0.0, 0.0, 0.0, 0.0)) }; release() } else goHome()
    }

    private fun release() {
        releaseTries++
        releaseAt = last
        val t = token
        drone.releaseControl { e -> synchronized(this) { if (t == token && !status.phase.active) { if (e == null) { granted = false; releaseTries = 0; goHome() } } } }
    }

    private fun goHome() {
        if (!goHomeAfter) return
        goHomeAfter = false
        val t = token
        status = status.copy(returning = true)
        drone.startReturnHome { e ->
            synchronized(this) { if (t == token && e != null) status = status.copy(returning = false, message = "${status.message}\nO retorno foi recusado: $e. Assuma o controle e traga o drone.") }
        }
    }

    @Synchronized
    fun tick(now: Long, limits: SafetyLimits) {
        val d = drone.state.value
        val dt = ((now - last) / 1000.0).coerceIn(0.0, 0.5)
        last = now
        if (!status.phase.active) return afterStop(d, now)
        val j = job
        if (j == null && !status.lift && !status.spots) return

        // ---- Motivos para parar, do mais grave ao menos grave ----
        if (!d.aircraftConnected) return stop("Conexão perdida. O drone segue a ação de perda de sinal configurada nele")
        if (d.pausePressed) return stop("Pausada pelo botão do controle")
        if (d.stick > STICK) return stop("Você mexeu nos manches: o comando é seu")
        // Folga nos limites para uma rajada não interromper uma missão planejada rente ao limite.
        val loose = limits.copy(maxHeightM = limits.maxHeightM + 3, maxDistanceM = limits.maxDistanceM + 15, maxTelemetryAgeMs = 2000)
        val here = point(d.lat, d.lon)
        val home = point(d.homeLat, d.homeLon)
        val bad = SafetyGate.inFlight(d.telemetry(now), if (here != null && home != null) distance(here, home) else null, loose)
        if (status.phase != AutoPhase.TAKEOFF && bad.isNotEmpty()) {
            return if (bad == setOf(Blocker.LOW_BATTERY) && !status.lift) stop("Bateria em ${d.batteryPercent ?: "?"}%: voltando para casa. Troque a bateria e toque em Continuar", home = true)
            else stop(bad.joinToString(". ") { it.message })
        }

        aim(here)
        when (status.phase) {
            AutoPhase.TAKEOFF -> {
                val hovering = d.flying == true && (d.heightM ?: 0.0) > 0.8 && abs(d.verticalSpeed ?: 9.0) < 0.3
                if (hovering && now - since > 2000) { if (status.lift && d.heightM!! >= LIFT_M - 0.05) lifted(d) else handover(now) }
                else if (now - since > 25_000) stop("A decolagem não terminou")
            }
            AutoPhase.HANDOVER -> {
                val waited = now - since
                if (granted) drone.send(StickCommand(0.0, 0.0, 0.0, 0.0))
                when {
                    granted && d.appInControl == true && (d.appMode == true || waited > 3000) -> phase(AutoPhase.FLYING, now, if (status.lift) "Subindo a 1,5 m" else PilotPhase.CLIMB.label)
                    // Logo após a decolagem o primeiro pedido às vezes não vale, mesmo aceito.
                    waited > 1500 && asked < 2 -> ask()
                    waited > 9000 -> stop("O drone não entregou o comando ao app${reason(d)}.\nEnvie isto ao Claude: aceito=$granted, ligado=${d.appInControl}, dono=${d.controlOwner}, modo=${d.flightMode}, motivo=${d.controlReason}")
                }
            }
            AutoPhase.FLYING -> if (j != null) fly(j, d, here, now, dt) else if (status.spots) follow(d, here, now, dt) else rise(d, now)
            else -> Unit
        }
    }

    /** A DJI termina a decolagem perto de 1,2 m; o resto é subida lenta, só na vertical. */
    private fun rise(d: DroneState, now: Long) {
        val h = d.heightM ?: return stop("Faltam dados de voo do drone")
        when {
            d.appInControl != true -> stop("O comando voltou para o controle${reason(d)}")
            d.flying != true -> stop("O drone pousou")
            h >= LIFT_M - 0.05 -> lifted(d)
            now - since > 6000 -> stop("O drone está pairando a ${"%.1f".format(h)} m: a subida até 1,5 m não terminou")
            else -> drone.send(StickCommand(0.0, 0.0, 0.3, 0.0))
        }
    }

    private fun lifted(d: DroneState) = stop("Pairando a ${"%.1f".format(d.heightM)} m. O comando é seu")

    /** Para onde o drone está indo, e quanto falta. */
    private fun aim(here: GeoPoint?) {
        val spots = spotPilot; val p = pilot; val j = job
        val (n, to) = when {
            status.spots && spots != null -> spots.next to spotJob?.targets?.getOrNull(spots.next)?.point
            j != null && p != null -> (j.blocks.take(block).sumOf { it.waypoints.size } + p.next) to j.blocks[block].waypoints.getOrNull(p.next)?.point
            else -> 0 to null
        }
        val m = if (here != null && to != null) distance(here, to).coerceAtMost(99_999.0).roundToInt() else 0
        val next = if (to == null) 0 else n + 1
        if (next != status.next || m != status.nextM) status = status.copy(next = next, nextM = m)
    }

    /** Confere se o app ainda comanda o drone. Devolve falso depois de parar. */
    private fun commanding(d: DroneState, now: Long): Boolean {
        if (d.appInControl != true) { stop("O comando voltou para o controle${reason(d)}"); return false }
        if (d.flying == false) { stop("O drone pousou"); return false }
        // Se o drone já esteve no modo do app e saiu dele, outro está comandando.
        if (d.appMode == true) { modeSeen = true; modeLostAt = 0 }
        else if (modeSeen) { if (modeLostAt == 0L) modeLostAt = now else if (now - modeLostAt > 700) { stop("O drone saiu do modo automático${reason(d)}. O comando é seu"); return false } }
        return true
    }

    private fun follow(d: DroneState, here: GeoPoint?, now: Long, dt: Double) {
        if (!commanding(d, now)) return
        val p = spotPilot ?: return stop("Nenhum ponto para seguir")
        val height = d.heightM; val heading = d.headingDeg; val vn = d.vNorth; val ve = d.vEast
        if (here == null || height == null || heading == null || vn == null || ve == null) return stop("Faltam dados de voo do drone")
        val s = p.step(PilotInput(here, height, heading, vn, ve, dt))
        if (here != place || hypot(s.command.vNorth, s.command.vEast) <= 1) { place = here; placeAt = now }
        if (now - placeAt > 2500) return stop("A posição do drone parou de atualizar")
        if (s.phase == PilotPhase.FAULT) return stop(s.fault ?: "O voo foi interrompido")
        if (s.phase == PilotPhase.DONE) return stop("Último ponto alcançado. Voltando para a base", home = true, done = true)
        val (forward, right) = MissionPilot.toBody(s.command, heading)
        drone.send(StickCommand(forward, right, s.command.vUp, s.command.yawRateDeg))
        if (s.photo) spotPhoto(token, true)
        status = status.copy(step = if (p.atSpot) "No ponto ${s.target + 1} de ${s.total}" else "Indo ao ponto ${s.target + 1} de ${s.total}")
    }

    private fun spotPhoto(t: Int, retry: Boolean) {
        drone.shoot { e ->
            synchronized(this) {
                if (t != token) return@synchronized
                if (e == null) { spotPilot?.photoTaken(); status = status.copy(photos = status.photos + 1) }
                else if (retry) spotPhoto(t, false) else stop("A câmera recusou a foto: $e")
            }
        }
    }

    private fun fly(j: AutoJob, d: DroneState, here: GeoPoint?, now: Long, dt: Double) {
        if (!commanding(d, now)) return
        val height = d.heightM; val heading = d.headingDeg; val vn = d.vNorth; val ve = d.vEast
        if (here == null || height == null || heading == null || vn == null || ve == null) return stop("Faltam dados de voo do drone")

        val s = pilot!!.step(PilotInput(here, height, heading, vn, ve, dt))
        val c: PilotCommand = s.command
        // Só conta como travada se a posição não muda enquanto o drone deveria estar andando.
        if (here != place || hypot(c.vNorth, c.vEast) <= 1) { place = here; placeAt = now }
        if (now - placeAt > 2500) return stop("A posição do drone parou de atualizar")
        if (s.phase == PilotPhase.FAULT) return stop(s.fault ?: "O voo foi interrompido")
        val (forward, right) = MissionPilot.toBody(c, heading)
        drone.send(StickCommand(forward, right, c.vUp, c.yawRateDeg))
        if (s.photo) {
            val g = d.gimbalPitch
            if (g != null && abs(g - j.gimbalPitch) > 6) { pilot!!.undoShots(1); return stop("A câmera não está na inclinação da missão") }
            shoot(token, true, Shot(here, height, heading, s.photoAt ?: here, System.currentTimeMillis()))
            if (!status.phase.active) return
        }
        if (s.phase == PilotPhase.DONE) {
            // Espera parado a última foto terminar antes de sair do lugar.
            if (doneAt == 0L) doneAt = now
            if (now - doneAt < 1500) return
            doneAt = 0
            flown += strips(pilot!!, j)
            pilot = null
            block++
            return if (block > j.blocks.lastIndex) stop("Missão concluída. Voltando para casa", home = true, done = true)
            else { newPilot(); stop("Bloco $block de ${j.blocks.size} concluído. O próximo fica fora da ligação segura da área: confira o caminho e toque em Continuar") }
        }
        status = status.copy(step = if (s.turning) "Girando para a próxima linha" else s.phase.label)
    }

    /** Tenta de novo uma vez; três fotos seguidas perdidas param a missão, para não voar à toa. */
    private fun shoot(t: Int, retry: Boolean, shot: Shot) {
        drone.shoot { e ->
            synchronized(this) {
                if (t != token) return@synchronized
                when {
                    e == null -> { badShots = 0; taken += shot; status = status.copy(photos = status.photos + 1, revision = status.revision + 1) }
                    retry -> shoot(t, false, shot)
                    else -> {
                        badShots++
                        status = status.copy(photoFailures = status.photoFailures + 1)
                        if (badShots >= 3) { pilot?.undoShots(badShots); stop("A câmera recusou $badShots fotos seguidas: $e") }
                    }
                }
            }
        }
    }

    /** Insiste em devolver o comando até o drone confirmar. Sem comandos novos, ele fica parado no ar. */
    private fun afterStop(d: DroneState, now: Long) {
        if (status.returning && d.flying == false) status = status.copy(returning = false)
        if (!granted && releaseTries == 0) return
        if (d.appInControl == false || !d.aircraftConnected) { granted = false; releaseTries = 0; if (d.aircraftConnected) goHome(); return }
        if (now - releaseAt < 1000) return
        if (releaseTries < 5) release()
        else if (goHomeAfter) { granted = false; releaseTries = 0; goHome() }
        else { granted = false; releaseTries = 0; status = status.copy(message = "${status.message}\nO drone não confirmou a devolução. Aperte o botão de pausa do controle ou mude a chave de modo.") }
    }

    private fun reason(d: DroneState) = when (d.controlReason) {
        "RC_NOT_P_MODE", "RC_SWITCH" -> ": a chave de modo do controle mudou"
        "RC_PAUSE_STOP" -> ": botão de pausa"
        "RC_ONE_KEY_GO_HOME" -> ": retorno acionado"
        "BATTERY_LOW_GO_HOME" -> ": o drone está voltando por bateria baixa"
        "BATTERY_SUPER_LOW_LANDING" -> ": o drone está pousando por bateria crítica"
        "RC_LOST" -> ": controle sem sinal"
        "NEAR_BOUNDARY" -> ": o drone está perto de uma zona restrita ou do limite de distância"
        else -> ""
    }

    private fun point(lat: Double?, lon: Double?) = if (lat != null && lon != null) GeoPoint(lat, lon) else null
    private fun distance(a: GeoPoint, b: GeoPoint) = runCatching { Measure.distanceM(a, b) }.getOrDefault(Double.MAX_VALUE)

    companion object { private const val STICK = 0.15; const val LIFT_M = 1.5; const val SPOT_MIN_M = 2.0 }
}
