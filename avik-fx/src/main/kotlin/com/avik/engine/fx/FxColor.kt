package com.avik.engine.fx

/**
 * Scales an ARGB color's existing alpha channel by [alpha] (0..1).
 */
internal fun applyAlpha(argb: Int, alpha: Float): Int {
    val baseAlpha = (argb ushr 24) and 0xFF
    val finalAlpha = (baseAlpha * alpha.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
    return (finalAlpha shl 24) or (argb and 0x00FF_FFFF)
}