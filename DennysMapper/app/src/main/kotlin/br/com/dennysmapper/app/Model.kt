package br.com.dennysmapper.app

import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.GeoPolygon
import br.com.dennysmapper.geo.PolygonEditor
import br.com.dennysmapper.gis.Feature
import br.com.dennysmapper.gis.Geometry
import br.com.dennysmapper.gis.Gis
import br.com.dennysmapper.gis.GisFormat
import br.com.dennysmapper.planner.Autonomy
import br.com.dennysmapper.planner.AutonomyInput
import br.com.dennysmapper.planner.CameraProfile
import br.com.dennysmapper.planner.SurveyParams
import br.com.dennysmapper.planner.Strip
import br.com.dennysmapper.planner.SurveyPlan
import br.com.dennysmapper.planner.SurveyPlanner
import br.com.dennysmapper.planner.Waypoint
import br.com.dennysmapper.planner.WaypointKind
import java.io.File
import java.util.UUID

/** Cores dos talhões, legíveis sobre imagem de satélite. */
val AREA_COLORS = listOf("#FFB000", "#38D9C0", "#FF6B8B", "#7DB3FF", "#C8F05A", "#FFFFFF")

data class Area(
    val name: String,
    val polygon: GeoPolygon,
    val client: String = "",
    val farm: String = "",
    val color: String = AREA_COLORS[0],
    val id: String = UUID.randomUUID().toString(),
)

enum class DroneModel(val label: String, private val key: String, val jpeg: CameraProfile, val raw: CameraProfile) {
    MINI_3("DJI Mini 3", "mini3", CameraProfile.MINI3_12MP, CameraProfile.MINI3_12MP_RAW),
    MINI_3_PRO("DJI Mini 3 Pro", "mini3pro", CameraProfile.MINI3PRO_12MP, CameraProfile.MINI3PRO_12MP_RAW),
    MINI_4_PRO("DJI Mini 4 Pro", "mini4pro", CameraProfile.MINI4PRO_12MP, CameraProfile.MINI4PRO_12MP_RAW);

    /** Compara com o nome que a SDK informa, como "DJI Mini 4 Pro". */
    fun matches(sdkName: String) = sdkName.lowercase().replace("dji", "").filter { it.isLetterOrDigit() } == key
    companion object { fun of(sdkName: String?) = entries.firstOrNull { sdkName != null && it.matches(sdkName) } }
}

/** Campos como texto, para aceitar vírgula decimal e valores ainda incompletos. */
data class Form(
    val height: String = "100",
    val speed: String = "8",
    val frontal: String = "75",
    val side: String = "70",
    val margin: String = "5",
    val azimuth: String = "",
    val raw: Boolean = false,
    val reverse: Boolean = false,
    /** Inclinação usada na visualização da cobertura. O planejador calcula as linhas para -90°. */
    val gimbal: String = "-90",
    val batteryMin: String = "25",
    val reserve: String = "30",
    val ferry: String = "200",
    val photoStop: String = "0",
    val batteries: String = "3",
    val drone: DroneModel = DroneModel.MINI_3,
) {
    private fun num(s: String, label: String) =
        s.trim().replace(',', '.').toDoubleOrNull() ?: throw IllegalArgumentException("Preencha o campo $label")

    fun toParams() = SurveyParams(
        camera = if (raw) drone.raw else drone.jpeg,
        heightM = num(height, "Altura"),
        speedMs = num(speed, "Velocidade"),
        frontalOverlap = num(frontal, "Frontal") / 100,
        sideOverlap = num(side, "Lateral") / 100,
        marginM = num(margin, "Margem"),
        azimuthDeg = if (azimuth.isBlank()) null else num(azimuth, "Direção"),
        reverse = reverse,
    )

    /** Só o que muda o desenho da rota. Velocidade e dados de bateria não mexem nas linhas. */
    fun sameRoute(o: Form) = listOf(height, frontal, side, margin, azimuth, raw, reverse, drone) == listOf(o.height, o.frontal, o.side, o.margin, o.azimuth, o.raw, o.reverse, o.drone)

    fun gimbalPitch() = num(gimbal, "Gimbal").also { require(it in -90.0..-20.0) { "O gimbal deve ficar entre -90° e -20°" } }

    fun autonomy(plan: SurveyPlan) = Autonomy.estimate(AutonomyInput(
        plan.estimatedTimeS, plan.photoCount, num(speed, "Velocidade"), num(batteryMin, "Autonomia"), num(reserve, "Reserva") / 100,
        num(ferry, "Deslocamento"), num(photoStop, "Parada por foto"), num(batteries, "Baterias").toInt(),
    ))
}

data class Mission(val id: String, val name: String, val createdAt: Long, val area: Area, val form: Form)

