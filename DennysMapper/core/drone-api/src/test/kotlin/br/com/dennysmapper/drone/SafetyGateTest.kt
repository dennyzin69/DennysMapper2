package br.com.dennysmapper.drone

import org.junit.Assert.*
import org.junit.Test

class SafetyGateTest {
    private val ok = Telemetry(true, -15.8, -47.9, 80.0, 14, 90, true, 100)
    private val m = MissionEnvelope(100.0, 300.0)
    private val l = SafetyLimits()

    @Test fun liberaSomenteComTudoCerto() = assertEquals(emptySet<Blocker>(), SafetyGate.beforeStart(ok, m, l, true))
    @Test fun nuncaIniciaSemConfirmacao() = assertEquals(setOf(Blocker.NOT_CONFIRMED), SafetyGate.beforeStart(ok, m, l, false))
    @Test fun dadoAusenteBloqueia() = assertEquals(
        setOf(Blocker.NO_POSITION, Blocker.WEAK_GNSS, Blocker.NO_HOME, Blocker.LOW_BATTERY), SafetyGate.beforeStart(Telemetry(true), m, l, true))
    @Test fun limites() {
        assertEquals(setOf(Blocker.TOO_HIGH, Blocker.TOO_FAR), SafetyGate.beforeStart(ok, MissionEnvelope(121.0, 501.0), l, true))
        assertEquals(setOf(Blocker.TOO_HIGH, Blocker.TOO_FAR), SafetyGate.beforeStart(ok, MissionEnvelope(Double.NaN, Double.NaN), l, true))
    }
    @Test fun emVoo() {
        assertEquals(emptySet<Blocker>(), SafetyGate.inFlight(ok.copy(batteryPercent = 30), 100.0, l))
        assertEquals(setOf(Blocker.LOW_BATTERY), SafetyGate.inFlight(ok.copy(batteryPercent = 29), 100.0, l))
        assertEquals(setOf(Blocker.DISCONNECTED, Blocker.STALE_TELEMETRY), SafetyGate.inFlight(ok.copy(connected = false, ageMs = 2000), 100.0, l))
        assertEquals(setOf(Blocker.TOO_FAR), SafetyGate.inFlight(ok, null, l))
    }
}
