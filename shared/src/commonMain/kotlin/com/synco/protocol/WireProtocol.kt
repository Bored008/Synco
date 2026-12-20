package com.synco.protocol

object WireProtocol {
    const val CONTROL_PORT = 49152
    const val SYNC_PORT = 49153
    const val AUDIO_PORT = 49154

    const val SYNC_MAGIC = 0x53594E43 // "SYNC"
    const val AUDIO_MAGIC: Short = 0x4155 // "AU"
    const val PROTOCOL_VERSION: Byte = 1

    const val SYNC_PACKET_BYTES = 32
    const val AUDIO_HEADER_BYTES = 20
    const val MAX_UDP_PAYLOAD_BYTES = 1500

    const val SAMPLE_RATE = 48_000
    const val CHANNELS = 2
    const val FRAME_MS = 20
    const val FRAME_SAMPLES = (SAMPLE_RATE * FRAME_MS) / 1000 // 960

    const val FLAG_KEYFRAME: Byte = 1
    const val FLAG_SILENCE: Byte = 2

    data class SyncPacket(
        val seq: Int,
        val t1ClientSendUs: Long,
        val t2HostRecvUs: Long = 0L,
        val t3HostSendUs: Long = 0L
    ) {
        fun encode(): ByteArray {
            val out = ByteArray(SYNC_PACKET_BYTES)
            putIntBE(out, 0, SYNC_MAGIC)
            putIntBE(out, 4, seq)
            putLongBE(out, 8, t1ClientSendUs)
            putLongBE(out, 16, t2HostRecvUs)
            putLongBE(out, 24, t3HostSendUs)
            return out
        }

        companion object {
            fun decode(bytes: ByteArray, length: Int = bytes.size): SyncPacket? {
                if (length < SYNC_PACKET_BYTES) return null
                if (getIntBE(bytes, 0) != SYNC_MAGIC) return null
                return SyncPacket(
                    seq = getIntBE(bytes, 4),
                    t1ClientSendUs = getLongBE(bytes, 8),
                    t2HostRecvUs = getLongBE(bytes, 16),
                    t3HostSendUs = getLongBE(bytes, 24)
                )
            }
        }
    }

    data class AudioHeader(
        val flags: Byte,
        val seq: Int,
        val targetPlayTimeUs: Long,
        val payloadLen: Int,
        val frameDurationSamples: Int = FRAME_SAMPLES
    ) {
        fun encode(): ByteArray {
            val out = ByteArray(AUDIO_HEADER_BYTES)
            writeInto(out, 0)
            return out
        }

        fun writeInto(out: ByteArray, offset: Int = 0) {
            putShortBE(out, offset, AUDIO_MAGIC)
            out[offset + 2] = PROTOCOL_VERSION
            out[offset + 3] = flags
            putIntBE(out, offset + 4, seq)
            putLongBE(out, offset + 8, targetPlayTimeUs)
            putShortBE(out, offset + 16, payloadLen.toShort())
            putShortBE(out, offset + 18, frameDurationSamples.toShort())
        }

        companion object {
            fun decode(bytes: ByteArray, length: Int = bytes.size): AudioHeader? {
                if (length < AUDIO_HEADER_BYTES) return null
                if (getShortBE(bytes, 0) != AUDIO_MAGIC) return null
                if (bytes[2] != PROTOCOL_VERSION) return null
                return AudioHeader(
                    flags = bytes[3],
                    seq = getIntBE(bytes, 4),
                    targetPlayTimeUs = getLongBE(bytes, 8),
                    payloadLen = getShortBE(bytes, 16).toInt() and 0xFFFF,
                    frameDurationSamples = getShortBE(bytes, 18).toInt() and 0xFFFF
                )
            }
        }
    }

    private fun putShortBE(dst: ByteArray, offset: Int, value: Short) {
        val v = value.toInt()
        dst[offset] = ((v ushr 8) and 0xFF).toByte()
        dst[offset + 1] = (v and 0xFF).toByte()
    }

    private fun getShortBE(src: ByteArray, offset: Int): Short {
        return (((src[offset].toInt() and 0xFF) shl 8) or
            (src[offset + 1].toInt() and 0xFF)).toShort()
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

    private fun putLongBE(dst: ByteArray, offset: Int, value: Long) {
        for (i in 0 until 8) {
            dst[offset + i] = ((value ushr ((7 - i) * 8)) and 0xFFL).toByte()
        }
    }

    private fun getLongBE(src: ByteArray, offset: Int): Long {
        var result = 0L
        for (i in 0 until 8) {
            result = (result shl 8) or (src[offset + i].toLong() and 0xFFL)
        }
        return result
    }
}
