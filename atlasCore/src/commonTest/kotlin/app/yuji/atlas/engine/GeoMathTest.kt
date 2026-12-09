package app.yuji.atlas.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GeoMathTest {
    @Test
    fun beijingToShanghaiIsAbout1067km() {
        val km = GeoMath.haversineKm(listOf(116.4074, 39.9042), listOf(121.4737, 31.2304))
        assertTrue(km in 1060.0..1075.0, "got $km")
    }

    @Test
    fun samePointIsZero() {
        assertEquals(0.0, GeoMath.haversineKm(listOf(120.0, 30.0), listOf(120.0, 30.0)), 1e-9)
    }

    @Test
    fun missingCoordinatesNeverMatch() {
        assertEquals(Double.MAX_VALUE, GeoMath.haversineKm(emptyList(), listOf(120.0, 30.0)))
    }
}
