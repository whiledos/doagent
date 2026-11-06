package xyz.whiledo.doagent.agents

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

object AgentStatus {
    private val _states = MutableStateFlow<Map<String, AgentState>>(emptyMap())
    val states: StateFlow<Map<String, AgentState>> = _states
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    suspend fun refreshAll() = coroutineScope {
        _busy.value = true
        Registry.all().map { a -> async { a.id to Registry.check(a) } }.forEach { d ->
            val (id, st) = d.await()
            _states.update { it + (id to st) }
        }
        _busy.value = false
    }

    suspend fun refresh(id: String) {
        val a = Registry.find(id) ?: return
        _states.update { it + (id to Registry.check(a)) }
    }

    fun anySignedIn() = _states.value.values.any { it == AgentState.SignedIn }
}
