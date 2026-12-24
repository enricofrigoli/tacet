package app.tacet.chat.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.tacet.chat.R
import app.tacet.chat.provider.Picture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The images of a sent question. */
@Composable
fun SentPictures(pictures: List<Picture>, modifier: Modifier = Modifier) {
    FlowRow(modifier, Arrangement.spacedBy(6.dp, Alignment.End), Arrangement.spacedBy(6.dp)) {
        for (picture in pictures) Thumbnail(picture, if (pictures.size == 1) 180.dp else 100.dp)
    }
}

/** The images that go along with the next message. Each can still be removed. */
@Composable
fun DraftPictures(pictures: List<Picture>, onRemove: (Picture) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, top = 14.dp), Arrangement.spacedBy(8.dp)) {
        for (picture in pictures) Box {
            Thumbnail(picture, 72.dp)
            FilledIconButton(
                onClick = { onRemove(picture) },
                shapes = IconButtonDefaults.shapes(),
                modifier = Modifier.align(Alignment.TopEnd).offset(4.dp, (-4).dp).size(24.dp),
                colors = IconButtonDefaults.filledIconButtonColors(MaterialTheme.colorScheme.inverseSurface, MaterialTheme.colorScheme.inverseOnSurface),
            ) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.images_remove), Modifier.size(14.dp)) }
        }
    }
}

@Composable
private fun Thumbnail(picture: Picture, size: Dp) {
    var isOpen by remember { mutableStateOf(false) }
    Box(
        Modifier.size(size).clip(RoundedCornerShape(16.dp)).background(LocalChatColors.current.chip)
            .clickable(onClickLabel = stringResource(R.string.images_open)) { isOpen = true },
    ) {
        // Twice the size keeps the edges sharp after the square is cut out.
        val image by rememberImage(picture, shortEdge = 400)
        image?.let { Image(it, stringResource(R.string.chat_only_images), Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
    if (isOpen) WholePicture(picture, onDismiss = { isOpen = false })
}

/** For a PDF, where nothing can appear later. */
@Composable
fun PrintedPicture(picture: Picture) {
    val image = remember(picture) { BitmapFactory.decodeByteArray(picture.jpeg, 0, picture.jpeg.size)?.asImageBitmap() } ?: return
    Image(image, contentDescription = null, Modifier.keptWhole().heightIn(max = 260.dp))
}

/** As wide as the page. */
@Composable
fun WidePicture(picture: Picture) {
    val image by rememberImage(picture, shortEdge = 1_000)
    // The room is there before the image is, so that the list does not jump.
    val shape = remember(picture) {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(picture.jpeg, 0, picture.jpeg.size, size)
        size.outWidth.coerceAtLeast(1).toFloat() / size.outHeight.coerceAtLeast(1)
    }
    Box(Modifier.fillMaxWidth().aspectRatio(shape).clip(RoundedCornerShape(8.dp)).background(LocalChatColors.current.chip)) {
        image?.let { Image(it, stringResource(R.string.chat_only_images), Modifier.fillMaxSize()) }
    }
}

/** Fills the screen. Two fingers make the image larger, and a tap closes it. */
@Composable
private fun WholePicture(picture: Picture, onDismiss: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var shift by remember { mutableStateOf(Offset.Zero) }
    val gestures = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 6f)
        shift = if (scale == 1f) Offset.Zero else shift + pan
    }
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { detectTapGestures { onDismiss() } }.transformable(gestures),
            contentAlignment = Alignment.Center,
        ) {
            val image by rememberImage(picture, shortEdge = null)
            image?.let {
                Image(
                    it,
                    stringResource(R.string.chat_only_images),
                    Modifier.fillMaxSize().safeDrawingPadding().graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = shift.x
                        translationY = shift.y
                    },
                )
            }
        }
    }
}

/** Null until the image is ready. With [shortEdge], it is made smaller on the way, which saves memory. */
@Composable
private fun rememberImage(picture: Picture, shortEdge: Int?) = produceState<ImageBitmap?>(null, picture) {
    value = withContext(Dispatchers.Default) {
        val options = BitmapFactory.Options()
        if (shortEdge != null) {
            options.inJustDecodeBounds = true
            BitmapFactory.decodeByteArray(picture.jpeg, 0, picture.jpeg.size, options)
            options.inSampleSize = (minOf(options.outWidth, options.outHeight) / shortEdge).coerceAtLeast(1)
            options.inJustDecodeBounds = false
        }
        BitmapFactory.decodeByteArray(picture.jpeg, 0, picture.jpeg.size, options)?.asImageBitmap()
    }
}
