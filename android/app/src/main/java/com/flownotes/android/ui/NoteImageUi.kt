package com.flownotes.android.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.flownotes.android.NotesViewModel
import com.flownotes.android.R
import kotlinx.coroutines.CancellationException

@Composable
internal fun PhotoActions(onCamera: () -> Unit, onGallery: () -> Unit, enabled: Boolean) {
    IconButton(onClick = onCamera, enabled = enabled) {
        Icon(painterResource(R.drawable.ic_note_camera), stringResource(R.string.take_photo))
    }
    IconButton(onClick = onGallery, enabled = enabled) {
        Icon(painterResource(R.drawable.ic_note_gallery), stringResource(R.string.choose_image))
    }
}

private data class LoadedImage(val bitmap: ImageBitmap? = null, val failed: Boolean = false)

@Composable
private fun noteImage(model: NotesViewModel, id: String, full: Boolean, limit: Int = 2560): LoadedImage {
    val result by produceState(LoadedImage(), id, full, limit) {
        value = try {
            val bitmap = model.image(id, full, limit)
            LoadedImage(bitmap?.asImageBitmap(), bitmap == null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            LoadedImage(failed = true)
        }
    }
    return result
}

@Composable
internal fun NoteThumbnail(model: NotesViewModel, id: String, onOpen: () -> Unit, onMenu: () -> Unit) {
    val photo = noteImage(model, id, full = false)
    val label = stringResource(R.string.open_image)
    Box(
        Modifier.width(144.dp).aspectRatio(4f / 3).clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .combinedClickable(onClickLabel = label, onClick = onOpen, onLongClick = onMenu),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = photo.bitmap
        if (bitmap != null) Image(bitmap, label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(painterResource(R.drawable.ic_note_gallery),
            if (photo.failed) stringResource(R.string.image_open_error) else label)
    }
}

@Composable
internal fun ImageViewer(model: NotesViewModel, id: String, onClose: () -> Unit) {
    var scale by remember(id) { mutableFloatStateOf(1f) }
    var offset by remember(id) { mutableStateOf(Offset.Zero) }
    val photo = noteImage(model, id, full = true)
    val transform = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 4f)
        offset = if (scale == 1f) Offset.Zero else offset + pan
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            PageHeader(stringResource(R.string.photo), onClose)
            Box(
                Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(0.dp)).transformable(transform),
                contentAlignment = Alignment.Center,
            ) {
                val bitmap = photo.bitmap
                when {
                    bitmap != null -> Image(
                        bitmap, stringResource(R.string.photo),
                        Modifier.fillMaxSize().graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        },
                        contentScale = ContentScale.Fit,
                    )
                    photo.failed -> Text(stringResource(R.string.image_open_error), Modifier.padding(16.dp))
                    else -> CircularProgressIndicator()
                }
            }
        }
    }
}
