package xyz.whiledo.doagent.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import xyz.whiledo.dodesign.components.DoButton
import xyz.whiledo.dodesign.components.DoButtonKind
import xyz.whiledo.dodesign.components.DoIcon
import xyz.whiledo.dodesign.components.DoText
import xyz.whiledo.dodesign.theme.DoTheme

private data class TutorialPage(val icon: ImageVector, val title: String, val body: String, val bullets: List<String> = emptyList())

private val pages = listOf(
    TutorialPage(
        Icons.Outlined.AutoAwesome, "Welcome to DoAgent",
        "A fast, flat shell over the coding agents you already use: Claude Code, Codex and OpenCode.",
        listOf("Chat, run commands and edit files from your phone", "DoAgent drives the real CLIs, it never replaces them"),
    ),
    TutorialPage(
        Icons.Outlined.Dns, "A terminal inside the app",
        "Agents run in a real Linux terminal. DoAgent ships its own, no Termux needed:",
        listOf("One tap sets up a private Alpine Linux with Node and git (about 150 MB)", "Prefer a computer or server? Connect over SSH instead", "Everything stays on your phone, keys are stored encrypted"),
    ),
    TutorialPage(
        Icons.Outlined.Key, "Sign in to an agent",
        "Install a CLI if it's missing, then sign in with its own login. You need at least one agent to continue.",
        listOf("Claude Code: your Claude account", "Codex: ChatGPT device code", "OpenCode: any provider or API key"),
    ),
    TutorialPage(
        Icons.Outlined.Chat, "Chat with tools",
        "Pick a model, then choose how much freedom the agent gets.",
        listOf("Plan: read only", "Ask first: risky steps wait for your tap", "Auto: edits allowed, Full: no guard rails", "Every command and file change shows up as a card"),
    ),
    TutorialPage(
        Icons.Outlined.Bolt, "Limits and context",
        "See your 5-hour and weekly limits when the agent exposes them, and how full the context window is.",
        listOf("Tap the meters in the chat header for details", "Missing limits are simply not shown"),
    ),
    TutorialPage(
        Icons.Outlined.Extension, "MCP, Skills, AGENTS.md",
        "Extend your agents without a terminal.",
        listOf("Add and remove MCP servers", "Create and sync Skills across agents", "Edit AGENTS.md for each project"),
    ),
    TutorialPage(
        Icons.Outlined.SystemUpdate, "Light updates",
        "DoAgent checks my Git for new versions when you open it and downloads only a small patch, not the whole APK.",
        listOf("You always approve the install", "Falls back to the full APK if a patch can't be used"),
    ),
)

@Composable
fun Tutorial(onDone: () -> Unit) {
    val c = DoTheme.colors
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    val last = pager.currentPage == pages.lastIndex
    Column(Modifier.fillMaxSize().background(c.background).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.End) {
            DoButton("Skip", onDone, kind = DoButtonKind.Subtle, compact = true)
        }
        HorizontalPager(pager, Modifier.weight(1f)) { i ->
            val p = pages[i]
            Column(
                Modifier.fillMaxSize().padding(horizontal = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    Modifier.size(88.dp).clip(RoundedCornerShape(8.dp)).background(c.accentSubtle)
                        .border(1.dp, c.accent.copy(alpha = 0.4f), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) { DoIcon(p.icon, tint = c.onAccentSubtle, size = 40.dp) }
                Box(Modifier.height(28.dp))
                DoText(p.title, style = DoTheme.type.title, textAlign = TextAlign.Center)
                Box(Modifier.height(10.dp))
                DoText(p.body, color = c.textSecondary, textAlign = TextAlign.Center)
                Box(Modifier.height(20.dp))
                Column(
                    Modifier.fillMaxWidth().clip(DoTheme.shapes.medium).background(c.layer2).border(1.dp, c.stroke, DoTheme.shapes.medium).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    p.bullets.forEach { b ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.padding(top = 8.dp).size(5.dp).clip(RoundedCornerShape(1.dp)).background(c.accent))
                            DoText(b, style = DoTheme.type.footnote.copy(lineHeight = androidx.compose.ui.unit.TextUnit(18f, androidx.compose.ui.unit.TextUnitType.Sp)), modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                pages.indices.forEach { i ->
                    val on = i == pager.currentPage
                    val w by animateDpAsState(if (on) 22.dp else 6.dp, label = "dot")
                    val col by animateColorAsState(if (on) c.accent else c.strokeStrong, label = "dotc")
                    Box(Modifier.height(6.dp).width(w).clip(RoundedCornerShape(2.dp)).background(col))
                }
            }
            DoButton(
                if (last) "Get started" else "Next",
                { if (last) onDone() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
                kind = DoButtonKind.Primary,
            )
        }
    }
}