/** Missão começada: o que já foi fotografado e o que falta. Sobrevive ao fechamento do app e à troca de bateria. */
data class Session(
    val area: Area, val form: Form, val azimuthDeg: Double, val lineSpacingM: Double,
    val done: List<Strip>, val remaining: List<List<Waypoint>>,
) {
    fun plan(): SurveyPlan = SurveyPlanner.summarize(area.polygon, form.toParams(), azimuthDeg, lineSpacingM, remaining)

    /** Mudou a direção, a altura ou o contorno: refaz só o que falta. O resto continua valendo como está. */
    fun changed(area: Area, form: Form): Session {
        if (area.polygon == this.area.polygon && form.sameRoute(this.form)) return copy(area = area, form = form)
        val near = remaining.firstOrNull()?.firstOrNull()?.point
        val p = SurveyPlanner.plan(area.polygon, form.toParams().copy(startNear = near), done)
        return Session(area, form, p.azimuthDeg, p.lineSpacingM, done, p.paths())
    }
}

/** Ponto marcado com o drone parado no ar. A posição é a do drone, com a precisão do GPS dele. */
data class Spot(val name: String, val point: GeoPoint, val heightM: Double?, val satellites: Int?, val takenAt: Long, val id: String = UUID.randomUUID().toString(), val folder: String = "")

/** Próximo nome livre dentro da pasta. */
fun nextSpotName(folder: List<Spot>) = "Ponto ${(folder.mapNotNull { it.name.removePrefix("Ponto ").toIntOrNull() }.maxOrNull() ?: 0) + 1}"

/** Contorno na ordem em que os pontos foram coletados. */
fun spotsPolygon(spots: List<Spot>): GeoPolygon {
    require(spots.size >= 3) { "São necessários pelo menos 3 pontos" }
    val ring = PolygonEditor.of(GeoPolygon(spots.map { it.point.copy(alt = null) })).toPolygon()
    return ring
}

fun SurveyPlan.paths() = blocks.map { it.waypoints }

/** Gravação em GeoJSON: os arquivos do app também abrem no QGIS. */
object Codec {
    private fun Area.toFeature(extra: Map<String, Any?> = emptyMap()) =
        Feature(Geometry.Polygon(polygon), name, mapOf("id" to id, "cliente" to client, "fazenda" to farm, "cor" to color) + extra)

    private fun Feature.toArea(): Area {
        fun s(k: String) = properties[k]?.toString().orEmpty()
        return Area(name ?: "Área", (geometry as Geometry.Polygon).polygon, s("cliente"), s("fazenda"),
            s("cor").takeIf { it in AREA_COLORS } ?: AREA_COLORS[0], s("id").ifEmpty { UUID.randomUUID().toString() })
    }

    fun encodeAreas(areas: List<Area>) = Gis.write(GisFormat.GEOJSON, areas.map { it.toFeature() }, "areas").bytes
    fun decodeAreas(bytes: ByteArray) = Gis.read(GisFormat.GEOJSON, bytes.inputStream()).features.map { it.toArea() }

    private fun Form.toMap() = mapOf("altura" to height, "velocidade" to speed, "frontal" to frontal,
        "lateral" to side, "margem" to margin, "azimute" to azimuth, "raw" to raw, "inverter" to reverse,
        "gimbal" to gimbal, "autonomia" to batteryMin, "reserva" to reserve, "deslocamento" to ferry, "parada_foto" to photoStop, "baterias" to batteries, "drone" to drone.name)

    private fun Feature.toForm(): Form {
        // Missões salvas por versões antigas não têm os campos novos.
        val d = Form()
        fun or(k: String, default: String) = properties[k]?.toString().orEmpty().ifEmpty { default }
        fun s(k: String) = or(k, "")
        return Form(s("altura"), s("velocidade"), s("frontal"), s("lateral"), s("margem"), s("azimute"), properties["raw"] == true, properties["inverter"] == true,
            or("gimbal", d.gimbal), or("autonomia", d.batteryMin), or("reserva", d.reserve), or("deslocamento", d.ferry), or("parada_foto", d.photoStop), or("baterias", d.batteries), DroneModel.entries.firstOrNull { it.name == s("drone") } ?: d.drone)
    }

    fun encodeMissions(list: List<Mission>) = Gis.write(GisFormat.GEOJSON, list.map { m ->
        m.area.toFeature(mapOf("missao_id" to m.id, "missao" to m.name, "criada" to m.createdAt) + m.form.toMap())
    }, "missoes").bytes

    fun decodeMissions(bytes: ByteArray) = Gis.read(GisFormat.GEOJSON, bytes.inputStream()).features.map { f ->
        fun s(k: String) = f.properties[k]?.toString().orEmpty()
        Mission(s("missao_id"), s("missao"), (f.properties["criada"] as? Long) ?: 0L, f.toArea(), f.toForm())
    }

