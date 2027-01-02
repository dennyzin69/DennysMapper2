package br.com.dennys.live

import java.io.ByteArrayOutputStream

/** Empacota vídeo H.264 e som AAC como o RTMP pede. */
object Flv {
    /** Separa as unidades de um quadro no formato do codificador do Android (00 00 01 ou 00 00 00 01 entre elas). */
    fun units(data: ByteArray): List<ByteArray> {
        val starts = ArrayList<IntArray>() // início do marcador e início do conteúdo
        var i = 0
        while (i + 2 < data.size) {
            if (data[i].toInt() == 0 && data[i + 1].toInt() == 0 && data[i + 2].toInt() == 1) {
                starts += intArrayOf(if (i > 0 && data[i - 1].toInt() == 0) i - 1 else i, i + 3)
                i += 3
            } else i++
        }
        return starts.indices.map { k -> data.copyOfRange(starts[k][1], if (k + 1 < starts.size) starts[k + 1][0] else data.size) }.filter { it.isNotEmpty() }
    }

    fun type(unit: ByteArray) = unit[0].toInt() and 0x1F

    private fun ByteArrayOutputStream.be(v: Int, bytes: Int) { for (k in bytes - 1 downTo 0) write(v ushr (8 * k)) }

    /** Cabeçalho do vídeo, com os dados que o aparelho de quem assiste usa para abrir a imagem. */
    fun videoHeader(sps: ByteArray, pps: ByteArray): ByteArray {
        require(sps.size >= 4 && pps.isNotEmpty()) { "Cabeçalho de vídeo incompleto" }
        val o = ByteArrayOutputStream()
        o.write(0x17); o.write(0); o.be(0, 3)
        o.write(1); o.write(sps, 1, 3); o.write(0xFF)
        o.write(0xE1); o.be(sps.size, 2); o.write(sps)
        o.write(1); o.be(pps.size, 2); o.write(pps)
        return o.toByteArray()
    }

    /** Um quadro. SPS, PPS e delimitadores ficam de fora: já foram no cabeçalho. Devolve null se não sobrar imagem. */
    fun video(frame: ByteArray, key: Boolean): ByteArray? {
        val o = ByteArrayOutputStream(frame.size + 32)
        o.write(if (key) 0x17 else 0x27); o.write(1); o.be(0, 3)
        val body = units(frame).filter { type(it) !in 7..9 }
        if (body.isEmpty()) return null
        body.forEach { o.be(it.size, 4); o.write(it) }
        return o.toByteArray()
    }

    private val RATES = listOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000)

    /** Cabeçalho do som AAC-LC. */
    fun audioHeader(sampleRate: Int, channels: Int): ByteArray {
        val i = RATES.indexOf(sampleRate)
        require(i >= 0 && channels in 1..2) { "Som não suportado" }
        val config = (2 shl 11) or (i shl 7) or (channels shl 3)
        return byteArrayOf(0xAF.toByte(), 0, (config ushr 8).toByte(), config.toByte())
    }

    fun audio(frame: ByteArray): ByteArray = byteArrayOf(0xAF.toByte(), 1) + frame
}
