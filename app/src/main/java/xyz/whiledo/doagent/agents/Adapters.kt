package xyz.whiledo.doagent.agents

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import xyz.whiledo.doagent.core.cdCmd
import xyz.whiledo.doagent.core.shQuote
import xyz.whiledo.doagent.data.AgentConfig

sealed interface AgentEvent {
    data class Session(val id: String) : AgentEvent
    data class TextDelta(val text: String) : AgentEvent
    data class Text(val text: String) : AgentEvent
    data class ToolStart(val id: String, val name: String, val summary: String, val input: String) : AgentEvent
    data class ToolEnd(val id: String, val output: String, val isError: Boolean) : AgentEvent
    data class Usage(val contextUsed: Long, val output: Long, val window: Long?, val costUsd: Double?) : AgentEvent
    data class Denied(val toolName: String, val summary: String, val rule: String) : AgentEvent
    data class Failure(val message: String) : AgentEvent
    data class Raw(val line: String) : AgentEvent
}

data class RunRequest(
    val prompt: String,
    val workdir: String,
    val model: String,
    val sessionId: String?,
    val mode: String, // plan | ask | auto | full
    val allow: List<String> = emptyList(),
)

interface AgentAdapter {
    fun command(cfg: AgentConfig, r: RunRequest): String
    fun parse(line: String): List<AgentEvent>
}

internal val parser = Json { ignoreUnknownKeys = true; isLenient = true }

internal fun JsonElement?.obj(): JsonObject? = this as? JsonObject
internal fun JsonElement?.arr(): JsonArray? = this as? JsonArray
internal fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString || it.contentOrNull != null }?.contentOrNull
internal fun JsonObject.s(k: String): String? = this[k].str()
internal fun JsonObject.l(k: String): Long? = (this[k] as? JsonPrimitive)?.longOrNull
internal fun JsonObject.d(k: String): Double? = (this[k] as? JsonPrimitive)?.doubleOrNull
internal fun JsonObject.b(k: String): Boolean? = (this[k] as? JsonPrimitive)?.booleanOrNull

internal fun tryJson(line: String): JsonObject? {
    val t = line.trim()
    if (!t.startsWith("{")) return null
    return runCatching { parser.parseToJsonElement(t).jsonObject }.getOrNull()
}

internal fun summarize(name: String, input: JsonObject?): String {
    fun f(k: String) = input?.s(k)
    return when (name.lowercase()) {
        "bash", "shell", "command" -> f("command") ?: f("cmd") ?: name
        "read", "write", "edit", "multiedit", "notebookedit" -> f("file_path") ?: f("path") ?: name
        "glob", "grep" -> f("pattern") ?: name
        "webfetch", "websearch" -> f("url") ?: f("query") ?: name
        "task" -> f("description") ?: name
        else -> f("command") ?: f("file_path") ?: f("path") ?: f("pattern") ?: f("query") ?: f("url") ?: input?.toString()?.take(120) ?: name
    }
}

private fun contentText(e: JsonElement?): String = when (e) {
    is JsonPrimitive -> e.contentOrNull ?: ""
    is JsonArray -> e.joinToString("\n") { it.obj()?.s("text") ?: "" }.trim()
    else -> ""
}

// ---------------------------------------------------------------- Claude Code
object ClaudeAdapter : AgentAdapter {
    override fun command(cfg: AgentConfig, r: RunRequest): String {
        val sb = StringBuilder(cdCmd(r.workdir)).append(" && exec ").append(cfg.bin.ifBlank { "claude" })
        sb.append(" -p ").append(shQuote(r.prompt))
        sb.append(" --output-format stream-json --verbose --include-partial-messages")
        if (r.model.isNotBlank()) sb.append(" --model ").append(shQuote(r.model))
        if (!r.sessionId.isNullOrBlank()) sb.append(" --resume ").append(shQuote(r.sessionId))
        when (r.mode) {
            "plan" -> sb.append(" --permission-mode plan")
            "auto" -> sb.append(" --permission-mode acceptEdits")
            "full" -> sb.append(" --dangerously-skip-permissions")
            else -> sb.append(" --permission-mode default")
        }
        if (r.allow.isNotEmpty()) sb.append(" --allowedTools ").append(r.allow.joinToString(" ") { shQuote(it) })
        return sb.toString()
    }

