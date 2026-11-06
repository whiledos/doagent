package xyz.whiledo.doagent.agents

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import xyz.whiledo.doagent.core.Remote
import xyz.whiledo.doagent.data.AgentConfig
import xyz.whiledo.doagent.data.Store
import java.time.Instant

data class ModelOption(
    val agentId: String,
    val id: String,        // "" = the agent's own default
    val name: String,
    val group: String,
    val hint: String = "",
    val context: Long = 0,
)

object Models {
    private val claude = listOf(
        ModelOption("claude", "", "Default", "Anthropic", "Whatever Claude Code picks"),
        ModelOption("claude", "claude-fable-5-1", "Fable 5.1", "Anthropic", "Most capable", 200_000),
        ModelOption("claude", "claude-opus-5-5", "Opus 5.5", "Anthropic", "Deep reasoning", 200_000),
        ModelOption("claude", "claude-sonnet-5-5", "Sonnet 5.5", "Anthropic", "Balanced speed and quality", 200_000),
        ModelOption("claude", "claude-haiku-5-5", "Haiku 5.5", "Anthropic", "Fastest and cheapest", 200_000),
    )

    private val codexFallback = listOf(
        ModelOption("codex", "", "Default", "OpenAI", "From ~/.codex/config.toml"),
        ModelOption("codex", "gpt-5-codex", "GPT-5 Codex", "OpenAI", "Tuned for coding", 272_000),
        ModelOption("codex", "gpt-5", "GPT-5", "OpenAI", "General purpose", 272_000),
    )

    fun pretty(id: String): String {
        val last = id.substringAfterLast('/')
        return last.split('-', '_', ':').filter { it.isNotBlank() }.joinToString(" ") { w ->
            when {
                w.equals("gpt", true) -> "GPT"
                w.equals("glm", true) -> "GLM"
                w.firstOrNull()?.isDigit() == true -> w
                else -> w.replaceFirstChar { it.uppercase() }
            }
        }
    }

    fun contextFor(agentId: String, modelId: String): Long = when {
        modelId.contains("1m", true) -> 1_000_000
        agentId == "claude" -> 200_000
        agentId == "codex" -> 272_000
        modelId.contains("gemini", true) -> 1_000_000
        else -> 128_000
    }

    /** Loads the model list for an agent. Dynamic where the CLI exposes it, static otherwise. */
    suspend fun load(a: AgentConfig): List<ModelOption> = when (a.kind) {
        "claude" -> claude
        "codex" -> runCatching { codexFromCache() }.getOrNull()?.takeIf { it.size > 1 } ?: codexFallback
        "opencode" -> runCatching { openCode(a) }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: cached(a.id)?.takeIf { it.isNotEmpty() }
            ?: listOf(ModelOption(a.id, "", "Default", "OpenCode", "From opencode.json"))
        else -> listOf(ModelOption(a.id, "", "Default", a.name, "The agent's own model"))
    }

    private fun cached(agentId: String): List<ModelOption>? =
        Store.settings.value.modelCache[agentId]?.map { id ->
            ModelOption(agentId, id, pretty(id), providerOf(id))
        }

    private fun providerOf(id: String) = id.substringBefore('/', "other").replaceFirstChar { it.uppercase() }

    private suspend fun codexFromCache(): List<ModelOption> {
        val txt = Remote.readText("~/.codex/models_cache.json", 400_000) ?: return emptyList()
        val root = parser.parseToJsonElement(txt)
        val arr = (root as? JsonObject)?.get("models").arr() ?: root.arr() ?: return emptyList()
        val list = arr.mapNotNull { e ->
            val o = e.obj() ?: return@mapNotNull null
            val slug = o.s("slug") ?: o.s("id") ?: return@mapNotNull null
            if (o.s("visibility") == "hide" || o.s("visibility") == "none") return@mapNotNull null
            ModelOption("codex", slug, o.s("display_name") ?: pretty(slug), "OpenAI", o.s("description")?.take(70) ?: "", o.l("context_window") ?: 272_000)
        }
        return listOf(ModelOption("codex", "", "Default", "OpenAI", "From ~/.codex/config.toml")) + list
    }

