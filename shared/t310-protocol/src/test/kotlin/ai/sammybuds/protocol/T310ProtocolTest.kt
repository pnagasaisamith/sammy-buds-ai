package ai.sammybuds.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Byte vectors marked [CAPTURED] were received from the test unit (063C12, fw 1.1.0.45) on 2026-12-15. */
class T310ProtocolTest {

    @Test fun `set ANC frame matches the bytes the T310 accepted`() {
        assertEquals("AA 0A 00 00 04 04 46 03 00 01 01 08", Frame.build(0x0404, 0x46, T310Command.SetNoise(NoiseMode.ANC).payload).toHex())
        assertEquals("AA 09 00 00 0C 01 41 02 00 01 01", Frame.build(0x010C, 0x41, T310Command.GetNoise.payload).toHex())
    }

    @Test fun `leb128 lengths`() {
        assertEquals("7F", Frame.leb128(127).toHex())
        assertEquals("83 01", Frame.leb128(131).toHex())
        assertEquals("81 02", Frame.leb128(257).toHex())
    }

    @Test fun `parser handles split frames, noise and back-to-back frames`() {
        val a = Frame.build(0x810C, 7, hex("00 01 01 08"))
        val b = Frame.build(0x0204, 0x13, hex("01 02 02 64 03 00"))
        val p = FrameParser()
        assertTrue(p.push(hex("13 37") + a.copyOfRange(0, 5)).isEmpty())
        val out = p.push(a.copyOfRange(5, a.size) + b)
        assertEquals(listOf(Packet(0x810C, 7, hex("00 01 01 08")), Packet(0x0204, 0x13, hex("01 02 02 64 03 00"))), out)
        assertEquals(2, p.droppedNoiseBytes)
    }

    @Test fun `parser survives a bogus start byte`() {
        val p = FrameParser()
        val good = Frame.build(0x8106, 1, hex("00 01 02 64"))
        val out = p.push(hex("AA 01 FF") + good)
        assertEquals(1, out.size)
        assertEquals(0x8106, out[0].cmd)
    }

    @Test fun `long payload uses a two-byte length`() {
        val f = Frame.build(0x8122, 3, ByteArray(200))
        assertEquals("CF 01", f.copyOfRange(1, 3).toHex())
        assertEquals(200, FrameParser().push(f).single().payload.size)
    }

    @Test fun `sliced frames are counted and dropped`() {
        val p = FrameParser()
        assertTrue(p.push(hex("AA 06 01 00 00 01 02 03")).isEmpty())
        assertEquals(1, p.droppedSlices)
    }

    @Test fun `decode captured discovery replies`() {
        assertEquals("063C12", Decode.productId(hex("00 12 3C 06")))                                        // [CAPTURED]
        assertEquals("1.1.0.45", Decode.firmware(hex("00 01 32 2C 32 2C 31 2E 31 2E 30 2E 34 35")))      // [CAPTURED]
        val bat = Decode.battery(hex("00 02 02 64 03 00"))                                                  // [CAPTURED]
        assertEquals(Level(100, false), bat.right)
        assertNull(bat.case, "level 0 = unknown, must not become 0 %")
        assertNull(bat.left)
        assertEquals(mapOf("right" to WearState.IN_EAR, "left" to WearState.IN_CASE), Decode.wear(hex("00 02 02 03 01 00")))
        assertEquals(0x08, Decode.noise(hex("00 01 01 08")))
        assertEquals(3, Decode.eq(hex("00 03")))
        assertEquals(mapOf(1 to 0, 2 to 0, 3 to 0), Decode.dynamicBands(hex("00 03 FB 05 00 01 FB 05 00 02 FB 05 00 03")))
        assertEquals(mapOf(0x05 to false, 0x06 to false, 0x09 to false, 0x11 to true, 0x1A to true, 0x1B to false, 0x1D to true),
            Decode.switches(hex("00 07 05 00 06 00 09 00 11 01 1A 01 1B 00 1D 01")))
        assertEquals("SBC", Decode.codec(hex("00 01")))
        assertEquals(setOf(0, 1, 2, 3, 4, 5, 7, 8, 9, 10, 11, 12, 17, 19, 20, 22, 29, 32, 34, 38, 42, 54),
            Decode.bitmap(hex("00 BF 1F 5A 20 45 04 40 00")))
    }

