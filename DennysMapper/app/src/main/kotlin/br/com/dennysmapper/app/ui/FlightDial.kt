package br.com.dennysmapper.app.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import br.com.dennysmapper.drone.DroneState
import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.LocalFrame
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** Rumo de [from] até [to], em graus a partir do norte. */
private fun bearing(from: GeoPoint, to: GeoPoint): Float? = runCatching {
    val v = LocalFrame(from).toLocal(to)
    if (hypot(v.x, v.y) < 2) null else (atan2(v.x, v.y) * 180 / PI).toFloat()
}.getOrNull()

/** Tudo é medido em partes de 195, o raio do quadro. */
private class Dial(val scope: DrawScope, val heading: Float) {
    val u = scope.size.minDimension / 2 / 195f
    val c = Offset(scope.size.width / 2, scope.size.height / 2)
    /** Lugar no anel para uma direção do mundo; a frente do drone fica sempre para cima. */
    fun at(world: Float, r: Float): Offset { val a = (world - heading) * PI.toFloat() / 180; return Offset(c.x + r * u * sin(a), c.y - r * u * cos(a)) }
    fun text(t: String, p: Offset, size: Float, color: Color = Color.White, shadow: Boolean = true) = scope.drawIntoCanvas { canvas ->
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color.toArgb(); textSize = size * u; isFakeBoldText = true; textAlign = Paint.Align.CENTER
            if (shadow) setShadowLayer(size * u * 0.2f, 0f, 0f, 0xE6000000.toInt())
        }
        canvas.nativeCanvas.drawText(t, p.x, p.y - (paint.ascent() + paint.descent()) / 2, paint)
    }
    fun tick(world: Float, r1: Float, r2: Float, color: Color, w: Float, outline: Boolean = false) {
        if (outline) scope.drawLine(Color(0x99000000), at(world, r1), at(world, r2), (w + 3) * u, StrokeCap.Round)
        scope.drawLine(color, at(world, r1), at(world, r2), w * u, StrokeCap.Round)
    }
    fun letters(r: Float, size: Float) = listOf("N", "L", "S", "O").forEachIndexed { i, t -> text(t, at(i * 90f, r), size, if (i == 0) Danger else Color.White) }
    fun disc(r: Float, color: Color) = scope.drawCircle(color, r * u, c)
    fun circle(r: Float, color: Color, w: Float) = scope.drawCircle(color, r * u, c, style = Stroke(w * u))
    /** Linha verde: para onde o drone está indo de fato, mais comprida quanto mais rápido. */
    fun going(d: DroneState) {
        val n = d.vNorth ?: return; val e = d.vEast ?: return
        val v = hypot(n, e)
        if (v > 0.3) scope.drawLine(Mint, c, at((atan2(e, n) * 180 / PI).toFloat(), (100 * (0.4 + v / 14).coerceAtMost(1.0)).toFloat()), 5 * u, StrokeCap.Round)
    }
    fun home(p: Offset) { scope.drawCircle(Color.White, 20 * u, p); scope.drawCircle(Color(0xFFE86A17), 17 * u, p); text("H", p, 21f, shadow = false) }
    fun phone(p: Offset) { scope.drawCircle(Color.White, 11 * u, p); scope.drawCircle(Color(0xFF3B8BFF), 8 * u, p) }
}

/** Bússola da tela de voo, com o horizonte no centro. O H é a base e o ponto azul é o celular com o controle. */
@Composable
fun FlightDial(d: DroneState, here: GeoPoint?, home: GeoPoint?, phone: GeoPoint?, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val known = d.headingDeg?.toFloat()
        val k = Dial(this, known ?: 0f)
        val toHome = if (here != null && home != null && known != null) bearing(here, home) else null
        val toPhone = if (here != null && phone != null && known != null) bearing(here, phone) else null
        val degrees = known?.let { "${(it.roundToInt() + 360) % 360}°" } ?: "—"
        k.disc(165f, Color(0xB30B1013))
        clipPath(Path().apply { addOval(Rect(k.c, 104 * k.u)) }) {
            // Nariz para cima desce o horizonte; a linha tomba para o mesmo lado que o drone.
            val y = k.c.y + (d.pitchDeg ?: 0.0).toFloat().coerceIn(-45f, 45f) * 2.3f * k.u
            rotate((d.rollDeg ?: 0.0).toFloat(), k.c) {
                drawRect(Color(0xFF3F8FD0), Offset(k.c.x - 300 * k.u, y - 500 * k.u), Size(600 * k.u, 500 * k.u))
                drawRect(Color(0xFF7A5230), Offset(k.c.x - 300 * k.u, y), Size(600 * k.u, 500 * k.u))
                drawLine(Color.White, Offset(k.c.x - 200 * k.u, y), Offset(k.c.x + 200 * k.u, y), 3 * k.u)
                listOf(-20 to 30, -10 to 18, 10 to 18, 20 to 30).forEach { (g, w) -> drawLine(Color(0xCCFFFFFF), Offset(k.c.x - w * k.u, y + g * 2.3f * k.u), Offset(k.c.x + w * k.u, y + g * 2.3f * k.u), 2 * k.u) }
            }
        }
        k.circle(104f, Color.White, 3f)
        if (known != null) {
            for (a in 0 until 360 step 10) k.tick(a.toFloat(), 160f, if (a % 30 == 0) 146f else 152f, Color.White, 2f)
            k.letters(126f, 36f)
            for (a in 30 until 360 step 30) if (a % 90 != 0) k.text("$a", k.at(a.toFloat(), 127f), 21f, Color(0xFFCCDDDD))
        }
        val wing = Color(0xFFFFD23F)
        listOf(-1, 1).forEach { m ->
            drawLine(wing, Offset(k.c.x + m * 56 * k.u, k.c.y), Offset(k.c.x + m * 22 * k.u, k.c.y), 6 * k.u, StrokeCap.Round)
            drawLine(wing, Offset(k.c.x + m * 22 * k.u, k.c.y), Offset(k.c.x + m * 12 * k.u, k.c.y + 12 * k.u), 6 * k.u, StrokeCap.Round)
        }
        if (known != null) k.going(d)
        drawCircle(wing, 5 * k.u, k.c)
        toPhone?.let { k.phone(k.at(it, 165f)) }
        if (home != null) k.home(toHome?.let { k.at(it, 165f) } ?: Offset(k.c.x, k.c.y + 70 * k.u))
        drawRoundRect(Mint, Offset(k.c.x - 50 * k.u, k.c.y - 194 * k.u), Size(100 * k.u, 42 * k.u), CornerRadius(9 * k.u))
        k.text(degrees, Offset(k.c.x, k.c.y - 173 * k.u), 35f, Night, shadow = false)
    }
}
