package br.com.dennysmapper.planner

import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.LocalFrame
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

data class Guidance(
    val nextIndex: Int,
    val total: Int,
    val distanceM: Double,
    /** Rumo até o próximo ponto (0 = norte). */
    val bearingDeg: Double,
    /** Desvio da linha atual: positivo = drone à direita. null antes de alcançar o primeiro ponto. */
    val offsetM: Double?,
    val finished: Boolean,
)

/**
 * Navegação assistida: diz para onde ir, mas nunca comanda o drone.
 * Um ponto conta como alcançado a menos de [arrivalM], folga compatível com o erro do GNSS.
 */
class RouteGuide(private val route: List<GeoPoint>, private val arrivalM: Double = 6.0) {
    init { require(route.isNotEmpty()) { "Rota vazia" } }
    private val frame = LocalFrame.around(route)
    private val local = route.map(frame::toLocal)
    private var next = 0

    fun update(position: GeoPoint): Guidance {
        val p = frame.toLocal(position)
        var done = false
        while (p.distanceTo(local[next]) <= arrivalM) {
            if (next == local.lastIndex) { done = true; break }
            next++
        }
        val d = local[next] - p
        val offset = if (next == 0) null else {
            val leg = local[next] - local[next - 1]
            val len = hypot(leg.x, leg.y)
            if (len == 0.0) null else (p - local[next - 1]).cross(leg) / len
        }
        return Guidance(next, local.size, hypot(d.x, d.y), (atan2(d.x, d.y) * 180 / PI + 360) % 360, offset, done)
    }
}
