package com.synco.protocol

/**
 * Control plane messages carried over TCP port [WireProtocol.CONTROL_PORT] (49152)
 * using 4-byte big-endian uint32 length-prefixed UTF-8 JSON frames.
 *
 * Pure Kotlin (no JVM/Android/iOS-specific dependencies) for KMP commonMain.
 */
sealed class ControlMessage {
    abstract val type: String

    data class Hello(
        val roomId: String,
        val hostName: String,
        val sampleRate: Int = WireProtocol.SAMPLE_RATE,
        val channels: Int = WireProtocol.CHANNELS,
        val frameMs: Int = WireProtocol.FRAME_MS,
        val opusBitrate: Int = DEFAULT_OPUS_BITRATE,
        val targetPlayDelayMs: Int = DEFAULT_TARGET_PLAY_DELAY_MS,
        val hostAvatarId: Int = 0
    ) : ControlMessage() {
        override val type: String get() = TYPE_HELLO
    }

    data class Welcome(
        val roomId: String,
        val hostName: String,
        val sampleRate: Int = WireProtocol.SAMPLE_RATE,
        val channels: Int = WireProtocol.CHANNELS,
        val frameMs: Int = WireProtocol.FRAME_MS,
        val opusBitrate: Int = DEFAULT_OPUS_BITRATE,
        val targetPlayDelayMs: Int = DEFAULT_TARGET_PLAY_DELAY_MS,
        val hostAvatarId: Int = 0
    ) : ControlMessage() {
        override val type: String get() = TYPE_WELCOME
    }

    data class Join(
        val clientId: String,
        val deviceName: String,
        val udpAudioPort: Int,
        val earbudOffsetMs: Int = 0,
        val avatarId: Int = 0
    ) : ControlMessage() {
        override val type: String get() = TYPE_JOIN
    }

    data class Leave(
        val clientId: String,
        val deviceName: String,
        val udpAudioPort: Int,
        val earbudOffsetMs: Int = 0,
        val avatarId: Int = 0
    ) : ControlMessage() {
        override val type: String get() = TYPE_LEAVE
    }

    data class RoomState(
        val playing: Boolean,
        val globalGain: Double,
        val clients: List<ClientInfo>,
        val hostName: String = "",
        val hostAvatarId: Int = 0,
        val activeSourceId: String = ""
    ) : ControlMessage() {
        override val type: String get() = TYPE_ROOM_STATE
    }

    data class SetClientDelay(
        val clientId: String,
        val earbudOffsetMs: Int
    ) : ControlMessage() {
        override val type: String get() = TYPE_SET_CLIENT_DELAY
    }

    data class SetAudioSource(
        val targetClientId: String
    ) : ControlMessage() {
        override val type: String get() = TYPE_SET_AUDIO_SOURCE
    }

    data class Kick(
        val clientId: String,
        val reason: String = "Removed by host"
    ) : ControlMessage() {
        override val type: String get() = TYPE_KICK
    }

    data class ClientInfo(
        val clientId: String,
        val deviceName: String,
        val udpAudioPort: Int,
        val earbudOffsetMs: Int = 0,
        val avatarId: Int = 0
    )

    fun encodeJson(): String = buildString {
        append('{')
        appendField("type", type)
        when (this@ControlMessage) {
            is Hello -> appendSessionFields(roomId, hostName, sampleRate, channels, frameMs, opusBitrate, targetPlayDelayMs, hostAvatarId)
            is Welcome -> appendSessionFields(roomId, hostName, sampleRate, channels, frameMs, opusBitrate, targetPlayDelayMs, hostAvatarId)
            is Join -> appendClientFields(clientId, deviceName, udpAudioPort, clampEarbudOffsetMs(earbudOffsetMs), avatarId)
            is Leave -> appendClientFields(clientId, deviceName, udpAudioPort, clampEarbudOffsetMs(earbudOffsetMs), avatarId)
            is RoomState -> {
                append(",\"playing\":").append(playing)
                append(",\"globalGain\":").append(formatFiniteDouble(globalGain))
                append(",\"hostName\":").appendJsonString(hostName)
                append(",\"hostAvatarId\":").append(hostAvatarId)
                append(",\"activeSourceId\":").appendJsonString(activeSourceId)
                append(",\"clients\":[")
                clients.forEachIndexed { index, client ->
                    if (index > 0) append(',')
                    append('{')
                    appendField("clientId", client.clientId)
                    append(",\"deviceName\":").appendJsonString(client.deviceName)
                    append(",\"udpAudioPort\":").append(client.udpAudioPort)
                    append(",\"earbudOffsetMs\":").append(clampEarbudOffsetMs(client.earbudOffsetMs))
                    append(",\"avatarId\":").append(client.avatarId)
                    append('}')
                }
                append(']')
            }
            is SetClientDelay -> {
                append(",\"clientId\":").appendJsonString(clientId)
                append(",\"earbudOffsetMs\":").append(clampEarbudOffsetMs(earbudOffsetMs))
            }
            is SetAudioSource -> {
                append(",\"targetClientId\":").appendJsonString(targetClientId)
            }
            is Kick -> {
                append(",\"clientId\":").appendJsonString(clientId)
                append(",\"reason\":").appendJsonString(reason)
            }
        }
        append('}')
    }

