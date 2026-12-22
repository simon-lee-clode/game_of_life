package com.evofield.sim

/**
 * Minimal JSON reader/writer with no dependencies, so the simulation core
 * stays plain Kotlin and can be compiled and tested outside Android.
 *
 * Values are represented as: Map<String, Any?>, List<Any?>, String, Double, Long, Boolean, null.
 */
object Json {

    fun write(value: Any?): String {
        val sb = StringBuilder()
        writeValue(sb, value)
        return sb.toString()
    }

    private fun writeValue(sb: StringBuilder, v: Any?) {
        when (v) {
            null -> sb.append("null")
            is String -> writeString(sb, v)
            is Boolean -> sb.append(if (v) "true" else "false")
            is Float -> sb.append(if (v.isNaN() || v.isInfinite()) "0" else v.toString())
            is Double -> sb.append(if (v.isNaN() || v.isInfinite()) "0" else v.toString())
            is Number -> sb.append(v.toString())
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, value) in v) {
                    if (!first) sb.append(',')
                    first = false
                    writeString(sb, k.toString())
                    sb.append(':')
                    writeValue(sb, value)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (item in v) {
                    if (!first) sb.append(',')
                    first = false
                    writeValue(sb, item)
                }
                sb.append(']')
            }
            is IntArray -> {
                sb.append('[')
                for (i in v.indices) {
                    if (i > 0) sb.append(',')
                    sb.append(v[i])
                }
                sb.append(']')
            }
            is FloatArray -> {
                sb.append('[')
                for (i in v.indices) {
                    if (i > 0) sb.append(',')
                    val f = v[i]
                    sb.append(if (f.isNaN() || f.isInfinite()) "0" else f.toString())
                }
                sb.append(']')
            }
            else -> writeString(sb, v.toString())
        }
    }

    private fun writeString(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c < ' ') {
                    sb.append("\\u").append(String.format("%04x", c.code))
                } else {
                    sb.append(c)
                }
            }
        }
        sb.append('"')
    }

    class ParseException(message: String) : Exception(message)

    fun parse(text: String): Any? {
        val p = Parser(text)
        p.skipWs()
        val v = p.readValue()
        p.skipWs()
        if (p.pos != text.length) throw ParseException("Unexpected trailing data at ${p.pos}")
        return v
    }

    private class Parser(val s: String) {
        var pos = 0

        fun skipWs() {
            while (pos < s.length) {
                val c = s[pos]
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t') pos++ else break
            }
        }

        fun readValue(): Any? {
            if (pos >= s.length) throw ParseException("Unexpected end of data")
            return when (val c = s[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> if (c == '-' || (c in '0'..'9')) readNumber()
                else throw ParseException("Unexpected character '$c' at $pos")
            }
        }

        private fun literal(word: String, value: Any?): Any? {
            if (!s.startsWith(word, pos)) throw ParseException("Bad literal at $pos")
            pos += word.length
            return value
        }

        private fun readNumber(): Any {
            val start = pos
            var isFloat = false
            if (s[pos] == '-') pos++
            while (pos < s.length) {
                val c = s[pos]
                if (c in '0'..'9') {
                    pos++
                } else if (c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') {
                    isFloat = true
                    pos++
                } else {
                    break
                }
            }
            val t = s.substring(start, pos)
            return try {
                if (isFloat) t.toDouble() else t.toLong()
            } catch (e: NumberFormatException) {
                throw ParseException("Bad number '$t' at $start")
            }
        }

        private fun readString(): String {
            pos++ // opening quote
            val sb = StringBuilder()
            while (true) {
                if (pos >= s.length) throw ParseException("Unterminated string")
                val c = s[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= s.length) throw ParseException("Unterminated escape")
                        when (val e = s[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'u' -> {
                                if (pos + 4 > s.length) throw ParseException("Bad unicode escape")
                                val code = s.substring(pos, pos + 4).toIntOrNull(16)
                                    ?: throw ParseException("Bad unicode escape")
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> throw ParseException("Bad escape '\\$e'")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }

        private fun readArray(): List<Any?> {
            pos++ // [
            val list = ArrayList<Any?>()
            skipWs()
            if (pos < s.length && s[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                skipWs()
                list.add(readValue())
                skipWs()
                if (pos >= s.length) throw ParseException("Unterminated array")
                val c = s[pos++]
                if (c == ']') return list
                if (c != ',') throw ParseException("Expected ',' or ']' at ${pos - 1}")
            }
        }

        private fun readObject(): Map<String, Any?> {
            pos++ // {
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (pos < s.length && s[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWs()
                if (pos >= s.length || s[pos] != '"') throw ParseException("Expected key at $pos")
                val key = readString()
                skipWs()
                if (pos >= s.length || s[pos] != ':') throw ParseException("Expected ':' at $pos")
                pos++
                skipWs()
                map[key] = readValue()
                skipWs()
                if (pos >= s.length) throw ParseException("Unterminated object")
                val c = s[pos++]
                if (c == '}') return map
                if (c != ',') throw ParseException("Expected ',' or '}' at ${pos - 1}")
            }
        }
    }
}

/** Typed accessors for parsed JSON objects. */
@Suppress("UNCHECKED_CAST")
class JsonObj(val map: Map<String, Any?>) {
    fun has(key: String): Boolean = map[key] != null
    fun int(key: String, def: Int): Int = (map[key] as? Number)?.toInt() ?: def
    fun long(key: String, def: Long): Long = (map[key] as? Number)?.toLong() ?: def
    fun float(key: String, def: Float): Float = (map[key] as? Number)?.toFloat() ?: def
    fun bool(key: String, def: Boolean): Boolean = (map[key] as? Boolean) ?: def
    fun str(key: String, def: String): String = (map[key] as? String) ?: def
    fun obj(key: String): JsonObj? = (map[key] as? Map<String, Any?>)?.let { JsonObj(it) }
    fun list(key: String): List<Any?> = (map[key] as? List<Any?>) ?: emptyList()
    fun objList(key: String): List<JsonObj> =
        list(key).mapNotNull { (it as? Map<String, Any?>)?.let { m -> JsonObj(m) } }

    companion object {
        fun parse(text: String): JsonObj {
            val v = Json.parse(text)
            val m = v as? Map<String, Any?> ?: throw Json.ParseException("Root is not an object")
            return JsonObj(m)
        }
    }
}
