<p align="center"><img src="assets/icon.svg" width="112" alt="DoAgent icon"></p>

<h1 align="center">DoAgent</h1>

<p align="center">A flat, fast Android shell over the coding agents you already use:<br>
<b>Claude Code</b>, <b>Codex</b> and <b>OpenCode</b> (plus any other CLI agent).</p>

DoAgent does not run models itself. It drives the real CLIs inside a **built-in Linux terminal** (Alpine
Linux through proot, no root and no Termux needed) or on any computer or server over SSH, and turns their
output into a chat with tool cards, approvals, limits and context meters.

## Features

- **Built-in terminal.** One tap downloads a small Alpine Linux image and installs Node, git and curl inside
  the app. Claude Code, Codex and OpenCode install from the sign-in screen with one more tap.
- **Tutorial, then a mandatory sign-in step.** Set up the terminal, install a missing CLI, and sign in to at
  least one agent. Sign-in always happens inside the agent's own CLI; DoAgent never sees your account password.
- **Chat over the real CLIs.** Streaming answers, every command and file change as a card, and permission
  requests you can approve once, always, or deny. Modes: Plan, Ask first, Auto, Full access.
- **Files from your phone.** Import any file into the Linux side (picker, or share to DoAgent from any app),
  attach files and photos to a request, and save results back to the phone.
- **Viewers.** Images with zoom, PDF, zip and tar archives (browse, preview an entry, extract all), text
  files with an editor, and "open with another app" for everything else.
- **Model picker with categories.** Grouped by agent and provider, friendly names, search, and a custom id.
- **Limits and context.** 5-hour and weekly limits where the agent exposes them (Claude Code, Codex);
  missing windows aren't shown. A context ring shows how full the conversation is.
- **MCP servers, Skills and AGENTS.md.** Add or remove MCP servers per agent, create Skills and copy them
  between agents, edit project and global instruction files.
- **More agents.** Presets for Gemini CLI, Qwen Code, Aider and Cursor Agent, or your own command template.
- **Files and Terminal tabs.** Browse and edit files, and open a plain shell.
- **Patch updates.** On launch the app asks my Git for the latest release and downloads only a small binary
  patch against the APK you have installed (full APK as a fallback), verified with SHA-256.
- **Fluent design.** Flat layers, 4 and 8 px corners, a `#7F9DB9` accent and short, non-blocking motion.

## How it works

```
 DoAgent (app)  -->  built-in Alpine Linux (proot)  -->  claude / codex / opencode
        \------>  or SSH to a computer / server  -->  the same CLIs
```

Prompts go out as one command per run, for example `claude -p ... --output-format stream-json`,
`codex exec --json` and `opencode run --format json`, and their JSON event streams are parsed into messages
and tool cards. Attached files are uploaded to `.doagent/uploads/` in the project and mentioned in the
prompt so the agent can open them. Private keys and passwords for SSH are stored encrypted with the Android
Keystore, and the first host key a machine shows is pinned.

The app targets Android API 28 on purpose: from API 29 Android forbids executing binaries from app storage,
which proot and the Linux guest need (Termux does the same). It is distributed outside Google Play.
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
| `app/src/main/jniLibs/` | proot and its loader (see Third-party) |
| `tools/patcher/` | Generates and verifies BSDIFF40 patches |
| `scripts/release.ps1` | Build, patch, manifest and publish |

## Status

Early version. The CLI event formats and flags follow the current Claude Code, Codex and OpenCode releases
and may need adjusting when those tools change.

## License

MIT

## Third-party

- [PRoot](https://github.com/proot-me/proot) (GPL-2.0-or-later) built for Android apps by
  [green-green-avk](https://github.com/green-green-avk/build-proot-android) (MIT scripts) ships as
  `libproot.so` and `libproot-loader.so`. Source: https://github.com/green-green-avk/proot
- [Alpine Linux](https://alpinelinux.org) is downloaded at setup time from its official mirror.
- JSch (mwiede fork, BSD), jbsdiff and Apache Commons Compress (Apache-2.0).
