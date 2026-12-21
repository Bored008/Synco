package com.synco.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class WireProtocolTest {

    @Test
    fun syncPacketRoundTrip() {
        val packet = WireProtocol.SyncPacket(
            seq = 42,
            t1ClientSendUs = 1_000_000L,
            t2HostRecvUs = 1_005_500L,
            t3HostSendUs = 1_005_800L
        )
        val encoded = packet.encode()
        assertEquals(WireProtocol.SYNC_PACKET_BYTES, encoded.size)

        val decoded = WireProtocol.SyncPacket.decode(encoded)
        assertEquals(packet, decoded)
    }

    @Test
    fun syncPacketRoundTripHandlesNegativeAndMaxValues() {
        val packet = WireProtocol.SyncPacket(
            seq = -1,
            t1ClientSendUs = Long.MAX_VALUE,
            t2HostRecvUs = Long.MIN_VALUE,
            t3HostSendUs = 0x0102030405060708L
        )
        assertEquals(packet, WireProtocol.SyncPacket.decode(packet.encode()))
    }

    @Test
    fun syncPacketDecodeRejectsShortLengthAndBadMagic() {
        val valid = WireProtocol.SyncPacket(seq = 1, t1ClientSendUs = 100L).encode()
        assertNull(WireProtocol.SyncPacket.decode(ByteArray(0)))
        assertNull(WireProtocol.SyncPacket.decode(valid, length = WireProtocol.SYNC_PACKET_BYTES - 1))

        val badMagic = valid.copyOf()
        badMagic[0] = (badMagic[0].toInt() xor 0xFF).toByte()
        assertNull(WireProtocol.SyncPacket.decode(badMagic))
    }

    @Test
    fun audioHeaderRoundTripAndUnsignedShortFields() {
        val header = WireProtocol.AudioHeader(
            flags = (WireProtocol.FLAG_KEYFRAME.toInt() or WireProtocol.FLAG_SILENCE.toInt()).toByte(),
            seq = 9001,
            targetPlayTimeUs = 987_654_321_012L,
            payloadLen = 40_000,
            frameDurationSamples = 48_000
        )
        val encoded = header.encode()
        assertEquals(WireProtocol.AUDIO_HEADER_BYTES, encoded.size)

        val decoded = WireProtocol.AudioHeader.decode(encoded)
        assertEquals(header, decoded)
    }

    @Test
    fun audioHeaderWriteIntoWithOffset() {
        val header = WireProtocol.AudioHeader(
            flags = WireProtocol.FLAG_KEYFRAME,
            seq = 7,
            targetPlayTimeUs = 555_000L,
            payloadLen = 1200
        )
        val buffer = ByteArray(WireProtocol.AUDIO_HEADER_BYTES + 12)
        header.writeInto(buffer, offset = 4)

        val slice = buffer.copyOfRange(4, 4 + WireProtocol.AUDIO_HEADER_BYTES)
        val decoded = WireProtocol.AudioHeader.decode(slice)
        assertNotNull(decoded)
        assertEquals(header, decoded)
        assertEquals(WireProtocol.FRAME_SAMPLES, decoded.frameDurationSamples)
    }

    @Test
    fun audioHeaderDecodeRejectsShortLengthBadMagicAndBadVersion() {
        val valid = WireProtocol.AudioHeader(
            flags = 0,
            seq = 1,
            targetPlayTimeUs = 1000L,
            payloadLen = 64
        ).encode()

        assertNull(WireProtocol.AudioHeader.decode(ByteArray(0)))
        assertNull(WireProtocol.AudioHeader.decode(valid, length = WireProtocol.AUDIO_HEADER_BYTES - 1))

        val badMagic = valid.copyOf()
        badMagic[1] = 0x00
        assertNull(WireProtocol.AudioHeader.decode(badMagic))

        val badVersion = valid.copyOf()
        badVersion[2] = (WireProtocol.PROTOCOL_VERSION + 1).toByte()
        assertNull(WireProtocol.AudioHeader.decode(badVersion))
    }
}
