package io.github.isatten.doorbellus.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.video.VideoInfo

/** `RTSP · H.264 · 352×288 · image in 0.9 s`, small and quiet: tenths of a second are enough. */
@Composable
fun VideoInfoText(info: VideoInfo, modifier: Modifier = Modifier) {
    val parts = listOfNotNull(
        info.source.label,
        info.codec,
        if (info.width > 0 && info.height > 0) "${info.width}×${info.height}" else null,
        stringResource(R.string.first_image_ms, info.firstImageMs / 1000.0),
    )
    Text(
        parts.joinToString(" · "),
        color = Color.White.copy(alpha = 0.75f),
        style = MaterialTheme.typography.labelSmall,
        modifier = modifier,
    )
}

/** The soft box under the video that says what it is, on the call screen and in Watch live. */
@Composable
fun VideoBadge(content: @Composable () -> Unit) {
    Surface(
        color = Color.White.copy(alpha = 0.12f),
        contentColor = Color.White,
        shape = MaterialTheme.shapes.small,
    ) {
        Column(
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) { content() }
    }
}
