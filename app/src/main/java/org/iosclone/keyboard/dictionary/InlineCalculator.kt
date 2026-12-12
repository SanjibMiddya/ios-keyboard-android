package org.iosclone.keyboard.dictionary

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.pow

/**
 * Live inline calculator for the prediction bar (no '=' required, '=' also supported).
 * Examples:
 *  - "2+2"        -> answer "4" (replaces 3 chars on tap)
 *  - "2+2+2"      -> answer "6" (replaces 5 chars on tap)
 *  - "water2+2"   -> answer "4" (ignores attached text, replaces trailing 3 chars on tap)
 *  - "250*12="    -> answer "3000" (appends after '=' on tap)
 */
object InlineCalculator {

    data class CalcMatch(
        val expressionLength: Int,
        val answer: String,
        val hasTrailingEquals: Boolean
    )

    private val ALLOWED_CHARS = setOf(
        '0', '1', '2', '3', '4', '5', '6', '7', '8', '9',
        '.', ',', ' ', '+', '-', '*', '/', '×', '÷', '^', '%', '(', ')'
    )
    private val OPERATOR_CHARS = setOf('+', '-', '*', '/', '×', '÷', '^', '%')

    fun evaluateLive(textBeforeCursor: String): CalcMatch? {
        if (textBeforeCursor.isEmpty() || textBeforeCursor.last().isWhitespace()) return null
        val hasEquals = textBeforeCursor.endsWith("=")
        val work = if (hasEquals) textBeforeCursor.dropLast(1) else textBeforeCursor
        if (work.isEmpty()) return null

        // Walk backward from the end collecting valid math tokens (automatically stops at letters like "water2+2").
        var start = work.length
        while (start > 0 && work[start - 1] in ALLOWED_CHARS) {
            start--
        }
        val rawSlice = work.substring(start)
        var lead = 0
        while (lead < rawSlice.length && (rawSlice[lead] == ' ' || rawSlice[lead] == ',' || rawSlice[lead] == ')')) {
            lead++
        }
        val expr = rawSlice.substring(lead)
        if (expr.isEmpty() || expr.last().isWhitespace()) return null
        if (!expr.any { it.isDigit() }) return null

        val withoutLeadingSign = expr.dropWhile { it == '+' || it == '-' || it.isWhitespace() }
        if (!withoutLeadingSign.any { it in OPERATOR_CHARS }) return null

        val value = Parser(expr).parse() ?: return null
        if (!value.isFinite()) return null
        val formatted = formatResult(value) ?: return null
        return CalcMatch(
            expressionLength = expr.length,
            answer = formatted,
            hasTrailingEquals = hasEquals
        )
    }

    private fun formatResult(value: Double): String? {
        return try {
            val bd = BigDecimal.valueOf(value)
                .setScale(6, RoundingMode.HALF_UP)
                .stripTrailingZeros()
            val normalized = if (bd.compareTo(BigDecimal.ZERO) == 0) BigDecimal.ZERO else bd
            normalized.toPlainString()
        } catch (_: Throwable) {
            null
        }
    }

    private class Parser(raw: String) {
        private val s = raw.replace('×', '*').replace('÷', '/').replace(",", "")
        private var pos = 0

        fun parse(): Double? {
            val result = parseExpr() ?: return null
            skipWs()
            return if (pos == s.length) result else null
        }

        private fun skipWs() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        private fun parseExpr(): Double? {
            var v = parseTerm() ?: return null
            while (true) {
                skipWs()
                if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) {
                    val op = s[pos++]
                    val rhs = parseTerm() ?: return null
                    v = if (op == '+') v + rhs else v - rhs
                } else {
                    break
                }
            }
            return v
        }

        private fun parseTerm(): Double? {
            var v = parsePower() ?: return null
            while (true) {
                skipWs()
                if (pos < s.length && (s[pos] == '*' || s[pos] == '/')) {
                    val op = s[pos++]
                    val rhs = parsePower() ?: return null
                    if (op == '*') {
                        v *= rhs
                    } else {
                        if (rhs == 0.0) return null
                        v /= rhs
                    }
                } else {
                    break
                }
            }
            return v
        }

        private fun parsePower(): Double? {
            val base = parseUnary() ?: return null
            skipWs()
            if (pos < s.length && s[pos] == '^') {
                pos++
                val exp = parsePower() ?: return null
                if (exp > 1000.0 || exp < -1000.0) return null
                return base.pow(exp)
            }
            return base
        }

        private fun parseUnary(): Double? {
            skipWs()
            if (pos < s.length && s[pos] == '+') {
                pos++
                return parseUnary()
            }
            if (pos < s.length && s[pos] == '-') {
                pos++
                val v = parseUnary() ?: return null
                return -v
            }
            return parsePostfix()
        }

        private fun parsePostfix(): Double? {
            var v = parsePrimary() ?: return null
            while (true) {
                skipWs()
                if (pos < s.length && s[pos] == '%') {
                    pos++
                    v /= 100.0
                } else {
                    break
                }
            }
            return v
        }

        private fun parsePrimary(): Double? {
            skipWs()
            if (pos < s.length && s[pos] == '(') {
                pos++
                val v = parseExpr() ?: return null
                skipWs()
                if (pos >= s.length || s[pos] != ')') return null
                pos++
                return v
            }
            val start = pos
            var hasDot = false
            while (pos < s.length && (s[pos].isDigit() || (s[pos] == '.' && !hasDot))) {
                if (s[pos] == '.') hasDot = true
                pos++
            }
            if (pos == start) return null
            return s.substring(start, pos).toDoubleOrNull()
        }
    }
}
