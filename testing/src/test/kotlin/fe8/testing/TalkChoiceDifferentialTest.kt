package fe8.testing

import fe8.game.RomView
import fe8.game.bm.PlaySt
import fe8.game.scene.TalkChoiceState
import fe8.game.scene.TalkFlags
import fe8.game.scene.TalkScene
import fe8.game.text.Fe8Text
import gba.core.VerifiesPort
import gba.testkit.GbaMem
import gba.testkit.ReferenceData
import gbafe.core.rng.LcgRng
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.repeat
import gbafe.render.BgHardware
import gbafe.render.SpriteLayers
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * Differential verification of `IS-4a` ([TalkScene.startTalkChoice], [TalkScene.talkChoiceOnIdle],
 * [TalkScene.talkChoiceScript], and [TalkScene.talkBgSync]) against `ram_trace_prologue_suspend`
 * (`IS-suspend-cap`):
 * - Cancel window (`f1414..1466`): `StartTalkChoice`, 8-frame `PROC_SLEEP`, `RIGHT` (`f1435`),
 *   `LEFT` (`f1450`), `B` (`f1465`) -> `sTalkChoiceResult = 0`.
 * - Confirm window (`f1679..1731`): `StartTalkChoice`, 8-frame `PROC_SLEEP`, `RIGHT` (`f1700`),
 *   `LEFT` (`f1715`), `A` (`f1730`) -> `sTalkChoiceResult = 1`.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class TalkChoiceDifferentialTest {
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

    private fun ProcArrayDump.Proc.s16(field: Int): Int = u16(field).toShort().toInt()

    private fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF

    private fun messagesFrom(rom: ByteArray): MsgStrings = MsgStrings(
        rom,
        MsgHuffman(
            rom,
            0x0815A72C - 0x08000000,
            word(rom, 0x0815D488 - 0x08000000) and 0x01FFFFFF,
        ),
        0x0815D48C - 0x08000000,
    )

    @Test
    @VerifiesPort("StartTalkChoice", "TalkChoice_OnIdle", "TalkBgSync")
    fun `cancel talk choice matches ram_trace_prologue_suspend f1414 to f1466`() {
        verifyWindow(
            startFrame = 1414,
            endFrame = 1466,
            callTag = "StartTalkChoice_1",
            expectedSfx = listOf(SFX_CURSOR_LR, SFX_CURSOR_LR, SFX_CANCEL),
            expectedFinalResult = 0,
        )
    }

    @Test
    @VerifiesPort("StartTalkChoice", "TalkChoice_OnIdle", "TalkBgSync")
    fun `confirm talk choice matches ram_trace_prologue_suspend f1679 to f1731`() {
        verifyWindow(
            startFrame = 1679,
            endFrame = 1731,
            callTag = "StartTalkChoice_2",
            expectedSfx = listOf(SFX_CURSOR_LR, SFX_CURSOR_LR, SFX_SELECT),
            expectedFinalResult = 1,
        )
    }

    // Not @VerifiesPort: synthetic coverage for uncaptured gBuySellTalkChoice, onSwitchIn, BG0
    // scroll offset, and TALK_FLAG_SPRITE guard in TalkBgSync.
    @Test
    fun `buySell choice invokes onSwitchIn and TALK_FLAG_SPRITE skips bg sync`() {
        val rom = romBytes()
        val romView = RomView.ofRom(rom)
        val hw = BgHardware()
        val engine = ProcEngine().also { it.init() }
        val sprites = SpriteLayers()
        val keys = KeyStatus()
        var clock = 100
        val sounds = ArrayList<Int>()
        val scene = TalkScene(
            romView, rom, hw, engine, sprites, keys, { clock }, messagesFrom(rom),
            { sounds += it }, { 1 }, {}, LcgRng(),
        ).also {
            it.text.resetText()
            it.talk.initTalk(0x80, 2, false)
        }

        val switched = ArrayList<String>()
        scene.onBuyChoice = { switched += "buy" }
        scene.onSellChoice = { switched += "sell" }

        hw.lcd.setBgPosition(0, 4, 8)
        scene.talk.setTalkFlag(TalkFlags.SPRITE)
        val parent = engine.start(ProcScript("parent", listOf(repeat(ProcFunc {}), end())), 3)

        val offset = 0x20 * 6 + 4
        scene.startTalkChoice(
            buySell = true,
            text = scene.talk.texts[1],
            tm = hw.mapBuffer(0),
            offset = offset,
            defaultChoice = 2,
            color = 1,
            parent = parent,
        )
        assertEquals(0, hw.modifiedBgs, "TALK_FLAG_SPRITE skips BG0 sync")
        assertEquals(listOf("sell"), switched)

        val choiceProc = engine.find(scene.talkChoiceScript)!!
        val choiceState = choiceProc.state as TalkChoiceState
        assertEquals(2, choiceState.selectedChoice)
        assertEquals(44, choiceState.xDisp)
        assertEquals(40, choiceState.yDisp)

        // Advance through 8-frame sleep, then press LEFT -> RIGHT -> A.
        for (i in 0 until 8) {
            keys.update(0)
            clock++
            sprites.clear()
            engine.run(engine.root(3))
        }
        keys.update(0x0020) // DPAD_LEFT -> choice 1
        clock++
        sprites.clear()
        engine.run(engine.root(3))
        assertEquals(1, choiceState.selectedChoice)
        assertEquals(listOf("sell", "buy"), switched)

        keys.update(0x0010) // DPAD_RIGHT -> choice 2
        clock++
        sprites.clear()
        engine.run(engine.root(3))
        assertEquals(2, choiceState.selectedChoice)
        assertEquals(listOf("sell", "buy", "sell"), switched)

        keys.update(0x0001) // A_BUTTON -> confirm 2, breaks repeat
        clock++
        sprites.clear()
        engine.run(engine.root(3))
        assertEquals(2, scene.talk.getTalkChoiceResult())

        // Next frame runs PROC_END and unblocks parent.
        keys.update(0)
        clock++
        sprites.clear()
        engine.run(engine.root(3))
        assertNull(engine.find(scene.talkChoiceScript))
        assertEquals(0, parent.lockCnt)
        assertEquals(listOf(SFX_CURSOR_LR, SFX_CURSOR_LR, SFX_SELECT), sounds)
    }

    private fun verifyWindow(
        startFrame: Int,
        endFrame: Int,
        callTag: String,
        expectedSfx: List<Int>,
        expectedFinalResult: Int,
    ) {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        val run = ref.run(RUN)
        val startTag = "f%05d".format(startFrame)
        assumeTrue(run.dumps.containsKey(startTag), "$RUN missing $startTag")

        val rom = romBytes()
        val romView = RomView.ofRom(rom)
        val hw = BgHardware()
        val engine = ProcEngine().also { it.init() }
        val sprites = SpriteLayers()
        val keys = KeyStatus()
        val clockDelta =
            word(run.region(startTag, "iwram"), ADDR_G_GAME_CLOCK - GbaMem.IWRAM) - startFrame
        var clock = 0
        val playSt = PlaySt().apply { decode(run.watch("gplayst").step(startFrame), 0) }
        val messages = messagesFrom(rom)
        val sounds = ArrayList<Int>()
        val scene = TalkScene(
            romView, rom, hw, engine, sprites, keys, { clock }, messages,
            { sounds += it }, { playSt.textSpeed }, {}, LcgRng(),
        ).also {
            it.text.resetText()
            it.talk.initTalk(0x80, 2, false)
        }

        val talkStateWatch = run.watch("talkstate")
        val talkChoiceWatch = run.watch("talkchoice")
        val procsWatch = run.watch("procs")
        val oamWatch = run.watch("oam")
        val inputs = run.inputs

        val iwEntry = run.region("call_${callTag}_entry", "iwram")
        val iwExit = run.region("call_${callTag}_exit", "iwram")
        val ewExit = run.region("call_${callTag}_exit", "ewram")
        scene.talk.state.decode(talkStateWatch.step(startFrame))
        scene.talk.setTalkChoiceResult(word(talkChoiceWatch.step(startFrame - 1), 0))
        hw.lcd.setBgPosition(0, 0, 0)

        val ts = scene.talk.state
        val textOffset = 0x20 * (ts.yText + ts.lineActive * 2) + ts.xText
        val lineText = scene.talk.texts[ts.lineActive]
        assertEquals(u8(iwEntry, ADDR_S_TALK_TEXT_1 - GbaMem.IWRAM + 2), lineText.x, "pre cursor x")
        assertEquals(0, u8(iwEntry, ADDR_S_MODIFIED_BGS - GbaMem.IWRAM), "pre sModifiedBGs")

        var postStartModifiedBgs = -1
        var postStartTextX = -1
        var started = false
        val parentScript = ProcScript(
            "gProcScr_Talk",
            listOf(
                repeat(
                    ProcFunc { proc ->
                        if (!started) {
                            started = true
                            scene.startTalkChoice(
                                buySell = false,
                                text = lineText,
                                tm = hw.mapBuffer(0),
                                offset = textOffset,
                                defaultChoice = 1,
                                color = ts.printColor,
                                parent = proc,
                            )
                            postStartModifiedBgs = hw.modifiedBgs
                            postStartTextX = lineText.x
                        }
                    },
                ),
                end(),
            ),
        )
        val parent: Proc = engine.start(parentScript, 3)

        for (step in startFrame..endFrame) {
            hw.modifiedBgs = 0
            keys.update(inputs[step - 1])
            clock = step + clockDelta
            sprites.clear()
            engine.run(engine.root(3))

            if (step == startFrame) {
                assertEquals(
                    u8(iwExit, ADDR_S_MODIFIED_BGS - GbaMem.IWRAM),
                    postStartModifiedBgs,
                    "TalkBgSync(1) sets sModifiedBGs bit 0 at f$step",
                )
                assertEquals(
                    u8(iwExit, ADDR_S_TALK_TEXT_1 - GbaMem.IWRAM + 2),
                    postStartTextX,
                    "sTalkText[1].x after StartTalkChoice at f$step",
                )
                val bg0 = hw.mapBuffer(0)
                for (rowOff in intArrayOf(0, 0x20)) {
                    for (col in 0 until 30) {
                        val idx = textOffset + rowOff + col
                        assertEquals(
                            u16(ewExit, ADDR_G_BG0_TILEMAP - GbaMem.EWRAM + idx * 2),
                            bg0[idx].toInt() and 0xFFFF,
                            "gBG0TilemapBuffer[$idx] at f$step",
                        )
                    }
                }
                val capVram = run.region(startTag, "vram")
                assertArrayEquals(
                    capVram.copyOfRange(VRAM_LINE1_START, VRAM_LINE1_END),
                    hw.vram.copyOfRange(VRAM_LINE1_START, VRAM_LINE1_END),
                    "sTalkText[1] glyph VRAM at $startTag",
                )
            }

            val capChoice =
                ProcArrayDump.ofWatch(procsWatch, step, names).find("gProcScr_TalkChoice")
            val myChoice = engine.find(scene.talkChoiceScript)
            assertEquals(capChoice != null, myChoice != null, "TalkChoice exists at f$step")
            if (capChoice != null && myChoice != null) {
                assertEquals(capChoice.scrCur, myChoice.scrCur, "TalkChoice scrCur at f$step")
                if (capChoice.scrCur == 1) {
                    assertEquals(
                        capChoice.s16(PROC_SLEEP),
                        myChoice.sleepTime,
                        "sleepTime at f$step",
                    )
                }
                val st = myChoice.state as TalkChoiceState
                assertEquals(
                    capChoice.u16(TC_SELECTED_CHOICE),
                    st.selectedChoice,
                    "selectedChoice at f$step",
                )
                assertEquals(capChoice.s16(TC_X_DISP), st.xDisp, "xDisp at f$step")
                assertEquals(capChoice.s16(TC_Y_DISP), st.yDisp, "yDisp at f$step")
                assertEquals(1, parent.lockCnt, "parent blocked at f$step")
            } else {
                assertEquals(0, parent.lockCnt, "parent unblocked at f$step")
            }

            assertEquals(
                word(talkChoiceWatch.step(step), 0),
                scene.talk.getTalkChoiceResult(),
                "sTalkChoiceResult at f$step",
            )

            // VBlank flushes sSpritePool from frame `step` into `step + 1`'s OAM.
            if (capChoice != null && capChoice.scrCur == 2 && step + 1 <= endFrame) {
                val ownHand = findHandSprite(sprites)
                val capOam = oamWatch.step(step + 1)
                if (ownHand == null) {
                    val oam0 = u16(capOam, 0)
                    val oam2 = u16(capOam, 4)
                    assertTrue(
                        (oam0 and 0xFF) >= 160 || (oam2 and 0x3FF) != 0,
                        "hand omitted on exit at f$step",
                    )
                } else {
                    val a0 = u16(capOam, 0)
                    val a1 = u16(capOam, 2)
                    val a2 = u16(capOam, 4)
                    val capY = a0 and 0xFF
                    var capX = a1 and 0x1FF
                    if (capX >= 256) capX -= 512
                    assertEquals(listOf(capX, capY, a2), ownHand, "UiHand OAM at f$step")
                }
            }
        }

        assertEquals(
            expectedFinalResult,
            scene.talk.getTalkChoiceResult(),
            "final sTalkChoiceResult",
        )
        assertEquals(expectedSfx, sounds, "choice SFX sequence")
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
        const val RUN = "ram_trace_prologue_suspend"
        const val SPRITE_HAND = 0x085B6490

        const val ADDR_G_BG0_TILEMAP = 0x02022CA8
        const val ADDR_S_MODIFIED_BGS = 0x0300000D
        const val ADDR_G_GAME_CLOCK = 0x03000014
        const val ADDR_S_TALK_TEXT_1 = 0x030000D8

        const val PROC_SLEEP = 0x24
        const val TC_SELECTED_CHOICE = 0x2A
        const val TC_X_DISP = 0x2C
        const val TC_Y_DISP = 0x2E

        const val VRAM_LINE1_START = 0x1000 + 30 * 2 * 0x20
        const val VRAM_LINE1_END = VRAM_LINE1_START + 30 * 2 * 0x20

        const val SFX_CURSOR_LR = 0x67
        const val SFX_SELECT = 0x6A
        const val SFX_CANCEL = 0x6B
    }
}
