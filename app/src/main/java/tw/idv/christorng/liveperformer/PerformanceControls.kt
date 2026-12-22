package tw.idv.christorng.liveperformer

import kotlin.math.pow

object PerformanceControls {
    /** User-scale knob: 0 = half, 127 = original, 255 = double. */
    fun tempoRatio(position: Int): Double {
        val v = position.coerceIn(0, 255)
        val exponent = if (v <= 127) (v - 127) / 127.0 else (v - 127) / 128.0
        return 2.0.pow(exponent)
    }

    /** MIDI CC is 7 bit; map its centre exactly to the logical centre. */
    fun midiTempoRatio(value: Int): Double {
        val v = value.coerceIn(0, 127)
        val exponent = if (v <= 64) (v - 64) / 64.0 else (v - 64) / 63.0
        return 2.0.pow(exponent)
    }

    fun inputVelocity(kind: Int, velocity: Int, minimum: Int): Int =
        if (kind == 0x90 && velocity > 0) maxOf(velocity, minimum.coerceIn(1, 127))
        else velocity
}
