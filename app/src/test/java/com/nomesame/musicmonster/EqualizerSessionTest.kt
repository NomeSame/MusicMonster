package com.nomesame.musicmonster

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import com.nomesame.musicmonster.audio.EqualizerController
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 34])
class EqualizerSessionTest {
    private class Eq(id: Int, private val fail: Boolean = false, private val nativePreset: Boolean = false,
        private val quantum: Int = 1) : Equalizer(0, id) {
        val events = mutableListOf<String>()
        val levels = IntArray(5) { 900 } // Deliberately non-neutral OEM defaults.
        var releases = 0
        var vendorPresets = 0
        var propertyWrites = 0
        var rejectProperties = false
        override fun getNumberOfBands(): Short = 5
        override fun getNumberOfPresets(): Short = if (nativePreset) 1 else 0
        override fun getPresetName(preset: Short) = "Metal"
        override fun usePreset(preset: Short) { vendorPresets++; levels.fill(1200) }
        override fun setProperties(settings: Settings) {
            if (rejectProperties) throw IllegalStateException("Owned rejected preset")
            events.add("properties"); propertyWrites++
            assertEquals((-1).toShort(), settings.curPreset)
            settings.bandLevels.forEachIndexed { index, level -> levels[index] = level.toInt() / quantum * quantum }
        }
        override fun getBandLevelRange() = shortArrayOf(-1500, 1500)
        override fun getCenterFreq(band: Short) = 100000 * (band + 1)
        override fun getBandLevel(band: Short) = levels[band.toInt()].toShort()
        override fun setBandLevel(band: Short, level: Short) {
            events.add("band")
            if (fail) throw IllegalStateException("Owned OEM failure")
            levels[band.toInt()] = level.toInt()
        }
        override fun setEnabled(enabled: Boolean): Int {
            events.add("enabled:$enabled")
            return super.setEnabled(enabled)
        }
        override fun release() { releases++; super.release() }
    }
    private class Boost(id: Int) : BassBoost(0, id) {
        val events = mutableListOf<String>()
        var releases = 0
        override fun setStrength(strength: Short) { events.add("strength") }
        override fun setEnabled(enabled: Boolean): Int {
            events.add("enabled:$enabled")
            return super.setEnabled(enabled)
        }
        override fun release() { releases++; super.release() }
    }
    private class Fixture(failEq: Boolean = false, failBoost: Boolean = false, nativePreset: Boolean = false,
        quantum: Int = 1) {
        val eqs = mutableListOf<Eq>()
        val boosts = mutableListOf<Boost>()
        val controller = EqualizerController(
            { id -> Eq(id, failEq, nativePreset, quantum).also(eqs::add) },
            { id -> if (failBoost) throw UnsupportedOperationException("Owned unsupported effect")
                Boost(id).also(boosts::add) })
    }
    @Test fun unchangedSessionDoesNotRecreateOrReleaseNativeHandles() {
        val f = Fixture()
        try {
            f.controller.setupForSession(42)
            val eq = f.controller.equalizer
            val boost = f.controller.bassBoost
            repeat(10) { f.controller.setupForSession(42) }
            assertSame(eq, f.controller.equalizer); assertSame(boost, f.controller.bassBoost)
            assertEquals(1, f.eqs.size); assertEquals(1, f.boosts.size)
            assertEquals(0, f.eqs.single().releases)
        } finally { f.controller.setupForSession(0) }
    }
    @Test fun calculatingPresetNeverMutatesTheEffectOrSelectsAVendorPreset() {
        val f = Fixture(nativePreset = true)
        try {
            f.controller.setupForSession(42)
            val eq = f.eqs.single()
            val before = eq.levels.toList()
            val levels = f.controller.buildPresetLevels("Metal", eq)
            assertEquals(0, eq.vendorPresets)
            assertEquals(before, eq.levels.toList())
            assertEquals(listOf(1125, 525, 0, 525, 1125), levels)
        } finally { f.controller.setupForSession(0) }
    }
    @Test fun selectingPresetAppliesOneCompleteCurveWithoutNativePresetOrEnableToggle() {
        val f = Fixture(nativePreset = true)
        try {
            f.controller.setupForSession(42)
            val eq = f.eqs.single()
            eq.events.clear()
            assertTrue(f.controller.selectPreset("Metal"))
            assertEquals(listOf("properties"), eq.events)
            assertEquals(1, eq.propertyWrites); assertEquals(0, eq.vendorPresets)
            assertSame(eq, f.controller.equalizer)
            assertTrue(eq.enabled)
            assertEquals(listOf(1125, 525, 0, 525, 1125), eq.levels.toList())
            assertEquals(eq.levels.toList(), f.controller.eqBandLevels.toList())
            assertEquals("Metal", f.controller.eqPresetLabel.value)
            assertTrue(f.controller.selectPreset("Metal"))
            assertEquals(1, eq.propertyWrites)
            assertTrue(f.controller.selectPreset("Flat"))
            assertEquals(List(5) { 0 }, eq.levels.toList())
        } finally { f.controller.setupForSession(0) }
    }
    @Test fun failedAndInvalidPresetLeaveTheLastSuccessfulSelectionIntact() {
        val f = Fixture()
        try {
            f.controller.setupForSession(42)
            assertTrue(f.controller.selectPreset("Metal"))
            val before = f.controller.eqBandLevels.toList()
            f.eqs.single().rejectProperties = true
            assertFalse(f.controller.selectPreset("Rock"))
            assertFalse(f.controller.selectPreset("unknown"))
            assertEquals("Metal", f.controller.eqPresetLabel.value)
            assertEquals(before, f.controller.eqBandLevels.toList())
        } finally { f.controller.setupForSession(0) }
        assertFalse(f.controller.selectPreset("Pop"))
    }
    @Test fun presetWhileDisabledDoesNotEnableTheEffect() {
        val f = Fixture()
        try {
            f.controller.eqEnabled.value = false
            f.controller.setupForSession(42)
            val eq = f.eqs.single()
            eq.events.clear()
            assertTrue(f.controller.selectPreset("Pop"))
            assertFalse(eq.enabled)
            assertEquals(listOf("properties"), eq.events)
        } finally { f.controller.setupForSession(0) }
    }
    @Test fun quantizedReadbackIsDisplayedAndDoesNotCauseRepeatedWrites() {
        val f = Fixture(quantum = 100)
        try {
            f.controller.setupForSession(42)
            assertTrue(f.controller.selectPreset("Metal"))
            assertEquals(listOf(1100, 500, 0, 500, 1100), f.controller.eqBandLevels.toList())
            assertTrue(f.controller.selectPreset("Metal"))
            assertEquals(1, f.eqs.single().propertyWrites)
            f.controller.eqBandLevels[0] = 100
            f.eqs.single().setBandLevel(0, 100)
            assertTrue(f.controller.selectPreset("Metal"))
            assertEquals(2, f.eqs.single().propertyWrites)
            assertEquals(1100, f.controller.eqBandLevels[0])
        } finally { f.controller.setupForSession(0) }
    }
    @Test fun flatMeansNeutralGainsAndConfigurationPrecedesEnable() {
        val f = Fixture()
        try {
            f.controller.setupForSession(42)
            assertEquals(List(5) { 0 }, f.controller.eqBandLevels.toList())
            assertEquals(List(5) { 0 }, f.eqs.single().levels.toList())
            assertEquals("enabled:true", f.eqs.single().events.last())
            assertTrue(f.eqs.single().events.indexOf("band") < f.eqs.single().events.indexOf("enabled:true"))
            assertTrue(f.boosts.single().events.indexOf("strength") < f.boosts.single().events.lastIndexOf("enabled:false"))
        } finally { f.controller.setupForSession(0) }
    }
    @Test fun realSessionChangeRetainsCustomGainsAndReleasesOldHandles() {
        val f = Fixture()
        try {
            f.controller.setupForSession(42)
            f.controller.eqBandLevels.clear(); f.controller.eqBandLevels.addAll(listOf(-300, -200, 0, 100, 200))
            f.controller.eqEnabled.value = false
            f.controller.setupForSession(43)
            assertEquals(1, f.eqs.first().releases); assertEquals(1, f.boosts.first().releases)
            assertEquals(listOf(-300, -200, 0, 100, 200), f.eqs.last().levels.toList())
            assertFalse(requireNotNull(f.controller.equalizer).enabled)
        } finally { f.controller.setupForSession(0) }
    }
    @Test fun zeroAndInvalidSessionsReleaseExactlyOnceAndNeverAttachGlobalEffects() {
        val f = Fixture()
        f.controller.setupForSession(42)
        f.controller.setupForSession(0); f.controller.setupForSession(0); f.controller.setupForSession(-1)
        assertNull(f.controller.equalizer); assertNull(f.controller.bassBoost)
        assertEquals(1, f.eqs.size); assertEquals(1, f.eqs.single().releases)
        assertEquals(1, f.boosts.single().releases)
    }
    @Test fun partialInitializationFailureReleasesTheUnpublishedHandle() {
        val f = Fixture(failEq = true)
        try {
            f.controller.setupForSession(42)
            assertNull(f.controller.equalizer)
            assertEquals(1, f.eqs.single().releases)
            assertNotNull(f.controller.bassBoost)
        } finally { f.controller.setupForSession(0) }
    }
    @Test fun unsupportedBassBoostDoesNotCauseHealthyEqualizerChurn() {
        val f = Fixture(failBoost = true)
        try {
            f.controller.setupForSession(42)
            val eq = f.controller.equalizer
            repeat(5) { f.controller.setupForSession(42) }
            assertSame(eq, f.controller.equalizer)
            assertEquals(1, f.eqs.size)
            assertNull(f.controller.bassBoost)
        } finally { f.controller.setupForSession(0) }
    }
}
