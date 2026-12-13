package com.nomesame.musicmonster.audio

import android.media.audiofx.BassBoost
import android.media.audiofx.AudioEffect
import android.media.audiofx.Equalizer
import java.util.Locale
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf

/**
 * Owns the [Equalizer] and [BassBoost] audio effects plus their observable
 * Compose state. Extracted verbatim from MainActivity; behavior is unchanged.
 *
 * State is exposed as Compose snapshot state so UI observing it recomposes.
 * The effect objects are reassigned only from within this controller.
 */
class EqualizerController(
    private val createEqualizer: (Int) -> Equalizer = { Equalizer(0, it) },
    private val createBassBoost: (Int) -> BassBoost = { BassBoost(0, it) },
) {

    val audioSessionId = mutableStateOf(0)
    val eqEnabled = mutableStateOf(true)
    val eqBandLevels = mutableStateListOf<Int>()
    val eqBandCount = mutableStateOf(0)
    val eqBandHz = mutableStateListOf<Int>()
    val bassBoostEnabled = mutableStateOf(false)
    val bassBoostStrength = mutableStateOf(600)
    val eqPresetLabel = mutableStateOf("Flat")

    var equalizer: Equalizer? = null
        private set
    var bassBoost: BassBoost? = null
        private set
    private var boundSessionId = 0
    private var lastPresetReadback: List<Int>? = null

    fun setEqualizerEnabled(enabled: Boolean): Boolean = try {
        if ((equalizer?.setEnabled(enabled) ?: AudioEffect.SUCCESS) != AudioEffect.SUCCESS) false
        else { eqEnabled.value = enabled; true }
    } catch (_: RuntimeException) { false }

    fun setBassBoostEnabled(enabled: Boolean): Boolean = try {
        if ((bassBoost?.setEnabled(enabled) ?: AudioEffect.SUCCESS) != AudioEffect.SUCCESS) false
        else { bassBoostEnabled.value = enabled; true }
    } catch (_: RuntimeException) { false }

    fun setBassBoostStrength(strength: Int): Boolean = try {
        val accepted = strength.coerceIn(0, 1000)
        bassBoost?.setStrength(accepted.toShort())
        bassBoostStrength.value = accepted
        true
    } catch (_: RuntimeException) { false }

    fun setBandLevel(index: Int, level: Int): Boolean {
        val eq = equalizer ?: return false
        if (index !in eqBandLevels.indices) return false
        return try {
            val range = eq.bandLevelRange
            require(range.size >= 2 && range[0] <= range[1])
            eq.setBandLevel(index.toShort(), level.coerceIn(range[0].toInt(), range[1].toInt()).toShort())
            eqBandLevels[index] = eq.getBandLevel(index.toShort()).toInt()
            true
        } catch (_: RuntimeException) { false }
    }

    /** Reads device bounds only; calculating a curve must never select a native preset. */
    fun buildPresetLevels(label: String, equalizer: Equalizer): List<Int> =
        runCatching { buildPresetLevelsUnsafe(label, equalizer) }
            .getOrElse { List(eqBandCount.value.coerceAtLeast(0)) { 0 } }

    private fun buildPresetLevelsUnsafe(label: String, equalizer: Equalizer): List<Int> {
        val bandCount = equalizer.numberOfBands.toInt()
        val range = equalizer.bandLevelRange
        require(bandCount > 0 && range.size >= 2 && range[0] <= range[1])
        val minLevel = range[0].toInt()
        val maxLevel = range[1].toInt()
        val curve = curveFor(label, minLevel, maxLevel)
        return List(bandCount) { bandIndex ->
            val idx = (bandIndex.toFloat() / (bandCount - 1).coerceAtLeast(1)).times(4).toInt()
                .coerceIn(0, 4)
            curve[idx].coerceIn(minLevel, maxLevel)
        }
    }

    /** One complete band update; no OEM preset selection, enable toggle or handle recreation. */
    fun selectPreset(label: String): Boolean {
        val name = listOf("Metal", "Rock", "Classic", "Flat", "Pop")
            .firstOrNull { it.equals(label, ignoreCase = true) } ?: return false
        val eq = equalizer ?: return false
        return try {
            val levels = buildPresetLevelsUnsafe(name, eq)
            if (levels.isEmpty()) return false
            if (eqPresetLabel.value == name && eqBandLevels.toList() == lastPresetReadback) return true
            val settings = Equalizer.Settings().apply {
                curPreset = (-1).toShort()
                numBands = levels.size.toShort()
                bandLevels = levels.map(Int::toShort).toShortArray()
            }
            eq.properties = settings
            // Some AudioFX engines quantize millibels. Display/cache the accepted gains, not our request.
            val applied = List(levels.size) { eq.getBandLevel(it.toShort()).toInt() }
            eqBandLevels.clear(); eqBandLevels.addAll(applied)
            lastPresetReadback = applied
            eqBandCount.value = levels.size
            eqPresetLabel.value = name
            true
        } catch (_: RuntimeException) {
            false // Keep the last successful selection if the device rejects the write.
        }
    }

    companion object {
        /**
         * The five-point gain curve for a preset [label], scaled to the
         * device's own [minLevel]/[maxLevel] band range. Pure and device-free
         * so the label matching can be unit tested.
         *
         * Locale.ROOT matters here: the platform default lowercase() maps
         * "Classic" to a dotless-i "classıc" on Turkish and Azeri devices, so
         * no label ever matched and every preset silently collapsed to flat —
         * the same locale trap the sort comparator already guards against.
         */
        fun curveFor(label: String, minLevel: Int, maxLevel: Int): List<Int> {
            val boost = (maxLevel * 0.75f).toInt()
            val mid = (maxLevel * 0.35f).toInt()
            val cut = (minLevel * 0.6f).toInt()
            return when (label.lowercase(Locale.ROOT)) {
                "metal" -> listOf(boost, mid, 0, mid, boost)
                "rock" -> listOf(mid, boost, mid, boost, mid)
                "classic" -> listOf(cut, 0, mid, mid, cut)
                "pop" -> listOf(0, mid, boost, mid, 0)
                else -> listOf(0, 0, 0, 0, 0)
            }
        }
    }

    fun setupForSession(sessionId: Int) {
        val target = sessionId.coerceAtLeast(0)
        if (target == boundSessionId) return
        boundSessionId = target
        lastPresetReadback = null
        audioSessionId.value = target
        runCatching { equalizer?.release() }
        equalizer = null
        runCatching { bassBoost?.release() }
        bassBoost = null
        if (target == 0) return // Never attach an insert effect to global session 0.
        var pendingEq: Equalizer? = null
        try {
            val eq = createEqualizer(target).also { pendingEq = it }
            check(eq.setEnabled(false) == AudioEffect.SUCCESS)
            val bandCount = eq.numberOfBands.toInt()
            val range = eq.bandLevelRange
            require(bandCount > 0 && range.size >= 2 && range[0] <= range[1])
            val levels = if (eqBandLevels.size == bandCount && eqBandCount.value == bandCount) {
                eqBandLevels.toList()
            } else {
                // "Flat" is our neutral default, not the OEM engine's last/default gains.
                if (eqPresetLabel.value.equals("Flat", ignoreCase = true)) List(bandCount) { 0 }
                else buildPresetLevels(eqPresetLabel.value, eq)
            }
            val clamped = List(bandCount) { i ->
                levels.getOrElse(i) { 0 }.coerceIn(range[0].toInt(), range[1].toInt())
            }
            val frequencies = List(bandCount) { (eq.getCenterFreq(it.toShort()) / 1000).toInt() }
            clamped.forEachIndexed { i, level -> eq.setBandLevel(i.toShort(), level.toShort()) }
            check(eq.setEnabled(eqEnabled.value) == AudioEffect.SUCCESS) // Gains precede enable.
            eqBandLevels.clear(); eqBandLevels.addAll(clamped)
            eqBandHz.clear(); eqBandHz.addAll(frequencies)
            eqBandCount.value = bandCount
            equalizer = eq
        } catch (_: Throwable) {
            runCatching { pendingEq?.release() }
            equalizer = null
        }

        var pendingBoost: BassBoost? = null
        try {
            val bb = createBassBoost(target).also { pendingBoost = it }
            check(bb.setEnabled(false) == AudioEffect.SUCCESS)
            bb.setStrength(bassBoostStrength.value.coerceIn(0, 1000).toShort())
            check(bb.setEnabled(bassBoostEnabled.value) == AudioEffect.SUCCESS)
            bassBoost = bb
        } catch (_: Throwable) {
            runCatching { pendingBoost?.release() }
            bassBoost = null
        }
    }
}
