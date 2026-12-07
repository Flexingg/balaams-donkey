package com.cor925.donkey.core

/**
 * Selects the top-K most relevant tools for small on-device models (0.5B–4B) so they don't get overwhelmed
 * when multiple Cor925 apps (Word, Salt, Coins, Gauntlet) expose 20–30+ tools simultaneously.
 */
object ToolSelector {

    private val stopWords = setOf(
        "a", "an", "the", "is", "are", "was", "were", "be", "to", "of", "in", "on", "for", "with",
        "and", "or", "my", "me", "i", "you", "your", "it", "this", "that", "what", "how", "when",
        "where", "who", "why", "do", "does", "did", "can", "could", "please", "tell", "show", "give",
    )

    fun selectForOnDevice(
        query: String,
        tools: List<DonkeyToolSpec>,
        maxTools: Int = 6,
    ): List<DonkeyToolSpec> {
        if (tools.size <= maxTools) return tools

        val queryTokens = tokenize(query)
        if (queryTokens.isEmpty()) return tools.take(maxTools)

        val scored = tools.mapIndexed { idx, tool ->
            val score = scoreTool(queryTokens, tool)
            Triple(tool, score, idx)
        }

        return scored
            .sortedWith(compareByDescending<Triple<DonkeyToolSpec, Int, Int>> { it.second }.thenBy { it.third })
            .take(maxTools)
            .map { it.first }
    }

    private fun scoreTool(queryTokens: Set<String>, tool: DonkeyToolSpec): Int {
        var score = 0
        val keywordTokens = tool.keywords.flatMap { tokenize(it) }.toSet()
        val nameTokens = tokenize(tool.name.replace('_', ' '))
        val descTokens = tokenize(tool.description)
        val appTokens = tool.sourceApp?.let { tokenize(it) }.orEmpty()

        for (q in queryTokens) {
            if (q in keywordTokens || keywordTokens.any { it.startsWith(q) || q.startsWith(it) }) score += 6
            if (q in nameTokens || nameTokens.any { it.startsWith(q) }) score += 4
            if (q in appTokens) score += 5
            if (q in descTokens) score += 2
        }
        return score
    }

    private fun tokenize(text: String): Set<String> = text.lowercase()
        .replace(Regex("[^a-z0-9\\s]"), " ")
        .split(Regex("\\s+"))
        .filter { it.length >= 2 && it !in stopWords }
        .toSet()
}
