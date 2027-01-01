package br.com.dennysmapper.app.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import br.com.dennysmapper.app.AppViewModel
import br.com.dennysmapper.app.DialStyle
import br.com.dennysmapper.app.UiState
import br.com.dennysmapper.app.radarRange
import br.com.dennysmapper.drone.DroneState
import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.LocalFrame
import br.com.dennysmapper.geo.Measure
import br.com.dennysmapper.geo.Vec2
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

/** Tudo é medido em partes de 195, o raio do quadro: os quatro modelos usam a mesma escala. */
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
    fun arrow(k: Float) {
        val path = Path().apply { moveTo(c.x, c.y - 34 * k * u); lineTo(c.x + 22 * k * u, c.y + 26 * k * u); lineTo(c.x, c.y + 13 * k * u); lineTo(c.x - 22 * k * u, c.y + 26 * k * u); close() }
        scope.drawPath(path, Color.White); scope.drawPath(path, Night, style = Stroke(3 * u))
    }
    /** Linha verde: para onde o drone está indo de fato, mais comprida quanto mais rápido. */
    fun going(d: DroneState) {
        val n = d.vNorth ?: return; val e = d.vEast ?: return
        val v = hypot(n, e)
        if (v > 0.3) scope.drawLine(Mint, c, at((atan2(e, n) * 180 / PI).toFloat(), (100 * (0.4 + v / 14).coerceAtMost(1.0)).toFloat()), 5 * u, StrokeCap.Round)
    }
    fun home(p: Offset) { scope.drawCircle(Color.White, 20 * u, p); scope.drawCircle(Color(0xFFE86A17), 17 * u, p); text("H", p, 21f, shadow = false) }
    fun phone(p: Offset) { scope.drawCircle(Color.White, 11 * u, p); scope.drawCircle(Color(0xFF3B8BFF), 8 * u, p) }
}

