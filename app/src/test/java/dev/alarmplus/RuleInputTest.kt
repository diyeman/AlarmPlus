package dev.alarmplus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RuleInputTest {
    @Test fun radiusAcceptsInclusiveBounds() {
        assertEquals(10, RuleInput.parseRadius("10"))
        assertEquals(100, RuleInput.parseRadius("100"))
        assertEquals(50_000, RuleInput.parseRadius("50000"))
        assertEquals(LocationPolicy.DEFAULT_RADIUS, RuleInput.parseRadius("100"))
    }

    @Test fun radiusRejectsOutOfRangeAndGarbage() {
        for (input in listOf("", " ", "9", "50001", "-1", "abc", "100米", "1.5", "999999999999", "100 ")) {
            assertNull(input, RuleInput.parseRadius(input))
        }
    }

    @Test fun coordinatesAreFormattedWithFiveDecimals() {
        assertEquals("39.90880, 116.39750", RuleInput.formatCoordinates(39.9088, 116.3975))
        assertEquals("-33.86880, -70.65000", RuleInput.formatCoordinates(-33.8688, -70.65))
        assertEquals("0.00000, 0.00000", RuleInput.formatCoordinates(0.0, 0.0))
        assertEquals("39.90900, 116.39800", RuleInput.formatCoordinates(39.9089996, 116.3979996))
    }

    @Test fun coordinatesAcceptCommonSeparators() {
        for (input in listOf("39.9088, 116.3975", "39.9088,116.3975", "39.9088，116.3975",
            "  39.9088   116.3975  ", "39.9088\t116.3975", "39.9088\n116.3975")) {
            val place = RuleInput.parseCoordinates(input)
            assertEquals(input, 39.9088, place!!.lat, 0.0)
            assertEquals(input, 116.3975, place.lon, 0.0)
            assertEquals("39.90880, 116.39750", place.name)
        }
    }

    @Test fun coordinatesRejectMalformedInput() {
        for (input in listOf("", "   ", "39.9088", "39.9088,", ", 116.3975", "39.9, 116.4, 1",
            "abc, def", "39.9, abc", "NaN, 116.4", "91, 0", "-91, 0", "0, 181", "0, -181",
            "1e999, 0")) {
            assertNull(input, RuleInput.parseCoordinates(input))
        }
    }
}
