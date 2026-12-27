package com.cerniera.abaco

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * The converter's tables, matching Samsung's (Area to Time, as in Mechack's recording of 3 Dec
 * 2026) with a few additions. Each unit is an exact ratio to its kind's base unit (num ÷ den), so
 * km/h is 1000 ÷ 3600 m/s and nothing is rounded until the answer is shown.
 */
data class Measure(val name: String, val symbol: String, val num: BigDecimal, val den: BigDecimal = BigDecimal.ONE)

class Kind(val name: String, val units: List<Measure>, val from: Int, val to: Int, val affine: Boolean = false)

private fun u(name: String, symbol: String, num: String, den: String = "1") = Measure(name, symbol, BigDecimal(num), BigDecimal(den))

object Units {
    val AREA = Kind("Area", listOf(
        u("Acres", "ac", "4046.8564224"), u("Ares", "a", "100"), u("Hectares", "ha", "10000"),
        u("Square centimetres", "cm²", "0.0001"), u("Square feet", "ft²", "0.09290304"),
        u("Square inches", "in²", "0.00064516"), u("Square metres", "m²", "1"),
        u("Square kilometres", "km²", "1000000"), u("Square yards", "yd²", "0.83612736"),
        u("Square miles", "mi²", "2589988.110336"),
    ), from = 0, to = 6)

    val LENGTH = Kind("Length", listOf(
        u("Millimetres", "mm", "0.001"), u("Centimetres", "cm", "0.01"), u("Metres", "m", "1"),
        u("Kilometres", "km", "1000"), u("Inches", "in", "0.0254"), u("Feet", "ft", "0.3048"),
        u("Yards", "yd", "0.9144"), u("Miles", "mi", "1609.344"), u("Nautical miles", "nmi", "1852"),
    ), from = 4, to = 1)

    // Temperature isn't a ratio; its units are handled in [convert]
    val TEMPERATURE = Kind("Temperature", listOf(
        u("Celsius", "°C", "1"), u("Fahrenheit", "°F", "1"), u("Kelvin", "K", "1"),
    ), from = 1, to = 0, affine = true)

    val VOLUME = Kind("Volume", listOf(
        u("UK gallons", "gal", "4.54609"), u("US gallons", "gal", "3.785411784"), u("Litres", "L", "1"),
        u("Millilitres", "mL", "0.001"), u("Cubic centimetres", "cm³", "0.001"), u("Cubic metres", "m³", "1000"),
        u("Cubic inches", "in³", "0.016387064"), u("Cubic feet", "ft³", "28.316846592"),
        u("UK pints", "pt", "0.56826125"), u("UK fluid ounces", "fl oz", "0.0284130625"),
        u("US fluid ounces", "fl oz", "0.0295735295625"),
    ), from = 1, to = 2)

    val MASS = Kind("Mass", listOf(
        u("Tonnes", "t", "1000"), u("Kilograms", "kg", "1"), u("Grams", "g", "0.001"), u("Milligrams", "mg", "0.000001"),
        u("Stone", "st", "6.35029318"), u("Pounds", "lb", "0.45359237"), u("Ounces", "oz", "0.028349523125"),
        u("UK tons", "ton", "1016.0469088"), u("US tons", "ton", "907.18474"),
    ), from = 5, to = 1)

    val DATA = Kind("Data", listOf(
        u("Bits", "bit", "1", "8"), u("Bytes", "B", "1"),
        u("Kilobytes", "KB", "1000"), u("Kibibytes", "KiB", "1024"),
        u("Megabytes", "MB", "1000000"), u("Mebibytes", "MiB", "1048576"),
        u("Gigabytes", "GB", "1000000000"), u("Gibibytes", "GiB", "1073741824"),
        u("Terabytes", "TB", "1000000000000"), u("Tebibytes", "TiB", "1099511627776"),
    ), from = 2, to = 4)

