package com.synco.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ControlMessageTest {

    @Test
    fun allMessageTypesRoundTripViaFrameAndJson() {
        val messages = listOf(
            ControlMessage.Hello(
                roomId = "room-1",
                hostName = "Host \"Alpha\" \\ \n\t\u0007",
                sampleRate = 48_000,
                channels = 2,
                frameMs = 20,
                opusBitrate = 128_000,
                targetPlayDelayMs = 80,
                hostAvatarId = 3
            ),
            ControlMessage.Welcome(
                roomId = "room-1",
                hostName = "Studio 🎵",
                sampleRate = 48_000,
                channels = 2,
                frameMs = 20,
                opusBitrate = 96_000,
                targetPlayDelayMs = 120,
                hostAvatarId = 5
            ),
            ControlMessage.Join(
                clientId = "c-1",
                deviceName = "Pixel 9",
                udpAudioPort = 49154,
                earbudOffsetMs = 45,
                avatarId = 2
            ),
            ControlMessage.Leave(
                clientId = "c-1",
                deviceName = "Pixel 9",
                udpAudioPort = 49154,
                earbudOffsetMs = -20,
                avatarId = 2
            ),
            ControlMessage.RoomState(
                playing = true,
                globalGain = 0.75,
                clients = listOf(
                    ControlMessage.ClientInfo("c-1", "Pixel 9", 49154, 45, avatarId = 2),
                    ControlMessage.ClientInfo("c-2", "iPhone 16", 50000, -10, avatarId = 4)
                ),
                hostName = "Studio Host",
                hostAvatarId = 5,
                activeSourceId = "c-1"
            ),
            ControlMessage.SetClientDelay(
                clientId = "c-2",
                earbudOffsetMs = -150
            ),
            ControlMessage.SetAudioSource(
                targetClientId = "c-1"
            ),
            ControlMessage.Kick(
                clientId = "c-2",
                reason = "Muted by host"
            )
        )

        for (msg in messages) {
            assertEquals(msg, ControlMessage.decodeJson(msg.encodeJson()))
            assertEquals(msg, ControlMessage.decodeFrame(msg.encodeFrame()))
        }
    }

    @Test
    fun decodeLegacyJsonMissingProfileFieldsDefaultsCleanly() {
        val legacyHello = ControlMessage.decodeJson(
            """{"type":"HELLO","roomId":"r1","hostName":"H","sampleRate":48000,"channels":2,"frameMs":20,"opusBitrate":128000,"targetPlayDelayMs":80}"""
        )
        assertEquals(ControlMessage.Hello(roomId = "r1", hostName = "H", frameMs = 20, hostAvatarId = 0), legacyHello)

        val legacyWelcome = ControlMessage.decodeJson(
            """{"type":"WELCOME","roomId":"r1","hostName":"H"}"""
        )
        assertEquals(ControlMessage.Welcome(roomId = "r1", hostName = "H", hostAvatarId = 0), legacyWelcome)

        val legacyJoin = ControlMessage.decodeJson(
            """{"type":"JOIN","clientId":"c1","deviceName":"D","udpAudioPort":1234,"earbudOffsetMs":15}"""
        )
        assertEquals(ControlMessage.Join(clientId = "c1", deviceName = "D", udpAudioPort = 1234, earbudOffsetMs = 15, avatarId = 0), legacyJoin)

        val legacyLeave = ControlMessage.decodeJson(
            """{"type":"LEAVE","clientId":"c1","deviceName":"D","udpAudioPort":1234}"""
        )
        assertEquals(ControlMessage.Leave(clientId = "c1", deviceName = "D", udpAudioPort = 1234, earbudOffsetMs = 0, avatarId = 0), legacyLeave)

        val legacyRoomState = ControlMessage.decodeJson(
            """{"type":"ROOM_STATE","playing":false,"globalGain":0.5,"clients":[{"clientId":"c1","deviceName":"Pixel","udpAudioPort":49154,"earbudOffsetMs":10}]}"""
        )
        assertEquals(
            ControlMessage.RoomState(
                playing = false,
                globalGain = 0.5,
                clients = listOf(ControlMessage.ClientInfo("c1", "Pixel", 49154, 10, avatarId = 0)),
                hostName = "",
                hostAvatarId = 0,
                activeSourceId = ""
            ),
            legacyRoomState
        )

        val defaultSource = ControlMessage.decodeJson("""{"type":"SET_AUDIO_SOURCE"}""")
        assertEquals(ControlMessage.SetAudioSource(targetClientId = ""), defaultSource)

        val defaultKick = ControlMessage.decodeJson("""{"type":"KICK","clientId":"c1"}""")
        assertEquals(ControlMessage.Kick(clientId = "c1", reason = "Removed by host"), defaultKick)
    }

    @Test
    fun roomMemberDefaultsMatchContract() {
        val member = RoomMember(id = "m-1", name = "Alex")
        assertEquals("m-1", member.id)
        assertEquals("Alex", member.name)
        assertEquals(0, member.avatarId)
        assertEquals(false, member.isHost)
        assertEquals(0, member.earbudOffsetMs)
        assertEquals(false, member.isDj)
    }

    @Test
    fun earbudOffsetIsClampedOnEncodeAndDecode() {
        val high = ControlMessage.SetClientDelay(clientId = "c-1", earbudOffsetMs = 999)
        assertEquals(
            ControlMessage.SetClientDelay("c-1", ControlMessage.MAX_EARBUD_OFFSET_MS),
            ControlMessage.decodeJson(high.encodeJson())
        )

        val lowJson = """{"type":"SET_CLIENT_DELAY","clientId":"c-1","earbudOffsetMs":-999}"""
        assertEquals(
            ControlMessage.SetClientDelay("c-1", ControlMessage.MIN_EARBUD_OFFSET_MS),
            ControlMessage.decodeJson(lowJson)
        )
    }

    @Test
    fun decodeJsonAppliesOptionalIntDefaults() {
        val hello = ControlMessage.decodeJson("""{"type":"HELLO","roomId":"r1","hostName":"H"}""")
        assertEquals(ControlMessage.Hello(roomId = "r1", hostName = "H"), hello)

        val join = ControlMessage.decodeJson("""{"type":"JOIN","clientId":"c1","deviceName":"D","udpAudioPort":1234}""")
        assertEquals(ControlMessage.Join(clientId = "c1", deviceName = "D", udpAudioPort = 1234, earbudOffsetMs = 0), join)
    }

    @Test
    fun encodeRoomStateRejectsNonFiniteGlobalGain() {
        assertFailsWith<IllegalArgumentException> {
            ControlMessage.RoomState(playing = true, globalGain = Double.NaN, clients = emptyList()).encodeJson()
        }
        assertFailsWith<IllegalArgumentException> {
            ControlMessage.RoomState(playing = true, globalGain = Double.POSITIVE_INFINITY, clients = emptyList()).encodeJson()
        }
    }

    @Test
    fun decodeJsonRejectsMalformedAndInvalidInputs() {
        val invalid = listOf(
            "",
            "[]",
            "{}",
            """{"type":"UNKNOWN"}""",
            """{"type":"HELLO","roomId":"r1"}""",
            """{"type":"JOIN","clientId":"c1","deviceName":"D","udpAudioPort":70000}""",
            """{"type":"JOIN","clientId":"c1","deviceName":"D","udpAudioPort":-1}""",
            """{"type":"ROOM_STATE","playing":"yes","globalGain":1.0,"clients":[]}""",
            """{"type":"ROOM_STATE","playing":true,"globalGain":1.0,"clients":[{}]}""",
            """{"type":"SET_CLIENT_DELAY","clientId":"c1","earbudOffsetMs":12.5}""",
            """{"type":"HELLO","roomId":"r1","hostName":"H"} trailing""",
            """{"type":"HELLO","roomId":"r1","hostName":"unterminated}""",
            """{"type":"HELLO","roomId":"r1","hostName":"\u12Z4"}"""
        )
        for (json in invalid) {
            assertNull(ControlMessage.decodeJson(json), "Expected null for: $json")
        }
    }

    @Test
    fun decodeFrameRejectsInvalidHeadersAndUtf8() {
        assertNull(ControlMessage.decodeFrame(ByteArray(0)))
        assertNull(ControlMessage.decodeFrame(ByteArray(3)))

        // Length == 0
        assertNull(ControlMessage.decodeFrame(byteArrayOf(0, 0, 0, 0)))

        // Length > MAX_FRAME_BYTES
        assertNull(ControlMessage.decodeFrame(byteArrayOf(0, 1, 0, 1, 0x7B, 0x7D)))

        // Truncated payload
        val valid = ControlMessage.SetClientDelay("c1", 10).encodeFrame()
        assertNull(ControlMessage.decodeFrame(valid, length = valid.size - 1))

        // Invalid length parameter > bytes.size
        assertNull(ControlMessage.decodeFrame(valid, length = valid.size + 1))

        // Invalid UTF-8 sequence inside valid length frame
        val badUtf8 = byteArrayOf(0, 0, 0, 2, 0xFF.toByte(), 0xFE.toByte())
        assertNull(ControlMessage.decodeFrame(badUtf8))
    }
}
