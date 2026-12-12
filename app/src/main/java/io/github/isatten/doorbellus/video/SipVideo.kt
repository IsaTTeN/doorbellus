package io.github.isatten.doorbellus.video

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Surface for the SIP video, drawn by PJSIP's OpenGL renderer. A TextureView (not a
 * SurfaceView) so it stacks like a normal view: the RTSP player, a SurfaceView placed
 * after it, covers it until the first SIP picture arrives.
 *
 * PJSIP stretches the picture to the view, so give this the video's aspect ratio.
 */
@Composable
fun SipVideo(
    onSurface: (surface: Surface?, onDetached: () -> Unit) -> Unit,
    onFirstFrame: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            TextureView(context).apply {
                var drawn = false
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(
                        st: SurfaceTexture,
                        width: Int,
                        height: Int,
                    ) {
                        onSurface(Surface(st)) {}
                    }

                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                        // Release only once PJSIP has stopped drawing into it.
                        onSurface(null) { st.release() }
                        return false
                    }

                    override fun onSurfaceTextureSizeChanged(
                        st: SurfaceTexture,
                        width: Int,
                        height: Int,
                    ) = Unit
                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                        if (!drawn) {
                            drawn = true
                            onFirstFrame()
                        }
                    }
                }
            }
        },
    )
}
