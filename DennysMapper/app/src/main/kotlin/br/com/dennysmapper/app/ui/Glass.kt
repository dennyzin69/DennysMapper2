package br.com.dennysmapper.app.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.Locale

val Night = Color(0xFF0B1013)
val Mint = Color(0xFF5BD6A8)
val Amber = Color(0xFFFFB84D)
val Danger = Color(0xFFFF6B6B)
val Ink = Color(0xFFF1F5F4)
val Soft = Color(0xFFB4C0BE)

val AppColors = darkColorScheme(
    primary = Mint, onPrimary = Night, secondary = Amber, onSecondary = Night, error = Danger,
    background = Night, onBackground = Ink, surface = Color(0xFF151C20), onSurface = Ink, onSurfaceVariant = Soft,
    outline = Color(0x55FFFFFF), surfaceVariant = Color(0xFF222B30), secondaryContainer = Color(0xFF24463B), onSecondaryContainer = Ink,
)

private val PtBr: Locale = Locale.forLanguageTag("pt-BR")
fun num(v: Double, digits: Int = 1): String = "%,.${digits}f".format(PtBr, v)
fun num(v: Double?, unit: String, digits: Int = 1): String = if (v == null) "—" else "${num(v, digits)} $unit"

/**
 * Painel de vidro. O brilho vem de gradiente e borda, e o fundo escuro garante contraste ao sol.
 * Sobre vídeo e mapa não há desfoque: desfocar imagem ao vivo a cada quadro custaria bateria e fluidez em voo.
 */
@Composable
fun Glass(modifier: Modifier = Modifier, corner: Dp = 22.dp, padding: Dp = 14.dp, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(corner)
    Column(
        modifier.clip(shape)
            .background(Color(0xB811181C))
            .background(Brush.verticalGradient(listOf(Color(0x2EFFFFFF), Color(0x0AFFFFFF))))
            .border(1.dp, Brush.verticalGradient(listOf(Color(0x73FFFFFF), Color(0x14FFFFFF))), shape)
            .padding(padding),
        content = content,
    )
}

/** Fundo das telas sem mapa: manchas de luz desfocadas no Android 12 ou mais novo, gradiente simples nos demais. */
@Composable
fun GlassBackdrop(content: @Composable BoxScope.() -> Unit) = Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF13201F), Night)))) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Box(Modifier.offset((-70).dp, 40.dp).size(260.dp).blur(90.dp).background(Color(0x5538D9C0), CircleShape))
        Box(Modifier.align(Alignment.CenterEnd).offset(90.dp, 60.dp).size(280.dp).blur(100.dp).background(Color(0x40FFB84D), CircleShape))
    }
    content()
}

@Composable
fun GlassButton(label: String, modifier: Modifier = Modifier, enabled: Boolean = true, active: Boolean = false, color: Color = Ink, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier.heightIn(min = 48.dp).clip(shape)
            .background(if (active) Mint else Color(0xB811181C))
            .background(Brush.verticalGradient(listOf(Color(0x33FFFFFF), Color(0x0AFFFFFF))))
            .border(1.dp, Brush.verticalGradient(listOf(Color(0x66FFFFFF), Color(0x14FFFFFF))), shape)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = (if (active) Night else color).copy(alpha = if (enabled) 1f else 0.38f), style = MaterialTheme.typography.labelLarge, maxLines = 2)
    }
}

@Composable
fun Title(text: String) = Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Ink)

@Composable
fun Metric(label: String, value: String, modifier: Modifier = Modifier, color: Color = Ink) = Column(modifier) {
    Text(label, style = MaterialTheme.typography.labelSmall, color = Soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1)
}

@Composable
fun MetricGrid(items: List<Pair<String, String>>, columns: Int = 2) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    items.chunked(columns).forEach { row ->
        Row(Modifier.fillMaxWidth()) {
            row.forEach { (k, v) -> Metric(k, v, Modifier.weight(1f)) }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}
