package xyz.whiledo.doagent.data

import kotlinx.serialization.Serializable

const val DEFAULT_SHELL_PREFIX =
    "export PATH=\"\$HOME/.local/bin:\$HOME/.npm-global/bin:\$HOME/.bun/bin:\$HOME/.opencode/bin:\$HOME/.cargo/bin:/usr/local/bin:\$PATH\"; " +
        "[ -s \"\$HOME/.nvm/nvm.sh\" ] && . \"\$HOME/.nvm/nvm.sh\" >/dev/null 2>&1; "

@Serializable
data class Connection(
    val host: String = "",
    val port: Int = 22,
    val user: String = "",
    val auth: String = "password", // password | key
    val preset: String = "local", // local (built-in terminal) | ssh
) {
    val configured get() = preset == "local" || (host.isNotBlank() && user.isNotBlank())
    val key get() = if (preset == "local") "local" else "$user@$host:$port"
}

@Serializable
data class Workspace(val id: String, val name: String, val path: String)

@Serializable
data class AgentConfig(
    val id: String,
    val name: String,
    val kind: String, // claude | codex | opencode | generic
    val bin: String,
    val builtin: Boolean = false,
    /** Generic agents: command line with {prompt} and optional {model} placeholders. */
    val runTemplate: String = "",
    val loginCmd: String = "",
    val installCmd: String = "",
    /** Shell snippet that exits 0 when the agent is signed in. Empty = assume signed in. */
    val statusCmd: String = "",
    val note: String = "",
)

@Serializable
data class Settings(
    val onboardingDone: Boolean = false,
    val gateDone: Boolean = false,
    val theme: String = "dark",
    val connection: Connection = Connection(),
    val workspaces: List<Workspace> = emptyList(),
    val workspaceId: String? = null,
    val customAgents: List<AgentConfig> = emptyList(),
    val hiddenAgents: List<String> = emptyList(),
    val agentId: String = "claude",
    val modelId: String = "",
    val mode: String = "ask", // plan | ask | auto | full
    val autoUpdate: Boolean = true,
    val updateBase: String = "https://git.whiledo.xyz",
    val updateRepo: String = "whileAI/DoAgent",
    val hostKeys: Map<String, String> = emptyMap(),
    val shellPrefix: String = DEFAULT_SHELL_PREFIX,
    val modelCache: Map<String, List<String>> = emptyMap(),
    val lastConversationId: String? = null,
    val lastUpdateCheck: Long = 0,
)

@Serializable
data class ToolCall(
    val id: String,
    val name: String,
    val summary: String,
    val input: String = "",
    val output: String = "",
    val status: String = "running", // running | ok | error
)

@Serializable
data class Denial(val toolName: String, val summary: String, val rule: String, val handled: Boolean = false)

@Serializable
data class Attachment(val name: String, val path: String = "", val mime: String = "", val size: Long = 0)

@Serializable
data class ChatMessage(
    val id: String,
    val role: String, // user | assistant | tool | info | error | approval
    val text: String = "",
    val tool: ToolCall? = null,
    val denials: List<Denial> = emptyList(),
    val attachments: List<Attachment> = emptyList(),
    val ts: Long = System.currentTimeMillis(),
)

@Serializable
data class Conversation(
    val id: String,
    val title: String = "New chat",
    val workspaceId: String? = null,
    val agentId: String = "claude",
    val modelId: String = "",
    val sessionId: String? = null,
    val mode: String = "ask",
    val messages: List<ChatMessage> = emptyList(),
    val updated: Long = System.currentTimeMillis(),
    val ctxUsed: Long = 0,
    val ctxWindow: Long = 0,
    val costUsd: Double = 0.0,
)

@Serializable
data class ConversationMeta(val id: String, val title: String, val agentId: String, val updated: Long)
