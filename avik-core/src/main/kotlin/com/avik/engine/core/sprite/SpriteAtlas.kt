package com.avik.engine.core.sprite

import java.util.Collections

/**
 * Immutable named lookup table of [TextureRegion]s backed by one or more texture assets.
 */
class SpriteAtlas(regions: Map<String, TextureRegion>) {
    private val regionMap: Map<String, TextureRegion> = LinkedHashMap(regions)

    val size: Int
        get() = regionMap.size

    val names: Set<String>
        get() = Collections.unmodifiableSet(regionMap.keys)

    operator fun get(name: String): TextureRegion? = regionMap[name]

    fun require(name: String): TextureRegion =
        regionMap[name] ?: throw NoSuchElementException("Unknown sprite region '$name'")

    operator fun contains(name: String): Boolean = name in regionMap

    fun regions(): Map<String, TextureRegion> = Collections.unmodifiableMap(regionMap)

    companion object {
        /**
         * Slices a uniform grid into regions named "${prefix}0", "${prefix}1", ... in row-major order.
         */
        fun sliceGrid(
            assetId: String,
            atlasWidth: Int,
            atlasHeight: Int,
            cellWidth: Int,
            cellHeight: Int,
            cols: Int,
            rows: Int,
            prefix: String = "frame_",
            padding: Int = 0,
            margin: Int = 0,
            halfPixelInset: Float = 0.5f
        ): SpriteAtlas {
            require(cols > 0 && rows > 0) { "cols and rows must be > 0, got ${cols}x$rows" }
            require(cellWidth > 0 && cellHeight > 0) { "cell size must be > 0, got ${cellWidth}x$cellHeight" }
            require(padding >= 0 && margin >= 0) { "padding and margin must be >= 0" }

            val map = LinkedHashMap<String, TextureRegion>(cols * rows)
            for (row in 0 until rows) {
                for (col in 0 until cols) {
                    val index = row * cols + col
                    val px = margin + col * (cellWidth + padding)
                    val py = margin + row * (cellHeight + padding)
                    map["$prefix$index"] = TextureRegion.fromPixelRect(
                        assetId = assetId,
                        x = px,
                        y = py,
                        width = cellWidth,
                        height = cellHeight,
                        atlasWidth = atlasWidth,
                        atlasHeight = atlasHeight,
                        halfPixelInset = halfPixelInset
                    )
                }
            }
            return SpriteAtlas(map)
        }

        /**
         * Slices a uniform grid and maps cells in row-major order to explicit [names].
         */
        fun sliceNames(
            assetId: String,
            atlasWidth: Int,
            atlasHeight: Int,
            cellWidth: Int,
            cellHeight: Int,
            cols: Int,
            rows: Int,
            names: List<String>,
            padding: Int = 0,
            margin: Int = 0,
            halfPixelInset: Float = 0.5f
        ): SpriteAtlas {
            require(cols > 0 && rows > 0) { "cols and rows must be > 0, got ${cols}x$rows" }
            require(cellWidth > 0 && cellHeight > 0) { "cell size must be > 0, got ${cellWidth}x$cellHeight" }
            require(padding >= 0 && margin >= 0) { "padding and margin must be >= 0" }
            require(names.isNotEmpty() && names.size <= cols * rows) {
                "names.size (${names.size}) must be in 1..${cols * rows}"
            }

            val map = LinkedHashMap<String, TextureRegion>(names.size)
            for (i in names.indices) {
                val name = names[i]
                require(name.isNotBlank()) { "Region name at index $i must not be blank" }
                val row = i / cols
                val col = i % cols
                val px = margin + col * (cellWidth + padding)
                val py = margin + row * (cellHeight + padding)
                map[name] = TextureRegion.fromPixelRect(
                    assetId = assetId,
                    x = px,
                    y = py,
                    width = cellWidth,
                    height = cellHeight,
                    atlasWidth = atlasWidth,
                    atlasHeight = atlasHeight,
                    halfPixelInset = halfPixelInset
                )
            }
            return SpriteAtlas(map)
        }
    }
}
