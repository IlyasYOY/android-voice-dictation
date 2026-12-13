package io.github.ilyasyoy.voicedictation.audio

import kotlin.math.*

// Run the shipping Android analyzer and contour code on deterministic PCM.
fun main() {
    val analyzer = VoiceSpectrum()
    var phase = 0.0
    var voice = 0.0
    val tones = listOf(100, 200, 320, 550, 940, 1600, 2500, 4300, 7100, 0)
    repeat(60) { index ->
        val frequency = tones[index / 6]
        val samples = FloatArray(1024) { (.035 * sin(2 * PI * frequency * it / 24000)).toFloat() }
        val levels = analyzer.analyzeFrame(samples, 1000000000L)
        val age = if (index >= 56) (index - 55) * 100 else 0
        val freshness = levels.freshness(1000000000L + age * 1000000L)
        phase += (.28 + .12 * 3.4) / 30
        voice += levels.loudness * freshness * 7.0 / 30
        val row = mutableListOf(frequency.toDouble(), age.toDouble(), levels.loudness.toDouble())
        repeat(9) { row.add(levels.band(it).toDouble()) }
        repeat(6) { layer ->
            repeat(72) { row.add(CurrentGeometry.radius(2 * PI * it / 72, layer, phase, voice, levels, freshness)) }
        }
        println(row.joinToString(" "))
    }
}
