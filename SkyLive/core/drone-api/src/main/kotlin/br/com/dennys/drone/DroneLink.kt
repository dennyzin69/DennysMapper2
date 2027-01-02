package br.com.dennys.drone

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class SdkPhase { OFF, STARTING, REGISTERED, FAILED }

/** Ajustes da câmera. Os valores são os nomes usados pela SDK; quem mostra traduz com [cameraLabel]. */
enum class CameraSetting(val label: String) { EXPOSURE("Exposição"), ISO("ISO"), SHUTTER("Obturador"), EV("Compensação"), WHITE("Balanço de branco") }

/** Resolução e quadros por segundo da gravação no cartão, com os nomes da SDK. */
data class VideoFormat(val resolution: String, val rate: String)

fun resolutionLabel(r: String): String = when (r.removePrefix("RESOLUTION_")) {
    "4096x2160", "3840x2160" -> "4K"
    "2720x1530", "2688x1512" -> "2,7K"
    "1920x1080" -> "1080p"
    "1280x720" -> "720p"
    else -> r.removePrefix("RESOLUTION_")
}

fun rateLabel(r: String) = r.removePrefix("RATE_").removeSuffix("FPS").replace("DOT", ",")

fun cameraLabel(value: String): String = when {
    value == "PROGRAM" -> "Automática"
    value == "MANUAL" -> "Manual"
    value == "SHUTTER_PRIORITY" -> "Prioridade do obturador"
    value == "APERTURE_PRIORITY" -> "Prioridade da abertura"
    value == "ISO_AUTO" || value == "SHUTTER_SPEED_AUTO" -> "Automático"
    value.startsWith("ISO_") -> value.removePrefix("ISO_")
    value.startsWith("SHUTTER_SPEED1_") -> "1/" + value.removePrefix("SHUTTER_SPEED1_").replace("DOT", ",")
    value.startsWith("SHUTTER_SPEED") -> value.removePrefix("SHUTTER_SPEED").replace("DOT", ",") + " s"
    Regex("K\\d+").matches(value) -> value.drop(1) + "00 K"
    value == "AUTO" -> "Automático"
    value == "SUNNY" -> "Sol"
    value == "CLOUDY" -> "Nublado"
    "INCANDESCENT" in value -> "Lâmpada quente"
    "FLUORESCENT" in value -> "Lâmpada fria"
    value == "WATER_SURFACE" -> "Água"
    value == "NEG_0EV" -> "0"
    value.startsWith("NEG_") || value.startsWith("POS_") -> (if (value.startsWith("NEG_")) "-" else "+") + value.drop(4).removeSuffix("EV").replace("P", ",")
    else -> value
}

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
    val videoFormat: VideoFormat? = null,
    val videoFormats: List<VideoFormat> = emptyList(),
    /** Segundos de vídeo que ainda cabem no cartão. */
    val recordLeftS: Int? = null,
    val motorsOn: Boolean? = null,
    val goingHome: Boolean = false,
    val landing: Boolean = false,
    /** Perto do chão o drone para e espera o piloto confirmar o pouso. */
    val confirmLanding: Boolean = false,
) {
    /** Mantém só o que independe da aeronave, para não exibir telemetria velha após a desconexão. */
    fun withoutAircraft() = DroneState(sdk = sdk, sdkMessage = sdkMessage, controllerConnected = controllerConnected, controllerModel = controllerModel, controllerBattery = controllerBattery)
}

/** Resultado de um comando: null = aceito; texto = motivo da recusa. */
typealias CommandResult = (error: String?) -> Unit

/** Fronteira entre o app e o fabricante. O app não pilota: as únicas ordens de voo são voltar, pousar e parar. */
interface DroneLink {
    val state: StateFlow<DroneState>
    /** Tenta registrar a SDK de novo. */
    fun reconnect()
    fun takePhoto(done: CommandResult)
    fun setRecording(on: Boolean, done: CommandResult)
    fun setVideoMode(on: Boolean, done: CommandResult)
    fun setVideoFormat(format: VideoFormat, done: CommandResult)
    fun setCamera(setting: CameraSetting, value: String, done: CommandResult)
    /** Grava no drone a altura máxima, a distância máxima e a altura de retorno, em metros. */
    fun setFlightLimits(height: Int, distance: Int, returnHeight: Int, done: CommandResult)
    fun startReturnHome(done: CommandResult)
    fun stopReturnHome(done: CommandResult)
    fun startLanding(done: CommandResult)
    fun stopLanding(done: CommandResult)
    fun confirmLanding(done: CommandResult)
    /** [surface] é um android.view.Surface: a da tela ou a do codificador da live. */
    fun attachVideo(surface: Any, width: Int, height: Int)
    fun detachVideo(surface: Any)
}

/** Usado quando a SDK do fabricante não pôde ser carregada: as telas abrem e todo comando é recusado. */
class UnavailableDrone(private val reason: String) : DroneLink {
    override val state: StateFlow<DroneState> = MutableStateFlow(DroneState(sdk = SdkPhase.FAILED, sdkMessage = reason))
    override fun reconnect() = Unit
    override fun takePhoto(done: CommandResult) = done(reason)
    override fun setRecording(on: Boolean, done: CommandResult) = done(reason)
    override fun setVideoMode(on: Boolean, done: CommandResult) = done(reason)
    override fun setVideoFormat(format: VideoFormat, done: CommandResult) = done(reason)
    override fun setCamera(setting: CameraSetting, value: String, done: CommandResult) = done(reason)
    override fun setFlightLimits(height: Int, distance: Int, returnHeight: Int, done: CommandResult) = done(reason)
    override fun startReturnHome(done: CommandResult) = done(reason)
    override fun stopReturnHome(done: CommandResult) = done(reason)
    override fun startLanding(done: CommandResult) = done(reason)
    override fun stopLanding(done: CommandResult) = done(reason)
    override fun confirmLanding(done: CommandResult) = done(reason)
    override fun attachVideo(surface: Any, width: Int, height: Int) = Unit
    override fun detachVideo(surface: Any) = Unit
}
