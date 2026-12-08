package com.rob.sewerops

import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * NAD83 / Kansas North State Plane (EPSG:3419), US survey feet.
 *
 * This is the coordinate system AIMS (Johnson County) uses for its X/Y
 * values. Pure Lambert Conformal Conic (2SP) math on the GRS80 ellipsoid —
 * no external library needed.
 *
 * Verified by Marvin, Dec 7, 2026, against PROJ (pyproj) on four test
 * points across the zone: agreement better than 0.001 ft, including
 * manhole 0114161 (app 39.029549, -94.648281 -> X 2264266.89, Y 271186.04;
 * AIMS X 2264286.8, Y 271183.7 -> 39.029541, -94.648211).
 */
object KansasNorthStatePlane {
    private const val A = 6378137.0 // GRS80 semi-major axis, metres
    private const val F = 1.0 / 298.257222101 // GRS80 flattening
    private const val FE_M = 400000.0 // false easting, metres
    private const val FN_M = 0.0 // false northing, metres
    private const val M_TO_US_FT = 3937.0 / 1200.0 // exact metre -> US survey foot

    private val e2 = F * (2.0 - F)
    private val e = sqrt(e2)
    private val lat1 = Math.toRadians(39.78333333333333)
    private val lat2 = Math.toRadians(38.71666666666667)
    private val lat0 = Math.toRadians(38.33333333333333)
    private val lon0 = Math.toRadians(-98.0)

    private fun m(phi: Double): Double = cos(phi) / sqrt(1.0 - e2 * sin(phi).pow(2))

    private fun t(phi: Double): Double {
        val s = sin(phi)
        return tan(Math.PI / 4.0 - phi / 2.0) / ((1.0 - e * s) / (1.0 + e * s)).pow(e / 2.0)
    }

    private val n: Double = (ln(m(lat1)) - ln(m(lat2))) / (ln(t(lat1)) - ln(t(lat2)))
    private val bigF: Double = m(lat1) / (n * t(lat1).pow(n))

    private fun rho(phi: Double): Double = A * bigF * t(phi).pow(n)

    private val rho0: Double = rho(lat0)

    /** WGS84 lat/lon (degrees) -> State Plane (X, Y) in US survey feet. */
    fun forward(latitudeDeg: Double, longitudeDeg: Double): Pair<Double, Double> {
        val phi = Math.toRadians(latitudeDeg)
        val lam = Math.toRadians(longitudeDeg)
        val r = rho(phi)
        val theta = n * (lam - lon0)
        val xM = FE_M + r * sin(theta)
        val yM = FN_M + rho0 - r * cos(theta)
        return (xM * M_TO_US_FT) to (yM * M_TO_US_FT)
    }

    /** State Plane (X, Y) in US survey feet -> WGS84 (lat, lon) in degrees. */
    fun inverse(xFeet: Double, yFeet: Double): Pair<Double, Double> {
        val xM = xFeet / M_TO_US_FT
        val yM = yFeet / M_TO_US_FT
        val dx = xM - FE_M
        val dy = rho0 - (yM - FN_M)
        val sign = if (n < 0) -1.0 else 1.0
        val r = hypot(dx, dy) * sign
        val theta = atan2(dx, dy)
        val tt = (r / (A * bigF)).pow(1.0 / n)
        val lam = lon0 + theta / n
        var phi = Math.PI / 2.0 - 2.0 * atan(tt)
        repeat(20) {
            val s = sin(phi)
            val next = Math.PI / 2.0 - 2.0 * atan(tt * ((1.0 - e * s) / (1.0 + e * s)).pow(e / 2.0))
            if (kotlin.math.abs(next - phi) < 1e-12) {
                phi = next
                return@repeat
            }
            phi = next
        }
        return Math.toDegrees(phi) to Math.toDegrees(lam)
    }
}
