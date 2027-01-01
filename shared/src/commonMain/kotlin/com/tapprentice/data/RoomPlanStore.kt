package com.tapprentice.data

import com.tapprentice.chat.TaskState
import com.tapprentice.plan.Ends
import com.tapprentice.plan.Every
import com.tapprentice.plan.Plan
import com.tapprentice.plan.PlanResult
import com.tapprentice.plan.PlanStore
import com.tapprentice.plan.Timing
import com.tapprentice.plan.WhenLocked
import kotlinx.coroutines.flow.map
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.isoDayNumber
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

class RoomPlanStore(private val dao: PlanDao) : PlanStore {
    override fun plans() = dao.plans().map { rows -> rows.map(::plan) }
    override suspend fun all() = dao.all().map(::plan)
    override suspend fun save(plan: Plan) = dao.save(PlanRow(plan.id, plan.routineId, PlanJson.encode(plan), plan.on, plan.handled, plan.last?.let(PlanJson::encode).orEmpty()))
    override suspend fun delete(id: Long) = dao.delete(id)

    private fun plan(r: PlanRow) = PlanJson.decode(r.spec).let { (values, timing, locked) ->
        Plan(r.id, r.routineId, values, timing, locked, r.active, r.handled, if (r.last.isEmpty()) null else PlanJson.decodeResult(r.last))
    }
}

internal object PlanJson {
    fun encode(p: Plan): String = buildJsonObject {
        putJsonObject("values") { p.values.forEach { (k, v) -> put(k, v) } }
        put("time", p.timing.time.toString())
        put("start", p.timing.start.toString())
        p.timing.every?.let { put("every", it.name); put("interval", p.timing.interval) }
        if (p.timing.days.isNotEmpty()) putJsonArray("days") { p.timing.days.map { it.isoDayNumber }.sorted().forEach { add(it) } }
        p.timing.ends.on?.let { put("until", it.toString()) }
        p.timing.ends.after?.let { put("times", it) }
        put("locked", p.whenLocked.name)
    }.toString()

    fun decode(json: String): Triple<Map<String, String>, Timing, WhenLocked> {
        val o = Json.parseToJsonElement(json).jsonObject
        fun text(name: String) = o[name]?.jsonPrimitive?.content
        val timing = Timing(
            LocalTime.parse(text("time")!!), LocalDate.parse(text("start")!!), text("every")?.let(Every::valueOf), o["interval"]?.jsonPrimitive?.int ?: 1,
            o["days"]?.jsonArray?.map { DayOfWeek(it.jsonPrimitive.int) }?.toSet().orEmpty(), Ends(text("until")?.let(LocalDate::parse), o["times"]?.jsonPrimitive?.int),
        )
        return Triple(o.getValue("values").jsonObject.mapValues { it.value.jsonPrimitive.content }, timing, WhenLocked.valueOf(text("locked")!!))
    }

    fun encode(r: PlanResult): String = buildJsonObject { put("state", r.state.name); put("message", r.message); put("due", r.due); put("at", r.at) }.toString()

    fun decodeResult(json: String): PlanResult = Json.parseToJsonElement(json).jsonObject.let { o: JsonObject ->
        PlanResult(TaskState.valueOf(o.getValue("state").jsonPrimitive.content), o.getValue("message").jsonPrimitive.content, o.getValue("due").jsonPrimitive.long, o.getValue("at").jsonPrimitive.long)
    }
}
