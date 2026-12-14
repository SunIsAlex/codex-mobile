package app.codexmobile.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.codexmobile.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

typealias CodexImageLoader = suspend (id: String) -> Bitmap?

data class CodexImageItem(val id: String, val name: String? = null)

private sealed interface LoadedImage {
    data object Loading : LoadedImage
    data object Failed : LoadedImage
    data class Ready(val bitmap: ImageBitmap) : LoadedImage
}

@Composable
private fun CodexImage(
    key: Any,
    load: suspend () -> Bitmap?,
    contentScale: ContentScale,
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    val state by produceState<LoadedImage>(LoadedImage.Loading, key) {
        val bmp = load()
        value = if (bmp != null) {
            withContext(Dispatchers.Default) { LoadedImage.Ready(bmp.asImageBitmap()) }
        } else {
            LoadedImage.Failed
        }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        when (val s = state) {
            LoadedImage.Loading -> CircularProgressIndicator(Modifier.size(16.dp), color = C.Muted, strokeWidth = 2.dp)
            LoadedImage.Failed -> CodexIcon(R.drawable.ic_image, C.Faint, 20.dp, "Image unavailable")
            is LoadedImage.Ready -> Image(s.bitmap, contentDescription, Modifier.fillMaxSize(), contentScale = contentScale)
        }
    }
}

@Composable
fun AttachmentImageRow(
    images: List<CodexImageItem>,
    load: CodexImageLoader,
    onOpen: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (images.isEmpty()) return
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        images.forEachIndexed { idx, img ->
            CodexImage(
                key = img.id,
                load = { load(img.id) },
                contentScale = ContentScale.Crop,
                contentDescription = img.name ?: "Image ${idx + 1}",
                modifier = Modifier
                    .size(112.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(C.Code)
                    .border(1.dp, C.Border, RoundedCornerShape(10.dp))
                    .clickable(role = Role.Image) { onOpen(idx) },
            )
        }
    }
}

@Composable
fun ImageViewer(
    images: List<CodexImageItem>,
    start: Int,
    load: CodexImageLoader,
    onClose: () -> Unit,
) {
    if (images.isEmpty()) return
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val pager = rememberPagerState(initialPage = start.coerceIn(0, images.lastIndex)) { images.size }
        var zoomed by remember { mutableStateOf(false) }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(pager, userScrollEnabled = !zoomed, modifier = Modifier.fillMaxSize()) { page ->
                ZoomableImage(
                    key = images[page].id,
                    load = { load(images[page].id) },
                    onZoomed = { if (page == pager.currentPage) zoomed = it },
                )
            }
            ImageViewerTopBar(
                countLabel = if (images.size > 1) "${pager.currentPage + 1} of ${images.size}" else null,
                name = images.getOrNull(pager.currentPage)?.name,
                onClose = onClose,
            )
        }
    }
}

@Composable
fun BitmapImageViewer(
    bitmap: Bitmap,
    name: String? = null,
    onClose: () -> Unit,
) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            ZoomableImage(key = bitmap, load = { bitmap }, onZoomed = {})
            ImageViewerTopBar(countLabel = null, name = name, onClose = onClose)
        }
    }
}

@Composable
fun ByteArrayImageViewer(
    bytes: ByteArray,
    name: String? = null,
    onClose: () -> Unit,
) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            ZoomableImage(
                key = bytes,
                load = { withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) } },
                onZoomed = {},
            )
            ImageViewerTopBar(countLabel = null, name = name, onClose = onClose)
        }
    }
}

@Composable
private fun ImageViewerTopBar(
    countLabel: String?,
    name: String?,
    onClose: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().safeDrawingPadding().padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBtn(R.drawable.ic_x, "Close", onClose, tint = Color.White)
        Column(Modifier.weight(1f)) {
            if (!countLabel.isNullOrBlank()) {
                Text(countLabel, color = Color.White, fontSize = 14.sp)
            }
            if (!name.isNullOrBlank()) {
                Text(name, color = Color.LightGray, fontSize = 12.sp, fontFamily = Mono, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun ZoomableImage(
    key: Any,
    load: suspend () -> Bitmap?,
    onZoomed: (Boolean) -> Unit,
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    fun updateTransform(newScale: Float, newOffset: Offset) {
        scale = newScale.coerceIn(1f, 6f)
        val maxX = size.width * (scale - 1) / 2
        val maxY = size.height * (scale - 1) / 2
        offset = Offset(newOffset.x.coerceIn(-maxX, maxX), newOffset.y.coerceIn(-maxY, maxY))
        onZoomed(scale > 1f)
    }
    CodexImage(
        key = key,
        load = load,
        contentScale = ContentScale.Fit,
        contentDescription = "Full screen image",
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { size = it }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = {
                    if (scale > 1f) updateTransform(1f, Offset.Zero) else updateTransform(2.5f, Offset.Zero)
                })
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.size > 1 || scale > 1f) {
                            updateTransform(scale * event.calculateZoom(), offset + event.calculatePan())
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
    )
}
