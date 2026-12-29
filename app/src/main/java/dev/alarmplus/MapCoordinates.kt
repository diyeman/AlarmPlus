package dev.alarmplus

import kotlin.math.*

/** Xiaomi's AutoTask map uses AMap (GCJ-02). LocationManager reports WGS-84. */
internal object MapCoordinates {
    private fun wave(n: Double, a: Double, b: Double, c: Double, d: Double) =
        (a * sin(PI * n) + b * sin(PI * n / 3) +
         c * sin(PI * n / 12) + d * sin(PI * n / 30)) * 2 / 3

    fun fromPicker(latitude: Double, longitude: Double): Pair<Double, Double> {
        require(latitude in -90.0..90.0 && longitude in -180.0..180.0)
        if (longitude !in 72.004..137.8347 || latitude !in 0.8293..55.8271)
            return latitude to longitude
        var lat = latitude
        var lon = longitude
        repeat(3) {
            val x = lon - 105
            val y = lat - 35
            val shared = (sin(6 * PI * x) + sin(2 * PI * x)) * 40 / 3 + 0.1 * x * y
            val north = -100 + 2*x + 3*y + 0.2*y*y + 0.2*sqrt(abs(x)) +
                shared + wave(y, 20.0, 40.0, 160.0, 320.0)
            val east = 300 + x + 2*y + 0.1*x*x + 0.1*sqrt(abs(x)) +
                shared + wave(x, 20.0, 40.0, 150.0, 300.0)
            val phi = Math.toRadians(lat)
            val e2 = 0.006693421622965943
            val w = 1 - e2 * sin(phi).pow(2)
            val normal = 6378245.0 / sqrt(w)
            val meridian = normal * (1 - e2) / w
            lat = latitude - Math.toDegrees(north / meridian)
            lon = longitude - Math.toDegrees(east / (normal * cos(phi)))
        }
        return lat to lon
    }
}
