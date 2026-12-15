package com.life.app.watch

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class ClientRecord(
    val op: String,
    val done: Boolean = false,
    val streak: Int = 0,
    val eventId: String = ""
)

interface ClientIdStore {
    fun get(clientId: String): ClientRecord?
    fun put(clientId: String, record: ClientRecord)
}

class MemoryClientIdStore : ClientIdStore {
    private val map = linkedMapOf<String, ClientRecord>()

    override fun get(clientId: String): ClientRecord? = map[clientId]

    override fun put(clientId: String, record: ClientRecord) {
        map[clientId] = record
    }
}

class FileClientIdStore(private val file: File) : ClientIdStore {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val lock = Any()

    override fun get(clientId: String): ClientRecord? = synchronized(lock) {
        read()[clientId]
    }

    override fun put(clientId: String, record: ClientRecord) = synchronized(lock) {
        val map = read().toMutableMap()
        map[clientId] = record
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(map))
    }

    private fun read(): Map<String, ClientRecord> {
        if (!file.exists()) return emptyMap()
        return runCatching {
            json.decodeFromString<Map<String, ClientRecord>>(file.readText())
        }.getOrDefault(emptyMap())
    }
}
