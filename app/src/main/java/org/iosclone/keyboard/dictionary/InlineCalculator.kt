package org.iosclone.keyboard.dictionary

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.pow

/**
 * iOS 18-style inline calculator for the prediction bar.
 * When the text before the cursor ends with an arithmetic expression followed by '=',
 * evaluates it safely and returns a clean formatted answer string (or null if invalid).
 */
object InlineCalculator {

    private val ALLOWED_CHARS = setOf(
        '0', '1', '2', '3', '4', '5', '6', '7', '8', '9',
        '.', ',', ' ', '+', '-', '*', '/', '×', '÷', '^', '%', '(', ')'
    )
    private val OPERATOR_CHARS = setOf('+', '-', '*', '/', '×', '÷', '^', '%')

    /**
     * Inspects [textBeforeCursor]. If it ends with `=` preceded by a valid arithmetic expression
     * containing at least one operator (e.g. "250*12=", "Total: (120+80)/4="), returns the
     * formatted result (e.g. "3000", "50"). Otherwise returns null.
     */
    fun evaluateTrailingEquals(textBeforeCursor: String): String? {
        if (!textBeforeCursor.endsWith("=")) return null
        val beforeEq = textBeforeCursor.dropLast(1)
        if (beforeEq.isEmpty()) return null

        // Walk backwards from '=' collecting valid math expression characters.
        var start = beforeEq.length
        while (start > 0 && beforeEq[start - 1] in ALLOWED_CHARS) {
            start--
        }
        var expr = beforeEq.substring(start).trim()
        // Strip leading stray punctuation or unbalanced spaces/commas.
        while (expr.isNotEmpty() && expr[0] == ',') {
            expr = expr.substring(1).trim()
        }
        if (expr.isEmpty()) return null
        // Must contain at least one digit and at least one operator (ignore plain "5=").
        if (!expr.any { it.isDigit() }) return null
        // Check for an operator other than a single leading minus sign like "-5=".
        val withoutLeadingSign = expr.dropWhile { it == '+' || it == '-' || it.isWhitespace() }
        if (!withoutLeadingSign.any { it in OPERATOR_CHARS }) return null

        val value = Parser(expr).parse() ?: return null
        if (!value.isFinite()) return null
        return formatResult(value)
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
