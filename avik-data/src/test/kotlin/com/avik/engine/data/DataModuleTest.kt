package com.avik.engine.data

import com.avik.engine.core.math.Vec2
import com.avik.engine.core.math.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class DataModuleTest {
    @Test
    fun jsonRoundTripsNestedTypesEscapesAndRejectsInvalidInput() {
        val input = """
            {
              "title": "Stage \"1\"\nGold\u0021",
              "count": 42,
              "ratio": 1.25,
              "active": true,
              "empty": null,
              "items": [1, 2, {"k": "v"}]
            }
        """.trimIndent()

        val parsed = JsonParser.parse(input) as JsonValue.JsonObj
        assertEquals("Stage \"1\"\nGold!", parsed.str("title"))
        assertEquals(42, parsed.int("count"))
        assertEquals(1.25, parsed.double("ratio"), 1e-6)
        assertTrue(parsed.bool("active"))

        val reEncoded = JsonWriter.stringify(parsed, pretty = true)
        val parsedAgain = JsonParser.parse(reEncoded) as JsonValue.JsonObj
        assertEquals(parsed, parsedAgain)

        var threw = false
        try {
            JsonParser.parse("""{"bad": [1, 2,]}""")
        } catch (_: JsonParseException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun levelDefinitionRoundTripsWith25DVisualSeams() {
        val level = LevelDefinition(
            id = "demo_01",
            name = "Platformer Slice",
            worldWidth = 400f,
            worldHeight = 720f,
            gravity = Vec2(0f, 1300f),
            entities = listOf(
                EntityPrefab(
                    id = "player",
                    tag = "player",
                    position = Vec3(200f, 620f, 8f),
                    collider = ColliderSpec(shape = "box", width = 32f, height = 40f),
                    body = RigidbodySpec(bodyType = "dynamic"),
                    visual = SpriteVisualSpec(
                        assetId = "hero",
                        width = 32f,
                        height = 40f,
                        colorArgb = 0xFF00E5FF.toInt(),
                        layer = 2,
                        sortOffset = 4f,
                        shadowRadius = 12f
                    ),
                    properties = mapOf("speed" to JsonValue.JsonNum(260.0))
                )
            )
        )

        val decoded = LevelDefinition.fromJsonString(level.toJsonString())
        assertEquals(level.id, decoded.id)
        assertEquals(1300f, decoded.gravity.y, 1e-3f)
        val player = decoded.entities.single()
        assertEquals(8f, player.position.z, 1e-3f)
        assertEquals(12f, player.visual!!.shadowRadius, 1e-3f)
        assertEquals(0xFF00E5FF.toInt(), player.visual.colorArgb)
        assertEquals(260, (player.properties["speed"] as JsonValue.JsonNum).value.toInt())
    }

    @Test
    fun fileSaveStoreProtectsPathTraversalBacksUpAndMigrates() {
        val tempDir = Files.createTempDirectory("avik-save-test").toFile()
        try {
            val store = FileSaveStore(tempDir)
            var blocked = false
            try {
                store.save("../escape", "{}")
            } catch (_: IllegalArgumentException) {
                blocked = true
            }
            assertTrue(blocked)

            val v1Manager = VersionedSaveManager(store, currentVersion = 1)
            v1Manager.save("profile_1", JsonValue.JsonObj(mapOf("points" to JsonValue.JsonNum(50.0))))

            // Overwrite once so .bak holds valid v1 save, then corrupt primary.
            v1Manager.save("profile_1", JsonValue.JsonObj(mapOf("points" to JsonValue.JsonNum(75.0))))
            tempDir.resolve("profile_1.json").writeText("{corrupted")

            val v2Manager = VersionedSaveManager(
                store = store,
                currentVersion = 2,
                migrations = mapOf(
                    1 to { old ->
                        JsonValue.JsonObj(
                            linkedMapOf(
                                "score" to (old["points"] ?: JsonValue.JsonNum(0.0)),
                                "coins" to JsonValue.JsonNum(10.0)
                            )
                        )
                    }
                )
            )

            val recovered = v2Manager.load("profile_1")
            assertNotNull(recovered)
            assertEquals(50, recovered!!.int("score"))
            assertEquals(10, recovered.int("coins"))
            assertFalse(tempDir.resolve("profile_1.json.tmp").exists())
            assertTrue(store.delete("profile_1"))
            assertFalse(store.exists("profile_1"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun spriteAtlasJsonRoundTripAndValidation() {
        val doc = SpriteAtlasDocument(
            assetId = "hero_sheet",
            atlasWidth = 128,
            atlasHeight = 64,
            halfPixelInset = 0.5f,
            regions = listOf(
                AtlasRegionRect("idle_0", 0, 0, 32, 32),
                AtlasRegionRect("run_0", 32, 0, 32, 32)
            )
        )
        val json = SpriteAtlasJson.toJsonString(doc)
        val atlas = SpriteAtlasJson.fromJsonString(json)

        assertEquals(2, atlas.size)
        val idle = atlas.require("idle_0")
        assertEquals(0.5f / 128f, idle.u0, 1e-5f)
        assertEquals(31.5f / 128f, idle.u1, 1e-5f)

        // Also supports map-style "regions" object
        val mapJson = """
            {
              "schemaVersion": 1,
              "assetId": "hero_sheet",
              "atlasWidth": 64,
              "atlasHeight": 64,
              "halfPixelInset": 0,
              "regions": {
                "a": { "x": 0, "y": 0, "width": 32, "height": 32 }
              }
            }
        """.trimIndent()
        val mapAtlas = SpriteAtlasJson.fromJsonString(mapJson)
        assertEquals(0.5f, mapAtlas.require("a").u1, 1e-5f)

        // Out-of-bounds region fails validation
        var rejected = false
        try {
            SpriteAtlasJson.fromJsonString(
                """{"schemaVersion":1,"assetId":"s","atlasWidth":32,"atlasHeight":32,"regions":[{"name":"bad","x":16,"y":0,"width":32,"height":32}]}"""
            )
        } catch (_: IllegalArgumentException) {
            rejected = true
        }
        assertTrue(rejected)
    }
}