    val SPEED = Kind("Speed", listOf(
        u("Metres per second", "m/s", "1"), u("Metres per hour", "m/h", "1", "3600"),
        u("Kilometres per second", "km/s", "1000"), u("Kilometres per hour", "km/h", "1000", "3600"),
        u("Inches per second", "in/s", "0.0254"), u("Inches per hour", "in/h", "0.0254", "3600"),
        u("Feet per second", "ft/s", "0.3048"), u("Feet per hour", "ft/h", "0.3048", "3600"),
        u("Miles per second", "mi/s", "1609.344"), u("Miles per hour", "mph", "1609.344", "3600"),
        u("Knots", "kn", "1852", "3600"),
    ), from = 9, to = 3)

    val TIME = Kind("Time", listOf(
        u("Milliseconds", "ms", "0.001"), u("Seconds", "s", "1"), u("Minutes", "min", "60"), u("Hours", "h", "3600"),
        u("Days", "d", "86400"), u("Weeks", "wk", "604800"), u("Years (365 days)", "yr", "31536000"),
    ), from = 1, to = 3)

    val KINDS = listOf(AREA, LENGTH, TEMPERATURE, VOLUME, MASS, DATA, SPEED, TIME)

    /** [v] in unit [a] expressed in unit [b] of [k]. */
    fun convert(k: Kind, a: Measure, b: Measure, v: BigDecimal): BigDecimal {
        if (k.affine) return fromCelsius(b.name, toCelsius(a.name, v))
        // v × (a.num / a.den) ÷ (b.num / b.den), divided last so ratios like 1000/3600 stay exact
        return v.multiply(a.num).multiply(b.den).divide(a.den.multiply(b.num), Calc.MC)
    }

    private val K0 = BigDecimal("273.15")
    private val NINE_FIFTHS = BigDecimal("1.8")
    private val THIRTY_TWO = BigDecimal(32)

    private fun toCelsius(name: String, v: BigDecimal): BigDecimal = when (name) {
        "Fahrenheit" -> v.subtract(THIRTY_TWO).divide(NINE_FIFTHS, Calc.MC)
        "Kelvin" -> v.subtract(K0)
        else -> v
    }

    private fun fromCelsius(name: String, c: BigDecimal): BigDecimal = when (name) {
        "Fahrenheit" -> c.multiply(NINE_FIFTHS).add(THIRTY_TWO)
        "Kelvin" -> c.add(K0)
        else -> c
    }

    /** How many of unit [b] one unit of [a] spans: the slide rule's ratio between its two scales. */
    fun ratio(k: Kind, a: Measure, b: Measure): BigDecimal =
        if (k.affine) convert(k, a, b, BigDecimal.ONE).subtract(convert(k, a, b, BigDecimal.ZERO))
        else convert(k, a, b, BigDecimal.ONE)
}

/** Currency: rates all quoted against one base (GBP), so any pair is to ÷ from. */
object Money {
    /** Null for a rate that can't be used (none, or 0): the screen shows a dash, never a crash. */
    fun convert(v: BigDecimal, fromRate: BigDecimal, toRate: BigDecimal): BigDecimal? =
        if (fromRate.signum() <= 0 || toRate.signum() <= 0) null else v.multiply(toRate).divide(fromRate, Calc.MC)
}

/** Tip and split, as Samsung's Tip tab: the tip, the total, and each person's share. */
object Tip {
    data class Result(val tip: BigDecimal, val total: BigDecimal, val each: BigDecimal)

    fun of(amount: BigDecimal, percent: BigDecimal, people: Int): Result {
        // A bill is never below nothing
        val subtotal = amount.max(BigDecimal.ZERO)
        val tip = subtotal.multiply(percent).divide(BigDecimal(100), Calc.MC).setScale(2, RoundingMode.HALF_UP)
        val total = subtotal.add(tip).setScale(2, RoundingMode.HALF_UP)
        // Each share rounded up to the penny, so the bill is always covered
        val each = total.divide(BigDecimal(people.coerceAtLeast(1)), 2, RoundingMode.CEILING)
        return Result(tip, total, each)
    }
}
