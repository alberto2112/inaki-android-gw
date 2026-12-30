package dev.inaki.app.playback

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** audio-autoplay S6: "Reproducción automática discreta" needs both conditions together. */
class DiscreetAutoPlayTest {
    private class Route(val headphones: Boolean, val ringerNormal: Boolean) : AudioRoute {
        override fun headphones() = headphones
        override fun ringerNormal() = ringerNormal
    }

    @Test
    fun `discreet, it sounds only with headphones and the ringer normal`() {
        assertTrue(mayAutoPlay(discreet = true, Route(headphones = true, ringerNormal = true)))
        assertFalse(mayAutoPlay(discreet = true, Route(headphones = false, ringerNormal = true)))
        assertFalse(mayAutoPlay(discreet = true, Route(headphones = true, ringerNormal = false)))
        assertFalse(mayAutoPlay(discreet = true, Route(headphones = false, ringerNormal = false)))
    }

    @Test
    fun `not discreet, it always sounds`() {
        assertTrue(mayAutoPlay(discreet = false, Route(headphones = false, ringerNormal = false)))
    }
}