    fun encodeFrame(): ByteArray {
        val payload = encodeJson().encodeToByteArray()
        require(payload.size <= MAX_FRAME_BYTES) {
            "Control frame exceeds $MAX_FRAME_BYTES bytes: ${payload.size}"
        }
        val frame = ByteArray(FRAME_HEADER_BYTES + payload.size)
        putIntBE(frame, 0, payload.size)
        payload.copyInto(frame, destinationOffset = FRAME_HEADER_BYTES)
        return frame
    }

    companion object {
        const val FRAME_HEADER_BYTES = 4
        const val MAX_FRAME_BYTES = 65_536

        const val DEFAULT_OPUS_BITRATE = 128_000
        const val DEFAULT_TARGET_PLAY_DELAY_MS = 80
        const val MIN_EARBUD_OFFSET_MS = -500
        const val MAX_EARBUD_OFFSET_MS = 500

        const val TYPE_HELLO = "HELLO"
        const val TYPE_WELCOME = "WELCOME"
        const val TYPE_JOIN = "JOIN"
        const val TYPE_LEAVE = "LEAVE"
        const val TYPE_ROOM_STATE = "ROOM_STATE"
        const val TYPE_SET_CLIENT_DELAY = "SET_CLIENT_DELAY"
        const val TYPE_SET_AUDIO_SOURCE = "SET_AUDIO_SOURCE"
        const val TYPE_KICK = "KICK"

        fun clampEarbudOffsetMs(ms: Int): Int =
            ms.coerceIn(MIN_EARBUD_OFFSET_MS, MAX_EARBUD_OFFSET_MS)

        fun decodeFrame(bytes: ByteArray, length: Int = bytes.size): ControlMessage? {
            if (length < FRAME_HEADER_BYTES || length > bytes.size) return null
            val payloadLenLong = getIntBE(bytes, 0).toLong() and 0xFFFFFFFFL
            if (payloadLenLong == 0L || payloadLenLong > MAX_FRAME_BYTES) return null
            val payloadLen = payloadLenLong.toInt()
            if (FRAME_HEADER_BYTES + payloadLen > length) return null
            val json = try {
                bytes.decodeToString(
                    startIndex = FRAME_HEADER_BYTES,
                    endIndex = FRAME_HEADER_BYTES + payloadLen,
                    throwOnInvalidSequence = true
                )
            } catch (_: Exception) {
                return null
            }
            return decodeJson(json)
        }

        fun decodeJson(json: String): ControlMessage? {
            val root = JsonParser(json).parseObjectOrNull() ?: return null
            val type = root.string("type") ?: return null
            return when (type) {
                TYPE_HELLO -> {
                    val roomId = root.string("roomId") ?: return null
                    val hostName = root.string("hostName") ?: return null
                    Hello(
                        roomId = roomId,
                        hostName = hostName,
                        sampleRate = root.optionalInt("sampleRate", WireProtocol.SAMPLE_RATE) ?: return null,
                        channels = root.optionalInt("channels", WireProtocol.CHANNELS) ?: return null,
                        frameMs = root.optionalInt("frameMs", WireProtocol.FRAME_MS) ?: return null,
                        opusBitrate = root.optionalInt("opusBitrate", DEFAULT_OPUS_BITRATE) ?: return null,
                        targetPlayDelayMs = root.optionalInt("targetPlayDelayMs", DEFAULT_TARGET_PLAY_DELAY_MS) ?: return null,
                        hostAvatarId = root.optionalInt("hostAvatarId", 0) ?: return null
                    )
                }
                TYPE_WELCOME -> {
                    val roomId = root.string("roomId") ?: return null
                    val hostName = root.string("hostName") ?: return null
                    Welcome(
                        roomId = roomId,
                        hostName = hostName,
                        sampleRate = root.optionalInt("sampleRate", WireProtocol.SAMPLE_RATE) ?: return null,
                        channels = root.optionalInt("channels", WireProtocol.CHANNELS) ?: return null,
                        frameMs = root.optionalInt("frameMs", WireProtocol.FRAME_MS) ?: return null,
                        opusBitrate = root.optionalInt("opusBitrate", DEFAULT_OPUS_BITRATE) ?: return null,
                        targetPlayDelayMs = root.optionalInt("targetPlayDelayMs", DEFAULT_TARGET_PLAY_DELAY_MS) ?: return null,
                        hostAvatarId = root.optionalInt("hostAvatarId", 0) ?: return null
                    )
                }
                TYPE_JOIN -> {
                    val clientId = root.string("clientId") ?: return null
                    val deviceName = root.string("deviceName") ?: return null
                    val udpAudioPort = root.int("udpAudioPort") ?: return null
                    val earbudOffsetMs = root.optionalInt("earbudOffsetMs", 0) ?: return null
                    val avatarId = root.optionalInt("avatarId", 0) ?: return null
                    if (udpAudioPort !in 0..65535) return null
                    Join(
                        clientId = clientId,
                        deviceName = deviceName,
                        udpAudioPort = udpAudioPort,
                        earbudOffsetMs = clampEarbudOffsetMs(earbudOffsetMs),
                        avatarId = avatarId
                    )
                }
                TYPE_LEAVE -> {
                    val clientId = root.string("clientId") ?: return null
                    val deviceName = root.string("deviceName") ?: return null
                    val udpAudioPort = root.int("udpAudioPort") ?: return null
                    val earbudOffsetMs = root.optionalInt("earbudOffsetMs", 0) ?: return null
                    val avatarId = root.optionalInt("avatarId", 0) ?: return null
                    if (udpAudioPort !in 0..65535) return null
                    Leave(
                        clientId = clientId,
                        deviceName = deviceName,
                        udpAudioPort = udpAudioPort,
                        earbudOffsetMs = clampEarbudOffsetMs(earbudOffsetMs),
                        avatarId = avatarId
                    )
                }
                TYPE_ROOM_STATE -> {
                    val playing = root.boolean("playing") ?: return null
                    val globalGain = root.double("globalGain") ?: return null
                    if (!globalGain.isFinite()) return null
                    val hostName = root.optionalString("hostName", "") ?: return null
                    val hostAvatarId = root.optionalInt("hostAvatarId", 0) ?: return null
                    val activeSourceId = root.optionalString("activeSourceId", "") ?: return null
                    val rawClients = root.array("clients") ?: return null
                    val clients = ArrayList<ClientInfo>(rawClients.size)
                    for (item in rawClients) {
                        @Suppress("UNCHECKED_CAST")
                        val obj = item as? Map<String, Any?> ?: return null
                        val clientId = obj.string("clientId") ?: return null
                        val deviceName = obj.string("deviceName") ?: return null
                        val udpAudioPort = obj.int("udpAudioPort") ?: return null
                        val earbudOffsetMs = obj.optionalInt("earbudOffsetMs", 0) ?: return null
                        val avatarId = obj.optionalInt("avatarId", 0) ?: return null
                        if (udpAudioPort !in 0..65535) return null
                        clients.add(
                            ClientInfo(
                                clientId = clientId,
                                deviceName = deviceName,
                                udpAudioPort = udpAudioPort,
                                earbudOffsetMs = clampEarbudOffsetMs(earbudOffsetMs),
                                avatarId = avatarId
                            )
                        )
                    }
                    RoomState(
                        playing = playing,
                        globalGain = globalGain,
                        clients = clients,
                        hostName = hostName,
                        hostAvatarId = hostAvatarId,
                        activeSourceId = activeSourceId
                    )
                }
                TYPE_SET_CLIENT_DELAY -> {
                    val clientId = root.string("clientId") ?: return null
                    val earbudOffsetMs = root.int("earbudOffsetMs") ?: return null
                    SetClientDelay(
                        clientId = clientId,
                        earbudOffsetMs = clampEarbudOffsetMs(earbudOffsetMs)
                    )
                }
                TYPE_SET_AUDIO_SOURCE -> {
                    val targetClientId = root.optionalString("targetClientId", "") ?: return null
                    SetAudioSource(targetClientId = targetClientId)
                }
                TYPE_KICK -> {
                    val clientId = root.string("clientId") ?: return null
                    val reason = root.optionalString("reason", "Removed by host") ?: return null
                    Kick(clientId = clientId, reason = reason)
                }
                else -> null
            }
        }

        private fun putIntBE(dst: ByteArray, offset: Int, value: Int) {
            dst[offset] = ((value ushr 24) and 0xFF).toByte()
            dst[offset + 1] = ((value ushr 16) and 0xFF).toByte()
            dst[offset + 2] = ((value ushr 8) and 0xFF).toByte()
            dst[offset + 3] = (value and 0xFF).toByte()
        }

        private fun getIntBE(src: ByteArray, offset: Int): Int {
            return ((src[offset].toInt() and 0xFF) shl 24) or
                ((src[offset + 1].toInt() and 0xFF) shl 16) or
                ((src[offset + 2].toInt() and 0xFF) shl 8) or
                (src[offset + 3].toInt() and 0xFF)
        }
    }
}

