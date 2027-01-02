package br.com.dennys.skylive.ui

import android.os.SystemClock
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import br.com.dennys.skylive.R
import br.com.dennys.drone.DroneState
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs

/** Texto sobre a imagem: contorno escuro em vez de fundo. */
@Composable
fun hud(style: TextStyle) = style.copy(shadow = Shadow(Color.Black, Offset(0f, 0f), 8f))

@Composable
fun HudText(text: String, big: Boolean = false, color: Color = Ink) =
    Text(text, color = color, style = hud(MaterialTheme.typography.titleMedium).copy(fontSize = if (big) 21.sp else 13.5.sp, lineHeight = if (big) 23.sp else 17.sp, letterSpacing = 0.sp), fontWeight = FontWeight.Bold, maxLines = 1)

@Composable
fun HudIcon(@DrawableRes icon: Int, description: String, color: Color = Ink) = Icon(painterResource(icon), contentDescription = description, tint = color, modifier = Modifier.size(17.dp))

fun batteryColor(d: DroneState): Color {
    val level = d.batteryPercent ?: return Soft
    return if (level <= maxOf(d.batteryToLand ?: 0, 15)) Danger else if (level <= maxOf(d.batteryToHome ?: 0, 25)) Amber else Mint
}

/** Bateria do drone, de ponta a ponta no alto da tela. As faixas são a carga que o próprio drone calcula para pousar e para voltar. */
@Composable
fun BatteryBar(d: DroneState) = Canvas(Modifier.fillMaxWidth().height(6.dp).semantics { contentDescription = "Bateria do drone" }) {
    val level = (d.batteryPercent ?: 0).coerceIn(0, 100)
    val home = (d.batteryToHome ?: 0).coerceIn(0, 100)
    val land = (d.batteryToLand ?: 0).coerceIn(0, home)
    drawRect(Color(0xFF2B3439))
    fun part(from: Int, to: Int, c: Color) { if (to > from) drawRect(c, Offset(size.width * from / 100, 0f), Size(size.width * (to - from) / 100, size.height)) }
    if (land == 0 && home == 0) part(0, level, batteryColor(d)) else { part(0, minOf(level, land), Danger); part(minOf(level, land), minOf(level, home), Amber); part(minOf(level, home), level, Mint) }
    listOf(land, home).filter { it > 0 }.forEach { drawRect(Color.White, Offset(size.width * it / 100 - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height)) }
}

@Composable
fun SignalBars(percent: Int?) = Canvas(Modifier.size(18.dp, 14.dp)) {
    val on = if (percent == null) 0 else ((percent + 19) / 20).coerceIn(0, 5)
    val step = size.width / 5
    for (i in 0 until 5) {
        val h = size.height * (i + 1) / 5
        drawRect(if (i < on) (if (on <= 2) Danger else Color.White) else Color(0x66FFFFFF), Offset(i * step, size.height - h), Size(step * 0.62f, h))
    }
}

/** Rótulo pequeno e valor, como no painel do RC Pro. */
@Composable
fun Reading(label: String, value: String, unit: String, big: Boolean = false, color: Color = Ink) {
    val style = hud(MaterialTheme.typography.labelSmall)
    Text(label, color = color, style = style.copy(fontSize = 7.5.sp, lineHeight = 9.sp, letterSpacing = 0.2.sp), fontWeight = FontWeight.Bold, maxLines = 1)
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        Text(value, color = color, style = style.copy(fontSize = if (big) 16.sp else 12.sp, lineHeight = if (big) 18.sp else 14.sp, letterSpacing = 0.sp), fontWeight = FontWeight.Bold, maxLines = 1)
        Text(unit, color = color, style = style.copy(fontSize = 8.5.sp, lineHeight = if (big) 15.sp else 12.sp, letterSpacing = 0.sp), fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** Diminui tudo o que está dentro: letras, botões e espaços. Letra aumentada no Android não estoura a tela de voo. */
@Composable
fun Compact(scale: Float, content: @Composable () -> Unit) {
    val d = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(d.density * scale, d.fontScale.coerceAtMost(1f)), content = content)
}

@Composable
fun RailButton(@DrawableRes icon: Int, description: String, enabled: Boolean = true, active: Boolean = false, color: Color = Ink, onClick: () -> Unit) = Box(
    Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(if (active) Mint else Color.Transparent).clickable(enabled = enabled, onClick = onClick).alpha(if (enabled) 1f else 0.35f),
    contentAlignment = Alignment.Center,
) { Icon(painterResource(icon), contentDescription = description, tint = if (active) Night else color, modifier = Modifier.size(26.dp)) }

/** Branco para foto, vermelho para vídeo, quadrado enquanto grava. */
@Composable
fun ShutterButton(video: Boolean, recording: Boolean, enabled: Boolean, onClick: () -> Unit) = Box(
    Modifier.size(60.dp).clip(CircleShape).border(3.dp, Color.White, CircleShape).clickable(enabled = enabled, onClick = onClick).alpha(if (enabled) 1f else 0.35f),
    contentAlignment = Alignment.Center,
) { Box(Modifier.size(if (recording) 24.dp else 46.dp).clip(if (recording) RoundedCornerShape(5.dp) else CircleShape).background(if (video) Danger else Color.White)) }

/** Retorno e pouso: o mesmo H que marca a base no mapa. */
@Composable
fun HomeButton(enabled: Boolean, active: Boolean, onClick: () -> Unit) = Box(
    Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(if (active) Mint else Color.Transparent).clickable(enabled = enabled, onClick = onClick).alpha(if (enabled) 1f else 0.4f).semantics { contentDescription = "Base" },
    contentAlignment = Alignment.Center,
) {
    Box(Modifier.size(34.dp).clip(CircleShape).background(Color(0xFFE86A17)).border(2.dp, Color.White, CircleShape), contentAlignment = Alignment.Center) {
        Text("H", color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

/** Descer onde está é a única ordem daqui que pode pousar em lugar ruim: por isso o vermelho. */
@Composable
fun LandButton(onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFFC62828)).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
) {
    Icon(painterResource(R.drawable.dennys_alert), contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
    Text("Pousar aqui", color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
}
