package com.avik.engine.physics2d

import com.avik.engine.core.math.Rect
import kotlin.math.floor

/**
 * Deterministic broad-phase spatial grid with pooled cell buckets.
 * Oversized bodies (e.g., wide ground platforms) bypass cell expansion to stay fast.
 */
internal class SpatialHashGrid(
    val cellSize: Float = 64f,
    private val maxCellsPerBody: Long = 64L
) {
    private val invCellSize: Float
    private val buckets = LinkedHashMap<Long, MutableList<Int>>()
    private val listPool = ArrayDeque<MutableList<Int>>()
    private val oversized = mutableListOf<Int>()
    private val seenPairs = HashSet<Long>()

    init {
        require(cellSize.isFinite() && cellSize > 0f) { "cellSize must be > 0, got $cellSize" }
        invCellSize = 1f / cellSize
    }

    fun clear() {
        for (list in buckets.values) {
            list.clear()
            listPool.addLast(list)
        }
        buckets.clear()
        oversized.clear()
        seenPairs.clear()
    }

    fun insert(entryIndex: Int, bounds: Rect) {
        val minCx = floor(bounds.left * invCellSize).toInt()
        val maxCx = floor(bounds.right * invCellSize).toInt()
        val minCy = floor(bounds.top * invCellSize).toInt()
        val maxCy = floor(bounds.bottom * invCellSize).toInt()

        val spanX = (maxCx.toLong() - minCx.toLong()) + 1L
        val spanY = (maxCy.toLong() - minCy.toLong()) + 1L
        if (spanX * spanY > maxCellsPerBody) {
            oversized.add(entryIndex)
            return
        }

        for (cy in minCy..maxCy) {
            for (cx in minCx..maxCx) {
                val key = packCell(cx, cy)
                val bucket = buckets[key] ?: (
                    if (listPool.isNotEmpty()) listPool.removeLast() else ArrayList(4)
                ).also { buckets[key] = it }
                bucket.add(entryIndex)
            }
        }
    }

    fun forEachCandidatePair(totalEntries: Int, action: (indexA: Int, indexB: Int) -> Unit) {
        seenPairs.clear()

        for (list in buckets.values) {
            val size = list.size
            for (i in 0 until size) {
                val a = list[i]
                for (j in i + 1 until size) {
                    val b = list[j]
                    if (a == b) continue
                    val lo = if (a < b) a else b
                    val hi = if (a < b) b else a
                    if (seenPairs.add(packPair(lo, hi))) {
                        action(lo, hi)
                    }
                }
            }
        }

        for (big in oversized) {
            for (other in 0 until totalEntries) {
                if (other == big) continue
                val lo = if (big < other) big else other
                val hi = if (big < other) other else big
                if (seenPairs.add(packPair(lo, hi))) {
                    action(lo, hi)
                }
            }
        }
    }

    private fun packCell(cx: Int, cy: Int): Long =
        (cx.toLong() shl 32) or (cy.toLong() and 0xFFFF_FFFFL)

    private fun packPair(lo: Int, hi: Int): Long =
        (lo.toLong() shl 32) or (hi.toLong() and 0xFFFF_FFFFL)
}