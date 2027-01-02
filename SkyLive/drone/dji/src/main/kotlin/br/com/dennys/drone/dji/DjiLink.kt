package br.com.dennys.drone.dji

import android.content.Context
import android.os.SystemClock
import android.view.Surface
import br.com.dennys.drone.CameraSetting
import br.com.dennys.drone.CommandResult
import br.com.dennys.drone.DroneLink
import br.com.dennys.drone.DroneState
import br.com.dennys.drone.SdkPhase
import br.com.dennys.drone.VideoFormat
import dji.open.pilot.client.manager.ServerState
import dji.sdk.keyvalue.key.AirLinkKey
import dji.sdk.keyvalue.key.BatteryKey
import dji.sdk.keyvalue.key.CameraKey
import dji.sdk.keyvalue.key.DJIActionKeyInfo
import dji.sdk.keyvalue.key.DJIKeyInfo
import dji.sdk.keyvalue.key.FlightControllerKey
import dji.sdk.keyvalue.key.KeyTools
import dji.sdk.keyvalue.key.ProductKey
import dji.sdk.keyvalue.key.RemoteControllerKey
import dji.sdk.keyvalue.value.camera.CameraExposureCompensation
import dji.sdk.keyvalue.value.camera.CameraExposureMode
import dji.sdk.keyvalue.value.camera.CameraISO
import dji.sdk.keyvalue.value.camera.CameraMode
import dji.sdk.keyvalue.value.camera.CameraShutterSpeed
import dji.sdk.keyvalue.value.camera.CameraWhiteBalanceInfo
import dji.sdk.keyvalue.value.camera.CameraWhiteBalanceMode
import dji.sdk.keyvalue.value.camera.VideoFrameRate
import dji.sdk.keyvalue.value.camera.VideoResolution
import dji.sdk.keyvalue.value.camera.VideoResolutionFrameRate
import dji.sdk.keyvalue.value.common.ComponentIndexType
import dji.sdk.keyvalue.value.common.EmptyMsg
import dji.sdk.keyvalue.value.common.IntValueConfig
import dji.sdk.keyvalue.value.flightcontroller.FlightMode
import dji.v5.common.callback.CommonCallbacks
import dji.v5.common.error.IDJIError
import dji.v5.common.register.DJISDKInitEvent
import dji.v5.common.register.InitSettings
import dji.v5.common.register.SDKLinKMode
import dji.v5.manager.KeyManager
import dji.v5.manager.SDKManager
import dji.v5.manager.datacenter.MediaDataCenter
import dji.v5.manager.interfaces.ICameraStreamManager
import dji.v5.manager.interfaces.SDKManagerCallback
import dji.v5.network.DJINetworkManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.hypot

/** Integração com o DJI Mobile SDK V5, só por interfaces documentadas. Não pilota: só repassa o que o piloto pede.
 * Só pode ser usado depois de [DjiBootstrap.install]. */
object DjiLink : DroneLink {
    private val _state = MutableStateFlow(DroneState())
    override val state = _state.asStateFlow()
    private val main = ComponentIndexType.LEFT_OR_MAIN
    private var initialized = false

    fun start(context: Context, hasKey: Boolean) {
        if (_state.value.sdk == SdkPhase.FAILED) return
        if (!hasKey) return fail("Falta a App Key da DJI neste APK")
        _state.update { it.copy(sdk = SdkPhase.STARTING, sdkMessage = "Iniciando") }
        try {
            SDKManager.getInstance().init(context, InitSettings(SDKLinKMode.LOCAL), callback)
            // O primeiro registro exige internet; se ela só aparecer depois, tenta de novo.
            DJINetworkManager.getInstance().addNetworkStatusListener { online ->
                if (initialized && online && !SDKManager.getInstance().isRegistered) register()
            }
        } catch (e: Throwable) {
            fail("A SDK da DJI não iniciou: ${e.message}")
        }
    }

    override fun reconnect() = register()

    private fun register() {
        if (!initialized) return
        _state.update { it.copy(sdk = SdkPhase.STARTING, sdkMessage = "Registrando na DJI") }
        SDKManager.getInstance().registerApp()
    }

    private fun fail(message: String) = _state.update { it.copy(sdk = SdkPhase.FAILED, sdkMessage = message) }

