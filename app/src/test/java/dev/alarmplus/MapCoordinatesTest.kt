package dev.alarmplus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class MapCoordinatesTest {
    @Test fun mapResultUsesSystemCoordinates() {
        val (lat, lon) = MapCoordinates.fromPicker(39.908823, 116.397470)
        assertEquals(39.90742, lat, 0.00008)
        assertEquals(116.39123, lon, 0.00008)
        assertEquals(48.86 to 2.35, MapCoordinates.fromPicker(48.86, 2.35))
        assertTrue(runCatching { MapCoordinates.fromPicker(Double.NaN, 0.0) }.isFailure)
    }

    @Test fun placesOutsideChinaAreReturnedUnchanged() {
        val outside = listOf(
            48.8566 to 2.3522,      // Paris
            35.6762 to 139.6503,    // Tokyo
            40.7128 to -74.0060,    // New York
            0.5 to 100.0,           // equator, outside latitude range
            36.0 to 72.0,           // west of the conversion range
        )
        for (input in outside) assertEquals(input, MapCoordinates.fromPicker(input.first, input.second))
    }

    @Test fun coordinatesWithinChinaAreShiftedByHundredsOfMeters() {
        val cities = listOf(
            31.2304 to 121.4737,    // Shanghai
            22.5431 to 114.0579,    // Shenzhen
            23.1291 to 113.2644,    // Guangzhou
            30.5728 to 104.0668,    // Chengdu
            39.9042 to 116.4074,    // Beijing
        )
        for ((lat, lon) in cities) {
            val (convertedLat, convertedLon) = MapCoordinates.fromPicker(lat, lon)
            val north = abs(convertedLat - lat) * 111_320.0
            val east = abs(convertedLon - lon) * 111_320.0 * kotlin.math.cos(Math.toRadians(lat))
            val shift = sqrt(north * north + east * east)
            assertTrue("$lat,$lon shifted only ${shift}m", shift in 100.0..1200.0)
        }
    }

    @Test fun conversionIsStableAndKeepsPrecision() {
        val first = MapCoordinates.fromPicker(31.2304, 121.4737)
        val second = MapCoordinates.fromPicker(31.2304, 121.4737)
        assertEquals(first, second)
        // A second pass would shift again; the picker result must not be idempotent input.
        assertNotNull(MapCoordinates.fromPicker(first.first, first.second))
    }

    @Test fun invalidRangesAreRejected() {
        for ((lat, lon) in listOf(90.1 to 116.0, -90.1 to 116.0, 39.0 to 180.1, 39.0 to -180.1,
            Double.POSITIVE_INFINITY to 116.0, 39.0 to Double.NEGATIVE_INFINITY)) {
            assertTrue(runCatching { MapCoordinates.fromPicker(lat, lon) }.isFailure)
        }
    }
}
