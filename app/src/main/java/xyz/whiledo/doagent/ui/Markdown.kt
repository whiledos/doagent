package xyz.whiledo.doagent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import xyz.whiledo.dodesign.components.DoIconButton
import xyz.whiledo.dodesign.components.DoText
import xyz.whiledo.dodesign.theme.DoTheme

private sealed interface Block {
    data class Para(val text: String) : Block
    data class Head(val level: Int, val text: String) : Block
    data class Bullet(val text: String, val marker: String) : Block
    data class Quote(val text: String) : Block
    data class Code(val lang: String, val code: String) : Block
}

private fun parse(src: String): List<Block> {
    val out = ArrayList<Block>()
    val lines = src.replace("\r", "").lines()
    var i = 0
    val para = StringBuilder()
    fun flush() { if (para.isNotBlank()) out += Block.Para(para.toString().trim()); para.setLength(0) }
    while (i < lines.size) {
        val l = lines[i]
        val t = l.trim()
        when {
            t.startsWith("```") -> {
                flush()
                val lang = t.removePrefix("```").trim()
                val code = StringBuilder(); i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) { code.appendLine(lines[i]); i++ }
                out += Block.Code(lang, code.toString().trimEnd())
            }
            t.startsWith("#") -> { flush(); val lv = t.takeWhile { it == '#' }.length.coerceIn(1, 4); out += Block.Head(lv, t.drop(lv).trim()) }
            Regex("^[-*+] .*").matches(t) -> { flush(); out += Block.Bullet(t.drop(2), "\u2022") }
            Regex("^\\d+[.)] .*").matches(t) -> { flush(); val n = t.takeWhile { it.isDigit() }; out += Block.Bullet(t.substringAfter(' '), "$n.") }
            t.startsWith(">") -> { flush(); out += Block.Quote(t.removePrefix(">").trim()) }
            t.isEmpty() -> flush()
            else -> { if (para.isNotEmpty()) para.append('\n'); para.append(t) }
        }
        i++
    }
    flush()
    return out
}

private fun inline(text: String, codeBg: Color): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        if (text.startsWith("**", i)) {
            val e = text.indexOf("**", i + 2)
            if (e > 0) { withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(text.substring(i + 2, e)) }; i = e + 2; continue }
        }
        if (text[i] == '`') {
            val e = text.indexOf('`', i + 1)
            if (e > 0) { withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg)) { append(text.substring(i + 1, e)) }; i = e + 1; continue }
        }
        append(text[i]); i++
    }
}

@Composable
fun Markdown(text: String, modifier: Modifier = Modifier) {
    val c = DoTheme.colors
    val copy = rememberCopy()
    val blocks = remember(text) { parse(text) }
    SelectionContainer {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            blocks.forEach { b ->
                when (b) {
                    is Block.Para -> DoText(inline(b.text, c.layer4), style = DoTheme.type.body)
                    is Block.Head -> DoText(inline(b.text, c.layer4), style = if (b.level <= 2) DoTheme.type.subtitle else DoTheme.type.bodyStrong)
                    is Block.Bullet -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DoText(b.marker, color = c.textSecondary)
                        DoText(inline(b.text, c.layer4), modifier = Modifier.weight(1f))
                    }
                    is Block.Quote -> Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                        Box(Modifier.width(3.dp).fillMaxHeight().background(c.strokeStrong))
                        DoText(inline(b.text, c.layer4), color = c.textSecondary, modifier = Modifier.padding(start = 10.dp))
                    }
                    is Block.Code -> Box(
                        Modifier.fillMaxWidth().clip(DoTheme.shapes.small).background(c.layer1)
                            .border(1.dp, c.stroke, DoTheme.shapes.small)
                    ) {
                        Column(Modifier.horizontalScroll(rememberScrollState()).padding(12.dp)) {
                            if (b.lang.isNotBlank()) DoText(b.lang, style = DoTheme.type.caption, color = c.textTertiary)
                            DoText(b.code, style = DoTheme.type.monoSmall, softWrap = false)
                        }
                        DoIconButton(Icons.Outlined.ContentCopy, { copy(b.code) }, Modifier.align(Alignment.TopEnd), size = 30.dp)
                    }
                }
            }
        }
    }
}

