package com.avik.engine.data

import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

interface SaveStore {
    fun save(slot: String, content: String)
    fun load(slot: String): String?
    fun delete(slot: String): Boolean
    fun exists(slot: String): Boolean
}

interface BackupCapableSaveStore : SaveStore {
    fun loadBackup(slot: String): String?
}

class InMemorySaveStore : BackupCapableSaveStore {
    private val primary = mutableMapOf<String, String>()
    private val backups = mutableMapOf<String, String>()

    override fun save(slot: String, content: String) {
        validateSlotName(slot)
        primary[slot]?.let { backups[slot] = it }
        primary[slot] = content
    }

    override fun load(slot: String): String? {
        validateSlotName(slot)
        return primary[slot]
    }

    override fun loadBackup(slot: String): String? {
        validateSlotName(slot)
        return backups[slot]
    }

    override fun delete(slot: String): Boolean {
        validateSlotName(slot)
        backups.remove(slot)
        return primary.remove(slot) != null
    }

    override fun exists(slot: String): Boolean {
        validateSlotName(slot)
        return slot in primary
    }

    fun corruptPrimaryForTest(slot: String, garbage: String) {
        primary[slot] = garbage
    }
}

/**
 * Atomic file-backed SaveStore with .bak backup and strict slot-name validation
 * (blocks path traversal like "../secret").
 */
class FileSaveStore(private val directory: File) : BackupCapableSaveStore {
    override fun save(slot: String, content: String) {
        validateSlotName(slot)
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Failed to create save directory: ${directory.absolutePath}")
        }

        val target = fileFor(slot, ".json")
        val backup = fileFor(slot, ".json.bak")
        val temp = fileFor(slot, ".json.tmp")

        temp.writeText(content, StandardCharsets.UTF_8)

        if (target.exists()) {
            Files.copy(target.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }

        try {
            try {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (temp.exists()) {
                temp.delete()
            }
        }
    }

    override fun load(slot: String): String? {
        validateSlotName(slot)
        val target = fileFor(slot, ".json")
        return if (target.exists()) target.readText(StandardCharsets.UTF_8) else null
    }

    override fun loadBackup(slot: String): String? {
        validateSlotName(slot)
        val backup = fileFor(slot, ".json.bak")
        return if (backup.exists()) backup.readText(StandardCharsets.UTF_8) else null
    }

    override fun delete(slot: String): Boolean {
        validateSlotName(slot)
        fileFor(slot, ".json.bak").delete()
        fileFor(slot, ".json.tmp").delete()
        val target = fileFor(slot, ".json")
        return if (target.exists()) target.delete() else false
    }

    override fun exists(slot: String): Boolean {
        validateSlotName(slot)
        return fileFor(slot, ".json").exists()
    }

    private fun fileFor(slot: String, ext: String): File = File(directory, "$slot$ext")
}

private val SLOT_REGEX = Regex("^[a-zA-Z0-9_-]{1,64}$")

fun validateSlotName(slot: String) {
    require(SLOT_REGEX.matches(slot)) {
        "Invalid save slot '$slot'. Allowed: 1-64 chars [a-zA-Z0-9_-]."
    }
}

/**
 * Wraps save payloads with schemaVersion, step-by-step migration hooks,
 * and automatic recovery from backup if the primary file is corrupted.
 */
class VersionedSaveManager(
    private val store: SaveStore,
    private val currentVersion: Int,
    private val migrations: Map<Int, (JsonValue.JsonObj) -> JsonValue.JsonObj> = emptyMap()
) {
    init {
        require(currentVersion >= 1) { "currentVersion must be >= 1, got $currentVersion" }
    }

    fun save(slot: String, payload: JsonValue.JsonObj) {
        val envelope = JsonValue.JsonObj(
            linkedMapOf(
                "schemaVersion" to JsonValue.JsonNum(currentVersion.toDouble()),
                "payload" to payload
            )
        )
        store.save(slot, JsonWriter.stringify(envelope, pretty = true))
    }

    fun load(slot: String): JsonValue.JsonObj? {
        val primaryRaw = store.load(slot)
        if (primaryRaw != null) {
            tryParseAndMigrate(primaryRaw)?.let { return it }
        }
        val backupRaw = (store as? BackupCapableSaveStore)?.loadBackup(slot) ?: return null
        return tryParseAndMigrate(backupRaw)
    }

    private fun tryParseAndMigrate(raw: String): JsonValue.JsonObj? {
        val envelope = try {
            JsonParser.parse(raw) as? JsonValue.JsonObj ?: return null
        } catch (_: JsonParseException) {
            return null
        }

        var version = envelope.int("schemaVersion", 0)
        var payload = envelope.obj("payload") ?: return null
        if (version < 1 || version > currentVersion) return null

        while (version < currentVersion) {
            val step = migrations[version] ?: return null
            payload = step(payload)
            version++
        }
        return payload
    }
}