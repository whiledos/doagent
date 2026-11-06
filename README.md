<p align="center"><img src="assets/icon.svg" width="112" alt="DoAgent icon"></p>

<h1 align="center">DoAgent</h1>

<p align="center">A flat, fast Android shell over the coding agents you already use:<br>
<b>Claude Code</b>, <b>Codex</b> and <b>OpenCode</b> (plus any other CLI agent).</p>

DoAgent does not run models or code itself. It drives the real CLIs in a real terminal that lives on a machine
you control (Termux on the same phone, or any computer or server over SSH) and turns their output into a
chat with tool cards, approvals, limits and context meters.

## Features

- **Tutorial, then a mandatory sign-in step.** Connect a machine, install a missing CLI, and sign in to at
  least one agent. Sign-in always happens inside the agent's own CLI; DoAgent never sees your account password.
- **Chat over the real CLIs.** Streaming answers, every command and file change as a card, and permission
  requests you can approve once, always, or deny.
- **Modes.** Plan (read only), Ask first, Auto, Full access.
- **Model picker with categories.** Grouped by agent and provider, friendly names, search, and a custom model id.
  Codex and OpenCode models are read from the CLI when it exposes them.
- **Limits and context.** 5-hour and weekly limits where the agent exposes them (Claude Code, Codex); windows
  that don't exist simply aren't shown. A context ring shows how full the conversation is.
- **MCP servers, Skills and AGENTS.md.** Add or remove MCP servers per agent, create Skills and copy them
  between agents, and edit project and global instruction files. Includes a one-tap `CLAUDE.md` that imports
  `AGENTS.md`.
- **More agents.** Settings has presets for Gemini CLI, Qwen Code, Aider and Cursor Agent, or define your own
  command template with `{prompt}`.
- **Files and Terminal tabs.** Browse and edit remote files over SFTP, and open a plain shell.
- **Patch updates.** On launch the app asks my Git for the latest release and, when there is one, downloads
  only a small binary patch against the APK you have installed (full APK as a fallback). Every download is
  verified with SHA-256 and you approve the install.
- **Fluent design.** Flat layers, 4 and 8 px corners, a `#7F9DB9` accent and short, non-blocking motion.

## How it works

```
 phone (DoAgent)  --SSH-->  machine with the CLIs  -->  claude / codex / opencode
                                   ^
                      Termux on the same phone, a PC, or a server
```

Prompts go out as one command per run, for example
`claude -p ... --output-format stream-json`, `codex exec --json` and `opencode run --format json`.
Their JSON event streams are parsed into messages and tool cards. Private keys and passwords are stored
encrypted with the Android Keystore, and the first host key a machine shows is pinned.

### Quick start with Termux on the same phone

1. Install Termux (from F-Droid) and run:
   ```sh
   pkg update -y && pkg install -y openssh
   passwd
   sshd
   whoami
   ```
2. In DoAgent choose **This phone (Termux)**, enter the user name from `whoami` and the password.
3. Install an agent from the sign-in screen and sign in.

## Updates and patches

Releases contain the full APK, an `update.json` manifest and, when possible, patches from earlier
versions (`DoAgent-<from>-to-<to>.patch`, BSDIFF40). The app reads the latest release from the Git API,
fetches `update.json`, downloads the matching patch, rebuilds the new APK from the installed one, checks the
SHA-256 and hands it to Android's package installer. If no matching patch exists it downloads the full APK.

Release download links are behind a browser challenge on my server, so the same files are also committed to
the `updates` branch (`v<version>/...`) and the app reads them through `/api/v1/repos/<repo>/raw/...`.

Make a release (signing key and password come from the environment, see below):

```powershell
.\scripts\release.ps1 -From C:\path\to\DoAgent-0.1.0.apk -Publish -Notes "What changed"
```

## Building

Requirements: JDK 17+, Android SDK (API 37), and the private `do-design` library.

```sh
git clone --recurse-submodules https://git.whiledo.xyz/whileAI/DoAgent.git
./gradlew :app:assembleRelease
```

`do-design` is a git submodule pointing at a private repository (the shared design system), so the
submodule can only be fetched by its owner. The released APK is the public artifact.

Release signing is read from the environment: `DOAGENT_KEYSTORE` (path to the `.jks`, alias `doagent`) and
`DOAGENT_KEYSTORE_PASSWORD`. Nothing secret is stored in the repository. Without them the APK is unsigned.

## Project layout

| Path | What it is |
| --- | --- |
| `app/` | The Android app (Kotlin, Jetpack Compose) |
| `do-design/` | Design system library (submodule, private) |
| `tools/patcher/` | Generates and verifies BSDIFF40 patches |
| `scripts/release.ps1` | Build, patch, manifest and publish |

## Status

Early version. The CLI event formats and flags follow the current Claude Code, Codex and OpenCode releases
and may need adjusting when those tools change.

## License

MIT
