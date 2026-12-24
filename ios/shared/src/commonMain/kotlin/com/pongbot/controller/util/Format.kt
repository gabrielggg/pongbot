package com.pongbot.controller.util

import kotlin.math.PI
import kotlin.math.abs

fun toRadians(degrees: Double): Double = degrees * PI / 180.0

fun toDegrees(radians: Double): Double = radians * 180.0 / PI

/**
 * What String.format(Locale.US, pattern, args) gives on Android, for the conversions the app uses: %d, %s, %% and
 * %f with an optional + flag, width and precision ("%.2f", "%+.1f"). Like Java it rounds half up, from the shortest
 * decimal form of the number, so 2.675 with "%.2f" is "2.68".
 */
fun format(pattern: String, vararg args: Any?): String {
    val out = StringBuilder()
    var next = 0
    var i = 0
    while (i < pattern.length) {
        val c = pattern[i++]
        if (c != '%') {
            out.append(c)
            continue
        }
        require(i < pattern.length) { "Format ends with %: $pattern" }
        if (pattern[i] == '%') {
            out.append('%')
            i++
            continue
        }
        var plus = false
        while (i < pattern.length && pattern[i] == '+') {
            plus = true
            i++
        }
        var width = 0
        while (i < pattern.length && pattern[i].isDigit()) width = width * 10 + (pattern[i++] - '0')
        var precision = -1
        if (i < pattern.length && pattern[i] == '.') {
            i++
            precision = 0
            while (i < pattern.length && pattern[i].isDigit()) precision = precision * 10 + (pattern[i++] - '0')
        }
        require(i < pattern.length) { "Format ends early: $pattern" }
        val conversion = pattern[i++]
        require(next < args.size) { "Not enough arguments for $pattern" }
        val arg = args[next++]
        val text = when (conversion) {
            'f' -> fixed((arg as Number).toDouble(), if (precision < 0) 6 else precision, plus)
            'd' -> (arg as Number).toLong().let { if (plus && it >= 0) "+$it" else "$it" }
            's' -> arg.toString()
            else -> throw IllegalArgumentException("Unsupported conversion %$conversion in $pattern")
        }
        out.append(text.padStart(width))
    }
    return out.toString()
}

/** [value] with [decimals] digits after the point, rounded half up, like Java's "%.Nf". */
fun fixed(value: Double, decimals: Int, plus: Boolean = false): String {
    if (value.isNaN()) return "NaN"
    val negative = value < 0.0 || (value == 0.0 && 1.0 / value < 0.0)
    if (value.isInfinite()) return if (negative) "-Infinity" else if (plus) "+Infinity" else "Infinity"
    val sign = if (negative) "-" else if (plus) "+" else ""
    return sign + fixedMagnitude(abs(value), decimals)
}

private fun fixedMagnitude(magnitude: Double, decimals: Int): String {
    // The shortest decimal form, such as "2.675", "1.0E-5" or "1.2345678E7", as digits and the point's place:
    // the number is 0.<digits> × 10^point
    val text = magnitude.toString()
    val e = text.indexOfFirst { it == 'E' || it == 'e' }
    val mantissa = if (e >= 0) text.substring(0, e) else text
    val exponent = if (e >= 0) text.substring(e + 1).removePrefix("+").toInt() else 0
    val dot = mantissa.indexOf('.')
    val whole = if (dot >= 0) mantissa.substring(0, dot) else mantissa
    val fraction = if (dot >= 0) mantissa.substring(dot + 1) else ""
    var digits = whole + fraction
    var point = whole.length + exponent
    if (point < 0) {
        digits = "0".repeat(-point) + digits
        point = 0
    }
    val keep = point + decimals
    if (digits.length < keep + 1) digits = digits.padEnd(keep + 1, '0')
    var kept = digits.substring(0, keep)
    if (digits[keep] >= '5') {
        // Round up, carrying through nines
        val chars = kept.toCharArray()
        var at = chars.size - 1
        while (at >= 0 && chars[at] == '9') {
            chars[at] = '0'
            at--
        }
        if (at >= 0) {
            chars[at] = chars[at] + 1
            kept = chars.concatToString()
        } else {
            kept = "1" + chars.concatToString()
            point++
        }
    }
    val intDigits = kept.substring(0, point).trimStart('0').ifEmpty { "0" }
    val fracDigits = kept.substring(point)
    return if (decimals > 0) "$intDigits.$fracDigits" else intDigits
}
