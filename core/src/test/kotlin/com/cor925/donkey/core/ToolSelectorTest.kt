package com.cor925.donkey.core

import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolSelectorTest {

    @Test
    fun selectsMostRelevantCrossAppToolsWithinCap() {
        val tools = listOf(
            DonkeyToolSpec("word_get_strongs", "Look up Greek/Hebrew Strong's lexicon", buildJsonObject {}, keywords = listOf("greek", "hebrew", "strongs")),
            DonkeyToolSpec("word_get_reading_progress", "Get Bible reading streak and chapters read", buildJsonObject {}, keywords = listOf("streak", "reading", "bible")),
            DonkeyToolSpec("word_add_prayer", "Add a prayer request", buildJsonObject {}, keywords = listOf("pray", "prayer")),
            DonkeyToolSpec("salt__daily_macros", "Get daily calories and protein", buildJsonObject {}, sourceApp = "Salt", keywords = listOf("food", "calories", "protein", "macros")),
            DonkeyToolSpec("coins__spending_summary", "Get spending by category or merchant", buildJsonObject {}, sourceApp = "Coins", keywords = listOf("spend", "spending", "money", "budget", "coffee")),
            DonkeyToolSpec("gauntlet__active_challenges", "List active Gauntlet challenges", buildJsonObject {}, sourceApp = "Gauntlet", keywords = listOf("challenge", "habit")),
            DonkeyToolSpec("word_book_stats", "Get chapter and verse counts", buildJsonObject {}, keywords = listOf("longest", "shortest", "chapters")),
        )

        val picked = ToolSelector.selectForOnDevice(
            query = "Correlate my Bible reading streak with my coffee spending in Coins",
            tools = tools,
            maxTools = 2,
        )

        assertEquals(2, picked.size)
        val names = picked.map { it.name }.toSet()
        assertTrue("Expected coins__spending_summary in $names", "coins__spending_summary" in names)
        assertTrue("Expected word_get_reading_progress in $names", "word_get_reading_progress" in names)
    }
}
