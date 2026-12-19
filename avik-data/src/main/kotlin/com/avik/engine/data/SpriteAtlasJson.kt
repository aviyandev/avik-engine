package com.avik.engine.data

import com.avik.engine.core.sprite.SpriteAtlas
import com.avik.engine.core.sprite.TextureRegion

data class AtlasRegionRect(
    val name: String,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int
) {
    init {
        require(name.isNotBlank()) { "Atlas region name must not be blank" }
        require(width > 0 && height > 0) {
            "Atlas region '$name' dimensions must be > 0, got ${width}x$height"
        }
        require(x >= 0 && y >= 0) {
            "Atlas region '$name' coordinates must be >= 0, got ($x, $y)"
        }
    }
}

data class SpriteAtlasDocument(
    val schemaVersion: Int = SpriteAtlasJson.CURRENT_SCHEMA_VERSION,
    val assetId: String,
    val atlasWidth: Int,
    val atlasHeight: Int,
    val halfPixelInset: Float = 0.5f,
    val regions: List<AtlasRegionRect>
) {
    init {
        require(schemaVersion in 1..SpriteAtlasJson.CURRENT_SCHEMA_VERSION) {
            "Unsupported atlas schemaVersion: $schemaVersion (supported: 1..${SpriteAtlasJson.CURRENT_SCHEMA_VERSION})"
        }
        require(assetId.isNotBlank()) { "Atlas 'assetId' must not be blank" }
        require(atlasWidth > 0 && atlasHeight > 0) {
            "Atlas dimensions must be > 0, got ${atlasWidth}x$atlasHeight"
        }
        require(halfPixelInset.isFinite() && halfPixelInset >= 0f) {
            "Atlas halfPixelInset must be finite and >= 0, got $halfPixelInset"
        }
    }

    fun toAtlas(): SpriteAtlas {
        val map = LinkedHashMap<String, TextureRegion>(regions.size)
        for (region in regions) {
            map[region.name] = TextureRegion.fromPixelRect(
                assetId = assetId,
                x = region.x,
                y = region.y,
                width = region.width,
                height = region.height,
                atlasWidth = atlasWidth,
                atlasHeight = atlasHeight,
                halfPixelInset = halfPixelInset
            )
        }
        return SpriteAtlas(map)
    }
}

/**
 * Zero-dependency JSON serializer/deserializer for named pixel-rect [SpriteAtlas] definitions.
 */
object SpriteAtlasJson {
    const val CURRENT_SCHEMA_VERSION: Int = 1

    fun toJson(document: SpriteAtlasDocument): JsonValue.JsonObj = JsonValue.JsonObj(
        linkedMapOf(
            "schemaVersion" to JsonValue.JsonNum(document.schemaVersion.toDouble()),
            "assetId" to JsonValue.JsonStr(document.assetId),
            "atlasWidth" to JsonValue.JsonNum(document.atlasWidth.toDouble()),
            "atlasHeight" to JsonValue.JsonNum(document.atlasHeight.toDouble()),
            "halfPixelInset" to JsonValue.JsonNum(document.halfPixelInset.toDouble()),
            "regions" to JsonValue.JsonArr(
                document.regions.map { r ->
                    JsonValue.JsonObj(
                        linkedMapOf(
                            "name" to JsonValue.JsonStr(r.name),
                            "x" to JsonValue.JsonNum(r.x.toDouble()),
                            "y" to JsonValue.JsonNum(r.y.toDouble()),
                            "width" to JsonValue.JsonNum(r.width.toDouble()),
                            "height" to JsonValue.JsonNum(r.height.toDouble())
                        )
                    )
                }
            )
        )
    )

    fun toJsonString(document: SpriteAtlasDocument, pretty: Boolean = true): String =
        JsonWriter.stringify(toJson(document), pretty)

    fun parseDocument(json: String): SpriteAtlasDocument {
        val root = JsonParser.parse(json) as? JsonValue.JsonObj
            ?: throw IllegalArgumentException("SpriteAtlas JSON root must be an object")
        return parseDocument(root)
    }

    fun parseDocument(root: JsonValue.JsonObj): SpriteAtlasDocument {
        val version = root.int("schemaVersion", -1)
        require(version in 1..CURRENT_SCHEMA_VERSION) {
            "Unsupported atlas schemaVersion: $version (supported: 1..$CURRENT_SCHEMA_VERSION)"
        }
        val assetId = root.str("assetId")
        require(assetId.isNotBlank()) { "Atlas 'assetId' must not be blank" }

        val atlasWidth = root.int("atlasWidth", -1)
        val atlasHeight = root.int("atlasHeight", -1)
        require(atlasWidth > 0 && atlasHeight > 0) {
            "Atlas dimensions must be > 0, got ${atlasWidth}x$atlasHeight"
        }
        val halfPixelInset = root.float("halfPixelInset", 0.5f)
        require(halfPixelInset.isFinite() && halfPixelInset >= 0f) {
            "Atlas halfPixelInset must be finite and >= 0, got $halfPixelInset"
        }

        val regionsRaw = root["regions"]
            ?: throw IllegalArgumentException("Atlas JSON missing 'regions'")

        val regions = when (regionsRaw) {
            is JsonValue.JsonArr -> regionsRaw.items.mapIndexed { idx, item ->
                val obj = item as? JsonValue.JsonObj
                    ?: throw IllegalArgumentException("Atlas region at index $idx must be an object")
                val name = obj.str("name")
                require(name.isNotBlank()) { "Atlas region at index $idx missing 'name'" }
                parseRegionRect(name, obj, atlasWidth, atlasHeight)
            }
            is JsonValue.JsonObj -> regionsRaw.entries.entries.map { (name, value) ->
                val obj = value as? JsonValue.JsonObj
                    ?: throw IllegalArgumentException("Atlas region '$name' must be an object")
                parseRegionRect(name, obj, atlasWidth, atlasHeight)
            }
            else -> throw IllegalArgumentException("Atlas 'regions' must be an array or object")
        }

        return SpriteAtlasDocument(
            schemaVersion = version,
            assetId = assetId,
            atlasWidth = atlasWidth,
            atlasHeight = atlasHeight,
            halfPixelInset = halfPixelInset,
            regions = regions
        )
    }

    fun fromJson(root: JsonValue.JsonObj): SpriteAtlas = parseDocument(root).toAtlas()

    fun fromJsonString(json: String): SpriteAtlas = parseDocument(json).toAtlas()

    private fun parseRegionRect(
        name: String,
        obj: JsonValue.JsonObj,
        atlasWidth: Int,
        atlasHeight: Int
    ): AtlasRegionRect {
        val x = obj.int("x", -1)
        val y = obj.int("y", -1)
        val width = obj.int("width", -1)
        val height = obj.int("height", -1)
        require(x >= 0 && y >= 0 && width > 0 && height > 0) {
            "Invalid rect for region '$name': ($x, $y, ${width}x$height)"
        }
        require(x + width <= atlasWidth && y + height <= atlasHeight) {
            "Region '$name' ($x,$y,${width}x$height) exceeds atlas bounds (${atlasWidth}x$atlasHeight)"
        }
        return AtlasRegionRect(name = name, x = x, y = y, width = width, height = height)
    }
}
