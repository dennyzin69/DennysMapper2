package br.com.dennysmapper.app

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.LocalFrame
import br.com.dennysmapper.geo.Measure
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Relatório do voo em uma página A4. Só traz o que o app registrou. */
object Report {
    private val BR = Locale.forLanguageTag("pt-BR")
    private fun n(v: Double, digits: Int) = String.format(BR, "%.${digits}f", v)

    fun write(r: FlightRecord, c: FlightCheck, out: OutputStream) {
        val doc = PdfDocument()
        try {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
            draw(page.canvas, r, c)
            doc.finishPage(page)
            doc.writeTo(out)
        } finally { doc.close() }
    }

    private fun draw(k: Canvas, r: FlightRecord, c: FlightCheck) {
        val dark = Color.rgb(17, 24, 28); val soft = Color.rgb(95, 108, 112)
        fun paint(size: Float, color: Int, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; this.color = color; typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT }
        /** Corta o que não cabe na coluna. */
        fun text(s: String, x: Float, y: Float, width: Float, p: Paint) { val m = p.breakText(s, true, width, null); k.drawText(if (m < s.length) s.take((m - 1).coerceAtLeast(0)) + "…" else s, x, y, p) }

        k.drawRect(0f, 0f, 595f, 76f, Paint().apply { color = dark })
        text("SkyMap", 40f, 36f, 200f, paint(22f, Color.WHITE, true))
        text("Relatório de voo", 40f, 56f, 300f, paint(12f, Color.rgb(91, 214, 168)))
        text(r.area.name, 40f, 108f, 515f, paint(20f, dark, true))
        text(listOf(r.area.client, r.area.farm).filter { it.isNotBlank() }.joinToString(" · ").ifEmpty { "Sem cliente informado" }, 40f, 126f, 515f, paint(12f, soft))

        val day = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ROOT)
        val p = r.form.toParams()
        val gsd = p.camera.let { br.com.dennysmapper.planner.SurveyPlanner.plan(r.area.polygon, p).geometry.gsdCm }
        listOf(
            "Área" to "${n(Measure.hectares(r.area.polygon), 2)} ha", "Drone" to r.form.drone.label,
            "Início" to day.format(Date(r.startedAt)), "Última foto" to day.format(Date(r.endedAt)),
            "Altura de voo" to "${r.form.height} m", "Detalhe no chão (GSD)" to "${n(gsd, 2)} cm por ponto",
            "Sobreposição" to "${r.form.frontal}% frontal, ${r.form.side}% lateral", "Fotos" to "${r.shots.size} tiradas, ${r.planned} previstas",
            "Área em 3 fotos ou mais" to "${n(c.seen * 100, 1)}% (previsto ${n(c.expected * 100, 1)}%)", "Falhas de cobertura" to if (c.gaps.isEmpty()) "Nenhuma" else "${n(c.gapsHa, 2)} ha",
        ).forEachIndexed { i, (label, value) ->
            val x = if (i % 2 == 0) 40f else 305f
            val y = 156f + (i / 2) * 36
            text(label, x, y, 250f, paint(9.5f, soft)); text(value, x, y + 15, 250f, paint(12.5f, dark, true))
        }

        // Desenho do talhão em escala, com o norte para cima.
        val box = floatArrayOf(40f, 345f, 555f, 745f)
        val frame = LocalFrame.around(r.area.polygon.outer)
        val all = (r.area.polygon.outer + r.shots.map { it.at }).map(frame::toLocal)
        val x0 = all.minOf { it.x }; val x1 = all.maxOf { it.x }; val y0 = all.minOf { it.y }; val y1 = all.maxOf { it.y }
        val scale = minOf((box[2] - box[0] - 30) / (x1 - x0).coerceAtLeast(1.0), (box[3] - box[1] - 30) / (y1 - y0).coerceAtLeast(1.0))
        val cx = (box[0] + box[2]) / 2; val cy = (box[1] + box[3]) / 2
        fun px(g: GeoPoint) = frame.toLocal(g).let { (cx + (it.x - (x0 + x1) / 2) * scale).toFloat() to (cy - (it.y - (y0 + y1) / 2) * scale).toFloat() }
        fun path(points: List<GeoPoint>) = Path().apply { points.forEachIndexed { i, g -> val (x, y) = px(g); if (i == 0) moveTo(x, y) else lineTo(x, y) }; close() }
        k.drawRect(box[0], box[1], box[2], box[3], Paint().apply { color = Color.rgb(244, 246, 245) })
        val red = Paint().apply { color = Color.rgb(255, 120, 120) }
        c.gaps.forEach { k.drawPath(path(it.corners), red) }
        val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = Color.rgb(230, 150, 0) }
        r.area.polygon.rings.forEach { k.drawPath(path(it), edge) }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(30, 110, 200) }
        r.shots.forEach { val (x, y) = px(it.at); k.drawCircle(x, y, 1.6f, dot) }
        text("N ↑", 530f, 362f, 30f, paint(11f, dark, true))

        text("Azul: fotos. Laranja: limite do talhão. Vermelho: trecho que ficou com menos fotos que o previsto.", 40f, 764f, 515f, paint(9.5f, soft))
        text("Posições pelo GPS do drone, com erro de alguns metros. A conferência conta as fotos aceitas pela câmera e supõe terreno plano;", 40f, 788f, 515f, paint(8.5f, soft))
        text("não avalia foco nem nitidez. Este relatório não substitui o ortomosaico nem medição topográfica.", 40f, 800f, 515f, paint(8.5f, soft))
    }
}