    private suspend fun openCode(a: AgentConfig): List<ModelOption> {
        val r = Remote.exec("${a.bin.ifBlank { "opencode" }} models 2>/dev/null", 25000)
        if (!r.ok) return emptyList()
        val ids = r.out.lines().map { it.trim() }.filter { it.contains('/') && !it.contains(' ') }
        if (ids.isNotEmpty()) Store.update { it.copy(modelCache = it.modelCache + (a.id to ids)) }
        return listOf(ModelOption(a.id, "", "Default", "OpenCode", "From opencode.json")) +
            ids.map { ModelOption(a.id, it, pretty(it), providerOf(it)) }
    }
}

data class LimitItem(val label: String, val usedPercent: Float, val resetsAt: Long?)

object Limits {
    /** Returns the limits an agent exposes. Missing windows are simply absent. */
    suspend fun load(a: AgentConfig): List<LimitItem> = runCatching {
        when (a.kind) {
            "claude" -> claude()
            "codex" -> codex()
            else -> emptyList()
        }
    }.getOrDefault(emptyList())

    private suspend fun claude(): List<LimitItem> {
        val cmd = "f=\"\$HOME/.claude/.credentials.json\"; [ -s \"\$f\" ] || exit 0; " +
            "t=\$(sed -n 's/.*\"accessToken\" *: *\"\\([^\"]*\\)\".*/\\1/p' \"\$f\" | head -1); [ -n \"\$t\" ] || exit 0; " +
            "curl -s -m 10 -H \"Authorization: Bearer \$t\" -H 'anthropic-beta: oauth-2025-04-20' -H 'User-Agent: DoAgent' https://api.anthropic.com/api/oauth/usage"
        val r = Remote.exec(cmd, 20000)
        val o = tryJson(r.out.trim()) ?: return emptyList()
        fun item(key: String, label: String): LimitItem? {
            val w = o[key].obj() ?: return null
            val used = w.d("utilization") ?: return null
            val reset = w.s("resets_at")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
            return LimitItem(label, used.toFloat(), reset)
        }
        return listOfNotNull(item("five_hour", "5-hour"), item("seven_day", "Weekly"))
    }

    private suspend fun codex(): List<LimitItem> {
        val cmd = "d=\"\$HOME/.codex/sessions\"; [ -d \"\$d\" ] || exit 0; " +
            "f=\$(find \"\$d\" -name 'rollout-*.jsonl' -type f 2>/dev/null | xargs ls -t 2>/dev/null | head -3); " +
            "for x in \$f; do l=\$(grep '\"rate_limits\"' \"\$x\" | tail -1); [ -n \"\$l\" ] && { echo \"\$l\"; break; }; done"
        val r = Remote.exec(cmd, 25000)
        val line = r.out.lines().lastOrNull { it.contains("rate_limits") } ?: return emptyList()
        val o = tryJson(line) ?: return emptyList()
        val rl = o["payload"].obj()?.get("rate_limits").obj() ?: o["rate_limits"].obj() ?: return emptyList()
        val now = System.currentTimeMillis()
        val out = ArrayList<LimitItem>()
        for (k in listOf("primary", "secondary")) {
            val w = rl[k].obj() ?: continue
            val used = w.d("used_percent") ?: continue
            val mins = w.l("window_minutes") ?: 0
            val label = when {
                mins in 240..360 -> "5-hour"
                mins >= 9000 -> "Weekly"
                mins > 0 -> "${mins / 60}-hour"
                else -> k
            }
            val reset = w.l("resets_at")?.let { it * 1000 } ?: w.l("resets_in_seconds")?.let { now + it * 1000 }
            out += LimitItem(label, used.toFloat(), reset)
        }
        return out
    }
}
