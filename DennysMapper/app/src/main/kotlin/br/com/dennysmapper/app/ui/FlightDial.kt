package br.com.dennysmapper.app.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import br.com.dennysmapper.drone.DroneState
import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.LocalFrame
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Rumo de [from] até [to], em graus a partir do norte. */
private fun bearing(from: GeoPoint, to: GeoPoint): Float? = runCatching {
    val v = LocalFrame(from).toLocal(to)
    if (hypot(v.x, v.y) < 2) null else (atan2(v.x, v.y) * 180 / PI).toFloat()
}.getOrNull()

/**
 * Painel de navegação: o anel gira com o drone e a frente dele fica sempre para cima.
 * No centro, o horizonte mostra a inclinação. A linha verde aponta para onde o drone está indo de fato.
 */
@Composable
fun FlightDial(d: DroneState, here: GeoPoint?, home: GeoPoint?, phone: GeoPoint?, modifier: Modifier = Modifier) {
    val heading = d.headingDeg?.toFloat()
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(128.dp)) {
            val c = Offset(size.width / 2, size.height / 2)
            val outer = size.minDimension / 2
            val inner = outer * 0.62f
            fun at(angle: Float, radius: Float): Offset { val a = angle * PI.toFloat() / 180; return Offset(c.x + radius * sin(a), c.y - radius * cos(a)) }
            fun text(t: String, p: Offset, color: Int, px: Float, bold: Boolean) = drawIntoCanvas { canvas ->
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; textSize = px; isFakeBoldText = bold; textAlign = Paint.Align.CENTER; setShadowLayer(px * 0.22f, 0f, 0f, 0xE6000000.toInt()) }
                canvas.nativeCanvas.drawText(t, p.x, p.y - (paint.ascent() + paint.descent()) / 2, paint)
            }
            // Sem fundo: cada traço leva um contorno escuro para aparecer sobre mapa claro ou escuro.
            fun mark(color: Color, a: Offset, b: Offset, w: Float) { drawLine(Color(0x99000000), a, b, w + 2.dp.toPx(), StrokeCap.Round); drawLine(color, a, b, w, StrokeCap.Round) }
            fun ring(radius: Float) { drawCircle(Color(0x73000000), radius, c, style = Stroke(3.dp.toPx())); drawCircle(Color(0xD9FFFFFF), radius, c, style = Stroke(1.2.dp.toPx())) }
            // Inclinação: nariz para cima desce o horizonte; a linha branca tomba para o mesmo lado que o drone.
            clipPath(Path().apply { addOval(Rect(c, inner)) }) {
                val pitch = (d.pitchDeg ?: 0.0).toFloat().coerceIn(-45f, 45f)
                rotate((d.rollDeg ?: 0.0).toFloat(), c) {
                    val y = c.y + pitch / 45f * inner
                    drawRect(Color(0x663FA0E8), Offset(c.x - outer * 2, c.y - outer * 3), Size(outer * 4, y - (c.y - outer * 3)))
                    drawRect(Color(0x668A5A2B), Offset(c.x - outer * 2, y), Size(outer * 4, outer * 3))
                    drawLine(Color.White, Offset(c.x - outer, y), Offset(c.x + outer, y), 1.5.dp.toPx())
                }
            }
            ring(inner)
            if (heading != null) {
                for (k in 0 until 360 step 15) {
                    val a = k - heading
                    if (k % 90 == 0) text(listOf("N", "L", "S", "O")[k / 90], at(a, outer * 0.81f), if (k == 0) 0xFFFF6B6B.toInt() else 0xFFF1F5F4.toInt(), outer * 0.26f, true)
                    else mark(Color.White, at(a, outer * 0.88f), at(a, outer * if (k % 45 == 0) 0.74f else 0.81f), if (k % 45 == 0) 2.dp.toPx() else 1.dp.toPx())
                }
                if (here != null && phone != null) bearing(here, phone)?.let { b -> at(b - heading, outer * 0.7f).let { p -> drawCircle(Color.White, outer * 0.09f, p); drawCircle(Color(0xFF3B8BFF), outer * 0.065f, p) } }
                val vn = d.vNorth; val ve = d.vEast
                if (vn != null && ve != null && hypot(vn, ve) > 0.3) {
                    val dir = (atan2(ve, vn) * 180 / PI).toFloat() - heading
                    mark(Mint, c, at(dir, inner * min(1.0, 0.35 + hypot(vn, ve) / 14).toFloat()), 3.dp.toPx())
                }
            }
            // O drone, sempre apontando para cima.
            val plane = Path().apply { moveTo(c.x, c.y - inner * 0.38f); lineTo(c.x + inner * 0.27f, c.y + inner * 0.31f); lineTo(c.x, c.y + inner * 0.15f); lineTo(c.x - inner * 0.27f, c.y + inner * 0.31f); close() }
            drawPath(plane, Color.White)
            drawPath(plane, Color(0xCC000000), style = Stroke(1.2.dp.toPx()))
            val top = Path().apply { moveTo(c.x, c.y - outer * 0.88f); lineTo(c.x - outer * 0.08f, c.y - outer); lineTo(c.x + outer * 0.08f, c.y - outer); close() }
            drawPath(top, Amber)
            drawPath(top, Color(0xCC000000), style = Stroke(1.dp.toPx()))
            // A base fica sempre visível: no anel, na direção dela, ou sob o drone quando ele está em cima.
            if (home != null) {
                val b = if (here != null && heading != null) bearing(here, home) else null
                val p = if (b != null && heading != null) at(b - heading, outer * 0.86f) else Offset(c.x, c.y + inner * 0.62f)
                drawCircle(Color.White, outer * 0.155f, p)
                drawCircle(Color(0xFFE86A17), outer * 0.13f, p)
                text("H", p, android.graphics.Color.WHITE, outer * 0.19f, true)
            }
        }
        val side = d.headingDeg?.let { "${it.roundToInt()}° " + listOf("N", "NE", "L", "SE", "S", "SO", "O", "NO")[((it + 22.5) / 45).toInt() % 8] } ?: "—"
        val style = MaterialTheme.typography.titleMedium.copy(shadow = Shadow(Color.Black, Offset(0f, 0f), 10f))
        Text(side, color = Ink, style = style)
        Text("${num(d.heightM, "m")}  ·  ${num(d.horizontalSpeed, "m/s")}", color = Ink, style = style, maxLines = 1)
    }
}
