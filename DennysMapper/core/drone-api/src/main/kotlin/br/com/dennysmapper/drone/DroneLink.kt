package br.com.dennysmapper.drone

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class SdkPhase { OFF, STARTING, REGISTERED, FAILED }

/** Estado real informado pelo equipamento. null = não informado; nunca é preenchido com valor inventado. */
data class DroneState(
    val sdk: SdkPhase = SdkPhase.OFF,
    val sdkMessage: String? = null,
    val controllerConnected: Boolean = false,
    val controllerModel: String? = null,
    val aircraftConnected: Boolean = false,
    val aircraftModel: String? = null,
    val cameraConnected: Boolean = false,
    val videoAvailable: Boolean = false,
    val batteryPercent: Int? = null,
    val satellites: Int? = null,
    val signalPercent: Int? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    val heightM: Double? = null,
    val horizontalSpeed: Double? = null,
    /** Positiva subindo. */
    val verticalSpeed: Double? = null,
    val headingDeg: Double? = null,
    val homeLat: Double? = null,
    val homeLon: Double? = null,
    val homeSet: Boolean? = null,
    val flying: Boolean? = null,
    val flightMode: String? = null,
    val flightTimeS: Int? = null,
    val gimbalPitch: Double? = null,
    val recording: Boolean = false,
    val shooting: Boolean = false,
    /** Fotos detectadas desde que o drone conectou. */
    val photoCount: Int = 0,
    val updatedAtMs: Long = 0,
    /** Bateria do controle remoto. */
    val controllerBattery: Int? = null,
    val pitchDeg: Double? = null,
    val rollDeg: Double? = null,
    val vNorth: Double? = null,
    val vEast: Double? = null,
    /** O aplicativo está com o comando do drone. */
    val appInControl: Boolean? = null,
    /** O drone está no modo de voo comandado pelo app. null = não informado. */
    val appMode: Boolean? = null,
    /** Dono do comando como o drone informa. O Mini 3 responde sempre UNKNOWN. */
    val controlOwner: String? = null,
    /** Por que o comando mudou de mãos na última vez. */
    val controlReason: String? = null,
    /** Maior deslocamento entre os manches do controle, de 0 a 1. */
    val stick: Double = 0.0,
    val pausePressed: Boolean = false,
    val returnHeightM: Int? = null,
    /** O que o drone faz ao perder o sinal do controle. */
    val lostSignalAction: String? = null,
    /** O simulador do próprio drone está ligado: nada voa de verdade. */
    val simulator: Boolean = false,
    /** O simulador já foi usado: o drone precisa ser reiniciado antes de um voo real. */
    val simulatorUsed: Boolean = false,
) {
    /** Mantém só o que independe da aeronave, para não exibir telemetria velha após a desconexão. */
    fun withoutAircraft() = DroneState(sdk = sdk, sdkMessage = sdkMessage, controllerConnected = controllerConnected, controllerModel = controllerModel, controllerBattery = controllerBattery, simulatorUsed = simulatorUsed)

    fun telemetry(nowMs: Long) = Telemetry(
        connected = aircraftConnected, lat = lat, lon = lon, heightM = heightM, satellites = satellites,
        batteryPercent = batteryPercent, homePointSet = homeSet, ageMs = if (updatedAtMs == 0L) Long.MAX_VALUE else nowMs - updatedAtMs,
    )
}

/** Resultado de um comando: null = aceito; texto = motivo da recusa. */
typealias CommandResult = (error: String?) -> Unit

/** Velocidades no referencial do drone, em m/s, e giro em graus por segundo (positivo = horário). */
data class StickCommand(val forward: Double, val right: Double, val up: Double, val yawRateDeg: Double)

/** Fronteira entre o app e o fabricante. */
interface DroneLink {
    val state: StateFlow<DroneState>
    /** Tenta registrar a SDK de novo. */
    fun reconnect()
    fun takePhoto(done: CommandResult)
    fun startInterval(seconds: Double, done: CommandResult)
    fun stopInterval(done: CommandResult)
    fun setRecording(on: Boolean, done: CommandResult)
    /** 0 = horizonte, -90 = para baixo. */
    fun setGimbalPitch(degrees: Double, done: CommandResult)
    fun startReturnHome(done: CommandResult)
    fun stopReturnHome(done: CommandResult)
    fun takeOff(done: CommandResult)
    /** Pede o comando do drone. O controle remoto pode retomá-lo a qualquer momento. */
    fun takeControl(done: CommandResult)
    fun releaseControl(done: CommandResult)
    /** Só tem efeito com o comando; precisa ser repetido várias vezes por segundo. */
    fun send(command: StickCommand)
    /** Deixa a câmera pronta para fotos avulsas; depois [shoot] dispara sem trocar de modo. */
    fun preparePhotos(done: CommandResult)
    fun shoot(done: CommandResult)
    fun startSimulator(lat: Double, lon: Double, done: CommandResult)
    fun stopSimulator(done: CommandResult)
    /** [surface] é um android.view.Surface. */
    fun attachVideo(surface: Any, width: Int, height: Int)
    fun detachVideo(surface: Any)
}

/** Usado quando a SDK do fabricante não pôde ser carregada: o planejamento segue e todo comando é recusado. */
class UnavailableDrone(private val reason: String) : DroneLink {
    override val state: StateFlow<DroneState> = MutableStateFlow(DroneState(sdk = SdkPhase.FAILED, sdkMessage = reason))
    override fun reconnect() = Unit
    override fun takePhoto(done: CommandResult) = done(reason)
    override fun startInterval(seconds: Double, done: CommandResult) = done(reason)
    override fun stopInterval(done: CommandResult) = done(reason)
    override fun setRecording(on: Boolean, done: CommandResult) = done(reason)
    override fun setGimbalPitch(degrees: Double, done: CommandResult) = done(reason)
    override fun startReturnHome(done: CommandResult) = done(reason)
    override fun stopReturnHome(done: CommandResult) = done(reason)
    override fun takeOff(done: CommandResult) = done(reason)
    override fun takeControl(done: CommandResult) = done(reason)
    override fun releaseControl(done: CommandResult) = done(reason)
    override fun send(command: StickCommand) = Unit
    override fun preparePhotos(done: CommandResult) = done(reason)
    override fun shoot(done: CommandResult) = done(reason)
    override fun startSimulator(lat: Double, lon: Double, done: CommandResult) = done(reason)
    override fun stopSimulator(done: CommandResult) = done(reason)
    override fun attachVideo(surface: Any, width: Int, height: Int) = Unit
    override fun detachVideo(surface: Any) = Unit
}
