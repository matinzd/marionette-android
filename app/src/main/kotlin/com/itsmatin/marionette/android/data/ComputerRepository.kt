package com.itsmatin.marionette.android.data

import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

/** Saved computers, over Room. Settings travel as JSON (see [ComputerConfig]). */
class ComputerRepository(
    private val dao: ComputerDao,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    val computers: Flow<List<Computer>> = dao.observeAll().map { rows -> rows.map(::toComputer) }

    suspend fun get(id: String): Computer? = dao.get(id)?.let(::toComputer)

    suspend fun add(name: String, config: ComputerConfig): Computer {
        val computer = Computer(id = newId(), name = name, createdAt = clock(), config = config)
        dao.upsert(toEntity(computer))
        return computer
    }

    suspend fun update(computer: Computer) = dao.upsert(toEntity(computer))

    /** A copy named "<name> Copy", added at the end of the library and never connected. */
    suspend fun duplicate(id: String): Computer? {
        val original = get(id) ?: return null
        return add("${original.displayName} Copy", original.config)
    }

    suspend fun delete(id: String) = dao.delete(id)

    /** Notes a session that reached the computer, for the library card. */
    suspend fun markConnected(id: String, mode: String) {
        val computer = get(id) ?: return
        update(computer.copy(lastConnected = clock(), lastMode = mode))
    }

    companion object {
        internal val json = Json {
            ignoreUnknownKeys = true
            // A value this version does not know (a newer mode, say) falls back to the default.
            coerceInputValues = true
            encodeDefaults = true
        }

        internal fun toComputer(row: ComputerEntity) = Computer(
            id = row.id,
            name = row.name,
            createdAt = row.createdAt,
            lastConnected = row.lastConnected,
            lastMode = row.lastMode,
            config = json.decodeFromString(ComputerConfig.serializer(), row.configJson),
        )

        internal fun toEntity(computer: Computer) = ComputerEntity(
            id = computer.id,
            name = computer.name,
            createdAt = computer.createdAt,
            lastConnected = computer.lastConnected,
            lastMode = computer.lastMode,
            configJson = json.encodeToString(ComputerConfig.serializer(), computer.config),
        )
    }
}
