package io.github.coder7657.epihealth

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfficialLinesTest {
    private val list =
        JSONArray(checkNotNull(javaClass.getResource("/lines-use.json")).readText(Charsets.UTF_8)).let { all ->
            (0 until all.length()).map(all::getJSONObject).associateBy { it.getString("id") }
        }

    @Test
    fun `every line in the app has the words, source, address and date of the checked list`() {
        for (line in Lines.all) {
            val checked = checkNotNull(list[line.id]) { "${line.id} is not in the list" }
            assertEquals(line.id, checked.getString("exact_words"), line.words)
            assertEquals(line.id, checked.getString("source"), line.source)
            assertEquals(line.id, checked.getString("url"), line.url)
            assertEquals(line.id, checked.getString("date_of_source"), line.date)
            assertEquals(line.id, checked.getString("date_checked"), LINES_CHECKED_ON)
        }
        assertEquals(
            "each line once",
            Lines.all.size,
            Lines.all
                .map { it.id }
                .toSet()
                .size,
        )
    }
}
