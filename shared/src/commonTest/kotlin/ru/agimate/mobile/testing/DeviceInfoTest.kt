package ru.agimate.mobile.testing

import kotlin.test.Test
import kotlin.test.assertEquals
import ru.agimate.mobile.core.platform.deviceNameFrom

class DeviceInfoTest {

    @Test
    fun combinesManufacturerAndModel() {
        assertEquals("Google Pixel 8", deviceNameFrom("Google", "Pixel 8"))
    }

    @Test
    fun keepsModelWhenItStartsWithManufacturerIgnoringCase() {
        assertEquals("Google pixel 8", deviceNameFrom("Google", "google pixel 8"))
    }

    @Test
    fun usesModelWhenManufacturerIsBlank() {
        assertEquals("Pixel 8", deviceNameFrom("", "Pixel 8"))
    }

    @Test
    fun fallsBackToAndroidWhenBothAreMissing() {
        assertEquals("Android", deviceNameFrom(null, null))
    }

    @Test
    fun doesNotDuplicateManufacturerWhenModelStartsWithIt() {
        assertEquals("Samsung Galaxy", deviceNameFrom("samsung", "Samsung Galaxy"))
    }

    @Test
    fun capitalizesFirstLetterOfCombinedName() {
        assertEquals("Google Pixel 8", deviceNameFrom("google", "Pixel 8"))
    }
}
