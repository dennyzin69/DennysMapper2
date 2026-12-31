package br.com.dennysmapper.planner

import kotlin.math.ceil

data class AutonomyInput(
    val missionTimeS: Double,
    val photoCount: Int,
    val speedMs: Double,
    /** Tempo de voo que a bateria entrega na prática, não o máximo do fabricante. */
    val batteryMin: Double = 25.0,
    /** Parte da bateria que não será gasta: retorno, vento e imprevistos. */
    val reserve: Double = 0.30,
    /** Distância da decolagem até a área. É percorrida na ida e na volta de cada bateria. */
    val ferryM: Double = 200.0,
    /** Tempo parado por foto. Zero quando o drone fotografa em movimento. */
    val secondsPerPhoto: Double = 0.0,
    val batteriesAvailable: Int = 3,
)

data class AutonomyResult(
    val workTimeS: Double,
    /** Tempo de mapeamento que cabe em cada bateria, já sem reserva e deslocamento. */
    val usefulPerBatteryS: Double,
    val overheadPerBatteryS: Double,
    /** null se uma bateria não chega nem para ir e voltar. */
    val batteries: Int?,
    val enough: Boolean,
)

/** Estimativa de baterias. Não é garantia de voo: vento, frio e idade da bateria mudam o resultado. */
object Autonomy {
    /** Decolagem, subida, descida e pouso. */
    const val TAKEOFF_LANDING_S = 90.0

    fun estimate(i: AutonomyInput): AutonomyResult {
        require(i.batteryMin > 0) { "Autonomia deve ser positiva" }
        require(i.reserve in 0.0..0.9) { "Reserva deve ficar entre 0% e 90%" }
        require(i.speedMs > 0) { "Velocidade deve ser positiva" }
        require(i.ferryM >= 0 && i.secondsPerPhoto >= 0) { "Deslocamento e tempo de foto não podem ser negativos" }
        val work = i.missionTimeS + i.photoCount * i.secondsPerPhoto
        val overhead = TAKEOFF_LANDING_S + 2 * i.ferryM / i.speedMs
        val useful = i.batteryMin * 60 * (1 - i.reserve) - overhead
        val n = if (useful <= 0) null else ceil(work / useful - 1e-9).toInt().coerceAtLeast(1)
        return AutonomyResult(work, useful.coerceAtLeast(0.0), overhead, n, n != null && n <= i.batteriesAvailable)
    }
}
