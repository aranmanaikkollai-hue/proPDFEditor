package com.propdf.pdfedit.compare

/** Plain-text summary of a comparison, for sharing or saving. Pure, unit tested on the JVM. */
object CompareReport {

    fun format(result: CompareResult, nameA: String, nameB: String, maxSampleWords: Int = 20): String {
        val sb = StringBuilder()
        sb.append("Comparison of \"").append(nameA).append("\" (A) and \"").append(nameB).append("\" (B)\n")
        sb.append("Pages: ").append(result.pagesA).append(" in A, ").append(result.pagesB).append(" in B\n")
        if (result.identical) {
            sb.append("The documents are identical.\n")
        } else {
            sb.append("Identical pages: ").append(result.identicalPages)
                .append(", changed pages: ").append(result.changedPages)
                .append(", only in A: ").append(result.pagesOnlyInA)
                .append(", only in B: ").append(result.pagesOnlyInB).append('\n')
            sb.append("Words added: ").append(result.wordsAdded).append(", words removed: ").append(result.wordsRemoved).append('\n')
        }
        for (w in result.warnings) sb.append("Note: ").append(describe(w)).append('\n')
        sb.append('\n')
        for (p in result.pairs) {
            when {
                p.onlyInA -> sb.append("A page ").append(p.pageA!! + 1).append(": only in A (removed)\n")
                p.onlyInB -> sb.append("B page ").append(p.pageB!! + 1).append(": only in B (added)\n")
                p.identical -> sb.append("A page ").append(p.pageA!! + 1).append(" = B page ").append(p.pageB!! + 1).append(": identical\n")
                else -> {
                    sb.append("A page ").append(p.pageA!! + 1).append(" ~ B page ").append(p.pageB!! + 1).append(": ")
                    sb.append('+').append(p.wordsAdded).append(" / -").append(p.wordsRemoved).append(" words")
                    p.visualChangedPercent?.let { sb.append(", ").append(String.format(java.util.Locale.US, "%.2f", it)).append("% of the page differs") }
                    if (p.sizeDiffers) sb.append(", page size differs")
                    sb.append('\n')
                    if (p.removedSample.isNotEmpty()) sb.append("  removed: ").append(sample(p.removedSample, p.wordsRemoved, maxSampleWords)).append('\n')
                    if (p.addedSample.isNotEmpty()) sb.append("  added: ").append(sample(p.addedSample, p.wordsAdded, maxSampleWords)).append('\n')
                }
            }
        }
        return sb.toString()
    }

    private fun sample(words: List<String>, total: Int, max: Int): String {
        val shown = words.take(max).joinToString(" ")
        return if (total > max) shown + " ... (" + (total - max) + " more)" else shown
    }

    private fun describe(w: CompareWarning): String = when (w) {
        CompareWarning.TEXT_NOT_PERMITTED_A -> "Document A does not allow text extraction, so text was not compared."
        CompareWarning.TEXT_NOT_PERMITTED_B -> "Document B does not allow text extraction, so text was not compared."
        CompareWarning.NO_TEXT_LAYER -> "Neither document has a text layer; only the page pictures were compared."
        CompareWarning.PAGE_COUNT_DIFFERS -> "The documents have different numbers of pages."
    }
}
