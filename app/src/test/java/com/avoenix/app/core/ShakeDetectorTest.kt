package com.avoenix.app.core

import org.junit.Assert.*
import org.junit.Test

class ShakeDetectorTest {
    private val rest = 9.8f
    private val jolt = 9.8f * 3.2f

    @Test fun `resting and walking never fire`() {
        val d = ShakeDetector()
        for (t in 0..5000 step 20) assertFalse(d.onSample(0f, 0f, rest + (if (t % 400 == 0) 4f else 0f), t.toLong()))
    }

    @Test fun `three firm jolts in a second fire once`() {
        val d = ShakeDetector()
        assertFalse(d.onSample(jolt, 0f, 0f, 1000)); assertFalse(d.onSample(0f, jolt, 0f, 1250)); assertTrue(d.onSample(0f, 0f, jolt, 1500))
    }

    @Test fun `jolts too far apart do not add up`() {
        val d = ShakeDetector()
        assertFalse(d.onSample(jolt, 0f, 0f, 0)); assertFalse(d.onSample(jolt, 0f, 0f, 700)); assertFalse(d.onSample(jolt, 0f, 0f, 1500))
    }

    @Test fun `one long jolt counts once`() {
        val d = ShakeDetector()
        for (t in 0..100 step 20) assertFalse(d.onSample(jolt, 0f, 0f, t.toLong()))
    }

    @Test fun `it stays quiet for a moment after firing`() {
        val d = ShakeDetector()
        d.onSample(jolt, 0f, 0f, 1000); d.onSample(jolt, 0f, 0f, 1200); assertTrue(d.onSample(jolt, 0f, 0f, 1400))
        assertFalse(d.onSample(jolt, 0f, 0f, 1600)); assertFalse(d.onSample(jolt, 0f, 0f, 1800)); assertFalse(d.onSample(jolt, 0f, 0f, 1990))
    }

    @Test fun `volume keys fire only when pressed together`() {
        val c = VolumeChord()
        assertFalse(c.onKey(true, true, 1000)); assertTrue(c.onKey(false, true, 1300))
        assertFalse("reset after firing", c.onKey(true, true, 1400))
    }

    @Test fun `volume keys pressed apart or released do not fire`() {
        val c = VolumeChord()
        assertFalse(c.onKey(true, true, 0)); assertFalse(c.onKey(false, true, 2000))
        val d = VolumeChord(); d.onKey(true, true, 0); d.onKey(true, false, 100); assertFalse(d.onKey(false, true, 200))
    }
}
