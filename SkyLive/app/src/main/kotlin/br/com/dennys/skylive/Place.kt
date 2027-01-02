package br.com.dennys.skylive

import br.com.dennys.drone.DroneState
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot

data class GeoPoint(val lat: Double, val lon: Double) {
    /** Leste e norte até [o], em metros. Nas distâncias de um voo, a Terra plana erra centímetros. */
    private fun to(o: GeoPoint): Pair<Double, Double> {
        val k = PI / 180 * 6_371_008.8
        return (o.lon - lon) * k * cos((lat + o.lat) / 2 * PI / 180) to (o.lat - lat) * k
    }

    fun distanceTo(o: GeoPoint) = to(o).let { (x, y) -> hypot(x, y) }

    /** Rumo em graus a partir do norte; null quando os dois estão no mesmo lugar. */
    fun bearingTo(o: GeoPoint): Float? = to(o).let { (x, y) -> if (hypot(x, y) < 2) null else (atan2(x, y) * 180 / PI).toFloat() }
}

val DroneState.here get() = place(lat, lon)
val DroneState.home get() = place(homeLat, homeLon)
private fun place(lat: Double?, lon: Double?) = if (lat != null && lon != null) GeoPoint(lat, lon) else null

/** Letra da chave de modo: a SDK chama de P o que no controle é N, e de T o que é C. */
fun modeLetter(d: DroneState): String? = when (val m = d.modeSwitch) {
    null, "UNKNOWN" -> null
    "P" -> "N"
    "T" -> "C"
    else -> m
}

/** O que o drone está fazendo, em poucas palavras. */
fun flightStatus(d: DroneState): String = when {
    !d.aircraftConnected -> if (d.controllerConnected) "Ligue o drone" else "Conecte o controle"
    d.landing -> "Pousando"
    d.goingHome -> "Voltando para a base"
    d.flying == true -> "Em voo"
    d.motorsOn == true -> "Motores ligados"
    d.flying == false -> if (d.homeSet == true) "Pronto para decolar" else "Aguardando o GPS"
    else -> "Conectado"
}

/** O perigo mais urgente do voo, ou null. Filmando e lendo comentários é fácil não ver a bateria. */
fun flightAlert(d: DroneState, nowMs: Long): String? {
    if (d.flying != true) return null
    val level = d.batteryPercent
    return when {
        d.updatedAtMs > 0 && nowMs - d.updatedAtMs > 3_000 -> "Sem dados do drone"
        level != null && level <= maxOf(d.batteryToLand ?: 0, 12) -> "Bateria no fim: pouse agora"
        level != null && level <= maxOf(d.batteryToHome ?: 0, 25) -> "Bateria baixa: volte para a base"
        d.signalPercent != null && d.signalPercent!! <= 20 -> "Sinal fraco: aproxime o drone"
        d.satellites != null && d.satellites!! < 8 -> "Poucos satélites: o drone pode derivar"
        else -> null
    }
}

fun clock(seconds: Int): String = if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60) else "%02d:%02d".format(seconds / 60, seconds % 60)
