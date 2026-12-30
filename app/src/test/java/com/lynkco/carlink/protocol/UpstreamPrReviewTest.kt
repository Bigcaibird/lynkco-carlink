package com.lynkco.carlink.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpstreamPrReviewTest {

    @Test
    fun pr1HevcFormatLineDetectionAndResetToAvc() {
        assertEquals("wfd2_video_formats: none", WfdStreamSink.buildWfd2VideoFormatsLine(60, hevcSupported = false))
        val line60 = WfdStreamSink.buildWfd2VideoFormatsLine(60, hevcSupported = true)
        assertTrue(line60.startsWith("wfd2_video_formats: 07 00 01 01 04 000001A0 "))
        val line30 = WfdStreamSink.buildWfd2VideoFormatsLine(30, hevcSupported = true)
        assertTrue(line30.startsWith("wfd2_video_formats: 07 00 01 01 04 000000A0 "))

        val sink = WfdStreamSink(channelId = 1, rtspPort = 7236, rtpPort = 15550, onLog = {}, onStreamState = {})
        // HEVC VPS (nalType=32 -> b0=0x40, b1=0x01) + SPS (33 -> 0x42, 0x01) + PPS (34 -> 0x44, 0x01) + IDR_W_RADL (19 -> 0x26, 0x01)
        val hevcIdr = byteArrayOf(
            0x00, 0x00, 0x00, 0x01, 0x40, 0x01, 0x0C, 0x01,
            0x00, 0x00, 0x00, 0x01, 0x42, 0x01, 0x01, 0x01,
            0x00, 0x00, 0x00, 0x01, 0x44, 0x01, 0xC1.toByte(), 0x73,
            0x00, 0x00, 0x00, 0x01, 0x26, 0x01, 0xAF.toByte(), 0x00,
        )
        val hevcSummary = sink.parseNalSummary(hevcIdr)
        assertTrue(hevcSummary.isHevc)
        assertTrue(hevcSummary.hasSps)
        assertTrue(hevcSummary.hasPps)
        assertTrue(hevcSummary.hasIdr)
        assertNotNull(hevcSummary.spsPpsBytes)
        // Dispatch switches sink to HEVC and accepts IDR
        assertTrue(sink.dispatchReadyVideoFrame(hevcIdr))

        // After resetSession(), sink must reset codec mode back to AVC so H.264 P-frames are parsed as AVC
        sink.resetSession()
        val avcP = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x41, 0x9A.toByte(), 0x11, 0x22)
        val avcSummary = sink.parseNalSummary(avcP)
        assertFalse(avcSummary.isHevc)
        assertTrue(avcSummary.hasSlice)
        assertFalse(avcSummary.hasIdr)
    }

    @Test
    fun pr3AudioProtoCodecsMatchUcarProto() {
        // NotifyMicrophoneState uses ucar.proto ChannelMask/EncodingFormat defaults (1=MONO, 2=PCM_16BIT)
        val micRaw = ProtoWire.Writer().apply {
            writeBoolForce(1, true)
            writeInt32(2, 16000)
        }.toByteArray()
        val mic = IccoaProto.decodeNotifyMicrophoneState(micRaw)
        assertTrue(mic.active)
        assertEquals(16000, mic.sampleRate)
        assertEquals(IccoaProto.ChannelMask.MONO, mic.channelMask)
        assertEquals(IccoaProto.EncodingFormat.PCM_16BIT, mic.encodingFormat)

        // encodeAwakenVoiceAssistant normalizes Android AudioFormat.CHANNEL_IN_MONO (16) -> proto MONO (1)
        val awakenBytes = IccoaProto.encodeAwakenVoiceAssistant(
            sampleRate = 16000,
            channelMask = 16,
            encodingFormat = 3, // Android ENCODING_PCM_8BIT -> proto PCM_8BIT (1)
            timestampMs = 123456L,
            source = "key",
        )
        val awakenFields = ProtoWire.readFields(awakenBytes).associateBy { it.number }
        assertEquals(16000L, awakenFields[2]?.varint)
        assertEquals(IccoaProto.ChannelMask.MONO.toLong(), awakenFields[3]?.varint)
        assertEquals(IccoaProto.EncodingFormat.PCM_8BIT.toLong(), awakenFields[4]?.varint)
        assertEquals(123456L, awakenFields[5]?.varint)
        assertEquals("key", awakenFields[6]?.bytes?.toString(Charsets.UTF_8))

        // AudioPlayerControl must only emit fields 1..3 defined in ucar.proto (no fabricated field 4)
        val ctrlBytes = IccoaProto.encodeAudioPlayerControl(
            audioType = IccoaAudioPlayer.STREAM_CAST_MUSIC,
            bufferingCount = 300,
            speedAdjustStep = 100,
        )
        val ctrlFields = ProtoWire.readFields(ctrlBytes)
        assertTrue(ctrlFields.none { it.number == 4 })
        assertEquals(IccoaAudioPlayer.STREAM_CAST_MUSIC.toLong(), ctrlFields.first { it.number == 1 }.varint)
        assertEquals(300L, ctrlFields.first { it.number == 2 }.varint)
        assertEquals(100L, ctrlFields.first { it.number == 3 }.varint)

        // CallInfo decoding
        val callRaw = ProtoWire.Writer().apply {
            writeInt32Force(1, IccoaProto.CallState.INCOMING)
            writeString(2, "13800138000")
            writeString(3, "Alice")
            writeBoolForce(4, true)
            writeBoolForce(5, true)
            writeInt32Force(6, 12)
            writeInt32Force(7, 42)
        }.toByteArray()
        val call = IccoaProto.decodeCallInfo(callRaw)
        assertEquals(IccoaProto.CallState.INCOMING, call.callState)
        assertEquals("13800138000", call.number)
        assertEquals("Alice", call.name)
        assertTrue(call.isIpCall)
        assertTrue(call.showFloatingWindow)
        assertEquals(12, call.connectedTimeSec)
        assertEquals(42, call.inCallAppId)
    }

    @Test
    fun pr5OppoWorkModeSelectionPreservesDualStreamConfigForVivo() {
        val fullModes = IccoaProto.WorkModes.LYNKCO_DUAL_STREAM_DEFAULT
        // Vivo 2.0 keeps full capability bitmask in AuthResponse
        assertEquals(
            fullModes,
            IccoaSessionServer.selectAuthWorkMode(
                phoneWorkModes = fullModes,
                carWorkModes = fullModes,
                protocolCompat10 = false,
                vendor = PhoneVendor.VIVO,
            ),
        )
        // OPPO requires a single valid WorkMode bit in AuthResponse
        assertEquals(
            IccoaProto.WorkModes.NORMAL_CAST,
            IccoaSessionServer.selectAuthWorkMode(
                phoneWorkModes = fullModes,
                carWorkModes = fullModes,
                protocolCompat10 = false,
                vendor = PhoneVendor.OPPO,
            ),
        )
        // Explicit override takes precedence
        assertEquals(
            IccoaProto.WorkModes.APP_FULLSCREEN_CAST,
            IccoaSessionServer.selectAuthWorkMode(
                phoneWorkModes = fullModes,
                carWorkModes = fullModes,
                protocolCompat10 = false,
                vendor = PhoneVendor.VIVO,
                overrideWorkMode = IccoaProto.WorkModes.APP_FULLSCREEN_CAST,
            ),
        )
    }

    @Test
    fun pr6SensorsPoiAndNotificationCodecsHandlePackedAndNegativeVarints() {
        val gyro = ProtoWire.readFields(IccoaProto.encodeSensorGyroScope(0.1, -0.2, 0.3, timestampMs = 999L))
        assertEquals(IccoaProto.GyroType.THREE.toLong(), gyro.first { it.number == 1 }.varint)
        assertEquals(999L, gyro.first { it.number == 5 }.varint)

        val battery = ProtoWire.readFields(IccoaProto.encodeSensorBattery(currentPower = 15, maxPower = 100))
        assertEquals(100L, battery.first { it.number == 1 }.varint)
        assertEquals(15L, battery.first { it.number == 2 }.varint)
        assertEquals(1L, battery.first { it.number == 3 }.varint)

        val poi = ProtoWire.readFields(IccoaProto.encodePoiAddress("公司", "杭州市", 30.2741, 120.1551))
        assertEquals("杭州市", poi.first { it.number == 1 }.bytes.toString(Charsets.UTF_8))
        assertEquals("公司", poi.first { it.number == 2 }.bytes.toString(Charsets.UTF_8))
        val detail = ProtoWire.readFields(poi.first { it.number == 3 }.bytes)
        assertEquals(1L, detail.first { it.number == 1 }.varint)

        // AddNotification round-trip
        val notifRaw = ProtoWire.Writer().apply {
            writeInt32Force(1, 1001)
            writeBoolForce(2, false)
            writeString(3, "WeChat")
            writeString(4, "Hello")
            writeInt32Force(5, 7)
            writeString(7, "com.tencent.mm")
        }.toByteArray()
        val notif = IccoaProto.decodeAddNotification(notifRaw)
        assertEquals(1001, notif.id)
        assertEquals("WeChat", notif.title)
        assertEquals("Hello", notif.text)
        assertEquals(7, notif.contentIntentId)
        assertEquals("com.tencent.mm", notif.packageName)

        // DeleteNotification packed repeated int32 including a negative 10-byte two's-complement varint (-1)
        val packedPayload = byteArrayOf(
            // 1001 = 0xE9 0x07
            0xE9.toByte(), 0x07,
            // -1 as 64-bit protobuf varint (10 bytes)
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x01,
            // 42 = 0x2A
            0x2A,
        )
        val deleteRaw = ProtoWire.Writer().apply {
            writeInt32Force(1, 3)
            writeBytes(2, packedPayload)
        }.toByteArray()
        assertEquals(listOf(1001, -1, 42), IccoaProto.decodeDeleteNotification(deleteRaw))

        // Unpacked round-trip
        val encodedDel = IccoaProto.encodeDeleteNotification(listOf(10, 20, 30))
        assertEquals(listOf(10, 20, 30), IccoaProto.decodeDeleteNotification(encodedDel))
    }

    @Test
    fun pr6EnhancedVehicleEnergyMathMatchesLynkco820aCalibration() {
        // Real 820A calibration from enhanced desktop: capacityRaw=55263 (55.263L), fuelRaw=21000 -> 38%
        val pct = com.lynkco.carlink.cluster.VehicleEnergyMath.fuelPercentFromSensor(21000f, 55263f)
        assertEquals(38, pct)
        val capL = com.lynkco.carlink.cluster.VehicleEnergyMath.capacityLiters(55263f)!!
        assertEquals(55.263f, capL, 0.01f)
        assertEquals(210 to 553, com.lynkco.carlink.cluster.VehicleEnergyMath.toUcarOilUnits(pct, capL))

        // Boot placeholder raw=0f must be ignored (never emit fake 0%)
        assertEquals(null, com.lynkco.carlink.cluster.VehicleEnergyMath.fuelPercentFromSensor(0f, 55263f))
        assertEquals(null, com.lynkco.carlink.cluster.VehicleEnergyMath.fuelPercentFromSensor(-1f, 55263f))

        // Unknown capacity falls back to percent/100
        assertEquals(65, com.lynkco.carlink.cluster.VehicleEnergyMath.fuelPercentFromSensor(65f, 0f))
        assertEquals(65 to 100, com.lynkco.carlink.cluster.VehicleEnergyMath.toUcarOilUnits(65, null))

        // EV SOC + battery capacity in Wh -> 0.1kWh units
        assertEquals(82, com.lynkco.carlink.cluster.VehicleEnergyMath.evBatteryPercentFromSensor(82.2f))
        assertEquals(null, com.lynkco.carlink.cluster.VehicleEnergyMath.evBatteryPercentFromSensor(0f))
        val kwh = com.lynkco.carlink.cluster.VehicleEnergyMath.evBatteryCapacityKwh(17800f)!!
        assertEquals(17.8f, kwh, 0.01f)
        assertEquals(146 to 178, com.lynkco.carlink.cluster.VehicleEnergyMath.toUcarBatteryUnits(82, kwh))

        // Gear and hardware day/night events
        assertEquals('D', com.lynkco.carlink.cluster.VehicleEnergyMath.gearCharFromEvent(com.lynkco.carlink.cluster.VehicleEnergyMath.GEAR_DRIVE))
        assertEquals('R', com.lynkco.carlink.cluster.VehicleEnergyMath.gearCharFromEvent(com.lynkco.carlink.cluster.VehicleEnergyMath.GEAR_REVERSE))
        assertEquals('P', com.lynkco.carlink.cluster.VehicleEnergyMath.gearCharFromSignal(4))
        assertEquals(true, com.lynkco.carlink.cluster.VehicleEnergyMath.dayNightFromEvent(com.lynkco.carlink.cluster.VehicleEnergyMath.DAY_NIGHT_MODE_NIGHT))
        assertEquals(false, com.lynkco.carlink.cluster.VehicleEnergyMath.dayNightFromEvent(com.lynkco.carlink.cluster.VehicleEnergyMath.DAY_NIGHT_MODE_DAY))
    }

    @Test
    fun pr6PoiParserHandlesGeoUriAmapLinksAndSwappedChinaLngLat() {
        val geo = PoiDestinationParser.parse("geo:0,0?q=30.2741,120.1551(西湖景区)")
        assertNotNull(geo)
        assertEquals("西湖景区", geo!!.name)
        assertEquals(30.2741, geo.latitude, 1e-4)
        assertEquals(120.1551, geo.longitude, 1e-4)

        val amap = PoiDestinationParser.parse("https://uri.amap.com/marker?position=120.1551,30.2741&name=%E6%9D%AD%E5%B7%9E%E4%B8%9C%E7%AB%99")
        assertNotNull(amap)
        assertEquals("杭州东站", amap!!.name)
        assertEquals(30.2741, amap.latitude, 1e-4)
        assertEquals(120.1551, amap.longitude, 1e-4)

        // Direct AMap "lng,lat" paste gets automatically corrected for China mainland coordinates
        val swapped = PoiDestinationParser.parse("120.1551, 30.2741", explicitName = "公司")
        assertNotNull(swapped)
        assertTrue(swapped!!.swappedLngLat)
        assertEquals("公司", swapped.name)
        assertEquals(30.2741, swapped.latitude, 1e-4)
        assertEquals(120.1551, swapped.longitude, 1e-4)

        // Normal "lat,lng" stays intact
        val normal = PoiDestinationParser.parse("30.2741, 120.1551", explicitName = "家")
        assertNotNull(normal)
        assertFalse(normal!!.swappedLngLat)
        assertEquals(30.2741, normal.latitude, 1e-4)
        assertEquals(120.1551, normal.longitude, 1e-4)

        // Invalid input rejected
        assertEquals(null, PoiDestinationParser.parse("not a coordinate"))
        assertEquals(null, PoiDestinationParser.parse("95.0, 200.0"))
    }

    @Test
    fun pr6UCarConfigAdvertisesNotificationAndRotationCapabilities() {
        val cfg = IccoaProto.encodeGetUCarConfigResponse(
            IccoaProto.CarConfigSpec(
                carBrMac = byteArrayOf(1, 2, 3, 4, 5, 6),
                screenWidth = 1920,
                screenHeight = 1080,
                dpi = 240,
                videoWidth = 1920,
                videoHeight = 1080,
                fps = 60,
                supportP2p = true,
                supportSoftAp = true,
                defaultChannel = 149,
            ),
        )
        val byField = ProtoWire.readFields(cfg).associateBy { it.number }
        assertEquals(1L, byField[19]?.varint)  // isSupportPOINav
        assertEquals(1L, byField[20]?.varint)  // isSupportRotation
        assertEquals(1L, byField[26]?.varint)  // isSupportNotification
        assertEquals(1L, byField[115]?.varint) // isSupportWindowRotation
    }
}
