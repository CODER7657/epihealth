package io.github.coder7657.epihealth.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class ZoneContractTest {
    private val answers = Json.parseToJsonElement(File("../server-zones.json").readText()).jsonObject
    private val place = Place(23.05, 72.55)

    private fun read(name: String): ZoneList {
        val response = answers.getValue(name).jsonObject
        assertEquals("200", response.getValue("status").jsonPrimitive.content)
        return AnswerReader.zones(response.getValue("body").jsonPrimitive.content)
    }

    private fun warnings(list: ZoneList, at: ZoneList = list): Map<String, Severity> {
        val time = ServerTime(at.serverNow, at.serverNow)
        return list.zones.filter { it.isActive(time) && it.shape.holds(place) }.associate { it.title to it.severity }
    }

    @Test
    fun websiteChangesReachTheApp() {
        val new = read("new")
        val changed = read("changed")
        val expired = read("expired")
        val removed = read("removed")
        for (list in listOf(new, changed, expired, removed)) {
            assertEquals(emptyList<String?>(), list.brokenIds)
        }
        assertEquals(mapOf("Market warning" to Severity.CAUTION), warnings(new))
        assertEquals(mapOf("Market danger" to Severity.DANGER, "Short warning" to Severity.CAUTION), warnings(changed))
        assertEquals(mapOf("Market danger" to Severity.DANGER), warnings(expired))
        assertEquals(warnings(expired), warnings(changed, expired))
        assertEquals(emptyMap<String, Severity>(), warnings(removed.keeping(expired)))
    }

    @Test
    fun aBrokenZoneKeepsItsLastWarningAndLeavesOtherZonesReadable() {
        val changed = read("changed")
        val broken = read("broken")
        assertEquals(listOf("00000000-0000-4000-8000-000000000002"), broken.brokenIds)
        assertEquals(mapOf("Short warning" to Severity.CAUTION), warnings(broken))
        val kept = broken.keeping(changed)
        assertEquals(broken.brokenIds, kept.brokenIds)
        assertEquals(listOf("Market danger"), kept.zones.filter { it.isKept }.map { it.title })
        assertEquals(warnings(changed), warnings(kept))
    }
}
