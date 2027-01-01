package com.tapprentice.data

import com.tapprentice.agent.SavedStep
import com.tapprentice.routine.Part
import com.tapprentice.routine.Routine
import com.tapprentice.routine.RoutineStore
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class RoomRoutineStore(private val dao: RoutineDao) : RoutineStore {
    override fun routines() = dao.routines().map { rows -> rows.map { Routine(it.id, it.name, SavedStep.decode(it.steps), decode(it.parts), it.updatedAt) } }
    override suspend fun save(routine: Routine) = dao.save(RoutineRow(routine.id, routine.name, SavedStep.encode(routine.steps), encode(routine.parts), routine.updatedAt))
    override suspend fun deleteRoutine(id: Long) = dao.delete(id)

    private fun encode(parts: List<Part>) = buildJsonArray { parts.forEach { addJsonObject { put("name", it.name); put("example", it.example) } } }.toString()
    private fun decode(json: String) = Json.parseToJsonElement(json).jsonArray.map { it.jsonObject }.map { Part(it.getValue("name").jsonPrimitive.content, it.getValue("example").jsonPrimitive.content) }
}
