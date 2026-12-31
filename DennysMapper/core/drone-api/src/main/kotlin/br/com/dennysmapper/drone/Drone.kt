package br.com.dennysmapper.drone

/** O que a documentação da DJI afirma sobre cada função. Nada aqui substitui o teste com o equipamento. */
enum class Support { DOCUMENTED, NOT_SUPPORTED, NEEDS_HARDWARE_TEST }

data class DroneProfile(
    val model: String,
    val controllers: Set<String>,
    val nativeWaypoints: Support,
    val virtualStick: Support,
    val intervalPhoto: Support,
    val simulator: Support,
) {
    companion object {
        /** MSDK V5 (5.21.0). A DJI só lista o RC-N1; o DJI RC (com tela) não é aceito. */
        val DJI_MINI_3 = DroneProfile(
            "DJI Mini 3", setOf("RC-N1"),
            nativeWaypoints = Support.NOT_SUPPORTED,
            virtualStick = Support.DOCUMENTED,
            intervalPhoto = Support.NEEDS_HARDWARE_TEST,
            simulator = Support.NEEDS_HARDWARE_TEST,
        )
        /** Aceito desde a MSDK 5.13, com os controles sem tela. O app usa nele o mesmo voo por Virtual Stick do Mini 3. */
        val DJI_MINI_4_PRO = DJI_MINI_3.copy(model = "DJI Mini 4 Pro", controllers = setOf("RC-N2", "RC-N3"), nativeWaypoints = Support.NEEDS_HARDWARE_TEST)
    }
}

/** null = informação não recebida, tratada sempre como condição insegura. */
data class Telemetry(
    val connected: Boolean,
    val lat: Double? = null,
    val lon: Double? = null,
    val heightM: Double? = null,
    val satellites: Int? = null,
    val batteryPercent: Int? = null,
    val homePointSet: Boolean? = null,
    val ageMs: Long = 0,
)

data class SafetyLimits(
    val maxHeightM: Double = 120.0,
    val maxDistanceM: Double = 500.0,
    val minSatellites: Int = 10,
    val minBatteryToStart: Int = 50,
    val minBatteryInFlight: Int = 30,
    val maxTelemetryAgeMs: Long = 1500,
)

/** Resumo da missão usado na verificação. [farthestFromHomeM] é o ponto mais distante da decolagem. */
data class MissionEnvelope(val heightM: Double, val farthestFromHomeM: Double)

enum class Blocker(val message: String) {
    DISCONNECTED("Drone desconectado"),
    STALE_TELEMETRY("Telemetria atrasada"),
    NO_POSITION("Posição do drone desconhecida"),
    WEAK_GNSS("Satélites insuficientes ou desconhecidos"),
    NO_HOME("Ponto de retorno não confirmado"),
    LOW_BATTERY("Bateria baixa ou desconhecida"),
    TOO_HIGH("Altura acima do limite"),
    TOO_FAR("Distância acima do limite"),
    NOT_CONFIRMED("Falta a confirmação do piloto"),
}

/** Regras puras, sem dependência da SDK, para poderem ser testadas antes de qualquer voo. */
object SafetyGate {
    fun beforeStart(t: Telemetry, m: MissionEnvelope, l: SafetyLimits, pilotConfirmed: Boolean): Set<Blocker> {
        val b = common(t, l, l.minBatteryToStart)
        if (!(m.heightM <= l.maxHeightM)) b += Blocker.TOO_HIGH
        if (!(m.farthestFromHomeM <= l.maxDistanceM)) b += Blocker.TOO_FAR
        if (!pilotConfirmed) b += Blocker.NOT_CONFIRMED
        return b
    }

    /** Qualquer item devolvido deve pausar a automação e entregar o comando ao piloto. */
    fun inFlight(t: Telemetry, distanceFromHomeM: Double?, l: SafetyLimits): Set<Blocker> {
        val b = common(t, l, l.minBatteryInFlight)
        if (t.heightM == null || !(t.heightM <= l.maxHeightM)) b += Blocker.TOO_HIGH
        if (distanceFromHomeM == null || !(distanceFromHomeM <= l.maxDistanceM)) b += Blocker.TOO_FAR
        return b
    }

    private fun common(t: Telemetry, l: SafetyLimits, minBattery: Int): MutableSet<Blocker> {
        val b = linkedSetOf<Blocker>()
        if (!t.connected) b += Blocker.DISCONNECTED
        if (t.ageMs > l.maxTelemetryAgeMs) b += Blocker.STALE_TELEMETRY
        if (t.lat == null || t.lon == null || (t.lat == 0.0 && t.lon == 0.0)) b += Blocker.NO_POSITION
        if ((t.satellites ?: 0) < l.minSatellites) b += Blocker.WEAK_GNSS
        if (t.homePointSet != true) b += Blocker.NO_HOME
        if ((t.batteryPercent ?: 0) < minBattery) b += Blocker.LOW_BATTERY
        return b
    }
}
