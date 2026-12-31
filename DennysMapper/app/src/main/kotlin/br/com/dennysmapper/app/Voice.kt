package br.com.dennysmapper.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import java.util.Locale
import kotlin.math.exp
import kotlin.random.Random

/** Fala em português com a voz instalada no celular, sem internet, e faz o som de foto. */
class Voice(context: Context, private val problem: (String) -> Unit) {
    private var ready = false
    /** Dois estalos curtos, como um obturador. Gerado aqui para o volume poder ser ajustado. */
    private val click: AudioTrack? = runCatching {
        val rate = 22_050
        val noise = Random(1)
        val data = ShortArray(rate / 8) { i ->
            fun snap(at: Double): Double { val t = i.toDouble() / rate - at; return if (t < 0) 0.0 else exp(-t * 260) * noise.nextDouble(-1.0, 1.0) }
            ((snap(0.0) + 0.8 * snap(0.055)).coerceIn(-1.0, 1.0) * 30_000).toInt().toShort()
        }
        AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(data.size * 2).build().also { it.write(data, 0, data.size) }
    }.getOrNull()
    private var tts: TextToSpeech? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            val t = tts
            if (status != TextToSpeech.SUCCESS || t == null) return@TextToSpeech
            val r = t.setLanguage(Locale.forLanguageTag("pt-BR"))
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) problem("O celular não tem voz em português. Instale em Configurações > Conversão de texto em voz.")
            else {
                t.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                ready = true
            }
        }
    }

    private var urgentAt = 0L

    /** [urgent] interrompe avisos comuns, mas nunca corta outro aviso urgente recente. */
    @Synchronized
    fun speak(text: String, urgent: Boolean, volume: Int) {
        if (!ready || volume <= 0) return
        val now = SystemClock.elapsedRealtime()
        val cut = urgent && now - urgentAt > 5000
        if (urgent) urgentAt = now
        tts?.speak(text, if (cut) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume.coerceAtMost(100) / 100f) }, text)
    }
    @Synchronized
    fun shutter(volume: Int) {
        val t = click ?: return
        if (volume <= 0) return
        runCatching { t.stop(); t.reloadStaticData(); t.setVolume(volume.coerceAtMost(100) / 100f); t.play() }
    }
    fun close() { tts?.shutdown(); tts = null; ready = false; click?.release() }
}