    private val callback = object : SDKManagerCallback {
        override fun onInitProcess(event: DJISDKInitEvent, totalProcess: Int) {
            if (event == DJISDKInitEvent.INITIALIZE_COMPLETE) {
                initialized = true
                register()
            }
        }

        override fun onRegisterSuccess() {
            _state.update { it.copy(sdk = SdkPhase.REGISTERED, sdkMessage = null) }
            listen()
        }

        override fun onRegisterFailure(error: IDJIError) = fail("A DJI recusou o registro: ${text(error)}")
        override fun onProductConnect(productId: Int) = listen()
        override fun onProductChanged(productId: Int) = listen()
        override fun onProductDisconnect(productId: Int) = _state.update { it.withoutAircraft().copy(controllerConnected = false, controllerModel = null) }
        override fun onRemoteServerStateUpdated(serverState: ServerState) = Unit
        override fun onRemoteServerCompatibleError(error: IDJIError) = Unit
        override fun onDatabaseDownloadProgress(current: Long, total: Long) = Unit
    }

    // ---------- Telemetria ----------

    private fun <T> on(info: DJIKeyInfo<T>, index: ComponentIndexType? = null, change: DroneState.(T?) -> DroneState) {
        val key = if (index == null) KeyTools.createKey(info) else KeyTools.createKey(info, index)
        KeyManager.getInstance().listen(key, this, true) { _, value -> _state.update { s -> s.change(value) } }
    }

    private fun <E : Enum<E>> camera(setting: CameraSetting, value: DJIKeyInfo<E>, range: DJIKeyInfo<List<E>>) {
        on(value, main) { v -> copy(camera = if (v == null) camera - setting else camera + (setting to v.name)) }
        on(range, main) { l -> copy(cameraOptions = cameraOptions + (setting to l.orEmpty().map { it.name }.filter { it != "UNKNOWN" })) }
    }

    private fun now() = SystemClock.elapsedRealtime()

