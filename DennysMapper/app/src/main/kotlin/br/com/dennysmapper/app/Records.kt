package br.com.dennysmapper.app

import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.Measure
import br.com.dennysmapper.gis.Feature
import br.com.dennysmapper.gis.Geometry
import br.com.dennysmapper.gis.Gis
import br.com.dennysmapper.gis.GisFormat
import br.com.dennysmapper.planner.Coverage
import br.com.dennysmapper.planner.CoverageCell
import br.com.dennysmapper.planner.MissionPilot
import br.com.dennysmapper.planner.PhotoShot
import br.com.dennysmapper.planner.Strip
import br.com.dennysmapper.planner.SurveyPlanner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.abs

/** Foto que a câmera aceitou: onde o drone estava de fato e o lugar previsto na linha. */
data class Shot(val at: GeoPoint, val heightM: Double, val headingDeg: Double, val planned: GeoPoint, val takenAt: Long)

/** Um levantamento, mesmo que feito com várias baterias. */
data class FlightRecord(
    val id: String, val area: Area, val form: Form, val startedAt: Long, val endedAt: Long,
    val planned: Int, val refused: Int, val finished: Boolean, val shots: List<Shot>,
)

data class FlightCheck(
    val recordId: String,
    /** Fração da área com 3 fotos ou mais: o que saiu e o que o plano previa. */
    val seen: Double, val expected: Double,
    val gaps: List<CoverageCell>, val gapsHa: Double,
)

fun FlightRecord.check(): FlightCheck {
    val p = form.toParams()
    val plan = SurveyPlanner.plan(area.polygon, p)
    val wanted = plan.blocks.flatMap { it.photos }.map { PhotoShot(it, p.heightM, plan.azimuthDeg) }
    val real = shots.map { PhotoShot(it.at, it.heightM, it.headingDeg) }
    val g = Coverage.compare(area.polygon, wanted, real, p.camera)
    return FlightCheck(id, g.seen, g.expected, g.cells, g.hectares)
}

/** Trechos de linha com todas as fotos. Onde faltou foto a faixa se parte, e o planejador refaz só o intervalo. */
fun FlightRecord.goodStrips(): List<Strip> {
    val g = form.toParams().let { SurveyPlanner.plan(area.polygon, it) }
    val out = ArrayList<Strip>()
    var run = ArrayList<Shot>()
    fun close() { if (run.size > 1) out += Strip(run.first().planned, run.last().planned, g.lineSpacingM / 2); run = ArrayList() }
    for (s in shots) {
        val last = run.lastOrNull()
        if (last != null && (Measure.distanceM(last.planned, s.planned) > g.geometry.photoSpacingM * 1.4 || abs(MissionPilot.angle(last.headingDeg - s.headingDeg)) > 30)) close()
        run.add(s)
    }
    close()
    return out
}

/** Missão só com as falhas, para voar com o mesmo botão de continuar. */
fun FlightRecord.repair(): Session {
    val done = goodStrips()
    val p = SurveyPlanner.plan(area.polygon, form.toParams(), done)
    return Session(area, form, p.azimuthDeg, p.lineSpacingM, done, p.paths())
}

object RecordCodec {
    const val KEEP = 40

    fun encode(list: List<FlightRecord>) = Gis.write(GisFormat.GEOJSON, list.flatMap { r ->
        val m = Codec.encodeMissions(listOf(Mission(r.id, "voo", r.startedAt, r.area, r.form)))
        val f = Gis.read(GisFormat.GEOJSON, m.inputStream()).features[0]
        listOf(f.copy(properties = f.properties + mapOf("voo" to r.id, "fim" to r.endedAt, "previstas" to r.planned.toLong(), "recusadas" to r.refused.toLong(), "completo" to r.finished))) +
            r.shots.map { s ->
                Feature(Geometry.Point(s.at.copy(alt = null)), "Foto", mapOf("voo" to r.id, "altura_m" to s.heightM.toString(), "rumo" to s.headingDeg.toString(), "prev_lat" to s.planned.lat.toString(), "prev_lon" to s.planned.lon.toString(), "hora" to s.takenAt))
            }
    }, "voos").bytes

    fun decode(bytes: ByteArray): List<FlightRecord> {
        val all = Gis.read(GisFormat.GEOJSON, bytes.inputStream()).features
        fun Feature.s(k: String) = properties[k]?.toString().orEmpty()
        fun Feature.n(k: String) = s(k).toDoubleOrNull() ?: 0.0
        val shots = all.filter { it.geometry is Geometry.Point }.groupBy { it.s("voo") }
        return all.filter { it.geometry is Geometry.Polygon }.map { f ->
            val m = Codec.decodeMissions(Gis.write(GisFormat.GEOJSON, listOf(f), "voo").bytes)[0]
            FlightRecord(f.s("voo"), m.area, m.form, m.createdAt, f.n("fim").toLong(), f.n("previstas").toInt(), f.n("recusadas").toInt(), f.properties["completo"] == true,
                shots[f.s("voo")].orEmpty().map { Shot((it.geometry as Geometry.Point).p.copy(alt = null), it.n("altura_m"), it.n("rumo"), GeoPoint(it.n("prev_lat"), it.n("prev_lon")), it.n("hora").toLong()) })
        }
    }
}

/** Cópia de segurança: os arquivos do app num .zip. A chave do mapa não entra, porque o arquivo costuma ser compartilhado. */
object Backup {
    private const val MARK = "skymap.txt"
    private const val MAX = 200_000_000
    val NAMES = setOf("areas.geojson", "missoes.geojson", "andamento.geojson", "pontos.geojson", "trajeto.txt", "voos.geojson", "clientes.txt")

    fun pack(files: Map<String, ByteArray>, version: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            (mapOf(MARK to version.toByteArray()) + files).forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
        }
        return out.toByteArray()
    }

    fun unpack(bytes: ByteArray): Map<String, ByteArray> {
        val out = HashMap<String, ByteArray>()
        var mark = false
        var total = 0
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.name == MARK) { mark = true; continue }
                if (e.name !in NAMES) continue
                val b = ByteArrayOutputStream()
                val buffer = ByteArray(65_536)
                while (true) { val n = z.read(buffer); if (n < 0) break; total += n; require(total <= MAX) { "Arquivo grande demais" }; b.write(buffer, 0, n) }
                out[e.name] = b.toByteArray()
            }
        }
        require(mark) { "Este arquivo não é um backup do SkyMap" }
        return out
    }
}

/** Posição recente do drone, guardada para marcar o ponto na hora. */
data class Fix(val atMs: Long, val lat: Double, val lon: Double, val heightM: Double?)

/** Média do último segundo, só com o que está junto da posição atual. Nunca espera por dados novos. */
fun steadyFix(recent: List<Fix>, now: Fix): Fix {
    val here = GeoPoint(now.lat, now.lon)
    val near = recent.filter { now.atMs - it.atMs in 0..1000 && Measure.distanceM(here, GeoPoint(it.lat, it.lon)) < 0.7 } + now
    return Fix(now.atMs, near.map { it.lat }.average(), near.map { it.lon }.average(), near.mapNotNull { it.heightM }.takeIf { it.isNotEmpty() }?.average())
}
