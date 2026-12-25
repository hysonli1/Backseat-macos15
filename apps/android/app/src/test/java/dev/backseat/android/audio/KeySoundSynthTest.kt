package dev.backseat.android.audio

import dev.backseat.android.data.SoundFeedbackMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

class KeySoundSynthTest {

    @Test
    fun soundFeedbackModeActivationMatchesVibratorState() {
        assertTrue(SoundFeedbackMode.AUTO.isActive(hasVibrator = false))
        assertFalse(SoundFeedbackMode.AUTO.isActive(hasVibrator = true))

        assertTrue(SoundFeedbackMode.ON.isActive(hasVibrator = false))
        assertTrue(SoundFeedbackMode.ON.isActive(hasVibrator = true))

        assertFalse(SoundFeedbackMode.OFF.isActive(hasVibrator = false))
        assertFalse(SoundFeedbackMode.OFF.isActive(hasVibrator = true))
    }

    @Test
    fun synthesizedWavFilesHaveValidHeadersExpectedDurationAndEnergy() {
        val cases = listOf(
            "tap" to KeySoundSynth.synthesizeTap(),
            "confirm" to KeySoundSynth.synthesizeConfirm(),
            "cancel" to KeySoundSynth.synthesizeUndoCancel(),
        )
        for ((name, samples) in cases) {
            val durationMs = (samples.size * 1000.0) / KeySoundSynth.SAMPLE_RATE
            assertTrue("$name duration=$durationMs out of 10..30ms", durationMs in 10.0..30.0)

            var sumSq = 0.0
            for (s in samples) {
                val n = s.toDouble() / Short.MAX_VALUE
                sumSq += n * n
            }
            val rms = sqrt(sumSq / samples.size)
            assertTrue("$name rms=$rms should be audible", rms > 0.01)

            val wav = KeySoundSynth.buildWav(samples)
            assertEquals("$name wav size mismatch", 44 + samples.size * 2, wav.size)
            assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
            assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
            assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
            assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))

            val header = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(36 + samples.size * 2, header.getInt(4))
            assertEquals(KeySoundSynth.SAMPLE_RATE, header.getInt(24))
            assertEquals(samples.size * 2, header.getInt(40))
        }
    }

    @Test
    fun throttleFollowsCueSpecificRules() {
        assertEquals(KeySoundThrottle.Decision.SKIP, KeySoundThrottle.decide(1_000, 0, FeedbackCue.VOICE_START))
        assertEquals(KeySoundThrottle.Decision.SKIP, KeySoundThrottle.decide(1_000, 500, FeedbackCue.VOICE_START))

        assertEquals(KeySoundThrottle.Decision.SOFT, KeySoundThrottle.decide(1_000, 990, FeedbackCue.LIGHT_TICK))
        assertEquals(KeySoundThrottle.Decision.SOFT, KeySoundThrottle.decide(1_000, 0, FeedbackCue.LIGHT_TICK))

        assertEquals(KeySoundThrottle.Decision.SKIP, KeySoundThrottle.decide(1_030, 1_000, FeedbackCue.KEY_TAP))
        assertEquals(KeySoundThrottle.Decision.SOFT, KeySoundThrottle.decide(1_080, 1_000, FeedbackCue.KEY_TAP))
        assertEquals(KeySoundThrottle.Decision.NORMAL, KeySoundThrottle.decide(1_150, 1_000, FeedbackCue.KEY_TAP))

        assertEquals(KeySoundThrottle.Decision.SKIP, KeySoundThrottle.decide(1_040, 1_000, FeedbackCue.KEY_REPEAT))
        assertEquals(KeySoundThrottle.Decision.SOFT, KeySoundThrottle.decide(1_060, 1_000, FeedbackCue.KEY_REPEAT))

        assertEquals(KeySoundThrottle.Decision.NORMAL, KeySoundThrottle.decide(1_010, 1_000, FeedbackCue.CONFIRM))
        assertEquals(KeySoundThrottle.Decision.NORMAL, KeySoundThrottle.decide(1_010, 1_000, FeedbackCue.UNDO_CANCEL))
    }
}