    @Synchronized
    private fun listen() {
        KeyManager.getInstance().cancelListen(this)
        on(RemoteControllerKey.KeyConnection) { copy(controllerConnected = it == true, controllerModel = if (it == true) controllerModel else null) }
        on(RemoteControllerKey.KeyRemoteControllerType) { copy(controllerModel = it?.name?.pretty()) }
        on(FlightControllerKey.KeyConnection) { if (it == true) copy(aircraftConnected = true) else withoutAircraft() }
        on(ProductKey.KeyProductType) { copy(aircraftModel = it?.name?.pretty()) }
        on(FlightControllerKey.KeyAircraftLocation3D) { p ->
            // A SDK usa 0,0 ou NaN enquanto não há posição.
            val lat = p?.latitude; val lon = p?.longitude
            val ok = lat != null && lon != null && lat.isFinite() && lon.isFinite() && !(lat == 0.0 && lon == 0.0) && lat in -90.0..90.0 && lon in -180.0..180.0
            copy(lat = lat.takeIf { ok }, lon = lon.takeIf { ok }, heightM = p?.altitude?.takeIf { it.isFinite() }, updatedAtMs = if (p != null) now() else updatedAtMs)
        }
        on(FlightControllerKey.KeyAircraftVelocity) { v ->
            // Referencial NED: z positivo é descida.
            copy(vNorth = v?.x, vEast = v?.y, horizontalSpeed = v?.let { hypot(it.x, it.y) }, verticalSpeed = v?.let { -it.z }, updatedAtMs = if (v != null) now() else updatedAtMs)
        }
        on(FlightControllerKey.KeyAircraftAttitude) { a -> copy(pitchDeg = a?.pitch, rollDeg = a?.roll, updatedAtMs = if (a != null) now() else updatedAtMs) }
        on(FlightControllerKey.KeyCompassHeading) { copy(headingDeg = it?.let { h -> (h + 360) % 360 }) }
        on(FlightControllerKey.KeyGPSSatelliteCount) { copy(satellites = it) }
        on(FlightControllerKey.KeyIsHomeLocationSet) { copy(homeSet = it) }
        on(FlightControllerKey.KeyHomeLocation) { p ->
            val ok = p != null && p.latitude in -90.0..90.0 && p.longitude in -180.0..180.0 && !(p.latitude == 0.0 && p.longitude == 0.0)
            // Uma leitura vazia no meio do voo não apaga a base conhecida; ela só some quando o drone desconecta.
            if (ok) copy(homeLat = p!!.latitude, homeLon = p.longitude) else this
        }
        on(FlightControllerKey.KeyIsFlying) { copy(flying = it) }
        on(FlightControllerKey.KeyFlightMode) { m -> copy(goingHome = m == FlightMode.GO_HOME, landing = m == FlightMode.AUTO_LANDING || m == FlightMode.FORCE_LANDING) }
        on(FlightControllerKey.KeyIsLandingConfirmationNeeded) { copy(confirmLanding = it == true) }
        on(FlightControllerKey.KeyRemoteControllerFlightMode) { copy(modeSwitch = it?.name) }
        on(FlightControllerKey.KeyLowBatteryRTHInfo) { i ->
            copy(remainingS = i?.remainingFlightTime, batteryToHome = i?.batteryPercentNeededToGoHome, batteryToLand = i?.batteryPercentNeededToLand)
        }
        on(FlightControllerKey.KeyFlightModeString) { copy(flightMode = it) }
        on(FlightControllerKey.KeyFlightTimeInSeconds) { copy(flightTimeS = it?.div(10)) } // vem em décimos de segundo
        on(FlightControllerKey.KeyAreMotorsOn) { copy(motorsOn = it) }
        camera(CameraSetting.EXPOSURE, CameraKey.KeyExposureMode, CameraKey.KeyExposureModeRange)
        camera(CameraSetting.SHUTTER, CameraKey.KeyShutterSpeed, CameraKey.KeyShutterSpeedRange)
        camera(CameraSetting.ISO, CameraKey.KeyISO, CameraKey.KeyISORange)
        camera(CameraSetting.EV, CameraKey.KeyExposureCompensation, CameraKey.KeyExposureCompensationRange)
        on(CameraKey.KeyWhiteBalance, main) { w ->
            val v = w?.whiteBalanceMode?.name?.let { if (it == "MANUAL") "K${w.colorTemperature}" else it }
            copy(camera = if (v == null) camera - CameraSetting.WHITE else camera + (CameraSetting.WHITE to v))
        }
        // No manual a câmera pede a temperatura da luz; estas são as de uso comum.
        on(CameraKey.KeyCameraWhiteBalanceRange, main) { l ->
            copy(cameraOptions = cameraOptions + (CameraSetting.WHITE to l.orEmpty().map { it.name }.filter { it != "UNKNOWN" && it != "CUSTOM" }.flatMap { if (it == "MANUAL") KELVIN.map { k -> "K$k" } else listOf(it) }))
        }
        on(CameraKey.KeyVideoResolutionFrameRate, main) { copy(videoFormat = it?.let(::format)) }
        on(CameraKey.KeyVideoResolutionFrameRateRange, main) { l -> copy(videoFormats = l.orEmpty().mapNotNull(::format)) }
        on(CameraKey.KeyCameraStorageInfos, main) { i -> copy(recordLeftS = i?.cameraStorageInfoList.orEmpty().firstOrNull { it.storageType == i?.currentStorageType }?.availableVideoDuration) }
        on(FlightControllerKey.KeyGoHomeHeight) { copy(returnHeightM = it) }
        on(FlightControllerKey.KeyHeightLimit) { copy(heightLimitM = it) }
        on(FlightControllerKey.KeyDistanceLimit) { copy(distanceLimitM = it) }
        on(FlightControllerKey.KeyDistanceLimitEnabled) { copy(distanceLimitOn = it) }
        on(FlightControllerKey.KeyHeightLimitRange) { copy(heightLimitRange = range(it)) }
        on(FlightControllerKey.KeyDistanceLimitRange) { copy(distanceLimitRange = range(it)) }
        on(FlightControllerKey.KeyGoHomeHeightRange) { copy(returnHeightRange = range(it)) }
        on(FlightControllerKey.KeyFailsafeAction) { copy(lostSignalAction = it?.name) }
        on(RemoteControllerKey.KeyBatteryInfo) { copy(controllerBattery = it?.batteryPercent?.takeIf { p -> p in 0..100 }) }
        on(CameraKey.KeyCameraMode, main) { m -> copy(videoMode = m?.let { it == CameraMode.VIDEO_NORMAL }) }
        on(AirLinkKey.KeySignalQuality) { copy(signalPercent = it) }
        on(BatteryKey.KeyChargeRemainingInPercent, main) { copy(batteryPercent = it) }
        on(CameraKey.KeyConnection, main) { copy(cameraConnected = it == true) }
        on(CameraKey.KeyIsRecording, main) { copy(recording = it == true) }
        on(CameraKey.KeyRecordingTime, main) { copy(recordSeconds = it) }
        on(CameraKey.KeyIsShootingPhoto, main) { copy(shooting = it == true, photoCount = if (it == true && !shooting) photoCount + 1 else photoCount) }
        MediaDataCenter.getInstance().cameraStreamManager.run {
            removeAvailableCameraUpdatedListener(cameras)
            addAvailableCameraUpdatedListener(cameras)
        }
    }

