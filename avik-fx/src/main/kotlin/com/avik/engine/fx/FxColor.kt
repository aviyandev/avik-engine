package com.avik.engine.fx

import com.avik.engine.core.math.Vec3

internal fun finiteOrDefault(value: Float, default: Float = 0f): Float =
    if (value.isFinite()) value else default

internal fun finiteIn(value: Float, min: Float, max: Float, default: Float): Float =
    if (value.isFinite()) value.coerceIn(min, max) else default

internal fun finiteAtLeast(value: Float, min: Float, default: Float = min): Float =
    if (value.isFinite()) value.coerceAtLeast(min) else default

internal fun Vec3.isFiniteVec(): Boolean =
    x.isFinite() && y.isFinite() && z.isFinite()

/**
 * Scales an ARGB color's existing alpha channel by [alpha] (0..1).
 * Non-finite alpha safely collapses to 0.
 */
internal fun applyAlpha(argb: Int, alpha: Float): Int {
    val safeAlpha = finiteIn(alpha, 0f, 1f, 0f)
    val baseAlpha = (argb ushr 24) and 0xFF
    val finalAlpha = (baseAlpha * safeAlpha).toInt().coerceIn(0, 255)
    return (finalAlpha shl 24) or (argb and 0x00FF_FFFF)
}