private fun StringBuilder.appendField(key: String, value: String) {
    appendJsonString(key)
    append(':')
    appendJsonString(value)
}

private fun StringBuilder.appendSessionFields(
    roomId: String,
    hostName: String,
    sampleRate: Int,
    channels: Int,
    frameMs: Int,
    opusBitrate: Int,
    targetPlayDelayMs: Int,
    hostAvatarId: Int
) {
    append(",\"roomId\":").appendJsonString(roomId)
    append(",\"hostName\":").appendJsonString(hostName)
    append(",\"sampleRate\":").append(sampleRate)
    append(",\"channels\":").append(channels)
    append(",\"frameMs\":").append(frameMs)
    append(",\"opusBitrate\":").append(opusBitrate)
    append(",\"targetPlayDelayMs\":").append(targetPlayDelayMs)
    append(",\"hostAvatarId\":").append(hostAvatarId)
}

private fun StringBuilder.appendClientFields(
    clientId: String,
    deviceName: String,
    udpAudioPort: Int,
    earbudOffsetMs: Int,
    avatarId: Int
) {
    append(",\"clientId\":").appendJsonString(clientId)
    append(",\"deviceName\":").appendJsonString(deviceName)
    append(",\"udpAudioPort\":").append(udpAudioPort)
    append(",\"earbudOffsetMs\":").append(earbudOffsetMs)
    append(",\"avatarId\":").append(avatarId)
}

