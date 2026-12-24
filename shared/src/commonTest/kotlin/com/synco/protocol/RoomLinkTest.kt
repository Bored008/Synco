package com.synco.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoomLinkTest {

    @Test
    fun roundTripIpv4HostnameAndIpv6() {
        val cases = listOf(
            RoomLink(host = "192.168.1.42", port = 49152, pin = "1234", name = "Living Room"),
            RoomLink(host = "synco-host.local", port = 50000, pin = "A B&C=1", name = "Studio 🎧"),
            RoomLink(host = "fe80::1", port = 49152, pin = "0000", name = "IPv6 Room"),
            RoomLink(host = "::1", port = 49152)
        )

        for (link in cases) {
            val encoded = link.encode()
            assertEquals(link, RoomLink.parse(encoded), "Failed round-trip for $encoded")
        }
    }

    @Test
    fun parseDefaultsPortAndHandlesCaseAndWhitespace() {
        val parsed = RoomLink.parse("  SYNCO://10.0.0.5?name=My%20Room&pin=99  ")
        assertEquals(
            RoomLink(host = "10.0.0.5", port = WireProtocol.CONTROL_PORT, pin = "99", name = "My Room"),
            parsed
        )
    }

    @Test
    fun parseStripsFragmentBeforeAuthorityAndQuery() {
        assertEquals(
            RoomLink(host = "192.168.1.5", port = 49152),
            RoomLink.parse("synco://192.168.1.5:49152#section")
        )
        assertEquals(
            RoomLink(host = "192.168.1.5", port = 49152, pin = "1234", name = "Den"),
            RoomLink.parse("synco://192.168.1.5:49152?pin=1234&name=Den#invite")
        )
        assertEquals(
            RoomLink(host = "192.168.1.5", port = WireProtocol.CONTROL_PORT),
            RoomLink.parse("synco://192.168.1.5#frag?pin=ignored")
        )
    }

    @Test
    fun parseRejectsMalformedLinksAndMultipleIpv6Compressions() {
        val invalid = listOf(
            "",
            "http://192.168.1.1:49152",
            "synco://",
            "synco://#only-fragment",
            "synco://?pin=1234",
            "synco://user@192.168.1.1:49152",
            "synco://192.168.1.1/path",
            "synco://192.168.1.1:0",
            "synco://192.168.1.1:65536",
            "synco://192.168.1.1:abc",
            "synco://192.168.1.1:",
            "synco://999.0.0.1:49152",
            "synco://1.2.3:49152",
            "synco://-bad.host:49152",
            "synco://[fe80::1:49152",
            "synco://fe80::1]:49152",
            "synco://[2001::db8::1]:49152",
            "synco://[::1::]:49152",
            "synco://[1:::2]:49152",
            "synco://[::]:49152/extra",
            "synco://192.168.1.1:49152?name=%ZZ",
            "synco://192.168.1.1:49152?name=%2",
            "synco://192.168.1.1:49152?name=%FF%FE"
        )
        for (raw in invalid) {
            assertNull(RoomLink.parse(raw), "Expected null for: $raw")
        }
    }

    @Test
    fun encodeRejectsBlankHostAndOutOfRangePort() {
        assertFailsWith<IllegalArgumentException> { RoomLink(host = "   ", port = 49152).encode() }
        assertFailsWith<IllegalArgumentException> { RoomLink(host = "192.168.1.1", port = 0).encode() }
        assertFailsWith<IllegalArgumentException> { RoomLink(host = "192.168.1.1", port = 70000).encode() }
    }

    @Test
    fun plainLinkRoundTripOmitsHotspotParams() {
        val link = RoomLink(host = "192.168.1.42", port = 49152, pin = "1234", name = "Living Room")
        assertFalse(link.hasEphemeralHotspot)
        val encoded = link.encode()
        assertEquals("synco://192.168.1.42:49152?pin=1234&name=Living%20Room", encoded)
        val parsed = RoomLink.parse(encoded)
        assertEquals(link, parsed)
        assertFalse(parsed!!.hasEphemeralHotspot)
    }

    @Test
    fun extendedHotspotLinkRoundTripWithSpecialCharacters() {
        val link = RoomLink(
            host = "192.168.43.1",
            port = 49152,
            pin = "4242",
            name = "Desk Hub",
            ssid = "Synco Net + A&B=50%",
            passphrase = "p@ss word+1&2=3%4",
            security = "WPA2/WPA3+PSK&Test=100%"
        )
        assertTrue(link.hasEphemeralHotspot)
        val encoded = link.encode()
        val parsed = RoomLink.parse(encoded)
        assertEquals(link, parsed)
        assertTrue(parsed!!.hasEphemeralHotspot)
    }

    @Test
    fun parseIgnoresUnknownExtraQueryParams() {
        val parsed = RoomLink.parse(
            "synco://192.168.43.1:49152?pin=99&ssid=MyAP&pw=secret&sec=WPA2&foo=bar&flag"
        )
        assertEquals(
            RoomLink(
                host = "192.168.43.1",
                port = 49152,
                pin = "99",
                ssid = "MyAP",
                passphrase = "secret",
                security = "WPA2"
            ),
            parsed
        )
        assertTrue(parsed!!.hasEphemeralHotspot)
    }
}
