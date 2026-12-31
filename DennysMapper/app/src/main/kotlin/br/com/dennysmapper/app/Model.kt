package br.com.dennysmapper.app

import br.com.dennysmapper.geo.GeoPoint
import br.com.dennysmapper.geo.GeoPolygon
import br.com.dennysmapper.gis.Feature
import br.com.dennysmapper.gis.Geometry
import br.com.dennysmapper.gis.Gis
import br.com.dennysmapper.gis.GisFormat
import br.com.dennysmapper.planner.Autonomy
import br.com.dennysmapper.planner.AutonomyInput
import br.com.dennysmapper.planner.CameraProfile
import br.com.dennysmapper.planner.SurveyParams
import br.com.dennysmapper.planner.SurveyPlan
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
) {
    private fun num(s: String, label: String) =
        s.trim().replace(',', '.').toDoubleOrNull() ?: throw IllegalArgumentException("Preencha o campo $label")

    fun toParams() = SurveyParams(
        camera = if (raw) CameraProfile.MINI3_12MP_RAW else CameraProfile.MINI3_12MP,
        heightM = num(height, "Altura"),
        speedMs = num(speed, "Velocidade"),
        frontalOverlap = num(frontal, "Frontal") / 100,
        sideOverlap = num(side, "Lateral") / 100,
        marginM = num(margin, "Margem"),
        azimuthDeg = if (azimuth.isBlank()) null else num(azimuth, "Direção"),
        reverse = reverse,
    )

    fun gimbalPitch() = num(gimbal, "Gimbal").also { require(it in -90.0..-20.0) { "O gimbal deve ficar entre -90° e -20°" } }

    fun autonomy(plan: SurveyPlan) = Autonomy.estimate(AutonomyInput(
        plan.estimatedTimeS, plan.photoCount, num(speed, "Velocidade"), num(batteryMin, "Autonomia"), num(reserve, "Reserva") / 100,
        num(ferry, "Deslocamento"), num(photoStop, "Parada por foto"), num(batteries, "Baterias").toInt(),
    ))
}

data class Mission(val id: String, val name: String, val createdAt: Long, val area: Area, val form: Form)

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

    fun encodeMissions(list: List<Mission>) = Gis.write(GisFormat.GEOJSON, list.map { m ->
        m.area.toFeature(with(m.form) {
            mapOf("missao_id" to m.id, "missao" to m.name, "criada" to m.createdAt, "altura" to height, "velocidade" to speed, "frontal" to frontal,
                "lateral" to side, "margem" to margin, "azimute" to azimuth, "raw" to raw, "inverter" to reverse,
                "gimbal" to gimbal, "autonomia" to batteryMin, "reserva" to reserve, "deslocamento" to ferry, "parada_foto" to photoStop, "baterias" to batteries)
        })
    }, "missoes").bytes

    fun decodeMissions(bytes: ByteArray) = Gis.read(GisFormat.GEOJSON, bytes.inputStream()).features.map { f ->
        fun s(k: String) = f.properties[k]?.toString().orEmpty()
        // Missões salvas por versões antigas não têm os campos novos.
        val d = Form()
        fun or(k: String, default: String) = s(k).ifEmpty { default }
        Mission(s("missao_id"), s("missao"), (f.properties["criada"] as? Long) ?: 0L, f.toArea(),
            Form(s("altura"), s("velocidade"), s("frontal"), s("lateral"), s("margem"), s("azimute"), f.properties["raw"] == true, f.properties["inverter"] == true,
                or("gimbal", d.gimbal), or("autonomia", d.batteryMin), or("reserva", d.reserve), or("deslocamento", d.ferry), or("parada_foto", d.photoStop), or("baterias", d.batteries)))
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

fun SurveyPlan.route(): List<GeoPoint> = blocks.flatMap { b -> b.waypoints.map { it.point } }
