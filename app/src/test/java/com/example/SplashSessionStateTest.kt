package com.example

import com.example.ui.components.SplashSessionState
import com.example.ui.components.computeCenterCropScale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SplashSessionStateTest {

    @Before
    fun setUp() {
        SplashSessionState.resetForTesting()
    }

    @After
    fun tearDown() {
        SplashSessionState.resetForTesting()
    }

    @Test
    fun splashPlaysOnlyOncePerProcessColdStart() {
        assertFalse(SplashSessionState.hasPlayed)
        assertTrue(SplashSessionState.shouldShow())

        SplashSessionState.markPlayed()

        assertTrue(SplashSessionState.hasPlayed)
        assertFalse(SplashSessionState.shouldShow())
    }

    @Test
    fun splashConstantsMatchHardTimeoutAndExitAnimationSpec() {
        assertEquals(5_000L, SplashSessionState.MAX_SPLASH_DURATION_MS)
        assertEquals(450, SplashSessionState.EXIT_ANIMATION_DURATION_MS)
        assertEquals(1.08f, SplashSessionState.EXIT_TARGET_SCALE, 0.0001f)
    }

    @Test
    fun centerCropScalePreserves9By16AspectRatioWithoutDistortion() {
        // Tall 9:20 phone screen with 9:16 video -> scales X > 1f and keeps Y = 1f
        val (tallSx, tallSy) = computeCenterCropScale(
            viewWidth = 1080f,
            viewHeight = 2400f,
            videoWidth = 1080f,
            videoHeight = 1920f
        )
        assertEquals(1.25f, tallSx, 0.001f)
        assertEquals(1f, tallSy, 0.001f)

        // Wider 16:10 tablet screen with 9:16 video -> keeps X = 1f and scales Y > 1f
        val (wideSx, wideSy) = computeCenterCropScale(
            viewWidth = 1600f,
            viewHeight = 1000f,
            videoWidth = 1080f,
            videoHeight = 1920f
        )
        assertEquals(1f, wideSx, 0.001f)
        assertTrue("Expected vertical scale > 1f on wide screen, got $wideSy", wideSy > 2.5f)
    }
}
