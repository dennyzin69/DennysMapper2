package br.com.dennysmapper.drone

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class SdkPhase { OFF, STARTING, REGISTERED, FAILED }

/** Ajustes da câmera. Os valores são os nomes usados pela SDK; quem mostra traduz com [cameraLabel]. */
enum class CameraSetting(val label: String) { RATIO("Formato da foto"), FORMAT("Arquivo"), EXPOSURE("Exposição"), SHUTTER("Obturador"), ISO("ISO"), EV("Compensação") }

const val RATIO_4_3 = "RATIO_4COLON3"

fun cameraLabel(value: String): String = when {
    value == "RATIO_SQUARE" -> "1:1"
    value.startsWith("RATIO_") -> value.removePrefix("RATIO_").replace("COLON", ":")
    value == "RAW_JPEG" -> "JPEG + RAW"
    value == "PROGRAM" -> "Automática"
    value == "MANUAL" -> "Manual"
    value == "SHUTTER_PRIORITY" -> "Prioridade do obturador"
    value == "APERTURE_PRIORITY" -> "Prioridade da abertura"
    value == "ISO_AUTO" || value == "SHUTTER_SPEED_AUTO" -> "Automático"
    value.startsWith("ISO_") -> value.removePrefix("ISO_")
    value.startsWith("SHUTTER_SPEED1_") -> "1/" + value.removePrefix("SHUTTER_SPEED1_").replace("DOT", ",")
    value.startsWith("SHUTTER_SPEED") -> value.removePrefix("SHUTTER_SPEED").replace("DOT", ",") + " s"
    value == "NEG_0EV" -> "0"
    value.startsWith("NEG_") || value.startsWith("POS_") -> (if (value.startsWith("NEG_")) "-" else "+") + value.drop(4).removeSuffix("EV").replace("P", ",")
    else -> value
}

/** Botões do controle que o app pode personalizar. O RC-N1 tem só alguns deles. */
enum class RcButton(val label: String) { C1("Botão Fn / C1"), C2("Botão C2"), C3("Botão C3"), SWITCH("Botão foto/vídeo"), SHUTTER("Botão de disparo") }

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
    /** Letra da chave de modo do controle, como a SDK informa. */
    val modeSwitch: String? = null,
    /** Estimativas do próprio drone: tempo que resta e bateria para voltar e para pousar. */
    val remainingS: Int? = null,
    val batteryToHome: Int? = null,
    val batteryToLand: Int? = null,
    val flightTimeS: Int? = null,
    val gimbalPitch: Double? = null,
    val recording: Boolean = false,
    /** Duração do vídeo que está sendo gravado. */
    val recordSeconds: Int? = null,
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
    val buttonsDown: Set<RcButton> = emptySet(),
    /** Quantas vezes cada botão foi apertado. Conta os toques rápidos que o estado sozinho perderia. */
    val buttonPresses: Map<RcButton, Int> = emptyMap(),
    /** Câmera no modo de vídeo. null = não informado. */
    val videoMode: Boolean? = null,
    val returnHeightM: Int? = null,
    /** Limites gravados no drone. Valem também no voo manual. */
    val heightLimitM: Int? = null,
    val distanceLimitM: Int? = null,
    /** Desligado, o drone não limita a distância. */
    val distanceLimitOn: Boolean? = null,
    val heightLimitRange: IntRange? = null,
    val distanceLimitRange: IntRange? = null,
    val returnHeightRange: IntRange? = null,
    /** O que o drone faz ao perder o sinal do controle. */
    val lostSignalAction: String? = null,
    val camera: Map<CameraSetting, String> = emptyMap(),
    /** Valores que a câmera diz aceitar. */
    val cameraOptions: Map<CameraSetting, List<String>> = emptyMap(),
    /** Fotos que ainda cabem no cartão. */
    val photosLeft: Int? = null,
    val windSpeed: Double? = null,
    val windFrom: String? = null,
    /** 0 = sem alerta, 1 = forte, 2 = muito forte. */
    val windLevel: Int? = null,
    val batteryTemperature: Double? = null,
    val motorsOn: Boolean? = null,
    val goingHome: Boolean = false,
    val landing: Boolean = false,
    /** Perto do chão o drone para e espera o piloto confirmar o pouso. */
    val confirmLanding: Boolean = false,
    val compassError: Boolean = false,
    /** Etapa da calibração da bússola: IDLE, HORIZONTAL, VERTICAL, SUCCEEDED ou FAILED. */
    val compassStep: String? = null,
    /** Situação da calibração da IMU: CALIBRATING, SUCCESSFUL ou FAILED. */
    val imuStep: String? = null,
    val imuPending: List<String> = emptyList(),
    val imuDone: Int = 0,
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
    /** Grava no drone a altura máxima, a distância máxima e a altura de retorno, em metros. */
    fun setFlightLimits(height: Int, distance: Int, returnHeight: Int, done: CommandResult) = done("Não disponível")
    fun stopTakeOff(done: CommandResult) = done("Não disponível")
    fun startLanding(done: CommandResult) = done("Pouso não disponível")
    fun stopLanding(done: CommandResult) = done("Pouso não disponível")
    fun confirmLanding(done: CommandResult) = done("Pouso não disponível")
    /** Nulo quando o equipamento não dá acesso ao cartão. */
    val gallery: DroneGallery? get() = null
    /** Pede o comando do drone. O controle remoto pode retomá-lo a qualquer momento. */
    fun takeControl(done: CommandResult)
    fun releaseControl(done: CommandResult)
    /** Só tem efeito com o comando; precisa ser repetido várias vezes por segundo. */
    fun send(command: StickCommand)
    /** Deixa a câmera pronta para fotos avulsas; depois [shoot] dispara sem trocar de modo. */
    fun preparePhotos(raw: Boolean, done: CommandResult)
    fun shoot(done: CommandResult)
    fun setVideoMode(on: Boolean, done: CommandResult)
    fun setCamera(setting: CameraSetting, value: String, done: CommandResult)
    fun calibrateCompass(start: Boolean, done: CommandResult)
    fun calibrateImu(done: CommandResult)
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
    override fun preparePhotos(raw: Boolean, done: CommandResult) = done(reason)
    override fun setVideoMode(on: Boolean, done: CommandResult) = done(reason)
    override fun setCamera(setting: CameraSetting, value: String, done: CommandResult) = done(reason)
    override fun calibrateCompass(start: Boolean, done: CommandResult) = done(reason)
    override fun calibrateImu(done: CommandResult) = done(reason)
    override fun shoot(done: CommandResult) = done(reason)
    override fun startSimulator(lat: Double, lon: Double, done: CommandResult) = done(reason)
    override fun stopSimulator(done: CommandResult) = done(reason)
    override fun attachVideo(surface: Any, width: Int, height: Int) = Unit
    override fun detachVideo(surface: Any) = Unit
}
