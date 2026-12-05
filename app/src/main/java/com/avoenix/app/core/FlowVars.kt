package com.avoenix.app.core

/**
 * Variables for flows: names, {placeholders} in text, a little arithmetic and the four comparisons.
 * Pure Kotlin, unit-tested. Variables live only while one flow runs; nothing here is ever stored.
 *
 * A variable name starts with a letter and has up to 24 letters, digits or underscores.
 * Text can mention a variable as {name}. A few are always there: {time} (HH:mm), {date} (yyyy-MM-dd) and {app} (the flow's target app).
 */
object FlowVars {
    const val MAX_VARS = 32
    const val MAX_VALUE = 500

    val NAME = Regex("^[A-Za-z][A-Za-z0-9_]{0,23}$")
    private val PLACEHOLDER = Regex("\\{([A-Za-z][A-Za-z0-9_]{0,23})\\}")
    private val ARITH = Regex("^\\s*(-?\\d+(?:\\.\\d+)?)\\s*([+\\-*/])\\s*(-?\\d+(?:\\.\\d+)?)\\s*$")

    enum class Op { EQUALS, CONTAINS, GREATER, LESS }

    fun isValidName(n: String) = NAME.matches(n)

    /** Splits "name=value" at the first "=". Null when there is no valid name in front of it. */
    fun split(spec: String): Pair<String, String>? {
        val i = spec.indexOf('=')
        if (i <= 0) return null
        val name = spec.substring(0, i).trim()
        if (!isValidName(name)) return null
        return name to spec.substring(i + 1)
    }

    /** Replaces every known {name}. Unknown ones are left exactly as typed, so a literal "{x}" in a message survives. */
    fun expand(text: String, vars: Map<String, String>): String {
        if (!text.contains('{')) return text
        return PLACEHOLDER.replace(text) { m -> vars[m.groupValues[1]] ?: m.value }
    }

    /** "3 + 4" becomes "7". Anything that is not one simple sum, difference, product or quotient is returned unchanged. */
    fun compute(text: String): String {
        val m = ARITH.matchEntire(text) ?: return text
        val a = m.groupValues[1].toDouble(); val b = m.groupValues[3].toDouble()
        val r = when (m.groupValues[2]) {
            "+" -> a + b
            "-" -> a - b
            "*" -> a * b
            else -> if (b == 0.0) return text else a / b
        }
        if (r.isNaN() || r.isInfinite()) return text
        return if (r == Math.rint(r) && Math.abs(r) < 1e15) r.toLong().toString() else r.toString().trimEnd('0').trimEnd('.')
    }

    /** What SET_VAR stores: placeholders filled in, then arithmetic if the result is one simple sum. Capped in length. */
    fun resolve(valueSpec: String, vars: Map<String, String>): String = compute(expand(valueSpec, vars)).take(MAX_VALUE)

    /** Stores a value, refusing a new name once [MAX_VARS] are in use. Returns false when it was refused. */
    fun put(vars: MutableMap<String, String>, name: String, value: String): Boolean {
        if (!isValidName(name)) return false
        if (name !in vars && vars.size >= MAX_VARS) return false
        vars[name] = value.take(MAX_VALUE)
        return true
    }

    /**
     * Checks "name=expected" against the variables. Equality ignores case and compares as numbers when both sides are numbers.
     * Greater and less need numbers on both sides; otherwise they are false. A variable that was never set is empty.
     */
    fun test(op: Op, spec: String, vars: Map<String, String>): Boolean {
        val (name, rawExpected) = split(spec) ?: return false
        val actual = vars[name].orEmpty()
        val expected = expand(rawExpected, vars)
        val a = actual.trim().toDoubleOrNull(); val b = expected.trim().toDoubleOrNull()
        return when (op) {
            Op.EQUALS -> if (a != null && b != null) a == b else actual.trim().equals(expected.trim(), ignoreCase = true)
            Op.CONTAINS -> expected.isNotEmpty() && actual.contains(expected, ignoreCase = true)
            Op.GREATER -> a != null && b != null && a > b
            Op.LESS -> a != null && b != null && a < b
        }
    }
}
