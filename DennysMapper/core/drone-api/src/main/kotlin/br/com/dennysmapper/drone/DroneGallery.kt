package br.com.dennysmapper.drone

import kotlinx.coroutines.flow.StateFlow

/** Foto ou vídeo guardado no cartão do drone. */
data class MediaItem(val id: Int, val name: String, val video: Boolean, val bytes: Long, val seconds: Int, val takenAt: String)

data class Playback(val playing: Boolean = false, val paused: Boolean = false, val positionS: Int = 0)

/**
 * Cartão do drone. Enquanto está aberto, a câmera não filma, não fotografa e não manda a imagem ao vivo:
 * quem abre precisa fechar.
 */
interface DroneGallery {
    val playback: StateFlow<Playback>
    /** [items] é chamado sempre que a lista fica pronta ou muda. */
    fun open(items: (List<MediaItem>) -> Unit, done: CommandResult)
    fun close()
    /** Imagens chegam como android.graphics.Bitmap; nulo se o drone não mandou. */
    fun thumbnail(item: MediaItem, got: (Any?) -> Unit)
    fun preview(item: MediaItem, got: (Any?, String?) -> Unit)
    fun download(item: MediaItem, write: (ByteArray) -> Unit, progress: (Int) -> Unit, done: CommandResult)
    fun cancelDownload(item: MediaItem)
    /** [surface] é um android.view.Surface. */
    fun play(item: MediaItem, surface: Any, width: Int, height: Int, done: CommandResult)
    fun pause(on: Boolean)
    fun stop()
}
