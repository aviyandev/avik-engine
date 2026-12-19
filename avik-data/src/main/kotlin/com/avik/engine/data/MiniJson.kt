package com.avik.engine.data

sealed interface JsonValue {
    data class JsonObj(val entries: Map<String, JsonValue>) : JsonValue {
        operator fun get(key: String): JsonValue? = entries[key]
        fun str(key: String, default: String = ""): String = (entries[key] as? JsonStr)?.value ?: default
        fun int(key: String, default: Int = 0): Int = (entries[key] as? JsonNum)?.value?.toInt() ?: default
        fun long(key: String, default: Long = 0L): Long = (entries[key] as? JsonNum)?.value?.toLong() ?: default
        fun float(key: String, default: Float = 0f): Float = (entries[key] as? JsonNum)?.value?.toFloat() ?: default
        fun double(key: String, default: Double = 0.0): Double = (entries[key] as? JsonNum)?.value ?: default
        fun bool(key: String, default: Boolean = false): Boolean = (entries[key] as? JsonBool)?.value ?: default
        fun obj(key: String): JsonObj? = entries[key] as? JsonObj
        fun arr(key: String): JsonArr? = entries[key] as? JsonArr
    }

    data class JsonArr(val items: List<JsonValue>) : JsonValue
    data class JsonStr(val value: String) : JsonValue
    data class JsonNum(val value: Double) : JsonValue
    data class JsonBool(val value: Boolean) : JsonValue
    data object JsonNull : JsonValue
}

class JsonParseException(message: String, val line: Int, val column: Int) :
    IllegalArgumentException("$message (at line $line, col $column)")

/**
 * Lightweight, zero-dependency RFC-8259 JSON parser with nesting depth limit
 * and line/column diagnostics (safe for untrusted/corrupt level or save files).
 */
object JsonParser {
    private const val MAX_DEPTH = 64

    fun parse(text: String): JsonValue {
        val reader = Reader(text)
        reader.skipWhitespace()
        val value = reader.parseValue(depth = 0)
        reader.skipWhitespace()
        if (!reader.isEof) {
            reader.fail("Unexpected trailing character '${reader.peek()}'")
        }
        return value
    }

    private class Reader(private val input: String) {
        private var pos = 0
        private var line = 1
        private var col = 1

        val isEof: Boolean get() = pos >= input.length
        fun peek(): Char = input[pos]

        private fun next(): Char {
            val ch = input[pos++]
            if (ch == '\n') {
                line++
                col = 1
            } else {
                col++
            }
            return ch
        }

        fun fail(msg: String): Nothing = throw JsonParseException(msg, line, col)

        fun skipWhitespace() {
            while (!isEof) {
                when (input[pos]) {
                    ' ', '\t', '\r', '\n' -> next()
                    else -> return
                }
            }
        }

        fun parseValue(depth: Int): JsonValue {
            if (depth > MAX_DEPTH) fail("JSON nesting exceeds max depth $MAX_DEPTH")
            skipWhitespace()
            if (isEof) fail("Unexpected end of input")

            return when (peek()) {
                '{' -> parseObject(depth + 1)
                '[' -> parseArray(depth + 1)
                '"' -> JsonValue.JsonStr(parseString())
                't' -> parseLiteral("true", JsonValue.JsonBool(true))
                'f' -> parseLiteral("false", JsonValue.JsonBool(false))
                'n' -> parseLiteral("null", JsonValue.JsonNull)
                '-', in '0'..'9' -> JsonValue.JsonNum(parseNumber())
                else -> fail("Unexpected character '${peek()}'")
            }
        }

        private fun parseLiteral(literal: String, value: JsonValue): JsonValue {
            for (ch in literal) {
                if (isEof || next() != ch) fail("Expected '$literal'")
            }
            return value
        }

        private fun parseObject(depth: Int): JsonValue.JsonObj {
            next() // '{'
            skipWhitespace()
            val map = LinkedHashMap<String, JsonValue>()
            if (!isEof && peek() == '}') {
                next()
                return JsonValue.JsonObj(map)
            }
            while (true) {
                skipWhitespace()
                if (isEof || peek() != '"') fail("Expected object key string")
                val key = parseString()
                skipWhitespace()
                if (isEof || next() != ':') fail("Expected ':' after key '$key'")
                val value = parseValue(depth)
                map[key] = value
                skipWhitespace()
                if (isEof) fail("Unterminated object")
                when (val sep = next()) {
                    ',' -> continue
                    '}' -> return JsonValue.JsonObj(map)
                    else -> fail("Expected ',' or '}' but found '$sep'")
                }
            }
        }

        private fun parseArray(depth: Int): JsonValue.JsonArr {
            next() // '['
            skipWhitespace()
            val items = mutableListOf<JsonValue>()
            if (!isEof && peek() == ']') {
                next()
                return JsonValue.JsonArr(items)
            }
            while (true) {
                items.add(parseValue(depth))
                skipWhitespace()
                if (isEof) fail("Unterminated array")
                when (val sep = next()) {
                    ',' -> continue
                    ']' -> return JsonValue.JsonArr(items)
                    else -> fail("Expected ',' or ']' but found '$sep'")
                }
            }
        }

