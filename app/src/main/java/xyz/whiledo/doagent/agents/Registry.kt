package xyz.whiledo.doagent.agents

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import xyz.whiledo.doagent.core.Remote
import xyz.whiledo.doagent.data.AgentConfig
import xyz.whiledo.doagent.data.Settings
import xyz.whiledo.doagent.data.Store

enum class AgentState { Unknown, Missing, SignedOut, SignedIn }

object Registry {
    val builtin = listOf(
        AgentConfig(
            id = "claude", name = "Claude Code", kind = "claude", bin = "claude", builtin = true,
            loginCmd = "claude auth login",
            installCmd = "curl -fsSL https://claude.ai/install.sh | bash",
            note = "Anthropic. Sign in with your Claude account.",
        ),
        AgentConfig(
            id = "codex", name = "Codex", kind = "codex", bin = "codex", builtin = true,
            loginCmd = "codex login --device-auth",
            installCmd = "npm install -g @openai/codex",
            note = "OpenAI. Sign in with ChatGPT using a device code.",
        ),
        AgentConfig(
            id = "opencode", name = "OpenCode", kind = "opencode", bin = "opencode", builtin = true,
            loginCmd = "opencode auth login",
            installCmd = "curl -fsSL https://opencode.ai/install | bash",
            note = "Open source. Bring your own provider or API key.",
        ),
    )

    /** Ready-made extra agents the user can add in Settings. */
    val presets = listOf(
        AgentConfig("gemini", "Gemini CLI", "generic", "gemini", runTemplate = "gemini -p {prompt}", loginCmd = "gemini", installCmd = "npm install -g @google/gemini-cli",
            statusCmd = "[ -s ~/.gemini/oauth_creds.json ] || [ -n \"\$GEMINI_API_KEY\" ]", note = "Google. Plain text output."),
        AgentConfig("qwen", "Qwen Code", "generic", "qwen", runTemplate = "qwen -p {prompt}", loginCmd = "qwen", installCmd = "npm install -g @qwen-code/qwen-code",
            statusCmd = "[ -s ~/.qwen/oauth_creds.json ] || [ -n \"\$OPENAI_API_KEY\" ]", note = "Alibaba. Plain text output."),
        AgentConfig("aider", "Aider", "generic", "aider", runTemplate = "aider --yes-always --no-pretty --message {prompt}", loginCmd = "", installCmd = "python -m pip install aider-install && aider-install",
            statusCmd = "", note = "Uses API keys from your environment."),
        AgentConfig("cursor", "Cursor Agent", "generic", "cursor-agent", runTemplate = "cursor-agent -p {prompt}", loginCmd = "cursor-agent login", installCmd = "curl https://cursor.com/install -fsS | bash",
            statusCmd = "cursor-agent status >/dev/null 2>&1", note = "Cursor CLI. Plain text output."),
    )

    fun all(s: Settings = Store.settings.value): List<AgentConfig> =
        (builtin + s.customAgents).filter { it.id !in s.hiddenAgents }

    /** Install command for the environment in use: npm inside the built-in terminal, the official installer elsewhere. */
    fun installFor(a: AgentConfig): String =
        if (xyz.whiledo.doagent.core.Local.active && a.builtin) when (a.id) {
            "claude" -> "npm install -g @anthropic-ai/claude-code"
            "codex" -> "npm install -g @openai/codex"
            "opencode" -> "npm install -g opencode-ai"
            else -> a.installCmd
        } else a.installCmd

    fun find(id: String, s: Settings = Store.settings.value): AgentConfig? =
        (builtin + s.customAgents).firstOrNull { it.id == id }

    private fun statusScript(a: AgentConfig): String {
        val bin = a.bin.ifBlank { a.id }
        val installed = "command -v $bin >/dev/null 2>&1 || { echo MISSING; exit 0; }; "
        val auth = when (a.kind) {
            "claude" -> "if claude auth status 2>/dev/null | grep -q '\"loggedIn\": *true'; then echo OK; elif [ -n \"\$ANTHROPIC_API_KEY\" ]; then echo OK; else echo NOAUTH; fi"
            "codex" -> "if [ -s \"\$HOME/.codex/auth.json\" ] || [ -n \"\$OPENAI_API_KEY\" ]; then echo OK; else echo NOAUTH; fi"
            "opencode" -> "if [ -s \"\${XDG_DATA_HOME:-\$HOME/.local/share}/opencode/auth.json\" ] || [ -n \"\$OPENROUTER_API_KEY\" ] || [ -n \"\$ANTHROPIC_API_KEY\" ] || [ -n \"\$OPENAI_API_KEY\" ]; then echo OK; else echo NOAUTH; fi"
            else -> if (a.statusCmd.isBlank()) "echo OK" else "if ( ${a.statusCmd} ) >/dev/null 2>&1; then echo OK; else echo NOAUTH; fi"
        }
        return installed + auth
    }

    suspend fun check(a: AgentConfig): AgentState = runCatching {
        val r = Remote.exec(statusScript(a), 20000)
        when {
            "MISSING" in r.out -> AgentState.Missing
            "OK" in r.out -> AgentState.SignedIn
            else -> AgentState.SignedOut
        }
    }.getOrDefault(AgentState.Unknown)

    /** Writes an OpenCode API key straight into its auth store. */
    suspend fun saveOpenCodeKey(provider: String, key: String) {
        val path = "~/.local/share/opencode/auth.json"
        val cur = runCatching { Remote.readText(path) }.getOrNull()
        val obj = runCatching { parser.parseToJsonElement(cur ?: "{}").jsonObject }.getOrNull() ?: JsonObject(emptyMap())
        val entry = JsonObject(mapOf("type" to kotlinx.serialization.json.JsonPrimitive("api"), "key" to kotlinx.serialization.json.JsonPrimitive(key)))
        val merged = JsonObject(obj + (provider to entry))
        Remote.writeText(path, merged.toString())
        Remote.exec("chmod 600 ~/.local/share/opencode/auth.json")
    }
}

@Suppress("unused")
private val keepImports: Pair<JsonArray?, Int> = null to 0