    override fun parse(line: String): List<AgentEvent> {
        val o = tryJson(line) ?: return listOf(AgentEvent.Raw(line))
        val out = ArrayList<AgentEvent>()
        when (o.s("type")) {
            "system" -> if (o.s("subtype") == "init") o.s("session_id")?.let { out += AgentEvent.Session(it) }
            "stream_event" -> {
                val ev = o["event"].obj()
                if (ev?.s("type") == "content_block_delta") {
                    val d = ev["delta"].obj()
                    if (d?.s("type") == "text_delta") d.s("text")?.let { out += AgentEvent.TextDelta(it) }
                }
            }
            "assistant" -> {
                val m = o["message"].obj()
                if (m?.s("model") == "<synthetic>" && o.b("is_api_error_message") == true) {
                    out += AgentEvent.Failure(contentText(m["content"]))
                } else {
                    m?.get("content").arr()?.forEach { b ->
                        val bo = b.obj() ?: return@forEach
                        when (bo.s("type")) {
                            "text" -> bo.s("text")?.let { out += AgentEvent.Text(it) }
                            "tool_use" -> {
                                val name = bo.s("name") ?: "tool"
                                val input = bo["input"].obj()
                                out += AgentEvent.ToolStart(bo.s("id") ?: name, name, summarize(name, input), input?.toString() ?: "")
                            }
                        }
                    }
                    val u = m?.get("usage").obj()
                    if (u != null) {
                        val ctx = (u.l("input_tokens") ?: 0) + (u.l("cache_read_input_tokens") ?: 0) + (u.l("cache_creation_input_tokens") ?: 0)
                        if (ctx > 0) out += AgentEvent.Usage(ctx, u.l("output_tokens") ?: 0, null, null)
                    }
                }
            }
            "user" -> o["message"].obj()?.get("content").arr()?.forEach { b ->
                val bo = b.obj() ?: return@forEach
                if (bo.s("type") == "tool_result") {
                    out += AgentEvent.ToolEnd(bo.s("tool_use_id") ?: "", contentText(bo["content"]), bo.b("is_error") == true)
                }
            }
            "result" -> {
                o["permission_denials"].arr()?.forEach { d ->
                    val dobj = d.obj() ?: return@forEach
                    val name = dobj.s("tool_name") ?: "tool"
                    val input = dobj["tool_input"].obj()
                    val summary = summarize(name, input)
                    val rule = if (name == "Bash") "Bash($summary)" else name
                    out += AgentEvent.Denied(name, summary, rule)
                }
                val window = o["modelUsage"].obj()?.values?.firstNotNullOfOrNull { it.obj()?.l("contextWindow") }
                out += AgentEvent.Usage(0, 0, window, o.d("total_cost_usd"))
                if (o.b("is_error") == true) out += AgentEvent.Failure(o.s("result") ?: "Agent error")
                o.s("session_id")?.let { out += AgentEvent.Session(it) }
            }
        }
        return out
    }
}

// ---------------------------------------------------------------------- Codex
object CodexAdapter : AgentAdapter {
    override fun command(cfg: AgentConfig, r: RunRequest): String {
        val sb = StringBuilder(cdCmd(r.workdir)).append(" && exec ").append(cfg.bin.ifBlank { "codex" }).append(" exec")
        if (!r.sessionId.isNullOrBlank()) sb.append(" resume")
        sb.append(" --json --skip-git-repo-check")
        if (r.model.isNotBlank()) sb.append(" -m ").append(shQuote(r.model))
        when (r.mode) {
            "plan" -> sb.append(" -c sandbox_mode=\"read-only\"")
            "full" -> sb.append(" --dangerously-bypass-approvals-and-sandbox")
            else -> sb.append(" -c sandbox_mode=\"workspace-write\"")
        }
        if (!r.sessionId.isNullOrBlank()) sb.append(' ').append(shQuote(r.sessionId))
        sb.append(' ').append(shQuote(r.prompt))
        return sb.toString()
    }

