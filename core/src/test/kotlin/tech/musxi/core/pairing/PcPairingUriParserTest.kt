package tech.musxi.core.pairing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.musxi.core.account.Platform

class PcPairingUriParserTest {
    private val validKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
    private val validSid = "0123456789abcdef0123456789abcdef"

    @Test
    fun `isPrivateLanIpv4 accepts RFC1918 and rejects loopback or public`() {
        assertTrue(PcPairingUriParser.isPrivateLanIpv4("192.168.31.10"))
        assertTrue(PcPairingUriParser.isPrivateLanIpv4("10.0.0.1"))
        assertTrue(PcPairingUriParser.isPrivateLanIpv4("172.16.5.2"))
        assertTrue(PcPairingUriParser.isPrivateLanIpv4("172.31.255.254"))
        assertFalse(PcPairingUriParser.isPrivateLanIpv4("172.32.0.1"))
        assertFalse(PcPairingUriParser.isPrivateLanIpv4("127.0.0.1"))
        assertFalse(PcPairingUriParser.isPrivateLanIpv4("8.8.8.8"))
        assertFalse(PcPairingUriParser.isPrivateLanIpv4("192.168.1"))
    }

    @Test
    fun `parses valid multi and single pairing URIs`() {
        val multi = PcPairingUriParser.parse(
            "musxi://pair/v1?h=192.168.1.20,10.0.0.5&p=52345&s=$validSid&k=$validKey&c=4829&n=Office+PC&m=multi&pl=netease,kugou"
        )
        assertEquals(listOf("192.168.1.20", "10.0.0.5"), multi.hosts)
        assertEquals(52345, multi.port)
        assertEquals("4829", multi.code)
        assertEquals("Office PC", multi.computerName)
        assertEquals(PcPairingMode.MULTI, multi.mode)
        assertEquals(listOf(Platform.NETEASE, Platform.KUGOU), multi.platforms)

        val single = PcPairingUriParser.parse(
            "musxi://pair/v1?h=192.168.1.20&p=8080&s=$validSid&k=$validKey&c=0007&n=&m=single&pl=kugou"
        )
        assertEquals(PcPairingMode.SINGLE, single.mode)
        assertEquals(listOf(Platform.KUGOU), single.platforms)
        assertEquals("Musxi PC", single.computerName)
    }

    @Test
    fun `rejects non-lan host, bad port, bad scheme, or invalid platform list`() {
        assertThrows(PcPairingParseException::class.java) {
            PcPairingUriParser.parse("https://pair/v1?h=192.168.1.20&p=8080&s=$validSid&k=$validKey&c=1234&n=PC&m=multi&pl=netease")
        }
        assertThrows(PcPairingParseException::class.java) {
            PcPairingUriParser.parse("musxi://pair/v1?h=8.8.8.8&p=8080&s=$validSid&k=$validKey&c=1234&n=PC&m=multi&pl=netease")
        }
        assertThrows(PcPairingParseException::class.java) {
            PcPairingUriParser.parse("musxi://pair/v1?h=127.0.0.1&p=8080&s=$validSid&k=$validKey&c=1234&n=PC&m=multi&pl=netease")
        }
        assertThrows(PcPairingParseException::class.java) {
            PcPairingUriParser.parse("musxi://pair/v1?h=192.168.1.20&p=80&s=$validSid&k=$validKey&c=1234&n=PC&m=multi&pl=netease")
        }
        assertThrows(PcPairingParseException::class.java) {
            PcPairingUriParser.parse("musxi://pair/v1?h=192.168.1.20&p=8080&s=$validSid&k=$validKey&c=1234&n=PC&m=single&pl=netease,kugou")
        }
        assertThrows(PcPairingParseException::class.java) {
            PcPairingUriParser.parse("musxi://pair/v1?h=192.168.1.20&p=8080&s=$validSid&k=$validKey&c=1234&n=PC&m=multi&pl=spotify")
        }
    }
}