    @Test fun `decode captured gesture table`() {
        val g = Decode.gestures(hex("00 06 01 01 02 01 01 01 03 06 01 01 04 08 02 01 02 01 02 01 03 06 02 01 04 08"))
        assertEquals(6, g.size)
        assertEquals(Gesture("Left", "Double tap", "Play / pause", 1, 1, 1, 2), g[0])
        assertEquals(Gesture("Right", "Hold", "Noise-control cycle", 8, 2, 1, 4), g[5])
    }

    @Test fun `gesture write echoes the captured table byte for byte`() {
        val raw = hex("06 01 01 02 01 01 01 03 06 01 01 04 08 02 01 02 01 02 01 03 06 02 01 04 08")
        val g = Decode.gestures(byteArrayOf(0) + raw)
        assertEquals(raw.toHex(), T310Command.SetGestures(g).payload.toHex())
        val changed = g.map { if (it.side == 1 && it.act == 3) it.copy(fn = GestureFn.VOL_UP) else it }
        assertEquals("0B", T310Command.SetGestures(changed).payload.toHex().split(" ")[8])
        assertFailsWith<IllegalArgumentException> { T310Command.SetGestures(g.map { it.copy(fn = 0x7F) }) }
    }

    @Test fun `noise levels and hold cycle match realme Link values`() {
        assertEquals("01 01 10", T310Command.SetNoise(NoiseMode.ANC_MEDIUM).payload.toHex())
        assertEquals("01 01 04", T310Command.SetNoise(NoiseMode.ANC_LIGHT).payload.toHex())
        assertEquals("02 01 0A", T310Command.SetHoldCycle(HoldCycle.AWARE_ANC).payload.toHex())
        assertEquals(0x0A, Decode.holdCycle(hex("00 02 01 0A")))
    }

    @Test fun `decode dual list with synthetic addresses`() {
        val d = Decode.dualList(hex("00 02 01 02 03 04 05 06 07 02 00 04 50 68 6F 6E 0A 0B 0C 0D 0E 0F 05 02 01 02 50 43"))
        assertEquals(listOf(DualDevice(true, false, "Phon"), DualDevice(true, true, "PC")), d)
    }

    @Test fun `custom EQ payload and list match the T310 layout`() {
        val create = T310Command.CreateCustomEq("SammyTest", IntArray(6))
        assertEquals("01 FA 06 00 09 53 61 6D 6D 79 54 65 73 74 06 32 00 00 FA 00 00 E8 03 00 A0 0F 00 40 1F 00 80 3E 00", create.payload.toHex())
        val list = Decode.customEqList(hex("00 01 01 FA 06 04 09 53 61 6D 6D 79 54 65 73 74 06 32 00 00 FA 00 00 E8 03 00 A0 0F 00 40 1F 00 80 3E 00"))
        assertEquals(CustomEq(4, "SammyTest", true, listOf(50, 250, 1000, 4000, 8000, 16000).map { it to 0 }), list.single())
        assertFailsWith<IllegalArgumentException> { T310Command.CreateCustomEq("x", IntArray(6) { 7 }) }
    }

    @Test fun `refused writes raise DeviceRefused`() {
        val e = assertFailsWith<DeviceRefused> { Decode.noise(hex("0E")) }
        assertEquals(0x0E, e.status)
    }

    @Test fun `dual connection cannot be written`() {
        assertFailsWith<IllegalArgumentException> { T310Command.SetSwitch(Switch.DUAL_CONNECTION, false) }
        assertTrue(T310Command.SetSwitch(Switch.GAME_MODE, true).isWrite)
    }

    @Test fun `push events decode, including the captured battery push`() {
        val bat = BudsEvent.parse(Packet(0x0204, 0x13, hex("01 02 02 64 03 00"))) as BudsEvent.Battery   // [CAPTURED]
        assertEquals(100, bat.state.right?.percent)
        assertEquals(BudsEvent.Noise(0x02), BudsEvent.parse(Packet(0x0204, 0xFF, hex("03 01 01 02"))))
        assertEquals(BudsEvent.FitResult("Good", "Poor"), BudsEvent.parse(Packet(0x0204, 0xFF, hex("04 01 01 02 06"))))
        assertTrue(BudsEvent.parse(Packet(0x0204, 0xFF, hex("03 02 01 0A"))) is BudsEvent.Raw, "hold-cycle push is not a mode")
        assertNull(BudsEvent.parse(Packet(0x8106, 1, hex("00"))))
    }
}
