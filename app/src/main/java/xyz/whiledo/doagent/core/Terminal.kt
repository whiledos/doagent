package xyz.whiledo.doagent.core

/**
 * A very small terminal screen: enough to render CLI login prompts, installers and a shell.
 * Handles printable text, CR/LF/BS/TAB, cursor moves (A-D, G), erase (J, K) and skips colours and OSC.
 */
class TermBuffer(private val maxLines: Int = 2000) {
    private val lines = ArrayList<StringBuilder>().apply { add(StringBuilder()) }
    private var row = 0
    private var col = 0
    private var state = 0 // 0 text, 1 esc, 2 csi, 3 osc, 4 skip-one, 6 osc-esc
    private val csi = StringBuilder()

    @Synchronized
    fun feed(s: String) {
        for (ch in s) step(ch)
        while (lines.size > maxLines) { lines.removeAt(0); row = (row - 1).coerceAtLeast(0) }
    }

    @Synchronized
    fun snapshot(): List<String> = lines.map { it.toString() }

    @Synchronized
    fun clear() { lines.clear(); lines.add(StringBuilder()); row = 0; col = 0 }

    private fun ensure(r: Int) { while (lines.size <= r) lines.add(StringBuilder()) }

    private fun put(ch: Char) {
        ensure(row)
        val l = lines[row]
        while (l.length < col) l.append(' ')
        if (col < l.length) l.setCharAt(col, ch) else l.append(ch)
        col++
    }

    private fun step(ch: Char) {
        when (state) {
            0 -> when (ch) {
                '\u001b' -> state = 1
                '\r' -> col = 0
                '\n' -> { row++; ensure(row) }
                '\b' -> if (col > 0) col--
                '\t' -> repeat(8 - col % 8) { put(' ') }
                '\u0007' -> {}
                else -> if (ch >= ' ') put(ch)
            }
            1 -> when (ch) {
                '[' -> { state = 2; csi.setLength(0) }
                ']' -> state = 3
                '(', ')', '#' -> state = 4
                else -> state = 0
            }
            2 -> if (ch in '@'..'~') { csiDone(ch); state = 0 } else csi.append(ch)
            3 -> when (ch) { '\u0007' -> state = 0; '\u001b' -> state = 6 }
            6 -> state = 0
            4 -> state = 0
        }
    }

    private fun csiDone(cmd: Char) {
        val raw = csi.toString()
        if (raw.startsWith("?") || raw.startsWith(">") || raw.startsWith("=")) return
        val p = raw.split(';').map { it.toIntOrNull() }
        val n = (p.getOrNull(0) ?: 1).coerceAtLeast(1)
        when (cmd) {
            'A' -> row = (row - n).coerceAtLeast(0)
            'B' -> { row += n; ensure(row) }
            'C' -> col += n
            'D' -> col = (col - n).coerceAtLeast(0)
            'G' -> col = (n - 1).coerceAtLeast(0)
            'H', 'f' -> col = ((p.getOrNull(1) ?: 1) - 1).coerceAtLeast(0)
            'J' -> when (p.getOrNull(0) ?: 0) {
                0 -> { ensure(row); val l = lines[row]; if (col < l.length) l.setLength(col); while (lines.size > row + 1) lines.removeAt(lines.size - 1) }
                2, 3 -> { lines.clear(); lines.add(StringBuilder()); row = 0 }
            }
            'K' -> {
                ensure(row); val l = lines[row]
                when (p.getOrNull(0) ?: 0) {
                    0 -> if (col < l.length) l.setLength(col)
                    1 -> for (i in 0 until minOf(col, l.length)) l.setCharAt(i, ' ')
                    2 -> l.setLength(0)
                }
            }
        }
    }
}
