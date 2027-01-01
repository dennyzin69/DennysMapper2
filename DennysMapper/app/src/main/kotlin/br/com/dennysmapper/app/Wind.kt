package br.com.dennysmapper.app

import br.com.dennysmapper.drone.DroneState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** [fromDeg] é de onde o vento vem, a partir do norte. [ageS] conta desde a última medida boa. */
data class Wind(val speedMs: Double, val fromDeg: Int, val estimated: Boolean, val ageS: Int = 0) {
    /** Abaixo disto a inclinação se confunde com o erro do sensor, e a direção não quer dizer nada. */
    val weak: Boolean get() = speedMs < if (estimated) 2.8 else 1.0
    val kmh: Int get() = (speedMs * 3.6).roundToInt()
    val fromLabel: String get() = listOf("N", "NE", "L", "SE", "S", "SO", "O", "NO")[((fromDeg + 22.5) / 45).toInt() % 8]
}

/**
 * Vento informado pela DJI ou, na falta dele, estimado pela inclinação.
 * Para ficar parado, o drone se inclina contra o vento: o lado dá a direção e o ângulo dá a força.
 * Andando, a inclinação também serve para acelerar, então só mede parado e sem toque nos manches.
 */
class WindMeter {
    private class Sample(val at: Long, val north: Double, val east: Double)
    private val samples = ArrayDeque<Sample>()
    private var steadySince = 0L
    private var last: Wind? = null
    private var lastAt = 0L

    fun update(d: DroneState, now: Long): Wind? {
        if (!d.aircraftConnected || d.flying != true) { samples.clear(); steadySince = 0; last = null; return null }
        val from = DIRECTIONS.indexOf(d.windFrom)
        val told = d.windSpeed
        if (from >= 0 && told != null && told > 0) { last = null; samples.clear(); return Wind(told, from * 45, false) }

        val pitch = d.pitchDeg; val roll = d.rollDeg; val heading = d.headingDeg
        val still = pitch != null && roll != null && heading != null && (d.horizontalSpeed ?: 9.0) < 0.6 && abs(d.verticalSpeed ?: 9.0) < 0.3 && d.stick < 0.05
        if (!still) { steadySince = 0; samples.clear(); return old(now) }
        if (steadySince == 0L) steadySince = now
        // Espera passar a inclinação da freada.
        if (now - steadySince < 1500) return old(now)
        val a = heading!! * PI / 180
        val forward = -tan(pitch!! * PI / 180); val right = tan(roll!! * PI / 180)
        samples.addLast(Sample(now, forward * cos(a) - right * sin(a), forward * sin(a) + right * cos(a)))
        while (now - samples.first().at > 4000) samples.removeFirst()
        if (samples.size < 10 || now - samples.first().at < 2000) return old(now)
        val n = samples.sumOf { it.north } / samples.size; val e = samples.sumOf { it.east } / samples.size
        // O arrasto cresce com o quadrado da velocidade. A constante vem da ficha do drone: 16 m/s na inclinação máxima.
        val full = if (d.aircraftModel.orEmpty().contains("4")) 35.0 else 40.0
        val speed = 16 * sqrt(hypot(n, e) / tan(full * PI / 180))
        last = Wind((speed * 10).roundToInt() / 10.0, ((atan2(e, n) * 180 / PI + 360) / 5).roundToInt() * 5 % 360, true)
        lastAt = now
        return last
    }

    private fun old(now: Long): Wind? = last?.takeIf { now - lastAt < 600_000 }?.copy(ageS = ((now - lastAt) / 5000).toInt() * 5)

    private companion object { val DIRECTIONS = listOf("NORTH", "NORTH_EAST", "EAST", "SOUTH_EAST", "SOUTH", "SOUTH_WEST", "WEST", "NORTH_WEST") }
}
