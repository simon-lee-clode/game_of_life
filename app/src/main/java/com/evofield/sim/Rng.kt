package com.evofield.sim

/**
 * Small deterministic generator (SplitMix64). Its whole state is one Long,
 * so a saved simulation continues exactly as it would have without saving.
 */
class Rng(seed: Long) {
    var state: Long = seed

    fun nextLong(): Long {
        state += -0x61c8864680b583ebL // 0x9E3779B97F4A7C15
        var z = state
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L // 0xBF58476D1CE4E5B9
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L // 0x94D049BB133111EB
        return z xor (z ushr 31)
    }

    /** Uniform integer in [0, bound). */
    fun nextInt(bound: Int): Int {
        if (bound <= 1) return 0
        val r = (nextLong() ushr 33).toInt() // 31 random bits, non-negative
        return ((r.toLong() * bound.toLong()) ushr 31).toInt()
    }

    /** Uniform float in [0, 1). */
    fun nextFloat(): Float = (nextLong() ushr 40).toFloat() / (1 shl 24).toFloat()

    fun nextGaussian(): Float {
        var u = nextFloat()
        if (u < 1e-7f) u = 1e-7f
        val v = nextFloat()
        return (Math.sqrt(-2.0 * Math.log(u.toDouble())) * Math.cos(2.0 * Math.PI * v)).toFloat()
    }
}
