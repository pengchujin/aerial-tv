package app.orchard.tv.weather

import app.orchard.tv.settings.TemperatureUnit
import org.junit.Assert.assertEquals
import org.junit.Test

class TemperatureUnitTest {
    @Test
    fun unknownOrUnsetUnitKeepsCelsius() {
        assertEquals(TemperatureUnit.Celsius, TemperatureUnit.of(null))
        assertEquals(TemperatureUnit.Celsius, TemperatureUnit.of("kelvin"))
        assertEquals(TemperatureUnit.Fahrenheit, TemperatureUnit.of("fahrenheit"))
    }

    @Test
    fun fahrenheitConvertsBeforeRounding() {
        assertEquals(32, TemperatureUnit.Fahrenheit.degrees(0.0))
        assertEquals(-40, TemperatureUnit.Fahrenheit.degrees(-40.0))
        assertEquals(24, TemperatureUnit.Fahrenheit.degrees(-4.3))
        assertEquals(-4, TemperatureUnit.Celsius.degrees(-4.3))
    }
}