        private fun parseString(): String {
            next() // '"'
            val sb = StringBuilder()
            while (!isEof) {
                val ch = next()
                when {
                    ch == '"' -> return sb.toString()
                    ch < ' ' -> fail("Unescaped control character in string")
                    ch == '\\' -> {
                        if (isEof) fail("Unterminated escape sequence")
                        when (val esc = next()) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > input.length) fail("Incomplete unicode escape")
                                val hex = input.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16) ?: fail("Invalid unicode escape '\\u$hex'")
                                repeat(4) { next() }
                                sb.append(code.toChar())
                            }
                            else -> fail("Invalid escape '\\$esc'")
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            fail("Unterminated string")
        }

        private fun parseNumber(): Double {
            val start = pos
            if (!isEof && peek() == '-') next()
            if (isEof) fail("Invalid number")

            if (peek() == '0') {
                next()
            } else if (peek() in '1'..'9') {
                while (!isEof && peek() in '0'..'9') next()
            } else {
                fail("Invalid number start '${peek()}'")
            }

            if (!isEof && peek() == '.') {
                next()
                if (isEof || peek() !in '0'..'9') fail("Expected digit after decimal point")
                while (!isEof && peek() in '0'..'9') next()
            }

            if (!isEof && (peek() == 'e' || peek() == 'E')) {
                next()
                if (!isEof && (peek() == '+' || peek() == '-')) next()
                if (isEof || peek() !in '0'..'9') fail("Expected digit in exponent")
                while (!isEof && peek() in '0'..'9') next()
            }

            val token = input.substring(start, pos)
            val num = token.toDoubleOrNull() ?: fail("Invalid number '$token'")
            if (!num.isFinite()) fail("Non-finite number '$token'")
            return num
        }
    }
}

object JsonWriter {
    private const val HEX = "0123456789abcdef"
    private const val MAX_EXACT_INT = 9_007_199_254_740_992.0 // 2^53

    fun stringify(value: JsonValue, pretty: Boolean = false): String {
        val sb = StringBuilder(128)
        writeValue(value, sb, pretty, indent = 0)
        return sb.toString()
    }

    private fun writeValue(value: JsonValue, sb: StringBuilder, pretty: Boolean, indent: Int) {
        when (value) {
            is JsonValue.JsonNull -> sb.append("null")
            is JsonValue.JsonBool -> sb.append(if (value.value) "true" else "false")
            is JsonValue.JsonStr -> writeString(value.value, sb)
            is JsonValue.JsonNum -> writeNumber(value.value, sb)
            is JsonValue.JsonArr -> writeArray(value, sb, pretty, indent)
            is JsonValue.JsonObj -> writeObject(value, sb, pretty, indent)
        }
    }

    private fun writeNumber(num: Double, sb: StringBuilder) {
        if (!num.isFinite()) {
            sb.append("null")
            return
        }
        if (num == 0.0) {
            sb.append('0')
            return
        }
        if (num % 1.0 == 0.0 && num >= -MAX_EXACT_INT && num <= MAX_EXACT_INT) {
            sb.append(num.toLong())
        } else {
            sb.append(num.toString())
        }
    }

    private fun writeString(text: String, sb: StringBuilder) {
        sb.append('"')
        for (ch in text) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch < ' ') {
                    val code = ch.code
                    sb.append("\\u00")
                    sb.append(HEX[(code ushr 4) and 0xF])
                    sb.append(HEX[code and 0xF])
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
    }

    private fun writeArray(arr: JsonValue.JsonArr, sb: StringBuilder, pretty: Boolean, indent: Int) {
        if (arr.items.isEmpty()) {
            sb.append("[]")
            return
        }
        sb.append('[')
        for (i in arr.items.indices) {
            if (i > 0) sb.append(',')
            if (pretty) {
                sb.append('\n')
                appendIndent(sb, indent + 1)
            }
            writeValue(arr.items[i], sb, pretty, indent + 1)
        }
        if (pretty) {
            sb.append('\n')
            appendIndent(sb, indent)
        }
        sb.append(']')
    }

    private fun writeObject(obj: JsonValue.JsonObj, sb: StringBuilder, pretty: Boolean, indent: Int) {
        if (obj.entries.isEmpty()) {
            sb.append("{}")
            return
        }
        sb.append('{')
        var first = true
        for ((key, value) in obj.entries) {
            if (!first) sb.append(',')
            first = false
            if (pretty) {
                sb.append('\n')
                appendIndent(sb, indent + 1)
            }
            writeString(key, sb)
            sb.append(if (pretty) ": " else ":")
            writeValue(value, sb, pretty, indent + 1)
        }
        if (pretty) {
            sb.append('\n')
            appendIndent(sb, indent)
        }
        sb.append('}')
    }

    private fun appendIndent(sb: StringBuilder, level: Int) {
        repeat(level) { sb.append("  ") }
    }
}