/** Bússola da tela de voo. O H é a base e o ponto azul é o celular com o controle. */
@Composable
fun FlightDial(style: DialStyle, d: DroneState, here: GeoPoint?, home: GeoPoint?, phone: GeoPoint?, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val known = d.headingDeg?.toFloat()
        val k = Dial(this, known ?: 0f)
        val toHome = if (here != null && home != null && known != null) bearing(here, home) else null
        val toPhone = if (here != null && phone != null && known != null) bearing(here, phone) else null
        val degrees = known?.let { "${(it.roundToInt() + 360) % 360}°" } ?: "—"
        when (style) {
            DialStyle.RING -> {
                k.disc(165f, Color(0x9E0B1013)); k.circle(165f, Color(0x59FFFFFF), 2f)
                if (known != null) { for (a in 0 until 360 step 10) if (a % 90 != 0) k.tick(a.toFloat(), 150f, if (a % 30 == 0) 128f else 138f, if (a % 30 == 0) Color.White else Color(0x88FFFFFF), if (a % 30 == 0) 3f else 2f); k.letters(137f, 32f) }
                if (known != null) k.going(d)
                k.arrow(1.2f); k.text(degrees, Offset(k.c.x, k.c.y + 78 * k.u), 30f, Mint)
                drawPath(Path().apply { moveTo(k.c.x, k.c.y - 180 * k.u); lineTo(k.c.x + 13 * k.u, k.c.y - 156 * k.u); lineTo(k.c.x - 13 * k.u, k.c.y - 156 * k.u); close() }, Mint)
                toPhone?.let { k.phone(k.at(it, 100f)) }
                if (home != null) k.home(toHome?.let { k.at(it, 165f) } ?: Offset(k.c.x, k.c.y + 120 * k.u))
            }
            DialStyle.RADAR -> {
                val away = if (here != null && home != null) Measure.distanceM(here, home) else null
                val range = radarRange(away ?: 0.0)
                k.disc(165f, Color(0x9E0B1013))
                listOf(55f to 0x59, 110f to 0x73, 165f to 0xE6).forEach { (r, a) -> k.circle(r, Mint.copy(alpha = a / 255f), 2f) }
                // O que está à frente do drone.
                drawArc(Mint.copy(alpha = 0.26f), -126f, 72f, true, Offset(k.c.x - 165 * k.u, k.c.y - 165 * k.u), Size(330 * k.u, 330 * k.u))
                if (known != null) k.letters(146f, 28f)
                val p = if (toHome != null && away != null) k.at(toHome, (away / range * 165).toFloat().coerceIn(0f, 165f)) else null
                if (p != null) drawLine(Color(0xFFE86A17), k.c, p, 3 * k.u, StrokeCap.Round)
                toPhone?.let { b -> k.phone(k.at(b, (Measure.distanceM(here!!, phone!!) / range * 165).toFloat().coerceIn(0f, 165f))) }
                if (known != null) k.going(d)
                k.arrow(0.95f)
                if (home != null) k.home(p ?: Offset(k.c.x, k.c.y + 60 * k.u))
                if (away != null) k.text("${away.roundToInt()} m", Offset(k.c.x, k.c.y + 100 * k.u), 28f, Amber)
                k.text("até $range m", Offset(k.c.x, k.c.y + 184 * k.u), 20f, Color(0xFFCCDDDD))
            }
            DialStyle.HORIZON -> {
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
                    k.letters(126f, 30f)
                    for (a in 30 until 360 step 30) if (a % 90 != 0) k.text("$a", k.at(a.toFloat(), 127f), 17f, Color(0xFFCCDDDD))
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
                drawRoundRect(Mint, Offset(k.c.x - 40 * k.u, k.c.y - 194 * k.u), Size(80 * k.u, 36 * k.u), CornerRadius(9 * k.u))
                k.text(degrees, Offset(k.c.x, k.c.y - 176 * k.u), 27f, Night, shadow = false)
            }
            DialStyle.OPEN -> {
                if (known != null) { for (a in 0 until 360 step 10) if (a % 90 != 0) k.tick(a.toFloat(), 165f, if (a % 30 == 0) 145f else 153f, Color.White, if (a % 30 == 0) 4f else 2.5f, outline = true); k.letters(155f, 36f) }
                drawLine(Color(0x99000000), Offset(k.c.x, k.c.y - 136 * k.u), Offset(k.c.x, k.c.y - 88 * k.u), 9 * k.u, StrokeCap.Round)
                drawLine(Mint, Offset(k.c.x, k.c.y - 136 * k.u), Offset(k.c.x, k.c.y - 88 * k.u), 5 * k.u, StrokeCap.Round)
                toPhone?.let { k.phone(k.at(it, 76f)) }
                if (known != null) k.going(d)
                k.arrow(1.4f)
                if (home != null) k.home(toHome?.let { k.at(it, 112f) } ?: Offset(k.c.x, k.c.y + 56 * k.u))
                k.text(degrees, Offset(k.c.x, k.c.y + 92 * k.u), 30f)
            }
        }
    }
}

/** Situação inventada, usada só nas miniaturas dos Ajustes quando não há drone ligado. */
private val SAMPLE = DroneState(headingDeg = 318.0, rollDeg = -6.0, pitchDeg = 2.0)

@Composable
fun DialPicker(vm: AppViewModel, s: UiState, d: DroneState) = Glass(Modifier.fillMaxWidth()) {
    Title("Personalizar: bússola")
    val live = d.headingDeg != null
    Text(if (live) "Toque em uma para usar na tela de voo. Elas mostram o drone agora." else "Toque em uma para usar na tela de voo. Sem drone ligado, as miniaturas mostram um exemplo.", color = Soft, modifier = Modifier.padding(vertical = 8.dp))
    val frame = LocalFrame(GeoPoint(-5.0, -45.0))
    fun fake(x: Double, y: Double) = frame.toGeo(Vec2(x, y))
    val here = if (live) (if (d.lat != null && d.lon != null) GeoPoint(d.lat!!, d.lon!!) else null) else fake(0.0, 0.0)
    val home = if (live) (if (d.homeLat != null && d.homeLon != null) GeoPoint(d.homeLat!!, d.homeLon!!) else null) else fake(68.0, 18.0)
    val phone = if (live) s.phone?.point else fake(24.0, 30.0)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DialStyle.entries.forEach { style ->
            val on = style == s.dial
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(Color(0xFF4F6A48)).border(if (on) 3.dp else 1.dp, if (on) Mint else Color(0x55FFFFFF), RoundedCornerShape(14.dp)).clickable { vm.setDial(style) }.padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                FlightDial(style, if (live) d else SAMPLE, here, home, phone, Modifier.size(112.dp))
                Text(style.label + if (on) " ✓" else "", color = Ink, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp), maxLines = 1)
            }
        }
    }
}
