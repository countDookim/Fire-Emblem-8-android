package fe8.testing

import fe8.game.RomView
import fe8.game.bm.PlaySt
import fe8.game.scene.TalkScene
import fe8.game.ui.BoxDialogue
import fe8.game.ui.BoxDialogueTextState
import fe8.game.ui.MsgSpecialPrefix
import fe8.game.ui.UiHand
import fe8.game.ui.YesNoChoice
import fe8.game.ui.YesNoChoiceState
import gba.core.VerifiesPort
import gba.testkit.GbaMem
import gba.testkit.ReferenceData
import gbafe.core.rng.LcgRng
import gbafe.input.KeyStatus
import gbafe.proc.ProcEngine
import gbafe.render.BgHardware
import gbafe.render.SpriteLayers
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import gbafe.text.TextSystem
import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * `PC-11b2d` verification against `ram_trace_boxdialogue_scroll` and
 * `ram_trace_boxdialogue_yesno`:
 * - `sub_808A530` (`scrollBoxTextRowsUp`) and `sub_808B7B8` (`scrollBoxTextStep`) OBJ VRAM tiles
 *   frame-by-frame across `f18299..f18317` and `f18330`.
 * - `StartYesNoChoice`, `YesNoChoice_Loop_KeyHandler`, `gProcScr_YesNoChoice`,
 *   `SetTalkChoiceResult`, and `BoxDialogueInterpreter_Main` `case 0x19` (`[No]`) across all three
 *   rounds (`LEFT`/`RIGHT`/`B` cancel, `A` No, `LEFT`+`A` Yes) of `ram_trace_boxdialogue_yesno`.
 * - `StringInsertSpecialPrefixByCtrl` pass-through, `< 0x20`, and `0x80 0x21` against the traced
 *   entry/exit dumps, plus unit checks of `0x80 0x12..0x15`, `0x80 0x20`, and `0x80 0x22`.
 */
class BoxDialogueRemainingDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()

    private fun romBytes(): ByteArray {
        val romFile = File(
            System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
            "baserom.gba",
        )
        assumeTrue(romFile.isFile, "ROM not present")
        return RomView.ofRom(romFile.readBytes()).wholeRomBytes()
    }

    private fun word(b: ByteArray, o: Int): Int =
        (0..3).fold(0) { acc, i -> acc or ((b[o + i].toInt() and 0xFF) shl (8 * i)) }

    private fun u16(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private fun messagesFrom(rom: ByteArray): MsgStrings = MsgStrings(
        rom,
        MsgHuffman(
            rom,
            0x0815A72C - 0x08000000,
            word(rom, 0x0815D488 - 0x08000000) and 0x01FFFFFF,
        ),
        0x0815D48C - 0x08000000,
    )

    private fun readNullTerminated(bytes: ByteArray, offset: Int): ByteArray {
        var end = offset
        while (bytes[end].toInt() != 0) end++
        return bytes.copyOfRange(offset, end + 1)
    }

    @Test
    @VerifiesPort("sub_808A530", "sub_808B7B8", "StringInsertSpecialPrefixByCtrl", "BoxDialogueInterpreter_Main")
    fun `scroll OBJ VRAM matches ram_trace_boxdialogue_scroll f18299 to f18317 and f18330`() {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        val run = ref.run(SCROLL_RUN)
        assumeTrue(run.dumps.containsKey("f18301") && run.dumps.containsKey("f18330"), "scroll dumps")

        val rom = romBytes()
        val romView = RomView.ofRom(rom)
        val hw = BgHardware()
        val engine = ProcEngine().also { it.init() }
        val sprites = SpriteLayers()
        val keys = KeyStatus()
        var clock = 0
        val playSt = PlaySt().apply { decode(run.watch("gplayst").step(18229), 0) }
        val messages = messagesFrom(rom)
        val scene = TalkScene(
            romView, rom, hw, engine, sprites, keys, { clock }, messages,
            {}, { playSt.textSpeed }, {}, LcgRng(),
        ).also { it.text.resetText() }

        val specialPrefix = MsgSpecialPrefix(romView, messages, playSt)
        // Verify StringInsertSpecialPrefixByCtrl call dumps at f18231 and f18238.
        for (callIdx in 1..2) {
            val entry = run.region("call_StringInsertSpecialPrefixByCtrl_${callIdx}_entry", "ewram")
            val exit = run.region("call_StringInsertSpecialPrefixByCtrl_${callIdx}_exit", "ewram")
            val rawIn = readNullTerminated(entry, ADDR_MSG_BUFFER1 - GbaMem.EWRAM)
            val expectedOut = readNullTerminated(exit, ADDR_MSG_BUFFER3 - GbaMem.EWRAM)
            assertArrayEquals(
                expectedOut,
                specialPrefix.stringInsertSpecialPrefixByCtrl(rawIn),
                "StringInsertSpecialPrefixByCtrl call #$callIdx",
            )
        }

        val box = BoxDialogue(
            engine, scene.text, messages, newKeys = { keys.newKeys }, view = romView, layers = sprites,
        ).also { b ->
            b.hooks.decompress = scene::decompressToVram
            b.hooks.applyPalette = scene::applyPalette
            b.hooks.clearAllTalkFlags = scene.talk::clearAllTalkFlags
            b.hooks.startTalkWaitForInput = { p, x, y -> scene.talk.startTalkWaitForInput(p, x, y) }
            b.hooks.stringInsertSpecialPrefix = specialPrefix::stringInsertSpecialPrefixByCtrl
            b.hooks.textDisplaySpeed = scene::textDisplaySpeed
            b.hooks.gameClock = { clock }
        }

        val procsWatch = run.watch("procs")
        val gbmst = run.watch("gbmst")
        val boxWatch = run.watch("boxdialogue")
        val firstRow = boxWatch.step(SCROLL_START)
        val msgId = word(firstRow, 0x34)
        val boxX = word(firstRow, 0x2C)
        val boxY = word(firstRow, 0x30)
        val conf = u16(run.watch("boxconf").step(SCROLL_START), 66)

        val inputs = run.inputs
        for (step in SCROLL_START..SCROLL_END) {
            keys.update(inputs[step - 1])
            clock = step
            if (gbmst.u8(step - 1, 0) != 0) {
                sprites.clear()
                engine.run(engine.root(3))
            }
            if (step == SCROLL_START) {
                box.startBoxDialogue(boxX, boxY, msgId)
                box.setDialogueBoxConfig(conf)
            }
            val textRow = ProcArrayDump.ofWatch(procsWatch, step, names)
                .find("ProcScr_BoxDialogueDrawTextExt")
            val textProc = engine.find(box.drawTextExtScript)
            assertEquals(textRow != null, textProc != null, "text proc exists at f$step")
            if (textRow != null && textProc != null) {
                val ts = textProc.state as BoxDialogueTextState
                assertEquals(textRow.scrCur, textProc.scrCur, "text scrCur at f$step")
                if (step >= 18300) {
                    assertEquals(textRow.u8(0x58), ts.timer, "scroll timer at f$step")
                }
            }
            val dumpTag = "f%05d".format(step)
            if ((step in 18299..18317 || step == 18330) && run.dumps.containsKey(dumpTag)) {
                val capVram = run.region(dumpTag, "vram")
                val columns = 22
                for (tileRow in 0 until 4) {
                    val rowBase = 0x13000 + tileRow * 0x400
                    for (offset in 0 until columns * 0x20 step 4) {
                        val addr = rowBase + offset
                        assertEquals(
                            word(capVram, addr),
                            word(hw.vram, addr),
                            "scroll OBJ VRAM at $dumpTag tileRow=$tileRow +0x${offset.toString(16)}",
                        )
                    }
                }
            }
        }
    }

    @Test
    @VerifiesPort(
        "StartYesNoChoice", "YesNoChoice_Loop_KeyHandler", "gProcScr_YesNoChoice",
        "SetTalkChoiceResult", "BoxDialogueInterpreter_Main", "StringInsertSpecialPrefixByCtrl",
    )
    fun `yes no choice matches ram_trace_boxdialogue_yesno across rounds 1 to 3`() {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        val run = ref.run(YESNO_RUN)
        assumeTrue(run.dumps.containsKey("f02241") && run.dumps.containsKey("f02465"), "yesno dumps")

        val rom = romBytes()
        val romView = RomView.ofRom(rom)
        val hw = BgHardware()
        val engine = ProcEngine().also { it.init() }
        val sprites = SpriteLayers()
        val keys = KeyStatus()
        // Seed gGameClock delta from f2241 so UiHand bobbing phase matches the capture.
        val clockDelta = word(run.region("f02241", "iwram"), ADDR_G_GAME_CLOCK - GbaMem.IWRAM) - 2241
        var clock = 0
        val playSt = PlaySt().apply { decode(run.watch("gplayst").step(2207), 0) }
        val messages = messagesFrom(rom)
        val sounds = ArrayList<Int>()
        val scene = TalkScene(
            romView, rom, hw, engine, sprites, keys, { clock }, messages,
            { sounds += it }, { playSt.textSpeed }, {}, LcgRng(),
        ).also { it.text.resetText() }

        val specialPrefix = MsgSpecialPrefix(romView, messages, playSt)
        for (callIdx in 1..6) {
            val entry = run.region("call_StringInsertSpecialPrefixByCtrl_${callIdx}_entry", "ewram")
            val exit = run.region("call_StringInsertSpecialPrefixByCtrl_${callIdx}_exit", "ewram")
            val rawIn = readNullTerminated(entry, ADDR_MSG_BUFFER1 - GbaMem.EWRAM)
            val expectedOut = readNullTerminated(exit, ADDR_MSG_BUFFER3 - GbaMem.EWRAM)
            assertArrayEquals(
                expectedOut,
                specialPrefix.stringInsertSpecialPrefixByCtrl(rawIn),
                "yesno StringInsertSpecialPrefixByCtrl call #$callIdx",
            )
        }

        val hand = UiHand(romView, sprites)
        val yesNo = YesNoChoice(
            engine = engine,
            rom = romView,
            text = scene.text,
            messages = messages,
            uiHand = hand,
            newKeys = { keys.newKeys },
            clock = { clock },
            playSoundEffect = { sounds += it },
            setTalkChoiceResult = scene.talk::setTalkChoiceResult,
        )
        val box = BoxDialogue(
            engine, scene.text, messages, newKeys = { keys.newKeys }, view = romView, layers = sprites,
        ).also { b ->
            b.hooks.decompress = scene::decompressToVram
            b.hooks.applyPalette = scene::applyPalette
            b.hooks.clearAllTalkFlags = scene.talk::clearAllTalkFlags
            b.hooks.playOpenSound = { sounds += SONG_2E6 }
            b.hooks.stringInsertSpecialPrefix = specialPrefix::stringInsertSpecialPrefixByCtrl
            b.hooks.startTalkWaitForInput = { p, x, y -> scene.talk.startTalkWaitForInput(p, x, y) }
            b.hooks.textDisplaySpeed = scene::textDisplaySpeed
            b.hooks.gameClock = { clock }
            b.hooks.playSound = { sounds += it }
            b.hooks.playCloseSound = { sounds += SONG_2E7 }
            b.hooks.startYesNoChoice = { text, x, y, color, defaultChoice, parent ->
                yesNo.startYesNoChoice(text, x, y, color, defaultChoice, parent)
            }
        }

        val procsWatch = run.watch("procs")
        val talkChoiceWatch = run.watch("talkchoice")
        val boxConfWatch = run.watch("boxconf")
        val oamWatch = run.watch("oam")
        val gbmst = run.watch("gbmst")
        val inputs = run.inputs

        val rounds = listOf(2207..2275, 2317..2380, 2427..2490)
        val roundStartSounds = ArrayList<Int>()
        for ((roundIdx, range) in rounds.withIndex()) {
            roundStartSounds += sounds.size
            for (step in range) {
                keys.update(inputs[step - 1])
                clock = step + clockDelta
                if (gbmst.u8(step - 1, 0) != 0) {
                    sprites.clear()
                    engine.run(engine.root(3))
                }
                if (step == range.first) {
                    val capStart = ProcArrayDump.ofWatch(procsWatch, step, names)
                        .find("gProcScr_BoxDialogue")!!
                    box.startBoxDialogue(capStart.u32(0x2C), capStart.u32(0x30), capStart.u16(0x34))
                    box.setDialogueBoxConfig(u16(boxConfWatch.step(step), 66))
                }
                val dump = ProcArrayDump.ofWatch(procsWatch, step, names)
                val capBox = dump.find("gProcScr_BoxDialogue")
                val myBox = engine.find(box.script)
                assertEquals(capBox != null, myBox != null, "BoxDialogue exists at f$step")
                if (capBox != null && myBox != null) {
                    assertEquals(capBox.scrCur, myBox.scrCur, "BoxDialogue scrCur at f$step")
                }

                val capText = dump.find("ProcScr_BoxDialogueDrawTextExt")
                val myText = engine.find(box.drawTextExtScript)
                assertEquals(capText != null, myText != null, "DrawTextExt exists at f$step")
                if (capText != null && myText != null) {
                    assertEquals(capText.scrCur, myText.scrCur, "DrawTextExt scrCur at f$step")
                }

                val capYesNo = dump.find("gProcScr_YesNoChoice")
                val myYesNo = engine.find(yesNo.script)
                assertEquals(capYesNo != null, myYesNo != null, "YesNoChoice exists at f$step")
                if (capYesNo != null && myYesNo != null) {
                    assertEquals(capYesNo.scrCur, myYesNo.scrCur, "YesNoChoice scrCur at f$step")
                    val ys = myYesNo.state as YesNoChoiceState
                    assertEquals(capYesNo.u16(0x2A), ys.currentChoice, "currentChoice at f$step")
                    assertEquals(capYesNo.u16(0x2C), ys.x, "YesNo x at f$step")
                    assertEquals(capYesNo.u16(0x2E), ys.y, "YesNo y at f$step")
                }

                assertEquals(
                    word(talkChoiceWatch.step(step), 0),
                    scene.talk.getTalkChoiceResult(),
                    "sTalkChoiceResult at f$step",
                )

                // Hand sprite emitted by YesNoChoice_Loop_KeyHandler matches next frame's OAM slot 0
                // (VBlank flushes sSpritePool from frame `step` into `step + 1`'s OAM).
                if (capYesNo != null && capYesNo.scrCur == 2 && step + 1 <= range.last) {
                    val ownHand = findHandSprite(sprites)
                    val capOam = oamWatch.step(step + 1)
                    if (ownHand == null) {
                        // On the confirming/cancelling frame (B/A), DisplayUiHand is skipped.
                        val oam0 = u16(capOam, 0)
                        val oam2 = u16(capOam, 4)
                        assertTrue((oam0 and 0xFF) >= 160 || (oam2 and 0x3FF) != 0)
                    } else {
                        val a0 = u16(capOam, 0)
                        val a1 = u16(capOam, 2)
                        val a2 = u16(capOam, 4)
                        val capY = a0 and 0xFF
                        var capX = a1 and 0x1FF
                        if (capX >= 256) capX -= 512
                        assertEquals(listOf(capX, capY, a2), ownHand, "hand OAM at f$step (round ${roundIdx + 1})")
                    }
                }

                val dumpTag = "f%05d".format(step)
                if (run.dumps.containsKey(dumpTag)) {
                    val capVram = run.region(dumpTag, "vram")
                    for (stripIdx in 0..1) {
                        for (tileRow in 0..1) {
                            val rowBase = 0x13000 + stripIdx * 64 * 0x20 + tileRow * 0x400
                            for (o in 0 until 14 * 0x20 step 4) {
                                val addr = rowBase + o
                                assertEquals(
                                    word(capVram, addr),
                                    word(hw.vram, addr),
                                    "yesno text VRAM $dumpTag strip=$stripIdx row=$tileRow +0x${o.toString(16)}",
                                )
                            }
                        }
                    }
                }
            }
        }

        // Verify exact choice SFX sequence across Rounds 1..3.
        val r1ChoiceSfx = sounds.subList(roundStartSounds[0], roundStartSounds[1]).filter { it in CHOICE_SFXS }
        val r2ChoiceSfx = sounds.subList(roundStartSounds[1], roundStartSounds[2]).filter { it in CHOICE_SFXS }
        val r3ChoiceSfx = sounds.subList(roundStartSounds[2], sounds.size).filter { it in CHOICE_SFXS }
        assertEquals(listOf(SFX_CURSOR_LR, SFX_CURSOR_LR, SFX_CANCEL), r1ChoiceSfx, "Round 1 SFX")
        assertEquals(listOf(SFX_SELECT), r2ChoiceSfx, "Round 2 SFX")
        assertEquals(listOf(SFX_CURSOR_LR, SFX_SELECT), r3ChoiceSfx, "Round 3 SFX")
    }

    @Test
    fun `StringInsertSpecialPrefixByCtrl expands character, tactician, and item prefixes`() {
        val rom = romBytes()
        val romView = RomView.ofRom(rom)
        val messages = messagesFrom(rom)
        val playSt = PlaySt().apply {
            unk1C0 = 1 // Eirika
            unk1C1 = 2 // Seth
            unk1E = 4  // Franz
            unk1F = 5  // Gilliam
            val tact = byteArrayOf(0x4D, 0x61, 0x72, 0x6B, 0x00)
            tact.copyInto(playerName)
        }
        var actionItem = 0x0001
        val prefix = MsgSpecialPrefix(romView, messages, playSt) { actionItem }

        // 1. Character name expansion (0x80 0x12..0x15) preserves input even when aliasing messages.buffer.
        val eirikaName = messages.getStringFromIndexInBuffer(romView.u16(0x08803D64), ByteArray(256)).let { buf ->
            readNullTerminated(buf, 0).dropLast(1).toByteArray()
        }
        val msgAlias = messages.buffer
        val rawAlias = byteArrayOf(0x01, 0x80.toByte(), 0x12, 0x20, 0x80.toByte(), 0x21, 0x21, 0x00)
        rawAlias.copyInto(msgAlias)
        val expandedChar = prefix.stringInsertSpecialPrefixByCtrl(msgAlias)
        assertArrayEquals(
            byteArrayOf(0x01) + eirikaName + byteArrayOf(0x20, 0x80.toByte(), 0x21, 0x21, 0x00),
            expandedChar,
        )

        // 2. Tactician name (0x80 0x20).
        val tactOut = prefix.stringInsertSpecialPrefixByCtrl(
            byteArrayOf(0x5B, 0x80.toByte(), 0x20, 0x5D, 0x00),
        )
        assertArrayEquals(byteArrayOf(0x5B, 0x4D, 0x61, 0x72, 0x6B, 0x5D, 0x00), tactOut)

        // 3. Item name (0x80 0x22) matches ROM gItemData[1] nameTextId.
        val item1NameId = romView.u16(0x08809B10 + 1 * 0x24)
        val expectedItem1 = readNullTerminated(messages.getStringFromIndex(item1NameId), 0).dropLast(1).toByteArray()
        val itemOut = prefix.stringInsertSpecialPrefixByCtrl(
            byteArrayOf(0x80.toByte(), 0x22, 0x00),
        )
        assertArrayEquals(expectedItem1 + byteArrayOf(0x00), itemOut)
    }

    private fun findHandSprite(layers: SpriteLayers): List<Int>? {
        var e = layers.layers[2].next
        while (e != null && e in layers.pool) {
            val obj = e.obj
            if (obj != null && obj.id == SPRITE_HAND) {
                val attr0 = obj.data[1].toInt() and 0xFFFF
                val attr1 = obj.data[2].toInt() and 0xFFFF
                val attr2 = obj.data[3].toInt() and 0xFFFF
                val x = (e.oam1 + (attr1 and 0x1FF)) and 0x1FF
                val signedX = if (x >= 256) x - 512 else x
                val y = (e.oam0 + (attr0 and 0xFF)) and 0xFF
                val a2 = (e.oam2 + attr2) and 0xFFFF
                return listOf(signedX, y, a2)
            }
            e = e.next
        }
        return null
    }

    private companion object {
        const val SPRITE_HAND = 0x085B6490
        const val SCROLL_RUN = "ram_trace_boxdialogue_scroll"
        const val SCROLL_START = 18230
        const val SCROLL_END = 18330

        const val YESNO_RUN = "ram_trace_boxdialogue_yesno"

        const val ADDR_MSG_BUFFER1 = 0x0202A6AC
        const val ADDR_MSG_BUFFER3 = 0x0202B156
        const val ADDR_G_GAME_CLOCK = 0x03000014

        const val SONG_2E6 = 0x2E6
        const val SONG_2E7 = 0x2E7
        const val SFX_CURSOR_LR = 0x67
        const val SFX_SELECT = 0x6A
        const val SFX_CANCEL = 0x6B
        val CHOICE_SFXS = setOf(SFX_CURSOR_LR, SFX_SELECT, SFX_CANCEL)
    }
}
