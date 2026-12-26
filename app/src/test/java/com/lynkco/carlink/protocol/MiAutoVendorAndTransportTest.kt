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

    @Test
    fun softApStatePolicyPreventsEnablingCollisionDetectsFailedAndFiltersCarBridge() {
        assertEquals(SoftApStatePolicy.Action.WAIT_DISABLING, SoftApStatePolicy.decideAction(10))
        assertEquals(SoftApStatePolicy.Action.START_FRESH, SoftApStatePolicy.decideAction(11))
        assertEquals(SoftApStatePolicy.Action.WAIT_ENABLING, SoftApStatePolicy.decideAction(12))
        assertEquals(SoftApStatePolicy.Action.REUSE_RUNNING, SoftApStatePolicy.decideAction(13))
        assertEquals(SoftApStatePolicy.Action.RECOVER_FROM_FAILED, SoftApStatePolicy.decideAction(14))
        assertEquals(SoftApStatePolicy.Action.START_FRESH, SoftApStatePolicy.decideAction(-1))

        // Cached transportReady must be invalidated on FAILED(14), DISABLED(11), DISABLING(10), ENABLING(12)
        assertFalse(SoftApStatePolicy.isCachedSystemSoftApValid(14, "192.168.5.1"))
        assertFalse(SoftApStatePolicy.isCachedSystemSoftApValid(11, "192.168.5.1"))
        assertFalse(SoftApStatePolicy.isCachedSystemSoftApValid(10, null))
        assertFalse(SoftApStatePolicy.isCachedSystemSoftApValid(12, null))
        assertTrue(SoftApStatePolicy.isCachedSystemSoftApValid(13, "192.168.5.1"))
        assertTrue(SoftApStatePolicy.isCachedSystemSoftApValid(13, null))
        assertFalse(SoftApStatePolicy.isCachedSystemSoftApValid(13, "198.18.50.1"))
        assertTrue(SoftApStatePolicy.isCachedSystemSoftApValid(-1, null))

        // 198.18.50.1 (Lynk&Co br0) and 169.254.x.x are rejected as SoftAP IPv4
        assertFalse(SoftApStatePolicy.isPlausibleSoftApIpv4("198.18.50.1"))
        assertFalse(SoftApStatePolicy.isPlausibleSoftApIpv4("169.254.1.2"))
        assertFalse(SoftApStatePolicy.isPlausibleSoftApIpv4(""))
        assertTrue(SoftApStatePolicy.isPlausibleSoftApIpv4("192.168.5.1"))
        assertTrue(SoftApStatePolicy.isPlausibleSoftApIpv4("192.168.43.1"))

        // SoftApNetworkPolicy must exclude br0 (198.18.50.1) while keeping wlan0/ap0/ap_br_0
        val carBridgeOnly = listOf(
            ApInterfaceCandidate("br0", isLoopback = false, isUp = true, siteLocalIpv4 = "198.18.50.1"),
            ApInterfaceCandidate("eth0", isLoopback = false, isUp = true, siteLocalIpv4 = "10.0.2.15"),
        )
        assertNull(SoftApNetworkPolicy.pickApInterface(carBridgeOnly, stationIpv4 = null))

        val withApBridge = listOf(
            ApInterfaceCandidate("br0", isLoopback = false, isUp = true, siteLocalIpv4 = "198.18.50.1"),
            ApInterfaceCandidate("ap_br_0", isLoopback = false, isUp = true, siteLocalIpv4 = "192.168.5.1"),
        )
        assertEquals("ap_br_0", SoftApNetworkPolicy.pickApInterface(withApBridge, stationIpv4 = null)?.name)

        // Cooldown prevents infinite Wi-Fi toggle loops
        assertTrue(SoftApStatePolicy.canAttemptFailedRecovery(lastRecoveryElapsedMs = 0L, nowElapsedMs = 5_000L))
        assertFalse(SoftApStatePolicy.canAttemptFailedRecovery(lastRecoveryElapsedMs = 5_000L, nowElapsedMs = 20_000L))
        assertTrue(SoftApStatePolicy.canAttemptFailedRecovery(lastRecoveryElapsedMs = 5_000L, nowElapsedMs = 35_000L))
    }

    @Test
    fun oppoCarPlusProtocolCompatMatchesOcar1732Decompilation() {
        // Real ClientInfo JSON format from com.oplus.ocar.v17.32.4 BluetoothLeService.h():
        // no pinCodeOrAuthentication field, manufactures="OPPO", channel >= 36, type=1002 or 1001.
        val oppoJson =
            """{"id":"ab12cd","model":"PKB110","name":"ConTest_a1b","band":1,"mac":"02:11:22:33:44:55","type":1002,"manufactures":"OPPO","channel":36,"direct":true}"""
        val info = VendorCompatPolicy.parseBleClientInfo(oppoJson)
        assertEquals(PhoneVendor.OPPO, info.vendor)
        assertEquals("OPPO", info.manufacturer)
        assertEquals(1002, info.expectConnectType)
        assertEquals(36, info.channel)
        assertFalse(info.isReconnectZeroPin)
        assertFalse(VendorCompatPolicy.useTcpRtp(info.vendor))
        assertEquals(4_000L, VendorCompatPolicy.audioFocusLossIgnoreMs(info.vendor))

        // OPPO Car+ uses SECRTSP=7237 (ChannelType.SECRTSP) and renders desktop on ch=7236 (no vivo swap)
        assertEquals(7237, VendorCompatPolicy.defaultSecondaryRtspPort(PhoneVendor.OPPO))
        assertEquals(7246, VendorCompatPolicy.defaultSecondaryRtspPort(PhoneVendor.VIVO))
        assertFalse(VendorCompatPolicy.usesVivoSecondaryLauncherSwap(PhoneVendor.OPPO))
        assertTrue(VendorCompatPolicy.usesVivoSecondaryLauncherSwap(PhoneVendor.VIVO))

        // Non-zero freq fallback prevents OPPO WifiP2pService from forcing groupOwnerBand=2 (5GHz) on 2.4GHz
        assertEquals(5745, VendorCompatPolicy.resolveReportedFrequencyMhz(0, PhoneVendor.OPPO, preferredChannel = 149, phoneBand = 1))
        assertEquals(2437, VendorCompatPolicy.resolveReportedFrequencyMhz(0, PhoneVendor.OPPO, preferredChannel = 6, phoneBand = 0))
    }

    @Test
    fun softApDhcpFailoverPolicyHandlesSilentXiaomiStallAndProtectsOtherVendors() {
        // Xiaomi HyperOS 4 silent SoftAP DHCP stall (8.7s timeout without dnsmasq exhaustion):
        // triggers immediate P2P failover on 1st 11s stall in SOFTAP_AND_P2P
        assertEquals(
            SoftApDhcpFailoverPolicy.StallAction.SWITCH_TO_P2P,
            SoftApDhcpFailoverPolicy.decideOnStall(WirelessMode.SOFTAP_AND_P2P, PhoneVendor.XIAOMI, consecutiveSoftApStalls = 1),
        )
        // In SOFTAP_ONLY, never silently violate user mode; advise switching instead
        assertEquals(
            SoftApDhcpFailoverPolicy.StallAction.ADVISE_SWITCH_MODE,
            SoftApDhcpFailoverPolicy.decideOnStall(WirelessMode.SOFTAP_ONLY, PhoneVendor.XIAOMI, consecutiveSoftApStalls = 1),
        )
        // Non-Xiaomi (vivo/OPPO) requires 2 consecutive stalls to avoid false failover on slow user prompts
        assertEquals(
            SoftApDhcpFailoverPolicy.StallAction.NONE,
            SoftApDhcpFailoverPolicy.decideOnStall(WirelessMode.SOFTAP_AND_P2P, PhoneVendor.VIVO, consecutiveSoftApStalls = 1),
        )
        assertEquals(
            SoftApDhcpFailoverPolicy.StallAction.SWITCH_TO_P2P,
            SoftApDhcpFailoverPolicy.decideOnStall(WirelessMode.SOFTAP_AND_P2P, PhoneVendor.VIVO, consecutiveSoftApStalls = 2),
        )
        assertEquals(
            SoftApDhcpFailoverPolicy.StallAction.ADVISE_SWITCH_MODE,
            SoftApDhcpFailoverPolicy.decideOnStall(WirelessMode.SOFTAP_ONLY, PhoneVendor.OPPO, consecutiveSoftApStalls = 2),
        )
        assertEquals(
            SoftApDhcpFailoverPolicy.StallAction.NONE,
            SoftApDhcpFailoverPolicy.decideOnStall(WirelessMode.P2P_ONLY, PhoneVendor.XIAOMI, consecutiveSoftApStalls = 3),
        )
        assertEquals(
            SoftApDhcpFailoverPolicy.StallAction.NONE,
            SoftApDhcpFailoverPolicy.decideOnStall(WirelessMode.SOFTAP_AND_P2P, PhoneVendor.XIAOMI, consecutiveSoftApStalls = 0),
        )
    }

    @Test
    fun hostapdRfHealthPolicyDetects820aZombieRfAndEnforcesBudget() {
        // Real 820A dead-RF logcat snippet from carlink_diag_20261226_083620.zip
        val deadRfLog = """
            12-26 08:36:12.978 15288 15288 W hostapd : ****chnaim stats : chanspec=0xd095 txop=1 bgnoise=0 ****
            12-26 08:36:13.299 15288 15288 W hostapd : ****chnaim stats : chanspec=0xd095 txop=0 bgnoise=0 ****
            12-26 08:36:13.600 15288 15288 W hostapd : ****chnaim stats : chanspec=0xd095 txop=0 bgnoise=0 ****
        """.trimIndent()
        assertEquals(HostapdRfHealthPolicy.RfHealth.DEAD_RF, HostapdRfHealthPolicy.evaluateLogcat(deadRfLog))

        // Real 820A healthy-RF logcat snippet from carlink_diag_20261226_084144.zip
        val healthyLog = """
            12-26 08:41:23.111 16226 16226 W hostapd : ****chnaim stats : chanspec=0xd095 txop=100 bgnoise=-80 ****
            12-26 08:41:25.118 16226 16226 W hostapd : ****chnaim stats : chanspec=0xd095 txop=99 bgnoise=-80 ****
        """.trimIndent()
        assertEquals(HostapdRfHealthPolicy.RfHealth.HEALTHY, HostapdRfHealthPolicy.evaluateLogcat(healthyLog))

        // Transition from dead RF -> healthy RF after hotspot cycle must report HEALTHY
        val recoveredLog = deadRfLog + "\n" + healthyLog
        assertEquals(HostapdRfHealthPolicy.RfHealth.HEALTHY, HostapdRfHealthPolicy.evaluateLogcat(recoveredLog))

        // Single sample or empty logcat (e.g. emulator / non-820A) must return UNKNOWN (no false trigger)
        assertEquals(HostapdRfHealthPolicy.RfHealth.UNKNOWN, HostapdRfHealthPolicy.evaluateLogcat(""))
        assertEquals(
            HostapdRfHealthPolicy.RfHealth.UNKNOWN,
            HostapdRfHealthPolicy.evaluateLogcat("12-26 08:36:12.978 15288 15288 W hostapd : ****chnaim stats : chanspec=0xd095 txop=0 bgnoise=0 ****"),
        )

        // Negative bgnoise even with low txop indicates live RF (e.g. busy channel), NOT dead RF
        val busyLiveRfLog = """
            1798245372.978 16226 16226 W hostapd : ****chnaim stats : chanspec=0xd095 txop=0 bgnoise=-85 ****
            1798245374.978 16226 16226 W hostapd : ****chnaim stats : chanspec=0xd095 txop=0 bgnoise=-85 ****
        """.trimIndent()
        assertEquals(HostapdRfHealthPolicy.RfHealth.HEALTHY, HostapdRfHealthPolicy.evaluateLogcat(busyLiveRfLog))

        // Stale logcat ring-buffer lines from BEFORE SoftAP restart (or old dead PID) must be ignored
        val epochDeadLog = """
            1798245372.978 15288 15288 W hostapd : ****chnaim stats : chanspec=0xd095 txop=0 bgnoise=0 ****
            1798245373.299 15288 15288 W hostapd : ****chnaim stats : chanspec=0xd095 txop=1 bgnoise=0 ****
        """.trimIndent()
        val snap = HostapdRfHealthPolicy.evaluateLogcatSnapshot(epochDeadLog, minEpochSec = 1798245370.0)
        assertEquals(HostapdRfHealthPolicy.RfHealth.DEAD_RF, snap.health)
        assertEquals(15288, snap.latestPid)
        // Filtered by newer SoftAP start timestamp -> UNKNOWN (no false restart!)
        assertEquals(
            HostapdRfHealthPolicy.RfHealth.UNKNOWN,
            HostapdRfHealthPolicy.evaluateLogcat(epochDeadLog, minEpochSec = 1798245375.0),
        )
        // Filtered by excluded old dead PID -> UNKNOWN (no false restart!)
        assertEquals(
            HostapdRfHealthPolicy.RfHealth.UNKNOWN,
            HostapdRfHealthPolicy.evaluateLogcat(epochDeadLog, minEpochSec = 0.0, excludePid = 15288),
        )

        // Cooldown and max-cycle budget guard
        assertTrue(HostapdRfHealthPolicy.canAttemptDeadRfCycle(lastCycleElapsedMs = 0L, nowElapsedMs = 5_000L, consecutiveCycles = 0))
        assertFalse(HostapdRfHealthPolicy.canAttemptDeadRfCycle(lastCycleElapsedMs = 5_000L, nowElapsedMs = 15_000L, consecutiveCycles = 1))
        assertTrue(HostapdRfHealthPolicy.canAttemptDeadRfCycle(lastCycleElapsedMs = 5_000L, nowElapsedMs = 26_000L, consecutiveCycles = 1))
        assertFalse(HostapdRfHealthPolicy.canAttemptDeadRfCycle(lastCycleElapsedMs = 5_000L, nowElapsedMs = 60_000L, consecutiveCycles = 2))
    }

    @Test
    fun softApDhcpResetPolicyResetsFirstThenFallsBackToP2pOrAdvises() {
        // Default enabled: 1st exhaustion resets SoftAP DHCP in BOTH SOFTAP_AND_P2P and SOFTAP_ONLY
        assertEquals(
            SoftApDhcpResetPolicy.ExhaustionAction.RESET_SOFTAP_DHCP,
            SoftApDhcpResetPolicy.decideOnExhaustion(
                autoResetEnabled = true,
                wirelessMode = WirelessMode.SOFTAP_AND_P2P,
                consecutiveResets = 0,
                lastResetElapsedMs = 0L,
                nowElapsedMs = 5_000L,
            ),
        )
        assertEquals(
            SoftApDhcpResetPolicy.ExhaustionAction.RESET_SOFTAP_DHCP,
            SoftApDhcpResetPolicy.decideOnExhaustion(
                autoResetEnabled = true,
                wirelessMode = WirelessMode.SOFTAP_ONLY,
                consecutiveResets = 0,
                lastResetElapsedMs = 0L,
                nowElapsedMs = 5_000L,
            ),
        )
        // After 1 auto-reset without success -> fall back to P2P in SOFTAP_AND_P2P, advise in SOFTAP_ONLY
        assertEquals(
            SoftApDhcpResetPolicy.ExhaustionAction.SWITCH_TO_P2P,
            SoftApDhcpResetPolicy.decideOnExhaustion(
                autoResetEnabled = true,
                wirelessMode = WirelessMode.SOFTAP_AND_P2P,
                consecutiveResets = 1,
                lastResetElapsedMs = 5_000L,
                nowElapsedMs = 30_000L,
            ),
        )
        assertEquals(
            SoftApDhcpResetPolicy.ExhaustionAction.ADVISE_MANUAL_RESET,
            SoftApDhcpResetPolicy.decideOnExhaustion(
                autoResetEnabled = true,
                wirelessMode = WirelessMode.SOFTAP_ONLY,
                consecutiveResets = 1,
                lastResetElapsedMs = 5_000L,
                nowElapsedMs = 30_000L,
            ),
        )
        // Cooldown active (even with consecutiveResets = 0) -> do not loop SoftAP resets
        assertEquals(
            SoftApDhcpResetPolicy.ExhaustionAction.SWITCH_TO_P2P,
            SoftApDhcpResetPolicy.decideOnExhaustion(
                autoResetEnabled = true,
                wirelessMode = WirelessMode.SOFTAP_AND_P2P,
                consecutiveResets = 0,
                lastResetElapsedMs = 10_000L,
                nowElapsedMs = 20_000L,
            ),
        )
        assertEquals(
            SoftApDhcpResetPolicy.ExhaustionAction.ADVISE_MANUAL_RESET,
            SoftApDhcpResetPolicy.decideOnExhaustion(
                autoResetEnabled = true,
                wirelessMode = WirelessMode.SOFTAP_ONLY,
                consecutiveResets = 0,
                lastResetElapsedMs = 10_000L,
                nowElapsedMs = 20_000L,
            ),
        )
        // Disabled by user -> skip SoftAP reset and go straight to P2P / advise
        assertEquals(
            SoftApDhcpResetPolicy.ExhaustionAction.SWITCH_TO_P2P,
            SoftApDhcpResetPolicy.decideOnExhaustion(
                autoResetEnabled = false,
                wirelessMode = WirelessMode.SOFTAP_AND_P2P,
                consecutiveResets = 0,
                lastResetElapsedMs = 0L,
                nowElapsedMs = 5_000L,
            ),
        )
        assertEquals(
            SoftApDhcpResetPolicy.ExhaustionAction.ADVISE_MANUAL_RESET,
            SoftApDhcpResetPolicy.decideOnExhaustion(
                autoResetEnabled = false,
                wirelessMode = WirelessMode.SOFTAP_ONLY,
                consecutiveResets = 0,
                lastResetElapsedMs = 0L,
                nowElapsedMs = 5_000L,
            ),
        )
    }

    @Test
    fun bleWrapV1ServerInfoIncludesExpectDisconnectFalseForOppoCarPlus1734() {
        val carId = BleBootstrapCrypto.formatCarIdLowerHex(byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0x11, 0x22, 0x33))
        val phoneId = "oppo_phone_1734"
        val pin = "654321"
        val na = ByteArray(32) { (it + 1).toByte() }
        val nb = ByteArray(32) { (it + 33).toByte() }
        val iv = ByteArray(12) { (it + 7).toByte() }
        val clientPlain = """{"id":"$phoneId","model":"OnePlus 13","name":"OnePlus 13","band":1,"mac":"02:00:00:00:00:00","type":1002,"manufactures":"OPPO","channel":36}"""
        val wrappedClient = BleBootstrapCrypto.encryptClientInfoForTest(
            plainClientInfoJson = clientPlain,
            carIdLowerHex = carId,
            phoneId = phoneId,
            mode = BleBootstrapCrypto.MODE_PIN,
            rawIkm = pin.toByteArray(Charsets.UTF_8),
            na = na,
            iv = iv,
        )
        assertTrue(BleBootstrapCrypto.isEncryptedEnvelope(wrappedClient))
        val dec = BleBootstrapCrypto.decryptClientInfo(wrappedClient, carId, pin, null)
        assertTrue(dec is BleBootstrapCrypto.DecryptResult.Success)
        val success = dec as BleBootstrapCrypto.DecryptResult.Success
        assertEquals(clientPlain, success.plainJson)

        val serverPlain = """{"name":"LynkcoCarLink","ssid":"Lynkco-5G","psk":"12345678","mac":"aa:bb:cc:11:22:33","freq":5745,"port":"57209","type":1002}"""
        val wrappedServer = BleBootstrapCrypto.encryptServerInfo(
            plainServerInfoJson = serverPlain,
            carIdLowerHex = carId,
            session = success.session,
            nbOverride = nb,
            ivOverride = iv,
        )
        // OPPO Car+ v17.34.1 ConnectInfoUtil.java:149 unboxes Boolean expectDisconnect without null-check!
        assertTrue(wrappedServer.contains("\"expectDisconnect\":false"))
        val roundTrip = BleBootstrapCrypto.decryptServerInfoForTest(
            envelopeJson = wrappedServer,
            carIdLowerHex = carId,
            expectedMode = BleBootstrapCrypto.MODE_PIN,
            expectedNa = na,
            rawIkm = pin.toByteArray(Charsets.UTF_8),
        )
        assertEquals(serverPlain, roundTrip)

        // Error envelopes (1001 NEED_PIN / 1002 PIN_MISMATCH) must also carry expectDisconnect:false
        // for OPPO Car+ v17.34.1 ConnectInfoUtil.java:199!
        val errNeedPin = BleBootstrapCrypto.buildErrorEnvelope(1001, BleBootstrapCrypto.ERR_MSG_NEED_PIN)
        assertTrue(errNeedPin.contains("\"expectDisconnect\":false"))
        assertTrue(errNeedPin.contains("\"code\":1001"))

        // OPPO Car+ v17.34+ AP validation (SSID 9..32B, freq 5150..5925 MHz)
        assertNull(VendorCompatPolicy.validateOppoCarPlusApInfo("DIRECT-ICCOA-LynkCo", 5745))
        assertNotNull(VendorCompatPolicy.validateOppoCarPlusApInfo("short", 5745))
        assertNotNull(VendorCompatPolicy.validateOppoCarPlusApInfo("DIRECT-ICCOA-LynkCo", 2437))
    }

    @Test
    fun clusterCruisePolicyCoversNaviOnlyOnConnectAndOnDriving() {
        // NAVI_ONLY never opens on cruise and auto-closes when nav ends
        assertFalse(
            com.lynkco.carlink.cluster.ClusterCruisePolicy.shouldAutoOpenForCruise(
                trigger = com.lynkco.carlink.config.ClusterAutoTrigger.NAVI_ONLY,
                clusterEnabled = true,
                autoRoute = true,
                isDualStream = true,
                isVideoMapMode = true,
                sessionConnected = true,
                speedKmh = 60f,
            ),
        )
        assertTrue(
            com.lynkco.carlink.cluster.ClusterCruisePolicy.shouldAutoCloseOnNaviEnd(
                com.lynkco.carlink.config.ClusterAutoTrigger.NAVI_ONLY,
                isVideoMapMode = true,
            ),
        )

        // ON_CONNECT opens immediately at 0 km/h in dual-stream VIDEO_MAP, stays open after nav ends
        assertTrue(
            com.lynkco.carlink.cluster.ClusterCruisePolicy.shouldAutoOpenForCruise(
                trigger = com.lynkco.carlink.config.ClusterAutoTrigger.ON_CONNECT,
                clusterEnabled = true,
                autoRoute = true,
                isDualStream = true,
                isVideoMapMode = true,
                sessionConnected = true,
                speedKmh = 0f,
            ),
        )
        assertFalse(
            com.lynkco.carlink.cluster.ClusterCruisePolicy.shouldAutoCloseOnNaviEnd(
                com.lynkco.carlink.config.ClusterAutoTrigger.ON_CONNECT,
                isVideoMapMode = true,
            ),
        )
        // Never opens in TBT NAVI_CARD mode or 1.x single-stream
        assertFalse(
            com.lynkco.carlink.cluster.ClusterCruisePolicy.shouldAutoOpenForCruise(
                trigger = com.lynkco.carlink.config.ClusterAutoTrigger.ON_CONNECT,
                clusterEnabled = true,
                autoRoute = true,
                isDualStream = true,
                isVideoMapMode = false,
                sessionConnected = true,
                speedKmh = 60f,
            ),
        )

        // ON_DRIVING requires speedKmh >= 1.0f
        assertFalse(
            com.lynkco.carlink.cluster.ClusterCruisePolicy.shouldAutoOpenForCruise(
                trigger = com.lynkco.carlink.config.ClusterAutoTrigger.ON_DRIVING,
                clusterEnabled = true,
                autoRoute = true,
                isDualStream = true,
                isVideoMapMode = true,
                sessionConnected = true,
                speedKmh = 0.4f,
            ),
        )
        assertTrue(
            com.lynkco.carlink.cluster.ClusterCruisePolicy.shouldAutoOpenForCruise(
                trigger = com.lynkco.carlink.config.ClusterAutoTrigger.ON_DRIVING,
                clusterEnabled = true,
                autoRoute = true,
                isDualStream = true,
                isVideoMapMode = true,
                sessionConnected = true,
                speedKmh = 5.0f,
            ),
        )
        assertFalse(
            com.lynkco.carlink.cluster.ClusterCruisePolicy.shouldAutoCloseOnNaviEnd(
                com.lynkco.carlink.config.ClusterAutoTrigger.ON_DRIVING,
                isVideoMapMode = true,
            ),
        )
        // Explicit user dismiss suppresses cruise auto-open even when driving or ON_CONNECT
        assertFalse(
            com.lynkco.carlink.cluster.ClusterCruisePolicy.shouldAutoOpenForCruise(
                trigger = com.lynkco.carlink.config.ClusterAutoTrigger.ON_DRIVING,
                clusterEnabled = true,
                autoRoute = true,
                isDualStream = true,
                isVideoMapMode = true,
                sessionConnected = true,
                speedKmh = 60f,
                suppressedByUser = true,
            ),
        )
        assertFalse(
            com.lynkco.carlink.cluster.ClusterCruisePolicy.shouldAutoOpenForCruise(
                trigger = com.lynkco.carlink.config.ClusterAutoTrigger.ON_CONNECT,
                clusterEnabled = true,
                autoRoute = true,
                isDualStream = true,
                isVideoMapMode = true,
                sessionConnected = true,
                speedKmh = 0f,
                suppressedByUser = true,
            ),
        )
        // Effective desktop mode falls back Scheme 4 -> Scheme 2 on vivo, preserves Scheme 4 on OPPO
        assertEquals(
            com.lynkco.carlink.config.VivoDesktopMode.CAR_LAUNCHER_NAVI_CARD,
            IccoaSessionServer.resolveEffectiveDesktopMode(
                sessionCompat1x = false,
                preferred = com.lynkco.carlink.config.VivoDesktopMode.CAR_LAUNCHER_CLUSTER_MAP,
                useVivoSecondaryLauncherSwap = true,
            ),
        )
        assertEquals(
            com.lynkco.carlink.config.VivoDesktopMode.CAR_LAUNCHER_CLUSTER_MAP,
            IccoaSessionServer.resolveEffectiveDesktopMode(
                sessionCompat1x = false,
                preferred = com.lynkco.carlink.config.VivoDesktopMode.CAR_LAUNCHER_CLUSTER_MAP,
                useVivoSecondaryLauncherSwap = false,
            ),
        )
    }
}