    private val KELVIN = listOf(28, 32, 40, 45, 50, 56, 60, 65, 75)

    private fun format(v: VideoResolutionFrameRate): VideoFormat? { val a = v.resolution?.name; val b = v.frameRate?.name; return if (a == null || b == null || a == "UNKNOWN" || b == "UNKNOWN") null else VideoFormat(a, b) }

    private fun range(c: IntValueConfig?): IntRange? { val a = c?.min; val b = c?.max; return if (a != null && b != null && b > a) a..b else null }

    /** DJI_MINI_3 -> DJI Mini 3 */
    private fun String.pretty() = split('_').joinToString(" ") { w -> if (w == "DJI" || w.length <= 2) w else w.lowercase().replaceFirstChar { it.uppercase() } }

    // ---------- Câmera e retorno ----------

    private fun text(e: IDJIError) = listOfNotNull(e.description()?.takeIf { it.isNotBlank() }, e.errorCode()).joinToString(" · ")

    private inline fun ready(done: CommandResult, block: () -> Unit) {
        if (!_state.value.aircraftConnected) return done("Drone desconectado")
        try { block() } catch (e: Throwable) { done(e.message ?: "Falha no comando") }
    }

    private fun <R> result(done: CommandResult, next: (() -> Unit)? = null) = object : CommonCallbacks.CompletionCallbackWithParam<R> {
        override fun onSuccess(value: R?) { if (next == null) done(null) else next() }
        override fun onFailure(error: IDJIError) = done(text(error))
    }

    private fun simple(done: CommandResult, next: (() -> Unit)? = null) = object : CommonCallbacks.CompletionCallback {
        override fun onSuccess() { if (next == null) done(null) else next() }
        override fun onFailure(error: IDJIError) = done(text(error))
    }

    private fun act(info: DJIActionKeyInfo<EmptyMsg, EmptyMsg>, index: ComponentIndexType?, done: CommandResult) {
        val key = if (index == null) KeyTools.createKey(info) else KeyTools.createKey(info, index)
        KeyManager.getInstance().performAction(key, result<EmptyMsg>(done))
    }

    private fun mode(m: CameraMode, done: CommandResult, next: () -> Unit) =
        KeyManager.getInstance().setValue(KeyTools.createKey(CameraKey.KeyCameraMode, main), m, simple(done, next))

    override fun takePhoto(done: CommandResult) = ready(done) {
        mode(CameraMode.PHOTO_NORMAL, done) { act(CameraKey.KeyStartShootPhoto, main, done) }
    }

    override fun setVideoMode(on: Boolean, done: CommandResult) = ready(done) {
        mode(if (on) CameraMode.VIDEO_NORMAL else CameraMode.PHOTO_NORMAL, done) { done(null) }
    }

    override fun setRecording(on: Boolean, done: CommandResult) = ready(done) {
        if (on) mode(CameraMode.VIDEO_NORMAL, done) { act(CameraKey.KeyStartRecord, main, done) }
        else act(CameraKey.KeyStopRecord, main, done)
    }

    override fun startReturnHome(done: CommandResult) = ready(done) { act(FlightControllerKey.KeyStartGoHome, null, done) }
    override fun stopReturnHome(done: CommandResult) = ready(done) { act(FlightControllerKey.KeyStopGoHome, null, done) }

    override fun startLanding(done: CommandResult) = ready(done) { act(FlightControllerKey.KeyStartAutoLanding, null, done) }
    override fun stopLanding(done: CommandResult) = ready(done) { act(FlightControllerKey.KeyStopAutoLanding, null, done) }
    override fun confirmLanding(done: CommandResult) = ready(done) { act(FlightControllerKey.KeyConfirmLanding, null, done) }

