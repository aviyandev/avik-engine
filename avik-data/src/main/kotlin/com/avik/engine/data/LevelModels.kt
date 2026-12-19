package com.avik.engine.data

import com.avik.engine.core.math.Vec2
import com.avik.engine.core.math.Vec3

data class ColliderSpec(
    val shape: String = "box", // "box" or "circle"
    val width: Float = 32f,
    val height: Float = 32f,
    val radius: Float = 16f,
    val offset: Vec2 = Vec2.ZERO,
    val isTrigger: Boolean = false,
    val layer: Int = 1,
    val mask: Int = -1
)

data class RigidbodySpec(
    val bodyType: String = "dynamic", // "static", "kinematic", "dynamic"
    val gravityScale: Float = 1f,
    val restitution: Float = 0f,
    val mass: Float = 1f,
    val linearDamping: Float = 0f
)

/**
 * Renderer-agnostic visual hints including 2.5D seams (shadow, pivot, layer, sortOffset).
 */
data class SpriteVisualSpec(
    val assetId: String = "",
    val width: Float = 32f,
    val height: Float = 32f,
    val colorArgb: Int = -1,
    val layer: Int = 0,
    val sortOffset: Float = 0f,
    val pivotX: Float = 0.5f,
    val pivotY: Float = 0.5f,
    val shadowRadius: Float = 0f
)

data class EntityPrefab(
    val id: String,
    val tag: String = "",
    val position: Vec3 = Vec3.ZERO,
    val rotationDegrees: Float = 0f,
    val scale: Vec2 = Vec2.ONE,
    val collider: ColliderSpec? = null,
    val body: RigidbodySpec? = null,
    val visual: SpriteVisualSpec? = null,
    val properties: Map<String, JsonValue> = emptyMap()
)