    override fun parse(line: String): List<AgentEvent> {
        val o = tryJson(line) ?: return listOf(AgentEvent.Raw(line))
        val out = ArrayList<AgentEvent>()
        when (o.s("type")) {
            "thread.started" -> o.s("thread_id")?.let { out += AgentEvent.Session(it) }
            "item.started", "item.updated", "item.completed" -> {
                val done = o.s("type") == "item.completed"
                val it = o["item"].obj() ?: return out
                val id = it.s("id") ?: "item"
                when (it.s("type")) {
                    "agent_message" -> if (done) it.s("text")?.let { t -> out += AgentEvent.Text(t) }
                    "command_execution" -> {
                        val cmd = it.s("command") ?: "command"
                        if (!done) out += AgentEvent.ToolStart(id, "Shell", cmd, cmd)
                        else {
                            out += AgentEvent.ToolStart(id, "Shell", cmd, cmd)
                            val code = it.l("exit_code") ?: 0
                            out += AgentEvent.ToolEnd(id, it.s("aggregated_output") ?: "", code != 0L || it.s("status") == "failed")
                        }
                    }
                    "file_change" -> if (done) {
                        val ch = it["changes"].arr().orEmpty()
                        val paths = ch.mapNotNull { c -> c.obj()?.let { co -> (co.s("kind") ?: "edit") + " " + (co.s("path") ?: "") } }.joinToString(", ").ifBlank { "files" }
                        out += AgentEvent.ToolStart(id, "Edit", paths, JsonObject(mapOf("changes" to JsonArray(ch))).toString())
                        out += AgentEvent.ToolEnd(id, "", it.s("status") == "failed")
                    }
                    "todo_list" -> {
                        val todos = it["items"].arr().orEmpty().mapNotNull { td ->
                            val to = td.obj() ?: return@mapNotNull null
                            JsonObject(mapOf("content" to JsonPrimitive(to.s("text") ?: ""), "status" to JsonPrimitive(if (to.b("completed") == true) "completed" else "pending")))
                        }
                        out += AgentEvent.ToolStart(id, "TodoWrite", "plan", JsonObject(mapOf("todos" to JsonArray(todos))).toString())
                        if (done) out += AgentEvent.ToolEnd(id, "", false)
                    }
                    "mcp_tool_call" -> {
                        val n = (it.s("server") ?: "mcp") + "." + (it.s("tool") ?: "tool")
                        if (!done) out += AgentEvent.ToolStart(id, "MCP", n, it["arguments"]?.toString() ?: "")
                        else {
                            out += AgentEvent.ToolStart(id, "MCP", n, it["arguments"]?.toString() ?: "")
                            out += AgentEvent.ToolEnd(id, it["result"]?.toString()?.take(2000) ?: "", it.s("status") == "failed")
                        }
                    }
                    "web_search" -> if (done) {
                        val q = it.s("query") ?: "web search"
                        out += AgentEvent.ToolStart(id, "WebSearch", q, q)
                        out += AgentEvent.ToolEnd(id, "", false)
                    }
                    "error" -> if (done) out += AgentEvent.Failure(it.s("message") ?: "Error")
                }
            }
            "turn.completed" -> {
                val u = o["usage"].obj()
                val input = u?.l("input_tokens") ?: 0
                out += AgentEvent.Usage(input, u?.l("output_tokens") ?: 0, null, null)
            }
            "turn.failed" -> out += AgentEvent.Failure(o["error"].obj()?.s("message") ?: "Turn failed")
            "error" -> out += AgentEvent.Failure(o.s("message") ?: "Error")
        }
        return out
    }
}

// ------------------------------------------------------------------- OpenCode
object OpenCodeAdapter : AgentAdapter {
    override fun command(cfg: AgentConfig, r: RunRequest): String {
        val sb = StringBuilder(cdCmd(r.workdir)).append(" && exec ").append(cfg.bin.ifBlank { "opencode" }).append(" run --format json")
        if (r.model.isNotBlank()) sb.append(" -m ").append(shQuote(r.model))
        if (!r.sessionId.isNullOrBlank()) sb.append(" -s ").append(shQuote(r.sessionId))
        if (r.mode == "plan") sb.append(" --agent plan")
        sb.append(' ').append(shQuote(r.prompt))
        return sb.toString()
    }

    private val seenSession = ThreadLocal<String?>()

    override fun parse(line: String): List<AgentEvent> {
        val o = tryJson(line) ?: return listOf(AgentEvent.Raw(line))
        val out = ArrayList<AgentEvent>()
        o.s("sessionID")?.let { if (seenSession.get() != it) { seenSession.set(it); out += AgentEvent.Session(it) } }
        val part = o["part"].obj()
        when (o.s("type")) {
            "text" -> part?.s("text")?.let { out += AgentEvent.Text(it) }
            "tool_use", "tool" -> {
                val name = part?.s("tool") ?: "tool"
                val state = part?.get("state").obj()
                val input = state?.get("input").obj()
                val id = part?.s("callID") ?: part?.s("id") ?: name
                out += AgentEvent.ToolStart(id, name, summarize(name, input), input?.toString() ?: "")
                val status = state?.s("status")
                if (status == "completed" || status == "error") out += AgentEvent.ToolEnd(id, state?.s("output") ?: state?.s("error") ?: "", status == "error")
            }
            "step_finish" -> {
                val t = part?.get("tokens").obj()
                val ctx = (t?.l("input") ?: 0) + ((t?.get("cache").obj()?.l("read")) ?: 0)
                out += AgentEvent.Usage(ctx, t?.l("output") ?: 0, null, part?.d("cost"))
            }
            "error" -> {
                val e = o["error"].obj()
                out += AgentEvent.Failure(e?.get("data").obj()?.s("message") ?: e?.s("name") ?: "Error")
            }
        }
        return out
    }
}

// -------------------------------------------------------------------- Generic
object GenericAdapter : AgentAdapter {
    override fun command(cfg: AgentConfig, r: RunRequest): String {
        val t = cfg.runTemplate.ifBlank { cfg.bin + " {prompt}" }
        val cmd = t.replace("{prompt}", shQuote(r.prompt)).replace("{model}", shQuote(r.model))
        return cdCmd(r.workdir) + " && exec " + cmd
    }

    override fun parse(line: String): List<AgentEvent> = listOf(AgentEvent.TextDelta(line + "\n"))
}

fun adapterFor(cfg: AgentConfig): AgentAdapter = when (cfg.kind) {
    "claude" -> ClaudeAdapter
    "codex" -> CodexAdapter
    "opencode" -> OpenCodeAdapter
    else -> GenericAdapter
}