    override fun setFlightLimits(height: Int, distance: Int, returnHeight: Int, done: CommandResult) = ready(done) {
        fun <T> put(name: String, info: DJIKeyInfo<T>, v: T, next: () -> Unit) =
            KeyManager.getInstance().setValue(KeyTools.createKey(info), v, simple({ e -> done(e?.let { "$name: $it" }) }, next))
        fun height(next: () -> Unit) = put("altura máxima", FlightControllerKey.KeyHeightLimit, height, next)
        fun home(next: () -> Unit) = put("altura do RTH", FlightControllerKey.KeyGoHomeHeight, returnHeight, next)
        val far = { put("limite de distância", FlightControllerKey.KeyDistanceLimitEnabled, true) { put("distância máxima", FlightControllerKey.KeyDistanceLimit, distance) { done(null) } } }
        // A altura de retorno nunca pode passar da máxima, nem entre uma gravação e outra.
        if (height >= (_state.value.returnHeightM ?: 0)) height { home(far) } else home { height(far) }
    }

    override fun setVideoFormat(format: VideoFormat, done: CommandResult) = ready(done) {
        mode(CameraMode.VIDEO_NORMAL, done) {
            val v = VideoResolutionFrameRate(VideoResolution.valueOf(format.resolution), VideoFrameRate.valueOf(format.rate))
            KeyManager.getInstance().setValue(KeyTools.createKey(CameraKey.KeyVideoResolutionFrameRate, main), v, simple(done))
        }
    }

    override fun setCamera(setting: CameraSetting, value: String, done: CommandResult) = ready(done) {
        fun <T> put(info: DJIKeyInfo<T>, v: T) = KeyManager.getInstance().setValue(KeyTools.createKey(info, main), v, simple(done))
        when (setting) {
            CameraSetting.EXPOSURE -> put(CameraKey.KeyExposureMode, CameraExposureMode.valueOf(value))
            CameraSetting.SHUTTER -> put(CameraKey.KeyShutterSpeed, CameraShutterSpeed.valueOf(value))
            CameraSetting.ISO -> put(CameraKey.KeyISO, CameraISO.valueOf(value))
            CameraSetting.EV -> put(CameraKey.KeyExposureCompensation, CameraExposureCompensation.valueOf(value))
            CameraSetting.WHITE -> put(CameraKey.KeyWhiteBalance, CameraWhiteBalanceInfo().apply {
                val kelvin = value.takeIf { it.startsWith("K") }?.drop(1)?.toIntOrNull()
                whiteBalanceMode = if (kelvin != null) CameraWhiteBalanceMode.valueOf("MANUAL") else CameraWhiteBalanceMode.valueOf(value)
                if (kelvin != null) colorTemperature = kelvin
            })
        }
    }

    // ---------- Vídeo ----------

    private val views = LinkedHashMap<Surface, Pair<Int, Int>>()
    private var camera: ComponentIndexType? = null

    private val cameras = object : ICameraStreamManager.AvailableCameraUpdatedListener {
        override fun onAvailableCameraUpdated(list: List<ComponentIndexType>) {
            synchronized(views) {
                camera = if (main in list) main else list.firstOrNull()
                views.keys.toList().forEach(::show)
            }
            _state.update { it.copy(videoAvailable = list.isNotEmpty()) }
        }

        override fun onCameraStreamEnableUpdate(map: Map<ComponentIndexType, Boolean>) = Unit
    }

    private fun show(surface: Surface) {
        val index = camera ?: return
        val (w, h) = views[surface] ?: return
        MediaDataCenter.getInstance().cameraStreamManager.putCameraStreamSurface(index, surface, w, h, ICameraStreamManager.ScaleType.CENTER_INSIDE)
    }

    override fun attachVideo(surface: Any, width: Int, height: Int) = synchronized(views) {
        views[surface as Surface] = width to height
        show(surface)
    }

    override fun detachVideo(surface: Any) {
        synchronized(views) {
            if (views.remove(surface as Surface) != null && camera != null) MediaDataCenter.getInstance().cameraStreamManager.removeCameraStreamSurface(surface)
        }
    }
}
