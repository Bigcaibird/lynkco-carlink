package com.lynkco.carlink.protocol

import com.lynkco.carlink.config.WirelessMode
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiAutoVendorAndTransportTest {

    @Test
    fun vendorDetectionCoversXiaomiOppoVivoAndLegacyOppoQuirk() {
        assertEquals(PhoneVendor.XIAOMI, VendorCompatPolicy.detectVendor("Xiaomi", "Xiaomi 17 Pro"))
        assertEquals(PhoneVendor.XIAOMI, VendorCompatPolicy.detectVendor("Redmi", "K80"))
        assertEquals(PhoneVendor.XIAOMI, VendorCompatPolicy.detectVendor("", "", "POCO F7"))
        assertTrue(VendorCompatPolicy.useTcpRtp(PhoneVendor.XIAOMI))
        assertEquals(1_500L, VendorCompatPolicy.audioFocusLossIgnoreMs(PhoneVendor.XIAOMI))

        assertEquals(PhoneVendor.OPPO, VendorCompatPolicy.detectVendor("", "OPPO Find X8"))
        assertEquals(PhoneVendor.OPPO, VendorCompatPolicy.detectVendor("OnePlus", "OnePlus 13"))
        assertEquals(PhoneVendor.OPPO, VendorCompatPolicy.detectVendor("realme", "GT7"))
        assertFalse(VendorCompatPolicy.useTcpRtp(PhoneVendor.OPPO))
        assertEquals(4_000L, VendorCompatPolicy.audioFocusLossIgnoreMs(PhoneVendor.OPPO))

        assertEquals(PhoneVendor.VIVO, VendorCompatPolicy.detectVendor("vivo", "X200 Pro"))
        assertEquals(PhoneVendor.VIVO, VendorCompatPolicy.detectVendor("iQOO", "iQOO 13"))
        assertFalse(VendorCompatPolicy.useTcpRtp(PhoneVendor.VIVO))
    }

    @Test
    fun parseBleClientInfoExtractsXiaomiAndLegacyOppoFields() {
        val xiaomiJson =
            """{"id":"dcbdec","name":"Xiaomi 17 Pro","model":"Xiaomi 17 Pro","pinCodeOrAuthentication":"090478","band":1,"mac":"ae:14:3d:52:20:9c","type":1002,"manufactures":"Xiaomi","channel":36}"""
        val mi = VendorCompatPolicy.parseBleClientInfo(xiaomiJson)
        assertEquals(PhoneVendor.XIAOMI, mi.vendor)
        assertEquals("dcbdec", mi.phoneId)
        assertEquals("Xiaomi", mi.manufacturer)
        assertEquals(1, mi.band)
        assertEquals(36, mi.channel)
        assertEquals(1002, mi.expectConnectType)
        assertFalse(mi.isReconnectZeroPin)
        assertFalse(mi.requiresDirectIccoaSsidPrefix)

        val legacyOppoJson =
            """{"id":"op1","model":"OPPO Find X6","pinCodeOrAuthentication":"000000","band":1,"type":1001,"channel":36}"""
        val oppo = VendorCompatPolicy.parseBleClientInfo(legacyOppoJson)
        assertEquals(PhoneVendor.OPPO, oppo.vendor)
        assertEquals("oppo", oppo.manufacturer)
        assertEquals(1001, oppo.expectConnectType)
        assertTrue(oppo.isReconnectZeroPin)
        assertTrue(oppo.requiresDirectIccoaSsidPrefix)

        // Escaped Unicode (\u0020), forward slash (\/), and escaped backslash (\\) must unescape cleanly
        val escapedOppoJson =
            """{"id":"op2","model":"OPPO\u0020Find\/X8\\","pinCodeOrAuthentication":"123456","band":1,"type":1002}"""
        val escapedOppo = VendorCompatPolicy.parseBleClientInfo(escapedOppoJson)
        assertEquals("OPPO Find/X8\\", escapedOppo.model)
        assertEquals(PhoneVendor.OPPO, escapedOppo.vendor)
        assertEquals("oppo", escapedOppo.manufacturer)
        assertTrue(escapedOppo.requiresDirectIccoaSsidPrefix)
    }

    @Test
    fun negotiateConnectTypeHonorsPhoneExpectationAndDhcpFailover() {
        assertEquals(
            VendorCompatPolicy.CONNECT_TYPE_P2P,
            VendorCompatPolicy.negotiateConnectType(WirelessMode.SOFTAP_AND_P2P, 1001, currentConnectType = 2),
        )
        assertEquals(
            VendorCompatPolicy.CONNECT_TYPE_SOFTAP,
            VendorCompatPolicy.negotiateConnectType(WirelessMode.SOFTAP_AND_P2P, 1002, currentConnectType = 2),
        )
        assertEquals(
            VendorCompatPolicy.CONNECT_TYPE_P2P,
            VendorCompatPolicy.negotiateConnectType(
                WirelessMode.SOFTAP_AND_P2P,
                expectConnectType = 1002,
                currentConnectType = 1,
                dhcpFailoverActive = true,
            ),
        )
        assertEquals(
            VendorCompatPolicy.CONNECT_TYPE_P2P,
            VendorCompatPolicy.negotiateConnectType(WirelessMode.P2P_ONLY, 1002, currentConnectType = 2),
        )
        assertEquals(
            VendorCompatPolicy.CONNECT_TYPE_SOFTAP,
            VendorCompatPolicy.negotiateConnectType(WirelessMode.SOFTAP_ONLY, 1001, currentConnectType = 1),
        )
    }

    @Test
    fun safeOperatingChannelExcludesCh36AndPrefersUnii3() {
        // Xiaomi/OPPO reporting CH 36 (5180 MHz) must fall back to CH 149 (5745 MHz)
        assertEquals(149, VendorCompatPolicy.selectSafeOperatingChannel(preferredChannel = 149, phoneStaChannel = 36, phoneBand = 1))
        assertEquals(149, VendorCompatPolicy.selectSafeOperatingChannel(preferredChannel = 36, phoneStaChannel = 36, phoneBand = 1))
        // Safe UNII-3 phone STA channel is honored for better coexistence
        assertEquals(157, VendorCompatPolicy.selectSafeOperatingChannel(preferredChannel = 149, phoneStaChannel = 157, phoneBand = 1))
        // Explicit 2.4GHz channel or 2.4GHz-only phone stays on 2.4GHz
        assertEquals(6, VendorCompatPolicy.selectSafeOperatingChannel(preferredChannel = 6, phoneStaChannel = 36, phoneBand = 1))
        assertEquals(6, VendorCompatPolicy.selectSafeOperatingChannel(preferredChannel = 149, phoneStaChannel = 36, phoneBand = 0))
    }

    @Test
    fun reconnectBackoffDoublesUpToCapAndResetsOnNonWireless() {
        assertEquals(1_200L, ReconnectBackoff.nextDelayMs(true, 1))
        assertEquals(2_400L, ReconnectBackoff.nextDelayMs(true, 2))
        assertEquals(4_800L, ReconnectBackoff.nextDelayMs(true, 3))
        assertEquals(8_000L, ReconnectBackoff.nextDelayMs(true, 4))
        assertEquals(8_000L, ReconnectBackoff.nextDelayMs(true, 10))
        assertEquals(1_200L, ReconnectBackoff.nextDelayMs(false, 5))

        assertFalse(ReconnectBackoff.isWirelessBringupFailure("已主动断开连接", renderedAnyFrame = true))
        assertFalse(ReconnectBackoff.isWirelessBringupFailure("手机端主动断开连接", renderedAnyFrame = true))
        assertTrue(ReconnectBackoff.isWirelessBringupFailure("控制通道已断开", renderedAnyFrame = false))
        assertEquals(0, ReconnectBackoff.streakAfterFailure(3, wirelessFailure = false))
        assertEquals(4, ReconnectBackoff.streakAfterFailure(3, wirelessFailure = true))
    }

    @Test
    fun carIdentityPolicyRejectsPlaceholdersAndGeneratesUnicastMac() {
        assertNull(CarIdentityPolicy.parseMac("00:00:00:00:00:00"))
        assertNull(CarIdentityPolicy.parseMac("02:00:00:00:00:00"))
        assertNull(CarIdentityPolicy.parseMac("01:11:22:33:44:55")) // multicast
        assertNull(CarIdentityPolicy.parseMac("not-a-mac"))

        val valid = CarIdentityPolicy.parseMac("28-0F-EB-02-01-82")
        assertNotNull(valid)
        assertArrayEquals(
            byteArrayOf(0x28, 0x0F, 0xEB.toByte(), 0x02, 0x01, 0x82.toByte()),
            valid,
        )

        repeat(20) {
            val generated = CarIdentityPolicy.generateRandomUnicastMac()
            assertEquals(6, generated.size)
            assertFalse(CarIdentityPolicy.isPlaceholderOrInvalid(generated))
            assertEquals(0, generated[0].toInt() and 0x01) // unicast
            assertEquals(0x02, generated[0].toInt() and 0x02) // locally administered
        }
    }

    @Test
    fun p2pInterfaceBssidDecodesRfc4291Eui64AndRejectsOpaqueOrMasked() {
        // MAC 28:0f:eb:02:01:82 -> EUI-64 flips bit 1 (0x28 xor 0x02 = 0x2a), inserts ff:fe
        val eui64 = byteArrayOf(
            0xFE.toByte(), 0x80.toByte(), 0, 0, 0, 0, 0, 0,
            0x2A, 0x0F, 0xEB.toByte(), 0xFF.toByte(), 0xFE.toByte(), 0x02, 0x01, 0x82.toByte(),
        )
        assertEquals("28:0f:eb:02:01:82", P2pInterfaceBssid.decode(eui64))

        // Opaque RFC 7217 (no ff:fe) -> rejected
        val opaque = byteArrayOf(
            0xFE.toByte(), 0x80.toByte(), 0, 0, 0, 0, 0, 0,
            0x2A, 0x0F, 0xEB.toByte(), 0x12, 0x34, 0x02, 0x01, 0x82.toByte(),
        )
        assertNull(P2pInterfaceBssid.decode(opaque))

        // Placeholder 02:00:00:00:00:00 encoded as fe80::ff:fe00:0 -> rejected
        val masked = byteArrayOf(
            0xFE.toByte(), 0x80.toByte(), 0, 0, 0, 0, 0, 0,
            0x00, 0x00, 0x00, 0xFF.toByte(), 0xFE.toByte(), 0x00, 0x00, 0x00,
        )
        assertNull(P2pInterfaceBssid.decode(masked))

        // Conflicting EUI-64 addresses on same interface -> null
        val otherEui64 = eui64.copyOf().apply { this[15] = 0x99.toByte() }
        assertNull(P2pInterfaceBssid.fromAddresses(listOf(eui64, otherEui64)))
        assertEquals("28:0f:eb:02:01:82", P2pInterfaceBssid.fromAddresses(listOf(opaque, eui64)))
    }

    @Test
    fun softApBssidAndNetworkPoliciesFilterExcludedAndMaskedInterfaces() {
        assertEquals(
            "02:1a:2b:3c:4d:5e",
            SoftApBssidPolicy.choose(
                staticOverride = "0",
                shellMac = "02:00:00:00:00:00",
                hardwareAddress = "00:00:00:00:00:00",
                ipv6DerivedMac = "02-1A-2B-3C-4D-5E",
            ),
        )

        val candidates = listOf(
            ApInterfaceCandidate("lo", isLoopback = true, isUp = true, siteLocalIpv4 = "127.0.0.1"),
            ApInterfaceCandidate("p2p-wlan0-0", isLoopback = false, isUp = true, siteLocalIpv4 = "192.168.49.1"),
            ApInterfaceCandidate("apcli0", isLoopback = false, isUp = true, siteLocalIpv4 = "192.168.1.20"),
            ApInterfaceCandidate("seth_lte0", isLoopback = false, isUp = true, siteLocalIpv4 = "10.1.2.3"),
            ApInterfaceCandidate("eth0", isLoopback = false, isUp = true, siteLocalIpv4 = "10.0.2.15"),
            ApInterfaceCandidate("rmnet_data0", isLoopback = false, isUp = true, siteLocalIpv4 = "10.9.8.7"),
            ApInterfaceCandidate("rndis0", isLoopback = false, isUp = true, siteLocalIpv4 = "192.168.42.129"),
            ApInterfaceCandidate("wlan0", isLoopback = false, isUp = true, siteLocalIpv4 = "192.168.1.50"),
            ApInterfaceCandidate("swlan0", isLoopback = false, isUp = true, siteLocalIpv4 = "192.168.5.1"),
        )
        val picked = SoftApNetworkPolicy.pickApInterface(candidates, stationIpv4 = "192.168.1.50")
        assertNotNull(picked)
        assertEquals("swlan0", picked!!.name)

        // When only non-Wi-Fi interfaces remain, pickApInterface must return null
        val nonWifiOnly = listOf(
            ApInterfaceCandidate("eth0", isLoopback = false, isUp = true, siteLocalIpv4 = "10.0.2.15"),
            ApInterfaceCandidate("rmnet0", isLoopback = false, isUp = true, siteLocalIpv4 = "10.0.3.4"),
            ApInterfaceCandidate("rndis0", isLoopback = false, isUp = true, siteLocalIpv4 = "192.168.42.1"),
        )
        assertNull(SoftApNetworkPolicy.pickApInterface(nonWifiOnly, stationIpv4 = null))
    }

    @Test
    fun p2pChannelWaitStarvationAndScreenPoliciesWorkAsDesigned() {
        assertFalse(P2pChannelPolicy.isClientUnfriendly(0))
        assertFalse(P2pChannelPolicy.isClientUnfriendly(2462)) // CH 11
        assertTrue(P2pChannelPolicy.isClientUnfriendly(2467))  // CH 12
        assertTrue(P2pChannelPolicy.isClientUnfriendly(2472))  // CH 13
        assertFalse(P2pChannelPolicy.isClientUnfriendly(5745)) // 5GHz CH 149

        assertFalse(P2pCredentialWaitPolicy.ready(ipReady = false, owner = true, fromCurrentInterface = true, maskedBssid = false, elapsedMillis = 5000))
        assertFalse(P2pCredentialWaitPolicy.ready(ipReady = true, owner = true, fromCurrentInterface = false, maskedBssid = true, elapsedMillis = 1000))
        assertTrue(P2pCredentialWaitPolicy.ready(ipReady = true, owner = true, fromCurrentInterface = true, maskedBssid = false, elapsedMillis = 100))
        assertTrue(P2pCredentialWaitPolicy.ready(ipReady = true, owner = true, fromCurrentInterface = false, maskedBssid = true, elapsedMillis = 3000))

        var streak = 0
        streak = VideoStarvationPolicy.nextStreak(streak, reachedHandshake = true, renderedAnyFrame = false)
        assertFalse(VideoStarvationPolicy.shouldAdvise(streak))
        streak = VideoStarvationPolicy.nextStreak(streak, reachedHandshake = true, renderedAnyFrame = false)
        assertFalse(VideoStarvationPolicy.shouldAdvise(streak))
        streak = VideoStarvationPolicy.nextStreak(streak, reachedHandshake = true, renderedAnyFrame = false)
        assertTrue(VideoStarvationPolicy.shouldAdvise(streak))
        streak = VideoStarvationPolicy.nextStreak(streak, reachedHandshake = true, renderedAnyFrame = true)
        assertEquals(0, streak)

        assertFalse(ScreenSizePolicy.needsRenegotiation(1920, 1080, 1920, 1080))
        assertTrue(ScreenSizePolicy.needsRenegotiation(1080, 1920, 1920, 1080))
        assertFalse(ScreenSizePolicy.needsRenegotiation(0, 0, 1920, 1080))
    }
}