private fun StringBuilder.appendJsonString(value: String): StringBuilder {
    append('"')
    for (ch in value) {
        when (ch) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\b' -> append("\\b")
            '\u000C' -> append("\\f")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> {
                if (ch.code < 0x20) {
                    append("\\u")
                    append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    append(ch)
                }
            }
        }
    }
    append('"')
    return this
}

private fun formatFiniteDouble(value: Double): String {
    require(value.isFinite()) { "globalGain must be finite: $value" }
    return value.toString()
}

private fun Map<String, Any?>.string(key: String): String? = this[key] as? String

private fun Map<String, Any?>.boolean(key: String): Boolean? = this[key] as? Boolean

private fun Map<String, Any?>.array(key: String): List<Any?>? {
    @Suppress("UNCHECKED_CAST")
    return this[key] as? List<Any?>
}

private fun Map<String, Any?>.int(key: String): Int? {
    val value = this[key] ?: return null
    return when (value) {
        is Long -> if (value in Int.MIN_VALUE..Int.MAX_VALUE) value.toInt() else null
        is Double -> {
            if (!value.isFinite() || value % 1.0 != 0.0) return null
            if (value < Int.MIN_VALUE.toDouble() || value > Int.MAX_VALUE.toDouble()) return null
            value.toInt()
        }
        else -> null
    }
}

private fun Map<String, Any?>.optionalInt(key: String, default: Int): Int? {
    if (!containsKey(key) || this[key] == null) return default
    return int(key)
}

private fun Map<String, Any?>.optionalString(key: String, default: String): String? {
    if (!containsKey(key) || this[key] == null) return default
    return string(key)
}

private fun Map<String, Any?>.double(key: String): Double? {
    val value = this[key] ?: return null
    return when (value) {
        is Double -> value
        is Long -> value.toDouble()
        else -> null
    }
}

private class JsonParser(private val src: String) {
    private var pos = 0

    fun parseObjectOrNull(): Map<String, Any?>? {
        return try {
            skipWhitespace()
            val obj = parseObject()
            skipWhitespace()
            if (pos != src.length) null else obj
        } catch (_: ParseException) {
            null
        }
    }

