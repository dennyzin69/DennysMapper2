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
) {
    /** Mantém só o que independe da aeronave, para não exibir telemetria velha após a desconexão. */
    fun withoutAircraft() = DroneState(sdk = sdk, sdkMessage = sdkMessage, controllerConnected = controllerConnected, controllerModel = controllerModel)

    fun telemetry(nowMs: Long) = Telemetry(
        connected = aircraftConnected, lat = lat, lon = lon, heightM = heightM, satellites = satellites,
        batteryPercent = batteryPercent, homePointSet = homeSet, ageMs = if (updatedAtMs == 0L) Long.MAX_VALUE else nowMs - updatedAtMs,
    )
}

/** Resultado de um comando: null = aceito; texto = motivo da recusa. */
typealias CommandResult = (error: String?) -> Unit

/** Fronteira entre o app e o fabricante. Não há comando de voo automático aqui: a rota é pilotada manualmente. */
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
    override fun attachVideo(surface: Any, width: Int, height: Int) = Unit
    override fun detachVideo(surface: Any) = Unit
}
