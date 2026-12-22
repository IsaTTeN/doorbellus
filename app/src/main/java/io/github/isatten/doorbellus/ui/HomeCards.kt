package io.github.isatten.doorbellus.ui

import android.graphics.BitmapFactory
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.HomePicture
import io.github.isatten.doorbellus.data.homePhotoFile
import io.github.isatten.doorbellus.data.lastStillFile
import io.github.isatten.doorbellus.history.cameraStills
import io.github.isatten.doorbellus.history.snapshotUrl
import io.github.isatten.doorbellus.video.rtspAnswers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** The connection LED's colours: green connected, red not. */
private val LED_ON = Color(0xFF2ECC71)
private val LED_OFF = Color(0xFFE53935)

/**
 * A small LED that breathes: it fades in and out slowly, like a status light, with a soft
 * glow around it. Green when [connected], red otherwise.
 */
@Composable
fun StatusLed(connected: Boolean, modifier: Modifier = Modifier) {
    val color = if (connected) LED_ON else LED_OFF
    val level by rememberInfiniteTransition(label = "led").animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(1400, easing = FastOutSlowInEasing),
            RepeatMode.Reverse,
        ),
        label = "level",
    )
    Canvas(modifier.size(18.dp)) {
        val r = size.minDimension / 2
        drawCircle(
            Brush.radialGradient(
                listOf(color.copy(alpha = 0.55f * level), Color.Transparent),
                center,
                r,
            ),
            radius = r,
        )
        drawCircle(color.copy(alpha = 0.35f + 0.65f * level), radius = r * 0.42f)
        // A highlight, as on a real LED's dome.
        drawCircle(
            Color.White.copy(alpha = 0.35f * level),
            radius = r * 0.13f,
            center = center + Offset(-r * 0.12f, -r * 0.12f),
        )
    }
}

/**
 * The doorbells to watch live, each as a picture with its name on it: one fills the width,
 * two side by side, more scroll sideways. Never taller than the room given (the phone in
 * landscape): then narrower, centred.
 */
@Composable
fun LiveCards(
    doorbells: List<Doorbell>,
    photoVersion: Int,
    cameraLed: Boolean,
    onWatch: (doorbellId: String) -> Unit,
) {
    if (doorbells.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val tallest = if (constraints.hasBoundedHeight) maxHeight else Dp.Infinity
        if (doorbells.size == 1) {
            val doorbell = doorbells.single()
            val width = minOf(maxWidth, tallest * 16f / 9)
            LiveCard(
                doorbell,
                photoVersion,
                cameraLed,
                Modifier.width(width).aspectRatio(16f / 9),
            ) {
                onWatch(doorbell.id)
            }
        } else {
            val gap = 12.dp
            val width = minOf((maxWidth - gap) / 2, tallest * 4f / 3)
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
            ) {
                // Taller than the camera's 16:9 when half as wide, so the name leaves room for the picture.
                items(doorbells, key = { it.id }) { d ->
                    LiveCard(
                        d,
                        photoVersion,
                        cameraLed,
                        Modifier.width(width).aspectRatio(4f / 3),
                    ) {
                        onWatch(d.id)
                    }
                }
            }
        }
    }
}

/** What a card shows: nothing yet, a picture, or black when the camera could not be reached. */
private sealed interface Still {
    data object Loading : Still
    data object Failed : Still
    data class Shown(val image: ImageBitmap) : Still
}