    /** Uma área com os parâmetros e, em linhas separadas, as faixas feitas e as rotas que faltam. */
    fun encodeSessions(list: Collection<Session>) = Gis.write(GisFormat.GEOJSON, list.flatMap { x ->
        val id = "sessao" to x.area.id
        listOf(x.area.toFeature(mapOf(id, "voo_azimute" to x.azimuthDeg.toString(), "voo_faixa" to x.lineSpacingM.toString()) + x.form.toMap())) +
            x.done.map { Feature(Geometry.Line(listOf(it.a, it.b)), "Feito", mapOf(id, "meia_faixa" to it.halfWidthM.toString())) } +
            x.remaining.filter { it.size > 1 }.map { w -> Feature(Geometry.Line(w.map { it.point }), "Falta", mapOf(id, "tipos" to w.joinToString(",") { it.kind.name })) }
    }, "andamento").bytes

    fun spotFeatures(list: List<Spot>) = list.map { p ->
        Feature(Geometry.Point(p.point.copy(alt = p.heightM)), p.name, mapOf("altura_m" to p.heightM, "satelites" to p.satellites?.toLong(), "coletado" to p.takenAt, "ponto_id" to p.id, "pasta" to p.folder))
    }

    fun encodeSpots(list: List<Spot>) = Gis.write(GisFormat.GEOJSON, spotFeatures(list), "pontos").bytes

    fun decodeSpots(bytes: ByteArray) = Gis.read(GisFormat.GEOJSON, bytes.inputStream()).features.filter { it.geometry is Geometry.Point }.map { f ->
        val g = (f.geometry as Geometry.Point).p
        Spot(f.name ?: "Ponto", g.copy(alt = null), g.alt, f.properties["satelites"]?.toString()?.toDoubleOrNull()?.toInt(), (f.properties["coletado"] as? Long) ?: 0L, f.properties["ponto_id"]?.toString() ?: UUID.randomUUID().toString(), f.properties["pasta"]?.toString().orEmpty())
    }

    fun decodeSessions(bytes: ByteArray): List<Session> {
        val all = Gis.read(GisFormat.GEOJSON, bytes.inputStream()).features
        fun Feature.s(k: String) = properties[k]?.toString().orEmpty()
        return all.filter { it.geometry is Geometry.Polygon }.map { f ->
            val lines = all.filter { it.geometry is Geometry.Line && it.s("sessao") == f.s("sessao") }
            fun Feature.points() = (geometry as Geometry.Line).points
            Session(f.toArea(), f.toForm(), f.s("voo_azimute").toDouble(), f.s("voo_faixa").toDouble(),
                lines.filter { it.name == "Feito" }.map { l -> Strip(l.points()[0], l.points()[1], l.s("meia_faixa").toDouble()) },
                lines.filter { it.name == "Falta" }.map { l -> l.points().zip(l.s("tipos").split(",")).map { (p, k) -> Waypoint(p, WaypointKind.valueOf(k)) } })
        }
    }
}

/** Grava num temporário e troca no fim: uma queda no meio não corrompe o que já existia. */
class SafeFile(private val file: File) {
    fun read(): ByteArray? = if (file.exists()) file.readBytes() else null
    fun write(bytes: ByteArray) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(file)) { file.delete(); check(tmp.renameTo(file)) { "Não foi possível gravar ${file.name}" } }
    }
}

/** Modelos de bússola que o usuário pode escolher. */
enum class DialStyle(val label: String) { RING("Anel limpo"), RADAR("Radar"), HORIZON("Horizonte"), OPEN("Aberta") }

/** Alcance do radar: o menor valor redondo que deixa a base dentro dele. */
fun radarRange(distanceM: Double) = listOf(25, 50, 100, 200, 300, 500, 1000, 2000, 5000).firstOrNull { distanceM <= it } ?: 10_000

/** Segundos como 2:05 ou 1:02:05. */
fun clock(s: Int) = if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)

/** Trajeto do voo em texto, um ponto por linha. Linha estragada é ignorada. */
fun encodeTrack(track: List<GeoPoint>) = track.joinToString("\n") { "${it.lat},${it.lon}" }.toByteArray()
fun decodeTrack(bytes: ByteArray): List<GeoPoint> = String(bytes).lines().mapNotNull { l ->
    val v = l.split(",").mapNotNull { it.toDoubleOrNull() }
    if (v.size == 2 && v[0] in -90.0..90.0 && v[1] in -180.0..180.0) GeoPoint(v[0], v[1]) else null
}

fun SurveyPlan.route(): List<GeoPoint> = blocks.flatMap { b -> b.waypoints.map { it.point } }
