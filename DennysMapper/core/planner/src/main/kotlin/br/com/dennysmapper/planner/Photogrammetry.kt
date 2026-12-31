package br.com.dennysmapper.planner

/**
 * Modo de foto de uma câmera. [sensorWidthMm]/[focalMm] vêm do fabricante ou do EXIF;
 * [approximate] indica valores derivados, que devem ser calibrados com uma foto real.
 */
data class CameraProfile(
    val id: String,
    val name: String,
    val sensorWidthMm: Double,
    val sensorHeightMm: Double,
    val focalMm: Double,
    val imageWidthPx: Int,
    val imageHeightPx: Int,
    val minIntervalS: Double,
    val approximate: Boolean,
) {
    init {
        require(sensorWidthMm > 0 && sensorHeightMm > 0 && focalMm > 0) { "Dimensões ópticas devem ser positivas" }
        require(imageWidthPx > 0 && imageHeightPx > 0) { "Resolução deve ser positiva" }
        require(minIntervalS > 0) { "Intervalo mínimo deve ser positivo" }
    }

    companion object {
        /**
         * Mini 3, foto temporizada 12 MP. Fabricante: 1/1,3", equivalente a 24 mm, intervalo
         * mínimo de 2 s em JPEG. Sensor (~9,6 x 7,2 mm) e focal (~6,7 mm) são derivados desses dados.
         */
        val MINI3_12MP = CameraProfile("mini3-12mp", "DJI Mini 3 · 12 MP JPEG", 9.6, 7.2, 6.72, 4000, 3000, 2.0, true)

        /** Mesmo modo em JPEG + RAW: o fabricante limita o intervalo a 5 s. */
        val MINI3_12MP_RAW = MINI3_12MP.copy(id = "mini3-12mp-raw", name = "DJI Mini 3 · 12 MP JPEG+RAW", minIntervalS = 5.0)

        /** Mini 4 Pro, 12 MP: mesmo formato de sensor e mesma lente equivalente, com imagem um pouco maior e mínimo de 2 s em JPEG. */
        val MINI4PRO_12MP = MINI3_12MP.copy(id = "mini4pro-12mp", name = "DJI Mini 4 Pro · 12 MP JPEG", imageWidthPx = 4032, imageHeightPx = 3024)
        /** Mini 3 Pro, 12 MP: mesmo sensor e lente equivalente do Mini 4 Pro. */
        val MINI3PRO_12MP = MINI4PRO_12MP.copy(id = "mini3pro-12mp", name = "DJI Mini 3 Pro · 12 MP JPEG")
        val MINI3PRO_12MP_RAW = MINI3PRO_12MP.copy(id = "mini3pro-12mp-raw", name = "DJI Mini 3 Pro · 12 MP JPEG+RAW", minIntervalS = 5.0)
        /** O fabricante não separa o intervalo do RAW; vale o do Mini 3, que é o mais lento. */
        val MINI4PRO_12MP_RAW = MINI4PRO_12MP.copy(id = "mini4pro-12mp-raw", name = "DJI Mini 4 Pro · 12 MP JPEG+RAW", minIntervalS = 5.0)
    }
}

data class PhotoGeometry(
    val gsdCm: Double,
    /** Lado largo da imagem, perpendicular ao voo. */
    val footprintAcrossM: Double,
    /** Lado curto da imagem, no sentido do voo. */
    val footprintAlongM: Double,
    val photoSpacingM: Double,
    val lineSpacingM: Double,
    /** Velocidade máxima que respeita o intervalo mínimo da câmera. */
    val maxSpeedMs: Double,
)

object Photogrammetry {
    /** Voo em altura constante sobre terreno plano, câmera a 90° para baixo e em paisagem. */
    fun compute(cam: CameraProfile, heightM: Double, frontalOverlap: Double, sideOverlap: Double): PhotoGeometry {
        require(heightM.isFinite() && heightM > 0) { "Altura deve ser positiva" }
        require(frontalOverlap in 0.0..0.95 && sideOverlap in 0.0..0.95) { "Sobreposição deve ficar entre 0% e 95%" }
        val across = heightM * cam.sensorWidthMm / cam.focalMm
        val along = heightM * cam.sensorHeightMm / cam.focalMm
        val photo = along * (1 - frontalOverlap)
        return PhotoGeometry(
            gsdCm = across / cam.imageWidthPx * 100,
            footprintAcrossM = across,
            footprintAlongM = along,
            photoSpacingM = photo,
            lineSpacingM = across * (1 - sideOverlap),
            maxSpeedMs = photo / cam.minIntervalS,
        )
    }

    /** Altura necessária para atingir um GSD. */
    fun heightForGsd(cam: CameraProfile, gsdCm: Double): Double {
        require(gsdCm > 0) { "GSD deve ser positivo" }
        return gsdCm / 100 * cam.imageWidthPx * cam.focalMm / cam.sensorWidthMm
    }
}
