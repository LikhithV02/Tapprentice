package com.tapprentice.routine

import com.tapprentice.agent.SavedStep
import com.tapprentice.agent.nowMillis
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A recording the user has not saved yet. It exists only in memory. */
data class Draft(
    val items: List<RecordedItem>,
    val parts: List<Part> = emptyList(),
    val leftOutSecret: Boolean = false,
    val leftOutPayment: Boolean = false,
) {
    val canSave: Boolean get() = items.isNotEmpty() && items.none { it.unclear }
}

class RoutineController(private val scope: CoroutineScope, private val store: RoutineStore, private val now: () -> Long = ::nowMillis) {
    private val _draft = MutableStateFlow<Draft?>(null)
    val draft: StateFlow<Draft?> = _draft.asStateFlow()
    val routines: Flow<List<Routine>> = store.routines()

    fun review(draft: Draft) { _draft.value = draft }
    fun review(steps: List<SavedStep>) = review(Draft(steps.map { RecordedItem(it) }))
    fun discard() { _draft.value = null }

    /** What was tapped at an unclear step. */
    fun identify(index: Int, as_: SavedStep) = edit { it.copy(items = it.items.mapIndexed { i, item -> if (i == index) RecordedItem(as_) else item }) }

    fun remove(index: Int) = edit { d ->
        val items = d.items.filterIndexed { i, _ -> i != index }
        // A part nobody uses any more would only ask for a value in vain.
        d.copy(items = items, parts = d.parts.filter { p -> items.any { it.step.mentions(p) } })
    }

    /** False when the name is empty or taken. */
    fun mark(example: String, name: String): Boolean {
        val d = _draft.value ?: return false
        val clean = name.trim()
        val others = d.parts.filterNot { it.example == example }
        if (clean.isEmpty() || example.isBlank() || others.any { it.name.equals(clean, ignoreCase = true) }) return false
        _draft.value = d.copy(parts = others + Part(clean, example))
        return true
    }

    fun unmark(example: String) = edit { d -> d.copy(parts = d.parts.filterNot { it.example == example }) }

    fun save(name: String): Boolean {
        val d = _draft.value ?: return false
        if (!d.canSave || name.isBlank()) return false
        _draft.value = null
        scope.launch { store.save(Routine(name = name.trim(), steps = d.items.map { it.step }, parts = d.parts, updatedAt = now())) }
        return true
    }

    fun delete(id: Long) { scope.launch { store.deleteRoutine(id) } }

    private fun edit(change: (Draft) -> Draft) = _draft.update { it?.let(change) }

    private fun SavedStep.mentions(p: Part) = listOf(text, label).any { Routine.replaceParts(it, listOf(p)) { "" } != it }
}
