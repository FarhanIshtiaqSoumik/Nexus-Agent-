package com.example.core.util

enum class DiffLineType {
    CONTEXT,
    ADDED,
    REMOVED
}

data class DiffLine(
    val type: DiffLineType,
    val oldLineNumber: Int?,
    val newLineNumber: Int?,
    val text: String,
)

object DiffEngine {

    fun computeLineDiff(before: String, after: String, contextLines: Int = 3): List<DiffLine> {
        val oldLines = normalizeLines(before)
        val newLines = normalizeLines(after)
        val m = oldLines.size
        val n = newLines.size

        // Guard against pathological O(m*n) memory on very large files
        if (m * n > 400_000) {
            return fallbackDiff(oldLines, newLines)
        }

        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in m - 1 downTo 0) {
            for (j in n - 1 downTo 0) {
                dp[i][j] = if (oldLines[i] == newLines[j]) {
                    dp[i + 1][j + 1] + 1
                } else {
                    maxOf(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }

        val raw = mutableListOf<DiffLine>()
        var i = 0
        var j = 0
        while (i < m && j < n) {
            when {
                oldLines[i] == newLines[j] -> {
                    raw += DiffLine(DiffLineType.CONTEXT, i + 1, j + 1, oldLines[i])
                    i++; j++
                }
                dp[i + 1][j] >= dp[i][j + 1] -> {
                    raw += DiffLine(DiffLineType.REMOVED, i + 1, null, oldLines[i])
                    i++
                }
                else -> {
                    raw += DiffLine(DiffLineType.ADDED, null, j + 1, newLines[j])
                    j++
                }
            }
        }
        while (i < m) {
            raw += DiffLine(DiffLineType.REMOVED, i + 1, null, oldLines[i])
            i++
        }
        while (j < n) {
            raw += DiffLine(DiffLineType.ADDED, null, j + 1, newLines[j])
            j++
        }

        val changedIndices = raw.indices.filter { raw[it].type != DiffLineType.CONTEXT }
        if (changedIndices.isEmpty()) return emptyList()

        val keep = BooleanArray(raw.size)
        for (idx in changedIndices) {
            val start = maxOf(0, idx - contextLines)
            val end = minOf(raw.lastIndex, idx + contextLines)
            for (k in start..end) keep[k] = true
        }
        return raw.filterIndexed { index, _ -> keep[index] }
    }

    private fun normalizeLines(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        return text.replace("\r\n", "\n").replace("\r", "\n").split("\n")
    }

    private fun fallbackDiff(oldLines: List<String>, newLines: List<String>): List<DiffLine> {
        val out = mutableListOf<DiffLine>()
        val max = maxOf(oldLines.size, newLines.size)
        for (idx in 0 until max) {
            val oldLine = oldLines.getOrNull(idx)
            val newLine = newLines.getOrNull(idx)
            when {
                oldLine == newLine && oldLine != null -> {
                    // skip unchanged in huge fallback
                }
                else -> {
                    if (oldLine != null) out += DiffLine(DiffLineType.REMOVED, idx + 1, null, oldLine)
                    if (newLine != null) out += DiffLine(DiffLineType.ADDED, null, idx + 1, newLine)
                }
            }
        }
        return out
    }
}
