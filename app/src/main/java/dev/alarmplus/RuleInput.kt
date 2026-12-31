package dev.alarmplus

import java.util.Locale

/** Parsing and formatting of user input on the rule screen. Pure, unit-testable. */
internal object RuleInput {
    fun parseRadius(input: String): Int? =
        input.toIntOrNull()?.takeIf { it in LocationPolicy.MIN_RADIUS..LocationPolicy.MAX_RADIUS }

    fun formatCoordinates(latitude: Double, longitude: Double): String =
        String.format(Locale.US, "%.5f, %.5f", latitude, longitude)

    /** Accepts "lat, lon" with ASCII/Chinese commas or whitespace as separator. */
    fun parseCoordinates(input: String): Place? {
        val values = input.trim().split(Regex("[,，\\s]+"))
        return runCatching {
            require(values.size == 2)
            val lat = values[0].toDouble()
            val lon = values[1].toDouble()
            Place(formatCoordinates(lat, lon), lat, lon)
        }.getOrNull()
    }
}
