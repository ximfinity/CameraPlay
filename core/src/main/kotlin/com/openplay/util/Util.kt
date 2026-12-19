package com.openplay.util

/** Frame-rate independent exponential approach: the fraction to move this frame for a [rate] per second. */
fun approach(rate: Float, dt: Float) = 1f - kotlin.math.exp(-rate * dt)
