package com.example.ui.components

import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * In-memory process flag ensuring the animated video splash plays ONLY once per cold start
 * (never repeating on configuration changes, rotation, or returning from background).
 */
object SplashSessionState {
    const val MAX_SPLASH_DURATION_MS: Long = 5_000L
    const val EXIT_ANIMATION_DURATION_MS: Int = 450
    const val EXIT_TARGET_SCALE: Float = 1.08f
    const val DEFAULT_VIDEO_ASPECT_WIDTH: Float = 9f
    const val DEFAULT_VIDEO_ASPECT_HEIGHT: Float = 16f

    @Volatile
    var hasPlayed: Boolean = false

    fun shouldShow(): Boolean = !hasPlayed

    fun markPlayed() {
        hasPlayed = true
    }

    internal fun resetForTesting() {
        hasPlayed = false
    }
}

/**
 * Computes `(scaleX, scaleY)` for [TextureView.setTransform] so a video of `[videoWidth] x [videoHeight]`
 * renders in center-crop mode inside `[viewWidth] x [viewHeight]` without distorting aspect ratio.
 */
internal fun computeCenterCropScale(
    viewWidth: Float,
    viewHeight: Float,
    videoWidth: Float,
    videoHeight: Float
): Pair<Float, Float> {
    if (viewWidth <= 0f || viewHeight <= 0f || videoWidth <= 0f || videoHeight <= 0f) {
        return 1f to 1f
    }
    val viewAspect = viewWidth / viewHeight
    val videoAspect = videoWidth / videoHeight
    return if (videoAspect > viewAspect) {
        (videoAspect / viewAspect) to 1f
    } else {
        1f to (viewAspect / videoAspect)
    }
}

private val SplashEspressoBackground = Color(0xFF1E1612)

/**
 * Full-screen animated video splash overlay mounted above the main app content in [com.example.MainActivity].
 *
 * Uses [TextureView] + [MediaPlayer] (muted, zero audio focus) so Compose `alpha` and `scale` exit
 * animations compose smoothly without black SurfaceView glitches.
 */
@Composable
fun ZorakSplashOverlay(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val latestOnFinished by rememberUpdatedState(onFinished)

    var isExiting by remember { mutableStateOf(false) }
    val alphaAnim = remember { Animatable(1f) }
    val scaleAnim = remember { Animatable(1f) }

    val playerHolder = remember {
        object {
            var mediaPlayer: MediaPlayer? = null
            var surface: Surface? = null
            var videoWidth: Float = SplashSessionState.DEFAULT_VIDEO_ASPECT_WIDTH
            var videoHeight: Float = SplashSessionState.DEFAULT_VIDEO_ASPECT_HEIGHT

            fun release() {
                val mp = mediaPlayer
                mediaPlayer = null
                if (mp != null) {
                    runCatching {
                        if (mp.isPlaying) mp.stop()
                    }
                    runCatching { mp.reset() }
                    runCatching { mp.release() }
                }
                val s = surface
                surface = null
                runCatching { s?.release() }
            }
        }
    }

    fun triggerExit() {
        if (!isExiting) {
            isExiting = true
        }
    }

    // Hard 5,000ms timeout guard
    LaunchedEffect(Unit) {
        delay(SplashSessionState.MAX_SPLASH_DURATION_MS)
        triggerExit()
    }

    // Simultaneous 450ms alpha (1f -> 0f) and scale (1f -> 1.08f) exit animation
    LaunchedEffect(isExiting) {
        if (!isExiting) return@LaunchedEffect
        val animSpec = tween<Float>(
            durationMillis = SplashSessionState.EXIT_ANIMATION_DURATION_MS,
            easing = FastOutSlowInEasing
        )
        coroutineScope {
            launch { alphaAnim.animateTo(0f, animationSpec = animSpec) }
            launch { scaleAnim.animateTo(SplashSessionState.EXIT_TARGET_SCALE, animationSpec = animSpec) }
        }
        playerHolder.release()
        SplashSessionState.markPlayed()
        latestOnFinished()
    }

    DisposableEffect(Unit) {
        onDispose {
            playerHolder.release()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = alphaAnim.value
                scaleX = scaleAnim.value
                scaleY = scaleAnim.value
            }
            .background(SplashEspressoBackground)
            .pointerInput(Unit) {
                detectTapGestures(onTap = { triggerExit() })
            }
            .testTag("zorak_splash_overlay")
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                TextureView(ctx).apply {
                    isOpaque = false

                    fun applyCenterCrop(viewW: Int, viewH: Int) {
                        val (sx, sy) = computeCenterCropScale(
                            viewWidth = viewW.toFloat(),
                            viewHeight = viewH.toFloat(),
                            videoWidth = playerHolder.videoWidth,
                            videoHeight = playerHolder.videoHeight
                        )
                        val matrix = Matrix().apply {
                            setScale(sx, sy, viewW / 2f, viewH / 2f)
                        }
                        setTransform(matrix)
                    }

                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(
                            surfaceTexture: SurfaceTexture,
                            width: Int,
                            height: Int
                        ) {
                            applyCenterCrop(width, height)
                            playerHolder.release()
                            val surface = Surface(surfaceTexture)
                            playerHolder.surface = surface

                            val mp = MediaPlayer()
                            playerHolder.mediaPlayer = mp
                            try {
                                mp.setSurface(surface)
                                mp.isLooping = false
                                mp.setVolume(0f, 0f)
                                mp.setOnVideoSizeChangedListener { _, vidW, vidH ->
                                    if (vidW > 0 && vidH > 0) {
                                        playerHolder.videoWidth = vidW.toFloat()
                                        playerHolder.videoHeight = vidH.toFloat()
                                        applyCenterCrop(this@apply.width, this@apply.height)
                                    }
                                }
                                mp.setOnPreparedListener { prepared ->
                                    prepared.setVolume(0f, 0f)
                                    applyCenterCrop(this@apply.width, this@apply.height)
                                    prepared.start()
                                }
                                mp.setOnCompletionListener {
                                    triggerExit()
                                }
                                mp.setOnErrorListener { _, _, _ ->
                                    playerHolder.release()
                                    triggerExit()
                                    true
                                }

                                ctx.resources.openRawResourceFd(R.raw.splash_zorak).use { afd ->
                                    mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                                }
                                mp.prepareAsync()
                            } catch (_: Exception) {
                                playerHolder.release()
                                triggerExit()
                            }
                        }

                        override fun onSurfaceTextureSizeChanged(
                            surfaceTexture: SurfaceTexture,
                            width: Int,
                            height: Int
                        ) {
                            applyCenterCrop(width, height)
                        }

                        override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                            playerHolder.release()
                            return true
                        }

                        override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) = Unit
                    }
                }
            }
        )
    }
}
