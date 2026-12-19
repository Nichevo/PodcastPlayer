package app.podcastplayer.pc.player

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import app.podcastplayer.core.export.ExportManifest
import app.podcastplayer.pc.AppFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.imageio.ImageIO

/** Podcast artwork, shrunk to 160 px once and kept on disk and in memory. */
object Artwork {
    private val memory = ConcurrentHashMap<String, ImageBitmap>()
    private val failed = ConcurrentHashMap.newKeySet<String>()

    /** [wide]: keep the picture's shape at 640 px wide (video thumbnails), instead of a 160 px square. */
    suspend fun load(url: String, wide: Boolean = false): ImageBitmap? = withContext(Dispatchers.IO) {
        val id = if (wide) "w:$url" else url
        memory[id]?.let { return@withContext it }
        if (id in failed) return@withContext null
        val file = File(AppFiles.art, ExportManifest.hash(url) + (if (wide) "-w.jpg" else ".png"))
        val bmp = runCatching {
            if (!file.exists()) {
                val src = ImageIO.read(Net.bytes(url, 20L * 1024 * 1024).inputStream()) ?: error("unreadable")
                val w = if (wide) minOf(640, src.width) else SIZE
                val h = if (wide) (src.height.toLong() * w / src.width).toInt().coerceAtLeast(1) else SIZE
                val out = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
                out.createGraphics().apply {
                    setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
                    drawImage(src, 0, 0, w, h, null)
                    dispose()
                }
                ImageIO.write(out, if (wide) "jpg" else "png", file)
            }
            org.jetbrains.skia.Image.makeFromEncoded(file.readBytes()).toComposeImageBitmap()
        }.getOrNull()
        if (bmp != null) memory[id] = bmp else failed += id
        bmp
    }

    private const val SIZE = 160
}

@Composable
fun ArtworkBox(url: String?, size: Dp, fallback: Color, modifier: Modifier = Modifier) {
    var img by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url) { img = url?.let { Artwork.load(it) } }
    val shape = RoundedCornerShape(size / 6)
    val i = img
    if (i != null) Image(i, null, modifier.size(size).clip(shape), contentScale = ContentScale.Crop)
    else Box(modifier.size(size).clip(shape).background(fallback))
}