    private fun parseValue(depth: Int): Any? {
        if (depth > MAX_DEPTH) throw ParseException()
        skipWhitespace()
        if (pos >= src.length) throw ParseException()
        return when (src[pos]) {
            '{' -> parseObject(depth + 1)
            '[' -> parseArray(depth + 1)
            '"' -> parseString()
            't' -> parseLiteral("true", true)
            'f' -> parseLiteral("false", false)
            'n' -> parseLiteral("null", null)
            '-', in '0'..'9' -> parseNumber()
            else -> throw ParseException()
        }
    }

    private fun parseObject(depth: Int = 0): Map<String, Any?> {
        expect('{')
        skipWhitespace()
        val result = LinkedHashMap<String, Any?>()
        if (peek() == '}') {
            pos++
            return result
        }
        while (true) {
            skipWhitespace()
            val key = parseString()
            skipWhitespace()
            expect(':')
            val value = parseValue(depth)
            result[key] = value
            skipWhitespace()
            when (consume()) {
                ',' -> continue
                '}' -> return result
                else -> throw ParseException()
            }
        }
    }

    private fun parseArray(depth: Int): List<Any?> {
        expect('[')
        skipWhitespace()
        val result = ArrayList<Any?>()
        if (peek() == ']') {
            pos++
            return result
        }
        while (true) {
            result.add(parseValue(depth))
            skipWhitespace()
            when (consume()) {
                ',' -> continue
                ']' -> return result
                else -> throw ParseException()
            }
        }
    }

    private fun parseString(): String {
        expect('"')
        val out = StringBuilder()
        while (pos < src.length) {
            val ch = src[pos++]
            when (ch) {
                '"' -> return out.toString()
                '\\' -> {
                    if (pos >= src.length) throw ParseException()
                    when (src[pos++]) {
                        '"' -> out.append('"')
                        '\\' -> out.append('\\')
                        '/' -> out.append('/')
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'u' -> out.append(parseUnicodeEscape())
                        else -> throw ParseException()
                    }
                }
                else -> {
                    if (ch.code < 0x20) throw ParseException()
                    out.append(ch)
                }
            }
        }
        throw ParseException()
    }

    private fun parseUnicodeEscape(): Char {
        if (pos + 4 > src.length) throw ParseException()
        var code = 0
        repeat(4) {
            val digit = when (val c = src[pos++]) {
                in '0'..'9' -> c - '0'
                in 'a'..'f' -> c - 'a' + 10
                in 'A'..'F' -> c - 'A' + 10
                else -> throw ParseException()
            }
            code = (code shl 4) or digit
        }
        return code.toChar()
    }

    private fun parseNumber(): Number {
        val start = pos
        var isFloat = false
        if (peek() == '-') pos++
        if (pos >= src.length) throw ParseException()
        if (src[pos] == '0') {
            pos++
        } else if (src[pos] in '1'..'9') {
            while (pos < src.length && src[pos] in '0'..'9') pos++
        } else {
            throw ParseException()
        }
        if (pos < src.length && src[pos] == '.') {
            isFloat = true
            pos++
            if (pos >= src.length || src[pos] !in '0'..'9') throw ParseException()
            while (pos < src.length && src[pos] in '0'..'9') pos++
        }
        if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
            isFloat = true
            pos++
            if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
            if (pos >= src.length || src[pos] !in '0'..'9') throw ParseException()
            while (pos < src.length && src[pos] in '0'..'9') pos++
        }
        val token = src.substring(start, pos)
        return if (isFloat) {
            token.toDoubleOrNull() ?: throw ParseException()
        } else {
            token.toLongOrNull() ?: token.toDoubleOrNull() ?: throw ParseException()
        }
    }

    private fun <T> parseLiteral(literal: String, value: T): T {
        if (!src.startsWith(literal, pos)) throw ParseException()
        pos += literal.length
        return value
    }

    private fun skipWhitespace() {
        while (pos < src.length) {
            when (src[pos]) {
                ' ', '\t', '\r', '\n' -> pos++
                else -> return
            }
        }
    }

    private fun peek(): Char = if (pos < src.length) src[pos] else throw ParseException()

    private fun consume(): Char = if (pos < src.length) src[pos++] else throw ParseException()

    private fun expect(ch: Char) {
        if (consume() != ch) throw ParseException()
    }

    private class ParseException : Exception()

    companion object {
        private const val MAX_DEPTH = 16
    }
}
