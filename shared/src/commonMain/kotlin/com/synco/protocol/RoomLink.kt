package com.synco.protocol

/**
 * Pure-Kotlin encoder and parser for Synco room fallback links / QR payloads.
 *
 * Format: `synco://<host>:<port>?pin=<pin>&name=<percentEncodedName>`
 * Port defaults to [WireProtocol.CONTROL_PORT] when omitted in [parse].
 */
data class RoomLink(
    val host: String,
    val port: Int = WireProtocol.CONTROL_PORT,
    val pin: String = "",
    val name: String = "",
    val ssid: String = "",
    val passphrase: String = "",
    val security: String = ""
) {
    val hasEphemeralHotspot: Boolean
        get() = ssid.isNotBlank()

    fun encode(): String {
        val trimmedHost = host.trim()
        require(trimmedHost.isNotEmpty()) { "Host must not be blank" }
        require(port in 1..65535) { "Port must be in 1..65535, got $port" }

        val hostPart = if (':' in trimmedHost && !trimmedHost.startsWith('[')) {
            "[$trimmedHost]"
        } else {
            trimmedHost
        }

        val params = buildList {
            if (pin.isNotEmpty()) add("pin=${percentEncode(pin)}")
            if (name.isNotEmpty()) add("name=${percentEncode(name)}")
            if (ssid.isNotEmpty()) add("ssid=${percentEncode(ssid)}")
            if (passphrase.isNotEmpty()) add("pw=${percentEncode(passphrase)}")
            if (security.isNotEmpty()) add("sec=${percentEncode(security)}")
        }
        val query = if (params.isEmpty()) "" else "?${params.joinToString("&")}"
        return "$SCHEME$hostPart:$port$query"
    }

    companion object {
        const val SCHEME = "synco://"
        private const val HEX_DIGITS = "0123456789ABCDEF"

        /**
         * Safely parses a `synco://` URI into a [RoomLink], returning `null` if the
         * scheme, host, port, or any percent-encoded query component is invalid.
         */
        fun parse(raw: String): RoomLink? {
            val trimmed = raw.trim()
            if (!trimmed.startsWith(SCHEME, ignoreCase = true)) return null

            val remainder = trimmed.substring(SCHEME.length)
            if (remainder.isEmpty()) return null

            val fragmentIndex = remainder.indexOf('#')
            val withoutFragment = if (fragmentIndex >= 0) remainder.substring(0, fragmentIndex) else remainder
            if (withoutFragment.isEmpty()) return null

            val queryIndex = withoutFragment.indexOf('?')
            val authority = if (queryIndex >= 0) withoutFragment.substring(0, queryIndex) else withoutFragment
            val query = if (queryIndex >= 0) withoutFragment.substring(queryIndex + 1) else null

            if (authority.isEmpty() || '/' in authority || '@' in authority) {
                return null
            }

            val host: String
            val port: Int

            if (authority.startsWith('[')) {
                val closeBracket = authority.indexOf(']')
                if (closeBracket < 0) return null
                host = authority.substring(1, closeBracket)
                if (!isValidIpv6(host)) return null

                val afterBracket = authority.substring(closeBracket + 1)
                port = parsePortSuffix(afterBracket) ?: return null
            } else {
                if ('[' in authority || ']' in authority) return null
                val colonIndex = authority.indexOf(':')
                if (colonIndex < 0) {
                    host = authority
                    port = WireProtocol.CONTROL_PORT
                } else {
                    if (authority.indexOf(':', colonIndex + 1) >= 0) return null
                    host = authority.substring(0, colonIndex)
                    port = parsePortSuffix(authority.substring(colonIndex)) ?: return null
                }
                if (!isValidHostOrIpv4(host)) return null
            }

            var pin = ""
            var name = ""
            var ssid = ""
            var passphrase = ""
            var security = ""
            if (!query.isNullOrEmpty()) {
                for (pair in query.split('&')) {
                    if (pair.isEmpty()) continue
                    val eqIndex = pair.indexOf('=')
                    if (eqIndex < 0) {
                        percentDecode(pair) ?: return null
                        continue
                    }
                    val key = percentDecode(pair.substring(0, eqIndex)) ?: return null
                    val value = percentDecode(pair.substring(eqIndex + 1)) ?: return null
                    when (key) {
                        "pin" -> pin = value
                        "name" -> name = value
                        "ssid" -> ssid = value
                        "pw" -> passphrase = value
                        "sec" -> security = value
                    }
                }
            }

            return RoomLink(
                host = host,
                port = port,
                pin = pin,
                name = name,
                ssid = ssid,
                passphrase = passphrase,
                security = security
            )
        }

        private fun parsePortSuffix(suffix: String): Int? {
            if (suffix.isEmpty()) return WireProtocol.CONTROL_PORT
            if (!suffix.startsWith(':')) return null
            val portStr = suffix.substring(1)
            if (portStr.isEmpty() || !portStr.all { it in '0'..'9' }) return null
            val parsed = portStr.toIntOrNull() ?: return null
            return if (parsed in 1..65535) parsed else null
        }

        private fun isValidIpv6(host: String): Boolean {
            if (host.isEmpty() || ':' !in host) return false
            if (!host.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }) {
                return false
            }
            if (":::" in host) return false
            val firstDoubleColon = host.indexOf("::")
            if (firstDoubleColon >= 0 && host.indexOf("::", firstDoubleColon + 2) >= 0) return false
            return true
        }

        private fun isValidHostOrIpv4(host: String): Boolean {
            if (host.isEmpty() || host.length > 253) return false
            if (host.startsWith('.') || host.endsWith('.')) return false

            val labels = host.split('.')
            for (label in labels) {
                if (label.isEmpty() || label.length > 63) return false
                if (label.startsWith('-') || label.endsWith('-')) return false
                if (!label.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }) {
                    return false
                }
            }

            if (labels.all { label -> label.all { it in '0'..'9' } }) {
                if (labels.size != 4) return false
                return labels.all { octet ->
                    val value = octet.toIntOrNull() ?: return false
                    value in 0..255
                }
            }

            return true
        }

        private fun percentEncode(value: String): String {
            val bytes = value.encodeToByteArray()
            val out = StringBuilder(bytes.size)
            for (b in bytes) {
                val u = b.toInt() and 0xFF
                if (isUnreserved(u)) {
                    out.append(u.toChar())
                } else {
                    out.append('%')
                    out.append(HEX_DIGITS[u ushr 4])
                    out.append(HEX_DIGITS[u and 0x0F])
                }
            }
            return out.toString()
        }

        private fun percentDecode(value: String): String? {
            if ('%' !in value) return value
            val bytes = ByteArray(value.length * 4)
            var outLen = 0
            var i = 0
            while (i < value.length) {
                val c = value[i]
                if (c == '%') {
                    if (i + 2 >= value.length) return null
                    val hi = hexValue(value[i + 1])
                    val lo = hexValue(value[i + 2])
                    if (hi < 0 || lo < 0) return null
                    bytes[outLen++] = ((hi shl 4) or lo).toByte()
                    i += 3
                } else if (c.code < 0x80) {
                    bytes[outLen++] = c.code.toByte()
                    i += 1
                } else {
                    val encoded = c.toString().encodeToByteArray()
                    for (eb in encoded) {
                        bytes[outLen++] = eb
                    }
                    i += 1
                }
            }
            return try {
                bytes.decodeToString(startIndex = 0, endIndex = outLen, throwOnInvalidSequence = true)
            } catch (_: Exception) {
                null
            }
        }

        private fun isUnreserved(code: Int): Boolean {
            return (code in 'A'.code..'Z'.code) ||
                (code in 'a'.code..'z'.code) ||
                (code in '0'.code..'9'.code) ||
                code == '-'.code ||
                code == '.'.code ||
                code == '_'.code ||
                code == '~'.code
        }

        private fun hexValue(c: Char): Int = when (c) {
            in '0'..'9' -> c - '0'
            in 'A'..'F' -> c - 'A' + 10
            in 'a'..'f' -> c - 'a' + 10
            else -> -1
        }
    }
}
