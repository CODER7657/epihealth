package io.github.coder7657.epihealth.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SharedCasesTest {
    @Test
    fun sharedZoneChecks() {
        val file = File("../../web/src/zone-check-cases.json")
        assertTrue("Missing shared zone cases", file.isFile)
        val cases = Json.parseToJsonElement(file.readText()).jsonArray
        assertTrue("No shared zone cases", cases.isNotEmpty())
        for (entry in cases) {
            val case = entry.jsonObject
            val name = case.getValue("name").jsonPrimitive.content
            val shape =
                Shape(
                    case.getValue("coordinates").jsonArray.map { ring ->
                        ring.jsonArray
                            .flatMap { pair ->
                                pair.jsonArray.map { it.jsonPrimitive.double }
                            }.toDoubleArray()
                    },
                )
            val points = case.getValue("points").jsonArray
            assertTrue(name, points.isNotEmpty())
            for ((index, entryPoint) in points.withIndex()) {
                val point = entryPoint.jsonObject
                val place =
                    Place(
                        lat = point.getValue("lat").jsonPrimitive.double,
                        lon = point.getValue("lon").jsonPrimitive.double,
                        reachMetres = point.getValue("accuracy").jsonPrimitive.double,
                    )
                val expected =
                    Position.valueOf(
                        point
                            .getValue("expected")
                            .jsonPrimitive.content
                            .uppercase(),
                    )
                assertEquals("$name point ${index + 1}", expected, shape.position(place))
                assertEquals("$name point ${index + 1}", expected == Position.INSIDE, shape.holds(place))
            }
        }
    }

    @Test
    fun sharedRounding() {
        val cases = Json.parseToJsonElement(File("../../web/src/area-cases.json").readText()).jsonArray
        assertTrue(cases.isNotEmpty())
        for (case in cases.map { it.jsonObject }) {
            val (lat, lon) = listOf("lat", "lon").map { case.getValue(it).jsonPrimitive.double }
            val area = Area.of(Place(lat, lon))
            assertEquals("$lat, $lon", case.getValue("sent").jsonPrimitive.content, "${area.lat},${area.lon}")
        }
    }
}