data class LevelDefinition(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val id: String,
    val name: String = id,
    val worldWidth: Float = 400f,
    val worldHeight: Float = 720f,
    val gravity: Vec2 = Vec2.ZERO,
    val entities: List<EntityPrefab> = emptyList()
) {
    fun toJson(): JsonValue.JsonObj = JsonValue.JsonObj(
        linkedMapOf(
            "schemaVersion" to JsonValue.JsonNum(schemaVersion.toDouble()),
            "id" to JsonValue.JsonStr(id),
            "name" to JsonValue.JsonStr(name),
            "worldWidth" to JsonValue.JsonNum(worldWidth.toDouble()),
            "worldHeight" to JsonValue.JsonNum(worldHeight.toDouble()),
            "gravity" to vec2ToJson(gravity),
            "entities" to JsonValue.JsonArr(entities.map(::entityToJson))
        )
    )

    fun toJsonString(pretty: Boolean = true): String = JsonWriter.stringify(toJson(), pretty)

    companion object {
        const val CURRENT_SCHEMA_VERSION: Int = 1

        fun fromJsonString(json: String): LevelDefinition {
            val root = JsonParser.parse(json) as? JsonValue.JsonObj
                ?: throw IllegalArgumentException("Level JSON root must be an object")
            return fromJson(root)
        }

        fun fromJson(root: JsonValue.JsonObj): LevelDefinition {
            val version = root.int("schemaVersion", 1)
            require(version in 1..CURRENT_SCHEMA_VERSION) {
                "Unsupported level schemaVersion: $version (supported: 1..$CURRENT_SCHEMA_VERSION)"
            }
            val id = root.str("id")
            require(id.isNotBlank()) { "Level 'id' must not be blank" }

            val entities = root.arr("entities")?.items?.mapNotNull { item ->
                (item as? JsonValue.JsonObj)?.let(::entityFromJson)
            } ?: emptyList()

            return LevelDefinition(
                schemaVersion = version,
                id = id,
                name = root.str("name", id),
                worldWidth = root.float("worldWidth", 400f),
                worldHeight = root.float("worldHeight", 720f),
                gravity = root.obj("gravity")?.let(::vec2FromJson) ?: Vec2.ZERO,
                entities = entities
            )
        }

        private fun vec2ToJson(v: Vec2): JsonValue.JsonObj = JsonValue.JsonObj(
            linkedMapOf(
                "x" to JsonValue.JsonNum(v.x.toDouble()),
                "y" to JsonValue.JsonNum(v.y.toDouble())
            )
        )

        private fun vec2FromJson(obj: JsonValue.JsonObj): Vec2 =
            Vec2(obj.float("x"), obj.float("y"))

        private fun vec3ToJson(v: Vec3): JsonValue.JsonObj = JsonValue.JsonObj(
            linkedMapOf(
                "x" to JsonValue.JsonNum(v.x.toDouble()),
                "y" to JsonValue.JsonNum(v.y.toDouble()),
                "z" to JsonValue.JsonNum(v.z.toDouble())
            )
        )

        private fun vec3FromJson(obj: JsonValue.JsonObj): Vec3 =
            Vec3(obj.float("x"), obj.float("y"), obj.float("z"))

        private fun entityToJson(e: EntityPrefab): JsonValue.JsonObj {
            val map = LinkedHashMap<String, JsonValue>()
            map["id"] = JsonValue.JsonStr(e.id)
            if (e.tag.isNotEmpty()) map["tag"] = JsonValue.JsonStr(e.tag)
            map["position"] = vec3ToJson(e.position)
            map["rotationDegrees"] = JsonValue.JsonNum(e.rotationDegrees.toDouble())
            map["scale"] = vec2ToJson(e.scale)
            e.collider?.let { c ->
                map["collider"] = JsonValue.JsonObj(
                    linkedMapOf(
                        "shape" to JsonValue.JsonStr(c.shape),
                        "width" to JsonValue.JsonNum(c.width.toDouble()),
                        "height" to JsonValue.JsonNum(c.height.toDouble()),
                        "radius" to JsonValue.JsonNum(c.radius.toDouble()),
                        "offset" to vec2ToJson(c.offset),
                        "isTrigger" to JsonValue.JsonBool(c.isTrigger),
                        "layer" to JsonValue.JsonNum(c.layer.toDouble()),
                        "mask" to JsonValue.JsonNum(c.mask.toDouble())
                    )
                )
            }
            e.body?.let { b ->
                map["body"] = JsonValue.JsonObj(
                    linkedMapOf(
                        "bodyType" to JsonValue.JsonStr(b.bodyType),
                        "gravityScale" to JsonValue.JsonNum(b.gravityScale.toDouble()),
                        "restitution" to JsonValue.JsonNum(b.restitution.toDouble()),
                        "mass" to JsonValue.JsonNum(b.mass.toDouble()),
                        "linearDamping" to JsonValue.JsonNum(b.linearDamping.toDouble())
                    )
                )
            }
            e.visual?.let { v ->
                map["visual"] = JsonValue.JsonObj(
                    linkedMapOf(
                        "assetId" to JsonValue.JsonStr(v.assetId),
                        "width" to JsonValue.JsonNum(v.width.toDouble()),
                        "height" to JsonValue.JsonNum(v.height.toDouble()),
                        "colorArgb" to JsonValue.JsonNum(v.colorArgb.toDouble()),
                        "layer" to JsonValue.JsonNum(v.layer.toDouble()),
                        "sortOffset" to JsonValue.JsonNum(v.sortOffset.toDouble()),
                        "pivotX" to JsonValue.JsonNum(v.pivotX.toDouble()),
                        "pivotY" to JsonValue.JsonNum(v.pivotY.toDouble()),
                        "shadowRadius" to JsonValue.JsonNum(v.shadowRadius.toDouble())
                    )
                )
            }
            if (e.properties.isNotEmpty()) {
                map["properties"] = JsonValue.JsonObj(LinkedHashMap(e.properties))
            }
            return JsonValue.JsonObj(map)
        }

        private fun entityFromJson(obj: JsonValue.JsonObj): EntityPrefab {
            val id = obj.str("id")
            require(id.isNotBlank()) { "Entity prefab 'id' must not be blank" }

            val collider = obj.obj("collider")?.let { c ->
                ColliderSpec(
                    shape = c.str("shape", "box"),
                    width = c.float("width", 32f),
                    height = c.float("height", 32f),
                    radius = c.float("radius", 16f),
                    offset = c.obj("offset")?.let(::vec2FromJson) ?: Vec2.ZERO,
                    isTrigger = c.bool("isTrigger", false),
                    layer = c.int("layer", 1),
                    mask = c.int("mask", -1)
                )
            }
            val body = obj.obj("body")?.let { b ->
                RigidbodySpec(
                    bodyType = b.str("bodyType", "dynamic"),
                    gravityScale = b.float("gravityScale", 1f),
                    restitution = b.float("restitution", 0f),
                    mass = b.float("mass", 1f),
                    linearDamping = b.float("linearDamping", 0f)
                )
            }
            val visual = obj.obj("visual")?.let { v ->
                SpriteVisualSpec(
                    assetId = v.str("assetId"),
                    width = v.float("width", 32f),
                    height = v.float("height", 32f),
                    colorArgb = v.long("colorArgb", -1L).toInt(),
                    layer = v.int("layer", 0),
                    sortOffset = v.float("sortOffset", 0f),
                    pivotX = v.float("pivotX", 0.5f),
                    pivotY = v.float("pivotY", 0.5f),
                    shadowRadius = v.float("shadowRadius", 0f)
                )
            }
            return EntityPrefab(
                id = id,
                tag = obj.str("tag"),
                position = obj.obj("position")?.let(::vec3FromJson) ?: Vec3.ZERO,
                rotationDegrees = obj.float("rotationDegrees", 0f),
                scale = obj.obj("scale")?.let(::vec2FromJson) ?: Vec2.ONE,
                collider = collider,
                body = body,
                visual = visual,
                properties = obj.obj("properties")?.entries ?: emptyMap()
            )
        }
    }
}