@Composable
private fun LiveCard(
    doorbell: Doorbell,
    photoVersion: Int,
    cameraLed: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val enabled = doorbell.isCameraComplete
    val still = when (doorbell.homePicture) {
        HomePicture.CAMERA -> cameraStill(doorbell)
        HomePicture.PHOTO -> ownPhoto(doorbell.id, photoVersion)
    }
    Box(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (still is Still.Failed) {
                    Color.Black
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
            )
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Crossfade(still, label = "still") { s ->
            when (s) {
                is Still.Shown -> Image(
                    s.image,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Still.Failed -> Box(Modifier.fillMaxSize().background(Color.Black))
                Still.Loading -> Box(
                    Modifier.fillMaxSize().padding(bottom = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_videocam),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        // Whether the camera answers, top left: it may be down while its last picture still shows.
        if (enabled && cameraLed) {
            cameraUp(doorbell)?.let { up ->
                StatusLed(up, Modifier.align(Alignment.TopStart).padding(8.dp))
            }
        }
        // The name on the picture, readable on any image thanks to a dark fade at the bottom.
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f)),
                    ),
                )
                .padding(start = 10.dp, end = 10.dp, top = 14.dp, bottom = 6.dp),
        ) {
            Text(
                doorbell.name.ifBlank { stringResource(R.string.default_doorbell_name) },
                color = Color.White,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(R.drawable.ic_videocam),
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    stringResource(if (enabled) R.string.watch_live else R.string.camera_not_set),
                    color = Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        }
    }
}

/**
 * A still from [doorbell]'s camera, taken again every minute while the app is on screen
 * ([cameraStills]). Until the first one arrives, the last one taken shows: kept in memory while the
 * app runs, and in a file for the next start, so coming back to the home screen shows no
 * empty card.
 */
@Composable
private fun cameraStill(doorbell: Doorbell): Still {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val still by produceState(
        lastStills[doorbell.id]?.let(Still::Shown) ?: Still.Loading,
        doorbell,
    ) {
        // No camera, or no still address (a custom camera without one): the placeholder, not black.
        if (!doorbell.isCameraComplete || doorbell.snapshotUrl() == null) return@produceState
        val file = lastStillFile(context, doorbell.id)
        if (value is Still.Loading) {
            withContext(Dispatchers.IO) {
                file.takeIf(File::exists)?.readBytes()
            }?.let { decode(it) }?.let {
                value = Still.Shown(it)
            }
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            cameraStills(doorbell).collect { jpeg ->
                val image = jpeg?.let { decode(it) }
                if (image != null) {
                    lastStills[doorbell.id] = image
                    withContext(Dispatchers.IO) { runCatching { writeAtomically(file, jpeg) } }
                }
                value = image?.let(Still::Shown) ?: Still.Failed
            }
        }
    }
    return still
}

/**
 * Whether [doorbell]'s camera answers an RTSP DESCRIBE, asked every 10 seconds while the
 * app is on screen ([rtspAnswers]); null until the first answer.
 */
@Composable
private fun cameraUp(doorbell: Doorbell): Boolean? {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val up by produceState(lastProbes[doorbell.id], doorbell) {
        val url = doorbell.rtspUrl()
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            rtspAnswers(url).collect { answer ->
                lastProbes[doorbell.id] = answer
                value = answer
            }
        }
    }
    return up
}

/** The last still and camera state of each doorbell, kept while the app runs. */
private val lastStills = ConcurrentHashMap<String, ImageBitmap>()
private val lastProbes = ConcurrentHashMap<String, Boolean>()

private fun writeAtomically(file: File, bytes: ByteArray) {
    file.parentFile?.mkdirs()
    val tmp = File(file.path + ".tmp")
    tmp.writeBytes(bytes)
    check(tmp.renameTo(file))
}

/** The photo the user chose for [doorbellId]; [version] changes when a new one is picked. */
@Composable
private fun ownPhoto(doorbellId: String, version: Int): Still {
    val context = LocalContext.current
    val still by produceState<Still>(Still.Loading, doorbellId, version) {
        value = withContext(Dispatchers.IO) {
            val file = homePhotoFile(context, doorbellId)
            if (file.exists()) BitmapFactory.decodeFile(file.path)?.asImageBitmap() else null
        }?.let(Still::Shown) ?: Still.Loading
    }
    return still
}

/** A JPEG at half size: a card is at most the screen's width. */
private suspend fun decode(jpeg: ByteArray): ImageBitmap? = withContext(Dispatchers.Default) {
    BitmapFactory.decodeByteArray(
        jpeg,
        0,
        jpeg.size,
        BitmapFactory.Options().apply { inSampleSize = 2 },
    )?.asImageBitmap()
}
