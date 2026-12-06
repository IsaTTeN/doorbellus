package io.github.isatten.doorbellus.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.video.RtspStatus
import io.github.isatten.doorbellus.video.CAMERA_ASPECT
import io.github.isatten.doorbellus.video.RtspVideo

@Composable
fun LiveScreen(config: DoorbellConfig, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    var status by remember { mutableStateOf<RtspStatus>(RtspStatus.Connecting) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        RtspVideo(
            url = config.rtspUrl(),
            listen = config.listen,
            onStatus = { status = it },
            modifier = Modifier.align(Alignment.Center).fillMaxWidth().aspectRatio(CAMERA_ASPECT),
        )
        val text = when (val s = status) {
            RtspStatus.Connecting -> stringResource(R.string.connecting)
            is RtspStatus.Playing -> stringResource(R.string.first_frame_ms, s.startupMs)
            is RtspStatus.Error -> stringResource(R.string.video_error, s.message)
        }
        Surface(
            color = Color.Black.copy(alpha = 0.6f),
            contentColor = Color.White,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.align(Alignment.BottomCenter).padding(32.dp),
        ) {
            Text(text, Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
        }
    }
}
