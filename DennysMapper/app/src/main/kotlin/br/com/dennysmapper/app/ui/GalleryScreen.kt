package br.com.dennysmapper.app.ui

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import br.com.dennysmapper.app.AppViewModel
import br.com.dennysmapper.app.clock
import br.com.dennysmapper.drone.DroneGallery
import br.com.dennysmapper.drone.DroneState
import br.com.dennysmapper.drone.MediaItem
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

private enum class Filter(val label: String) { ALL("Tudo"), PHOTOS("Fotos"), VIDEOS("Vídeos") }

/** Fotos e vídeos do cartão do drone. Aberta, a câmera fica ocupada; ao sair, ela volta ao normal. */
@Composable
fun GalleryScreen(vm: AppViewModel, d: DroneState) {
    val gallery = vm.drone.gallery
    var items by remember { mutableStateOf<List<MediaItem>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf(Filter.ALL) }
    var open by remember { mutableStateOf<MediaItem?>(null) }
    val thumbs = remember { mutableStateMapOf<Int, Bitmap>() }
    // A câmera atende poucos pedidos de miniatura por vez.
    val line = remember { Semaphore(2) }

    DisposableEffect(gallery, d.cameraConnected) {
        if (gallery == null || !d.cameraConnected) { problem = "Conecte o controle e o drone para ver as fotos e os vídeos do cartão."; onDispose {} }
        else {
            problem = null
            gallery.open({ items = it }) { e -> if (e != null) { problem = "A galeria não abriu: $e"; vm.journal.add("Galeria", e) } }
            onDispose { gallery.close() }
        }
    }
    BackHandler(open != null) { open = null }

    val shown = items.orEmpty().filter { filter == Filter.ALL || it.video == (filter == Filter.VIDEOS) }
    val current = open
    if (current != null && gallery != null) return Viewer(vm, gallery, current, shown, { open = it }) { open = null }
    Column(Modifier.fillMaxSize().background(Night).padding(horizontal = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Filter.entries.forEach { f -> GlassButton(f.label + (items?.let { l -> " · ${l.count { f == Filter.ALL || it.video == (f == Filter.VIDEOS) }}" } ?: ""), active = f == filter) { filter = f } }
            Text("No cartão do drone", color = Soft, modifier = Modifier.padding(start = 6.dp))
        }
        val p = problem
        when {
            p != null -> Text(p, color = Amber, modifier = Modifier.padding(top = 12.dp))
            items == null -> Text("Lendo o cartão do drone…", color = Soft, modifier = Modifier.padding(top = 12.dp))
            shown.isEmpty() -> Text("Nada aqui ainda.", color = Soft, modifier = Modifier.padding(top = 12.dp))
            else -> LazyVerticalGrid(GridCells.Adaptive(132.dp), Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(shown, key = { it.id }) { m ->
                    LaunchedEffect(m.id) {
                        if (gallery != null && m.id !in thumbs) line.withPermit {
                            val b = withTimeoutOrNull(8_000) { suspendCancellableCoroutine<Bitmap?> { k -> gallery.thumbnail(m) { b -> if (k.isActive) k.resume(b as? Bitmap) } } }
                            if (b != null) thumbs[m.id] = b
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(99.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF222B30)).clickable { open = m }) {
                        thumbs[m.id]?.let { Image(it.asImageBitmap(), contentDescription = m.name, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                        Text(if (m.video) "▶ ${clock(m.seconds)}" else m.takenAt.take(5), color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                            modifier = Modifier.align(Alignment.BottomStart).background(Color(0x99000000)).padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Viewer(vm: AppViewModel, gallery: DroneGallery, m: MediaItem, list: List<MediaItem>, pick: (MediaItem) -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    var image by remember(m.id) { mutableStateOf<Bitmap?>(null) }
    var note by remember(m.id) { mutableStateOf(if (m.video) null else "Carregando…") }
    var progress by remember(m.id) { mutableStateOf<Int?>(null) }
    LaunchedEffect(m.id) { if (!m.video) gallery.preview(m) { b, e -> image = b as? Bitmap; note = if (b == null) "A foto não abriu: $e" else null } }
    DisposableEffect(m.id) { onDispose { gallery.stop(); if (progress != null) gallery.cancelDownload(m) } }
    val i = list.indexOfFirst { it.id == m.id }
    Row(Modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
            image?.let { Image(it.asImageBitmap(), contentDescription = m.name, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            if (m.video) VideoPane(gallery, m) { note = "O vídeo não abriu: $it" }
            note?.let { Text(it, color = Amber, modifier = Modifier.padding(20.dp)) }
        }
        Column(Modifier.width(210.dp).fillMaxHeight().background(Color(0xFF11181C)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Title(if (m.video) "Vídeo" else "Foto")
            Text("${m.takenAt}\n${num(m.bytes / 1_000_000.0)} MB" + if (m.video) " · ${clock(m.seconds)}" else "", color = Soft)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton("‹", Modifier.weight(1f), enabled = i > 0) { pick(list[i - 1]) }
                GlassButton("›", Modifier.weight(1f), enabled = i in 0 until list.lastIndex) { pick(list[i + 1]) }
            }
            GlassButton(progress?.let { "Baixando $it%" } ?: "Salvar no celular", Modifier.fillMaxWidth(), active = progress == null, enabled = progress == null) {
                progress = 0
                save(context, gallery, m, { progress = it }) { e -> progress = null; vm.say(e ?: "Salvo na galeria do celular, em SkyMap") }
            }
            GlassButton("Voltar à lista", Modifier.fillMaxWidth(), onClick = close)
        }
    }
}

@Composable
private fun VideoPane(gallery: DroneGallery, m: MediaItem, failed: (String) -> Unit) {
    val p by gallery.playback.collectAsState()
    var surface by remember { mutableStateOf<Triple<Surface, Int, Int>?>(null) }
    val target = surface
    fun start() { target?.let { (s, w, h) -> gallery.play(m, s, w, h) { e -> if (e != null) failed(e) } } }
    LaunchedEffect(target, m.id) { start() }
    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { context ->
            TextureView(context).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) { surface = Triple(Surface(texture), width, height) }
                    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
                    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean { gallery.stop(); surface?.first?.release(); surface = null; return true }
                }
            }
        }, modifier = Modifier.fillMaxSize())
        Row(Modifier.align(Alignment.BottomCenter).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassButton(if (p.playing) "Pausar" else if (p.paused) "Continuar" else "Tocar") { if (p.playing) gallery.pause(true) else if (p.paused) gallery.pause(false) else start() }
            Text("${clock(p.positionS)} / ${clock(m.seconds)}", color = Color.White, fontWeight = FontWeight.Bold)
        }
    }
}

/** Baixa o original para a galeria do celular. Um arquivo incompleto é apagado. */
private fun save(context: Context, gallery: DroneGallery, m: MediaItem, progress: (Int) -> Unit, done: (String?) -> Unit) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return done("Salvar no celular exige Android 10 ou mais novo")
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, m.name)
        put(MediaStore.MediaColumns.RELATIVE_PATH, (if (m.video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/SkyMap")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    try {
        val uri = resolver.insert(if (m.video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return done("O celular não aceitou o arquivo")
        val out = resolver.openOutputStream(uri) ?: return done("O celular não aceitou o arquivo")
        gallery.download(m, { out.write(it) }, progress) { e ->
            runCatching { out.close() }
            if (e == null) { resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null); done(null) }
            else { runCatching { resolver.delete(uri, null, null) }; done("O download falhou: $e") }
        }
    } catch (e: Exception) { done("O download falhou: ${e.message}") }
}
