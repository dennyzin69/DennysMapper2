package br.com.dennysmapper.drone.dji

import android.graphics.Bitmap
import android.view.Surface
import br.com.dennysmapper.drone.CommandResult
import br.com.dennysmapper.drone.DroneGallery
import br.com.dennysmapper.drone.MediaItem
import br.com.dennysmapper.drone.Playback
import dji.sdk.keyvalue.value.camera.MediaFileType
import dji.v5.common.callback.CommonCallbacks
import dji.v5.common.error.IDJIError
import dji.v5.manager.datacenter.MediaDataCenter
import dji.v5.manager.datacenter.camera.StreamInfo
import dji.v5.manager.datacenter.media.MediaFile
import dji.v5.manager.datacenter.media.MediaFileDownloadListener
import dji.v5.manager.datacenter.media.MediaFileListState
import dji.v5.manager.datacenter.media.MediaFileListStateListener
import dji.v5.manager.datacenter.media.PullMediaFileListParam
import dji.v5.manager.datacenter.media.VideoPlayState
import dji.v5.manager.datacenter.media.VideoPlayStateListener
import dji.v5.manager.interfaces.ICameraStreamManager
import dji.v5.manager.interfaces.IMediaManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/** Cartão do drone pelo gerenciador de mídia da DJI. */
internal object DjiGallery : DroneGallery {
    private val _playback = MutableStateFlow(Playback())
    override val playback = _playback.asStateFlow()
    private val files = ConcurrentHashMap<Int, MediaFile>()
    private var listener: MediaFileListStateListener? = null
    private val media get() = MediaDataCenter.getInstance().mediaManager

    private fun text(e: IDJIError?) = e?.let { listOfNotNull(it.description()?.takeIf { d -> d.isNotBlank() }, it.errorCode()).joinToString(" · ") } ?: "sem resposta da câmera"

    private fun simple(done: CommandResult, next: (() -> Unit)? = null) = object : CommonCallbacks.CompletionCallback {
        override fun onSuccess() { if (next == null) done(null) else next() }
        override fun onFailure(error: IDJIError) = done(text(error))
    }

    private val player = VideoPlayStateListener { status ->
        _playback.value = Playback(status.state == VideoPlayState.PLAYING, status.state == VideoPlayState.PAUSED, status.playingPosition.toInt().coerceAtLeast(0))
    }

    override fun open(items: (List<MediaItem>) -> Unit, done: CommandResult) = try {
        listener?.let { media.removeMediaFileListStateListener(it) }
        val l = MediaFileListStateListener { state -> if (state == MediaFileListState.UP_TO_DATE) items(list()) }
        listener = l
        media.enable(simple(done) {
            media.addMediaFileListStateListener(l)
            media.addVideoPlayStateListener(player)
            // -1 e -1: a partir do mais novo, todos.
            media.pullMediaFileListFromCamera(PullMediaFileListParam.Builder().mediaFileIndex(-1).count(-1).build(), simple(done) { items(list()); done(null) })
        })
    } catch (e: Throwable) { done(e.message ?: "A galeria não abriu") }

    private fun list(): List<MediaItem> {
        val found = media.mediaFileListData?.data.orEmpty()
        files.clear()
        return found.map { f ->
            files[f.fileIndex] = f
            val video = f.fileType == MediaFileType.MP4 || f.fileType == MediaFileType.MOV
            // A documentação diz segundos e o exemplo da DJI trata como milésimos.
            val long = f.duration ?: 0L
            val d = f.date
            val when_ = if (d == null) "" else "%02d/%02d/%04d %02d:%02d".format(d.day ?: 0, d.month ?: 0, d.year ?: 0, d.hour ?: 0, d.minute ?: 0)
            MediaItem(f.fileIndex, f.fileName.orEmpty(), video, f.fileSize, if (!video) 0 else (if (long >= 1000) long / 1000 else long).toInt(), when_)
        }.sortedByDescending { it.id }
    }

    override fun close() {
        runCatching {
            listener?.let { media.removeMediaFileListStateListener(it) }
            listener = null
            media.removeVideoPlayStateListener(player)
            media.disable(simple({}))
        }
        files.clear()
        _playback.value = Playback()
    }

    private fun image(got: (Any?, String?) -> Unit) = object : CommonCallbacks.CompletionCallbackWithParam<Bitmap> {
        override fun onSuccess(value: Bitmap?) = got(value, if (value == null) "a câmera não mandou a imagem" else null)
        override fun onFailure(error: IDJIError) = got(null, text(error))
    }

    override fun thumbnail(item: MediaItem, got: (Any?) -> Unit) {
        val f = files[item.id] ?: return got(null)
        try { f.thumbNail?.let { return got(it) }; f.pullThumbnailFromCamera(image { b, _ -> got(b) }) } catch (e: Throwable) { got(null) }
    }

    override fun preview(item: MediaItem, got: (Any?, String?) -> Unit) {
        val f = files[item.id] ?: return got(null, "o arquivo saiu da lista")
        try { f.pullPreviewFromCamera(image(got)) } catch (e: Throwable) { got(null, e.message) }
    }

    override fun download(item: MediaItem, write: (ByteArray) -> Unit, progress: (Int) -> Unit, done: CommandResult) {
        val f = files[item.id] ?: return done("O arquivo saiu da lista")
        var failed = false
        var last = -1
        try {
            f.pullOriginalMediaFileFromCamera(0L, object : MediaFileDownloadListener {
                override fun onStart() = Unit
                override fun onProgress(total: Long, current: Long) { val p = if (total > 0) (current * 100 / total).toInt() else 0; if (p != last) { last = p; progress(p) } }
                override fun onRealtimeDataUpdate(data: ByteArray, position: Long) {
                    if (failed) return
                    try { write(data) } catch (e: Exception) { failed = true; f.stopPullOriginalMediaFileFromCamera(simple({})); done("Não foi possível gravar no celular: ${e.message}") }
                }
                override fun onFinish() { if (!failed) done(null) }
                override fun onFailure(error: IDJIError?) { if (!failed) { failed = true; done(text(error)) } }
            })
        } catch (e: Throwable) { done(e.message ?: "O download falhou") }
    }

    override fun cancelDownload(item: MediaItem) { runCatching { files[item.id]?.stopPullOriginalMediaFileFromCamera(simple({})) } }

    override fun play(item: MediaItem, surface: Any, width: Int, height: Int, done: CommandResult) {
        val f = files[item.id] ?: return done("O arquivo saiu da lista")
        try {
            media.playVideoToSurface(f, surface as Surface, width, height, ICameraStreamManager.ScaleType.CENTER_INSIDE, object : IMediaManager.MediaFrameListener {
                override fun onReceiveStream(data: ByteArray?, offset: Int, length: Int, info: StreamInfo) = Unit
                override fun onError(error: IDJIError) = done(text(error))
            })
        } catch (e: Throwable) { done(e.message ?: "O vídeo não abriu") }
    }

    override fun pause(on: Boolean) { runCatching { if (on) media.pauseVideo(simple({})) else media.resumeVideo(simple({})) } }
    override fun stop() { runCatching { media.stopVideo(simple({})) }; _playback.value = Playback() }
}
