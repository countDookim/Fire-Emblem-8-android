package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BattleMapNodes
import fe8.game.bm.BmMap
import fe8.game.bm.BmSt
import fe8.game.bm.CamMove
import fe8.game.bm.ChapterData
import fe8.game.bm.PlaySt
import fe8.game.bm.PlayerInterface
import fe8.game.bm.ResetCursorPosition
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitSprites
import fe8.game.bm.UnitTable
import fe8.game.chapterstatus.ChapterStatusHelp
import fe8.game.chapterstatus.ChapterStatusInput
import fe8.game.chapterstatus.ChapterStatusProcState
import fe8.game.chapterstatus.ChapterStatusScreen
import fe8.game.chapterstatus.ChapterStatusText
import fe8.game.statscreen.StatScreenState
import fe8.game.text.Fe8Text
import fe8.game.ui.GreenText
import fe8.game.ui.HelpBox
import fe8.game.ui.HelpBoxInfo
import fe8.game.ui.HelpBoxMoveCtrl
import fe8.game.ui.HelpBoxMoveState
import fe8.game.ui.HelpBoxState
import fe8.game.ui.HelpPromptSprite
import fe8.game.ui.MsgSpecialPrefix
import fe8.game.ui.MuralBackground
import fe8.game.ui.UiHand
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.block
import gbafe.render.BgHardware
import gbafe.render.FadeCore
import gbafe.render.OamBuffer
import gbafe.render.ScreenFade
import gbafe.render.SpriteLayers
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import gbafe.text.TextHost
import gbafe.text.TextSystem
import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential tests for `IS-6c` ([ChapterStatusHelp], [ChapterStatusInput],
 * [FadeCore.startFastFadeToDark], [MuralBackground.endMuralBackground]) against
 * `ram_trace_prologue_status` (`f1305..1850` and `f1910..2000`).
 */
class ChapterStatusInputAndExitDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    private fun assumeInputs() {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        assumeTrue(romFile.isFile, "ROM not present (run tools/setup.sh)")
    }

    @Test
    @VerifiesPort("StartChapterStatusHelpBox")
    fun `startChapterStatusHelpBox loads gfx and traverses all 7 nodes through B close`() {
        assumeInputs()
        val romBytes = romFile.readBytes()
        val h = Harness(ref.run(RUN), romBytes)

        // 1) Direct call verification against call_StartChapterStatusHelpBox_1_entry / _exit.
        val ewCallEntry = h.run.region("call_StartChapterStatusHelpBox_1_entry", "ewram")
        val iwCallEntry = h.run.region("call_StartChapterStatusHelpBox_1_entry", "iwram")
        val ewCallExit = h.run.region("call_StartChapterStatusHelpBox_1_exit", "ewram")
        val vr1345 = h.run.region("f01345", "vram")
        h.seedFrom(ewCallEntry, iwCallEntry, vr1345)

        val directCs = h.spawnChapterStatusProc(ewCallEntry)
        h.chapterStatusHelp.startChapterStatusHelpBox(directCs)

        assertEquals(0x06015000, h.helpBox.font.vramDest, "HelpBox font vramDest")
        assertEquals(0x6280, h.helpBox.oam2Base, "HelpBox oam2_base")
        for (c in 0 until 16) {
            val palIdx = 0x16 * 16 + c
            assertEquals(
                u16(ewCallExit, PALETTE_BUFFER - EWRAM + palIdx * 2),
                h.hardware.palette[palIdx].toInt() and 0xFFFF,
                "Pal_HelpBox bank 0x16[$c]",
            )
        }
        val directMoveCtrl = h.engine.find(h.helpBoxMoveCtrl.script)
        assertNotNull(directMoveCtrl, "gProcScr_HelpBoxMoveCtrl started")
        assertEquals(1, directCs.lockCnt, "HelpBoxMoveCtrl blocks ChapterStatusScreen")
        assertSame(
            h.chapterStatusHelp.helpInfoAllyUnits,
            (directMoveCtrl!!.state as HelpBoxMoveState).info,
            "initial node is sHelpInfo_ChapterStatus_AllyUnits",
        )

        // 2) Full R-press traversal across all 7 sHelpInfo_ChapterStatus_* nodes and B close.
        val h2 = Harness(ref.run(RUN), romBytes)
        val ew1345 = h2.run.region("f01345", "ewram")
        val iw1345 = h2.run.region("f01345", "iwram")
        h2.seedFrom(ew1345, iw1345, vr1345)
        val cs = h2.spawnChapterStatusProc(ew1345)
        h2.engine.goto(cs, 0)

        val nodesByAddr = h2.helpNodesByAddress()
        val oamWatch = h2.run.watch("oam")
        val helpBoxStWatch = h2.run.watch("helpboxst")
        val procsWatch = h2.run.watch("procs")
        val settledHelpFrames = mapOf(
            1400 to HelpExpectation(h2.chapterStatusHelp.helpInfoAllyUnits, 0x06ED),
            1460 to HelpExpectation(h2.chapterStatusHelp.helpInfoEnemyUnits, 0x06EE),
            1520 to HelpExpectation(h2.chapterStatusHelp.helpInfoGoal, 0x06F1),
            1615 to HelpExpectation(h2.chapterStatusHelp.helpInfoTurnCount, 0x06F2),
            1660 to HelpExpectation(h2.chapterStatusHelp.helpInfoFunds, 0x06F3),
            1715 to HelpExpectation(h2.chapterStatusHelp.helpInfoTimePlayed, 0x06F0),
            1775 to HelpExpectation(h2.chapterStatusHelp.helpInfoLeader, 0x06EF),
        )

        for (f in 1346..1810) {
            h2.stepFrame(f)
            val csState = cs.state as ChapterStatusProcState

            if (f == 1350) {
                assertTrue(csState.helpTextActive, "f1350 helpTextActive set on R")
                assertEquals(
                    helpBoxStWatch.u32(1350, 0x00),
                    h2.helpBox.font.vramDest,
                    "f1350 helpboxst vramDest",
                )
                assertEquals(
                    helpBoxStWatch.u16(1350, 0x30),
                    h2.helpBox.oam2Base,
                    "f1350 helpboxst oam2_base",
                )
            }

            val expected = settledHelpFrames[f]
            if (expected != null) {
                val capDump = ProcArrayDump.ofWatch(procsWatch, f, PROC_NAMES)
                val capMv = capDump.find("gProcScr_HelpBoxMoveCtrl")!!
                val capBox = capDump.find("gProcScr_HelpBox")!!
                val ownMv = h2.engine.find(h2.helpBoxMoveCtrl.script)!!
                val ownBox = h2.engine.find(h2.helpBox.script)!!
                val mvState = ownMv.state as HelpBoxMoveState
                val boxState = ownBox.state as HelpBoxState

                assertSame(expected.node, mvState.info, "f$f moveCtrl node")
                assertSame(nodesByAddr.getValue(capMv.u32(0x2C)), mvState.info, "f$f moveCtrl addr")
                assertSame(expected.node, boxState.info, "f$f helpBox node")
                assertSame(nodesByAddr.getValue(capBox.u32(0x2C)), boxState.info, "f$f box addr")
                assertEquals(expected.msgId, boxState.msgId, "f$f helpBox msgId")
                assertEquals(capBox.u16(0x4C), boxState.msgId, "f$f capBox msgId")

                val capOam = oamWatch.step(f + 1)
                h2.flushLayersToOam()
                assertEquals(
                    findCapUiHand(capOam),
                    findOwnUiHand(h2.oam),
                    "f$f -> f${f + 1} UiHand OAM",
                )

                val snapVr = h2.run.region("f%05d".format(f), "vram")
                assertArrayEquals(
                    snapVr.copyOfRange(0x15360, 0x16760),
                    h2.hardware.vram.copyOfRange(0x15360, 0x16760),
                    "f$f HelpBox OBJ frame VRAM",
                )
            }

            if (f == 1786) {
                assertNull(h2.engine.find(h2.helpBoxMoveCtrl.script), "f1786 MoveCtrl closed")
                assertNotNull(h2.engine.find(h2.helpBox.script), "f1786 HelpBox shrinking")
            }
            if (f == 1810) {
                assertNull(h2.engine.find(h2.helpBox.script), "f1810 HelpBox closed")
                assertFalse(csState.helpTextActive, "f1810 helpTextActive cleared")
                assertEquals(0, cs.lockCnt, "f1810 ChapterStatusScreen unlocked")
            }
        }
    }

    @Test
    @VerifiesPort("ChapterStatus_LoopKeyHandler")
    fun `chapterStatusLoopKeyHandler handles RIGHT LEFT toggle R help B cancel and A select`() {
        assumeInputs()
        val romBytes = romFile.readBytes()

        // 1) RIGHT (f1310) -> O'Neill (f1325), LEFT (f1330) -> Eirika (f1345), R (f1350).
        val h1 = Harness(ref.run(RUN), romBytes)
        val ew1305 = h1.run.region("f01305", "ewram")
        val iw1305 = h1.run.region("f01305", "iwram")
        val vr1305 = h1.run.region("f01305", "vram")
        h1.seedFrom(ew1305, iw1305, vr1305)
        h1.chapterStatus.setupFont()
        val cs1 = h1.spawnChapterStatusProc(ew1305)
        h1.engine.goto(cs1, 0)

        for (f in 1306..1350) {
            h1.stepFrame(f)
            val csState = cs1.state as ChapterStatusProcState
            if (f == 1310) {
                assertEquals(1, csState.unitIndex, "f1310 RIGHT sets unitIndex = 1")
                assertEquals(
                    listOf(ChapterStatusInput.SONG_SE_SYS_CURSOR_UD1),
                    h1.sounds,
                    "f1310 toggle SFX",
                )
            }
            if (f == 1325) {
                val vr1325 = h1.run.region("f01325", "vram")
                assertArrayEquals(
                    vr1325.copyOfRange(0x17800, 0x17C00),
                    h1.hardware.vram.copyOfRange(0x17800, 0x17C00),
                    "f1325 O'Neill OBJ text strips",
                )
                assertArrayEquals(
                    vr1325.copyOfRange(0x5000, 0x5200),
                    h1.hardware.vram.copyOfRange(0x5000, 0x5200),
                    "f1325 O'Neill BG mini portrait",
                )
            }
            if (f == 1330) {
                assertEquals(0, csState.unitIndex, "f1330 LEFT sets unitIndex = 0")
                assertEquals(
                    listOf(
                        ChapterStatusInput.SONG_SE_SYS_CURSOR_UD1,
                        ChapterStatusInput.SONG_SE_SYS_CURSOR_UD1,
                    ),
                    h1.sounds,
                    "f1330 toggle SFX",
                )
            }
            if (f == 1345) {
                val vr1345 = h1.run.region("f01345", "vram")
                assertArrayEquals(
                    vr1345.copyOfRange(0x17800, 0x17C00),
                    h1.hardware.vram.copyOfRange(0x17800, 0x17C00),
                    "f1345 Eirika OBJ text strips",
                )
            }
            if (f == 1350) {
                assertTrue(csState.helpTextActive, "f1350 R sets helpTextActive = true")
                assertNotNull(h1.engine.find(h1.helpBoxMoveCtrl.script), "f1350 HelpBoxMoveCtrl")
            }
        }

        // 2) B button exit (f1815): plays SONG_SE_SYS_WINDOW_CANSEL1, keeps uid=0, jumps to label 1.
        val h2 = Harness(ref.run(RUN), romBytes)
        val ew1810 = h2.run.region("f01810", "ewram")
        val iw1810 = h2.run.region("f01810", "iwram")
        val vr1810 = h2.run.region("f01810", "vram")
        h2.seedFrom(ew1810, iw1810, vr1810)
        val cs2 = h2.spawnChapterStatusProc(ew1810)
        h2.engine.goto(cs2, 0)
        for (f in 1811..1815) {
            h2.stepFrame(f)
        }
        val cs2State = cs2.state as ChapterStatusProcState
        assertFalse(cs2State.focusUnitOnExit, "f1815 B keeps focusUnitOnExit = false")
        assertEquals(0, h2.statScreenState.getLastStatScreenUid(), "f1815 B keeps uid = 0")
        assertEquals(
            listOf(ChapterStatusInput.SONG_SE_SYS_WINDOW_CANSEL1),
            h2.sounds,
            "f1815 B cancel SFX",
        )
        assertEquals(9, cs2.scrCur, "f1815 B jumps to label 1 (scrCur 9)")

        // 3) RIGHT (f1915) -> A button select (f1935): sets uid=0x81, focusUnitOnExit=true, label 1.
        val h3 = Harness(ref.run(RUN), romBytes)
        val ew1910 = h3.run.region("f01910", "ewram")
        val iw1910 = h3.run.region("f01910", "iwram")
        val vr1910 = h3.run.region("f01910", "vram")
        h3.seedFrom(ew1910, iw1910, vr1910)
        h3.chapterStatus.setupFont()
        val cs3 = h3.spawnChapterStatusProc(ew1910)
        h3.engine.goto(cs3, 0)
        for (f in 1911..1935) {
            h3.stepFrame(f)
        }
        val cs3State = cs3.state as ChapterStatusProcState
        assertEquals(1, cs3State.unitIndex, "f1935 unitIndex == 1")
        assertTrue(cs3State.focusUnitOnExit, "f1935 A sets focusUnitOnExit = true")
        assertEquals(0x81, h3.statScreenState.getLastStatScreenUid(), "f1935 A sets uid = 0x81")
        assertEquals(
            listOf(
                ChapterStatusInput.SONG_SE_SYS_CURSOR_UD1,
                ChapterStatusInput.SONG_SE_SYS_WINDOW_SELECT1,
            ),
            h3.sounds,
            "f1915..1935 toggle and select SFX",
        )
        assertEquals(9, cs3.scrCur, "f1935 A jumps to label 1 (scrCur 9)")
    }

    @Test
    @VerifiesPort("sub_8013F58")
    fun `sub8013F58 runs fast blocking fade to dark matching exit frames`() {
        assumeInputs()
        val romBytes = romFile.readBytes()
        verifyFadeExitWindow(
            romBytes,
            seedFrame = 1810,
            keyFrame = 1815,
            fadeStartFrame = 1816,
            fadeEndFrame = 1824,
        )
        verifyFadeExitWindow(
            romBytes,
            seedFrame = 1930,
            keyFrame = 1935,
            fadeStartFrame = 1936,
            fadeEndFrame = 1944,
        )
    }

    private fun verifyFadeExitWindow(
        romBytes: ByteArray,
        seedFrame: Int,
        keyFrame: Int,
        fadeStartFrame: Int,
        fadeEndFrame: Int,
    ) {
        val h = Harness(ref.run(RUN), romBytes)
        val seedTag = "f%05d".format(seedFrame)
        val ewSeed = h.run.region(seedTag, "ewram")
        val iwSeed = h.run.region(seedTag, "iwram")
        h.seedFrom(ewSeed, iwSeed)
        val cs = h.spawnChapterStatusProc(ewSeed)
        h.engine.goto(cs, 0)

        for (f in (seedFrame + 1)..keyFrame) {
            h.stepFrame(f)
        }
        assertEquals(9, cs.scrCur, "f$keyFrame jumped to label 1")

        for (f in fadeStartFrame..fadeEndFrame) {
            h.stepFrame(f)
            if (f == fadeStartFrame) {
                val ewCap = h.run.region("r%05d".format(f), "ewram")
                val fadeProc = h.engine.find(h.fadeCore.script)
                assertNotNull(fadeProc, "f$f ProcScr_FadeCore active")
                val fadeState = fadeProc!!.state as FadeCore.State
                assertEquals(0x40, fadeState.speed, "f$f fade speed 0x40")
                assertEquals(1, cs.lockCnt, "f$f ProcScr_FadeCore blocks parent")
                for (i in 0 until 32) {
                    assertEquals(
                        ewCap[FADE_STEP - EWRAM + i],
                        h.fadeCore.colorFade.step[i],
                        "f$f gFadeComponentStep[$i]",
                    )
                }
                // In the capture, f1816/f1936 overran VBlank inside ColorFadeTick between pal 9
                // and pal 8 (descending 31..0), so palettes 9..31 already reflect the second tick.
                for (i in 9 * 16 until 0x200) {
                    if (i == 0x17E) continue
                    assertEquals(
                        u16(ewCap, PALETTE_BUFFER - EWRAM + i * 2),
                        h.hardware.palette[i].toInt() and 0xFFFF,
                        "f$f gPaletteBuffer[$i]",
                    )
                }
            }
            if (f == fadeStartFrame + 7) {
                val ewEnd = h.run.region("r%05d".format(fadeEndFrame), "ewram")
                val iwEnd = h.run.region("r%05d".format(fadeEndFrame), "iwram")
                assertNull(h.engine.find(h.fadeCore.script), "f$f ProcScr_FadeCore ended")
                assertEquals(0, cs.lockCnt, "f$f parent unblocked")
                for (i in 0 until 32) {
                    assertEquals(
                        ewEnd[FADE_STEP - EWRAM + i],
                        h.fadeCore.colorFade.step[i],
                        "f$f gFadeComponentStep[$i] vs f$fadeEndFrame",
                    )
                }
                for (i in 0 until 0x200) {
                    // 0x17E (PAL_OBJ_COLOR(7, 14)) is written every frame by IS-6d
                    // UpdateStatusFactionSelectorGlow while ProcScr_StatusScreenSpriteDraw lives.
                    if (i == 0x17E) continue
                    assertEquals(
                        u16(ewEnd, PALETTE_BUFFER - EWRAM + i * 2),
                        h.hardware.palette[i].toInt() and 0xFFFF,
                        "f$f gPaletteBuffer[$i] vs f$fadeEndFrame",
                    )
                }
                assertEquals(0x2000, h.hardware.lcd.dispcnt, "f$f darkenEnd DISPCNT = 0x2000")
                assertEquals(0x08FF, h.hardware.lcd.bldcnt, "f$f darkenEnd BLDCNT = 0x08FF")
                assertEquals(0x10, h.hardware.lcd.blendY, "f$f darkenEnd BLDY = 16")
                assertEquals(u16(iwEnd, LCD_BUFFER - IWRAM + 0x00), h.hardware.lcd.dispcnt)
                assertEquals(u16(iwEnd, LCD_BUFFER - IWRAM + 0x3C), h.hardware.lcd.bldcnt)
                assertEquals(u8(iwEnd, LCD_BUFFER - IWRAM + 0x46), h.hardware.lcd.blendY)
            }
        }
    }

    @Test
    @VerifiesPort("EndMuralBackground")
    fun `endMuralBackground ends ProcScr_SlidingWallBg on chapter status exit`() {
        assumeInputs()
        val romBytes = romFile.readBytes()
        for (exitIdx in 1..2) {
            val h = Harness(ref.run(RUN), romBytes)
            val preExitFrame = if (exitIdx == 1) 1824 else 1944
            val postExitFrame = if (exitIdx == 1) 1825 else 1945
            val ewPre = h.run.region("r%05d".format(preExitFrame), "ewram")
            val iwPre = h.run.region("r%05d".format(preExitFrame), "iwram")
            h.seedFrom(ewPre, iwPre)

            val cs = h.spawnChapterStatusProc(ewPre)
            val muralProc = h.mural.startMuralBackground(cs, 0, 14)
            assertNotNull(h.engine.find(h.mural.script), "exit $exitIdx mural active before EndMuralBackground")
            assertSame(cs, muralProc.parent)

            val procsPre = ProcArrayDump.ofEwram(ewPre, PROC_NAMES)
            assertNotNull(procsPre.find("ProcScr_SlidingWallBg"), "cap f$preExitFrame mural active")

            h.chapterStatus.hooks.endMuralBackground(cs)

            assertNull(h.engine.find(h.mural.script), "exit $exitIdx mural ended")
            val procsPost = ProcArrayDump.ofEwram(
                h.run.region("r%05d".format(postExitFrame), "ewram"),
                PROC_NAMES,
            )
            assertNull(procsPost.find("ProcScr_SlidingWallBg"), "cap f$postExitFrame mural ended")
        }
    }

    @Test
    @VerifiesPort("ChapterStatus_OnEnd")
    fun `chapterStatusOnEnd ends sprite draw and help prompt on both exits`() {
        assumeInputs()
        val romBytes = romFile.readBytes()
        for (idx in 1..2) {
            val h = Harness(ref.run(RUN), romBytes)
            val ewEntry = h.run.region("call_ChapterStatus_OnEnd_${idx}_entry", "ewram")
            val iwEntry = h.run.region("call_ChapterStatus_OnEnd_${idx}_entry", "iwram")
            val ewExit = h.run.region("call_ChapterStatus_OnEnd_${idx}_exit", "ewram")
            h.seedFrom(ewEntry, iwEntry)

            val cs = h.spawnChapterStatusProc(ewEntry)
            val csState = cs.state as ChapterStatusProcState
            assertFalse(csState.restoreStateOnExit, "entry $idx restoreStateOnExit == false")

            val leaderId = csState.units[0]
            val leaderStateBefore = h.units.state(leaderId)

            h.engine.start(h.spriteDrawScript, cs)
            h.helpPromptSprite.startHelpPromptSprite(200, 18, 2, cs)
            assertNotNull(h.engine.find(h.spriteDrawScript), "entry $idx spriteDraw active")
            assertNotNull(h.engine.find(h.helpPromptSprite.script), "entry $idx helpPrompt active")

            h.chapterStatus.hooks.onEnd(cs)

            assertNull(h.engine.find(h.spriteDrawScript), "exit $idx spriteDraw ended")
            assertNull(h.engine.find(h.helpPromptSprite.script), "exit $idx helpPrompt ended")
            assertEquals(leaderStateBefore, h.units.state(leaderId), "exit $idx leader state preserved")

            val procsExit = ProcArrayDump.ofEwram(ewExit, PROC_NAMES)
            assertNull(procsExit.find("ProcScr_StatusScreenSpriteDraw"), "cap exit $idx spriteDraw")
            assertNull(procsExit.find("gProcScr_HelpPromptSpr"), "cap exit $idx helpPrompt")
        }
    }

    @Test
    @VerifiesPort("ChapterStatus_FocusLeaderUnit")
    fun `chapterStatusFocusLeaderUnit matches B-cancel no-op and A-focus cursor move`() {
        assumeInputs()
        val romBytes = romFile.readBytes()

        // 1) B-cancel exit (call_ChapterStatus_FocusLeaderUnit_1_entry, f1838): no-op, cursor (5, 5).
        val h1 = Harness(ref.run(RUN), romBytes)
        val ew1Entry = h1.run.region("call_ChapterStatus_FocusLeaderUnit_1_entry", "ewram")
        val iw1Entry = h1.run.region("call_ChapterStatus_FocusLeaderUnit_1_entry", "iwram")
        val ew1Exit = h1.run.region("call_ChapterStatus_FocusLeaderUnit_1_exit", "ewram")
        val ew1850 = h1.run.region("f01850", "ewram")
        h1.seedFrom(ew1Entry, iw1Entry)
        val cs1 = h1.spawnChapterStatusProc(ew1Entry)
        assertFalse((cs1.state as ChapterStatusProcState).focusUnitOnExit, "B exit focus == false")
        assertEquals(0, h1.statScreenState.getLastStatScreenUid(), "B exit uid == 0")

        h1.chapterStatus.hooks.focusLeaderUnit(cs1)

        assertNull(
            h1.engine.find(h1.resetCursorPosition.adjustsFromXiScript),
            "f1838 B exit does not start gProcScr_ADJUSTSFROMXI",
        )
        assertEquals(5, h1.bmSt.playerCursorX, "f1838 cursor X == 5")
        assertEquals(5, h1.bmSt.playerCursorY, "f1838 cursor Y == 5")
        assertEquals(s16(ew1Exit, BM_ST - EWRAM + 0x14), h1.bmSt.playerCursorX)
        assertEquals(s16(ew1Exit, BM_ST - EWRAM + 0x16), h1.bmSt.playerCursorY)
        assertEquals(s16(ew1850, BM_ST - EWRAM + 0x14), h1.bmSt.playerCursorX)
        assertEquals(s16(ew1850, BM_ST - EWRAM + 0x16), h1.bmSt.playerCursorY)

        // 2) A-focus exit (call_ChapterStatus_FocusLeaderUnit_2_entry, f1957): ADJUSTSFROMXI -> (10, 8).
        val h2 = Harness(ref.run(RUN), romBytes)
        val ew2Entry = h2.run.region("call_ChapterStatus_FocusLeaderUnit_2_entry", "ewram")
        val iw2Entry = h2.run.region("call_ChapterStatus_FocusLeaderUnit_2_entry", "iwram")
        val ew2Exit = h2.run.region("call_ChapterStatus_FocusLeaderUnit_2_exit", "ewram")
        val ew2000 = h2.run.region("f02000", "ewram")
        h2.seedFrom(ew2Entry, iw2Entry)
        val cs2 = h2.spawnChapterStatusProc(ew2Entry)
        h2.bmSt.lock = u8(ew2Entry, BM_ST - EWRAM + 1)
        assertTrue((cs2.state as ChapterStatusProcState).focusUnitOnExit, "A exit focus == true")
        assertEquals(0x81, h2.statScreenState.getLastStatScreenUid(), "A exit uid == 0x81")

        // Advance cs2 to ChapterStatus_FocusLeaderUnit (scrCur = 18) and run one frame.
        h2.engine.goto(cs2, 1)
        cs2.scrCur = 18
        h2.engine.run(h2.engine.root(3))

        val adjProc = h2.engine.find(h2.resetCursorPosition.adjustsFromXiScript)
        assertNotNull(adjProc, "f1957 starts gProcScr_ADJUSTSFROMXI")
        assertEquals(1, cs2.lockCnt, "gProcScr_ADJUSTSFROMXI blocks ChapterStatusScreen")
        assertEquals(10, h2.bmSt.playerCursorX, "f1957 cursor X == 10 (O'Neill)")
        assertEquals(8, h2.bmSt.playerCursorY, "f1957 cursor Y == 8 (O'Neill)")
        assertEquals(s16(ew2Exit, BM_ST - EWRAM + 0x14), h2.bmSt.playerCursorX)
        assertEquals(s16(ew2Exit, BM_ST - EWRAM + 0x16), h2.bmSt.playerCursorY)
        assertEquals(s16(ew2000, BM_ST - EWRAM + 0x14), h2.bmSt.playerCursorX)
        assertEquals(s16(ew2000, BM_ST - EWRAM + 0x16), h2.bmSt.playerCursorY)

        // Next frame (f1958): ADJUSTSFROMXI ends and unlocks cs2; f1959: cs2 calls UnlockGame and ends.
        h2.engine.run(h2.engine.root(3))
        assertNull(h2.engine.find(h2.resetCursorPosition.adjustsFromXiScript), "f1958 ADJUSTSFROMXI ended")
        assertEquals(0, cs2.lockCnt, "f1958 ChapterStatusScreen unlocked")
        h2.engine.run(h2.engine.root(3))
        assertNull(h2.engine.find(h2.chapterStatus.script), "f1959 ChapterStatusScreen ended")
        assertEquals(0, h2.bmSt.lock, "f1959 UnlockGame restored gBmSt.lock == 0")
    }

    private data class HelpExpectation(val node: HelpBoxInfo, val msgId: Int)

    private class Harness(
        val run: ReferenceData.Run,
        romBytes: ByteArray,
    ) {
        val rom = RomView.ofRom(romBytes)
        val engine = ProcEngine()
        val hardware = BgHardware()
        val oam = OamBuffer()
        val sprites = SpriteLayers()
        val keys = KeyStatus()
        val playSt = PlaySt()
        val bmSt = BmSt()
        val units = UnitTable(rom)
        val unitLoader = UnitLoader(units, rom, { 0 }, RngService(), { false })
        val chapterData = ChapterData(rom)
        val map = BmMap(rom, chapterData, bmSt)
        val camMove = CamMove(engine, bmSt)
        val fade = ScreenFade(engine, hardware.lcd)
        val fadeCore = FadeCore(engine, hardware)
        val uiHand = UiHand(rom, sprites)
        val unitSprites = UnitSprites(rom, hardware, bmSt)
        val helpPromptSprite = HelpPromptSprite(engine, sprites, hardware, rom)
        val mural = MuralBackground(engine, rom, hardware)
        val statScreenState = StatScreenState()
        val resetCursorPosition = ResetCursorPosition(
            engine = engine,
            bm = bmSt,
            playSt = playSt,
            units = units,
            camMove = camMove,
            nodes = NoNodes,
        ).apply {
            getLastStatScreenUid = statScreenState::getLastStatScreenUid
        }
        val spriteDrawScript = ProcScript("ProcScr_StatusScreenSpriteDraw", listOf(block()))
        val sounds = mutableListOf<Int>()
        var clock = 0

        private val textHost = object : TextHost {
            override fun language(): Int = 1

            override fun applyTextPalette(talk: Boolean, palid: Int) {
                val palAddr = PAL_TEXT + if (talk) 0x20 else 0
                val base = palid * 16
                for (i in 0 until 16) {
                    hardware.palette[base + i] = rom.u16(palAddr + 2 * i).toShort()
                }
                hardware.palette[base] = 0
                hardware.enablePaletteSync()
            }

            override fun readVram32(addr: Int): Int {
                val offset = addr - VRAM_BASE
                return (hardware.vram[offset].toInt() and 0xFF) or
                    ((hardware.vram[offset + 1].toInt() and 0xFF) shl 8) or
                    ((hardware.vram[offset + 2].toInt() and 0xFF) shl 16) or
                    ((hardware.vram[offset + 3].toInt() and 0xFF) shl 24)
            }

            override fun writeVram32(addr: Int, value: Int) {
                val offset = addr - VRAM_BASE
                for (k in 0..3) {
                    hardware.vram[offset + k] = (value shr (8 * k)).toByte()
                }
            }

            override fun clearVram(dest: Int, byteCount: Int) {
                hardware.vram.fill(0, dest - VRAM_BASE, dest - VRAM_BASE + byteCount)
            }
        }

        val text = TextSystem(romBytes, textHost, Fe8Text.CONFIG)
        val messages: MsgStrings
        val playerInterface: PlayerInterface
        val helpBox: HelpBox
        val helpBoxMoveCtrl: HelpBoxMoveCtrl
        val chapterStatusHelp: ChapterStatusHelp
        val chapterStatus: ChapterStatusScreen
        val chapterStatusText: ChapterStatusText
        val chapterStatusInput: ChapterStatusInput

        init {
            val root = u32(romBytes, 0x0815D488 - ROM_BASE) - ROM_BASE
            messages = MsgStrings(
                romBytes,
                MsgHuffman(romBytes, 0x0815A72C - ROM_BASE, root),
                0x0815D48C - ROM_BASE,
            )
            playerInterface = PlayerInterface(
                engine = engine,
                bm = bmSt,
                playSt = playSt,
                units = units,
                rom = rom,
                hw = hardware,
                oam = oam,
                text = text,
                messages = messages,
                camMoveScript = camMove.script,
                greenText = GreenText(engine, rom, hardware) { clock },
            )
            val specialPrefix = MsgSpecialPrefix(rom, messages, playSt) { 0 }
            helpBox = HelpBox(
                engine = engine,
                layers = sprites,
                hardware = hardware,
                rom = rom,
                text = text,
                helpPrompt = helpPromptSprite,
                messages = messages,
                textSpeed = { playSt.textSpeed },
            )
            helpBox.hooks.playSoundEffect = { sounds += it }
            helpBox.hooks.stringInsertSpecialPrefix = specialPrefix::stringInsertSpecialPrefixByCtrl
            helpBoxMoveCtrl = HelpBoxMoveCtrl(
                engine = engine,
                helpBox = helpBox,
                uiHand = uiHand,
                hooks = HelpBoxMoveCtrl.Hooks(
                    newKeys = { keys.newKeys },
                    repeatedKeys = { keys.repeatedKeys },
                    gameClock = { clock },
                    playSoundEffect = { sounds += it },
                ),
            )
            chapterStatusHelp = ChapterStatusHelp(helpBox, helpBoxMoveCtrl)
            chapterStatus = ChapterStatusScreen(
                engine = engine,
                rom = rom,
                hardware = hardware,
                playSt = playSt,
                units = units,
                text = text,
                fade = fade,
                helpPromptSprite = helpPromptSprite,
                unitSprites = unitSprites,
                battleMapNodes = NoNodes,
            )
            chapterStatusText = ChapterStatusText(
                rom = rom,
                hardware = hardware,
                playSt = playSt,
                units = units,
                unitLoader = unitLoader,
                chapterData = chapterData,
                text = text,
                messages = messages,
                unitSprites = unitSprites,
                battleMapNodes = NoNodes,
                statusScreenSt = chapterStatus.statusScreenSt,
                setupFont = chapterStatus::setupFont,
                putFaceChibi = playerInterface::putFaceChibi,
            )
            chapterStatusInput = ChapterStatusInput(
                engine = engine,
                keys = keys,
                units = units,
                statScreenState = statScreenState,
                helpPromptSprite = helpPromptSprite,
                startChapterStatusHelpBox = chapterStatusHelp::startChapterStatusHelpBox,
                drawChapterStatusTextForUnit = chapterStatusText::drawChapterStatusTextForUnit,
                statusScreenSpriteDrawScript = { spriteDrawScript },
                adjustsFromXiScript = { resetCursorPosition.adjustsFromXiScript },
                playSoundEffect = { sounds += it },
            )
            chapterStatus.hooks.lockGame = {
                bmSt.lock = (bmSt.lock + 1) and 0xFF
            }
            chapterStatus.hooks.unlockGame = {
                bmSt.lock = (bmSt.lock - 1) and 0xFF
            }
            chapterStatus.hooks.bMapDispResume = {
                bmSt.gameGfxSemaphore = 0
            }
            chapterStatus.hooks.drawText = chapterStatusText::drawText
            chapterStatus.hooks.loopKeyHandler = chapterStatusInput::loopKeyHandler
            chapterStatus.hooks.onEnd = chapterStatusInput::onEnd
            chapterStatus.hooks.focusLeaderUnit = chapterStatusInput::focusLeaderUnit
            chapterStatus.hooks.sub8013F58 = fadeCore::startFastFadeToDark
            chapterStatus.hooks.endMuralBackground = { mural.endMuralBackground() }
            chapterStatus.hooks.statusScreenSpriteDrawScript = { spriteDrawScript }
        }

        fun seedFrom(ewram: ByteArray, iwram: ByteArray, vram: ByteArray? = null) {
            playSt.decode(ewram, PLAY_ST - EWRAM)
            bmSt.decode(ewram, BM_ST - EWRAM)
            map.initChapterMap(playSt.chapterIndex)
            units.loadFrom(ewram)
            for (bg in 0..3) {
                val at = BG0_BUFFER - EWRAM + bg * 0x800
                val buf = hardware.mapBuffer(bg)
                for (i in buf.indices) {
                    buf[i] = u16(ewram, at + 2 * i).toShort()
                }
            }
            for (i in 0 until 0x200) {
                hardware.palette[i] = u16(ewram, PALETTE_BUFFER - EWRAM + 2 * i).toShort()
            }
            ewram.copyInto(
                fadeCore.colorFade.step,
                0,
                FADE_STEP - EWRAM,
                FADE_STEP - EWRAM + 32,
            )
            ewram.copyInto(
                fadeCore.colorFade.components,
                0,
                FADE_COMPONENTS - EWRAM,
                FADE_COMPONENTS - EWRAM + 512 * 3,
            )
            hardware.lcd.readFrom(iwram, LCD_BUFFER - IWRAM)
            keys.readFrom(ewram, KEY_STATUS - EWRAM)
            clock = u32(iwram, CLOCK - IWRAM)
            uiHand.prevX = s16(ewram, HAND_PREV - EWRAM)
            uiHand.prevY = s16(ewram, HAND_PREV - EWRAM + 2)
            uiHand.prevClockFrame = u32(ewram, HAND_PREV - EWRAM + 4)
            statScreenState.setLastStatScreenUid(ewram[STATSCREEN_INFO - EWRAM + 1].toInt() and 0xFF)
            if (vram != null) {
                vram.copyInto(hardware.vram)
            }
            text.initTextFont(
                null,
                TextSystem.VRAM_DEFAULT,
                TextSystem.CHR_DEFAULT,
                TextSystem.PAL_DEFAULT,
            )
            text.activeFont.chrCounter = u16(ewram, DEFAULT_FONT - EWRAM + 0x12)
            text.loadSpecialCharList(ewram, SPECIAL_CHAR_LIST - EWRAM)
        }

        fun spawnChapterStatusProc(ewram: ByteArray): Proc {
            val dump = ProcArrayDump.ofEwram(ewram, PROC_NAMES)
            val capCs = dump.find("gProcScr_ChapterStatusScreen")!!
            val cs = engine.start(chapterStatus.script, 3)
            val state = cs.state as ChapterStatusProcState
            state.restoreStateOnExit = capCs.u8(0x29) != 0
            state.focusUnitOnExit = capCs.u8(0x2A) != 0
            state.timesCompleted = capCs.u8(0x2B)
            state.numObjectiveTextLines = capCs.u8(0x2C)
            state.unk2d = capCs.u8(0x2D)
            state.unitIndex = capCs.u8(0x2E)
            state.unitIndexPrev = capCs.u8(0x2F)
            state.numAllyUnits = capCs.u8(0x30)
            state.numEnemyUnits = capCs.u8(0x31)
            state.units[0] = unitIdFromPtr(capCs.u32(0x34))
            state.units[1] = unitIdFromPtr(capCs.u32(0x38))
            state.unk3c = capCs.u16(0x3C)
            state.helpTextActive = capCs.u8(0x3E) != 0
            state.unk3f = capCs.u8(0x3F)
            state.timer = capCs.u8(0x40)
            return cs
        }

        fun stepFrame(frame: Int) {
            keys.update(run.inputs[frame - 1])
            clock++
            sprites.clear()
            engine.run(engine.root(3))
        }

        fun flushLayersToOam() {
            oam.clear(0, OamBuffer.OBJ_COUNT)
            oam.hiPut = 0
            for (layer in sprites.layers.indices) {
                sprites.pushLayerObjects(layer) { entry ->
                    oam.putHi(entry.oam1, entry.oam0, entry.obj!!.data, entry.oam2)
                }
            }
        }

        fun helpNodesByAddress(): Map<Int, HelpBoxInfo> = mapOf(
            0x08A01CC4 to chapterStatusHelp.helpInfoGoal,
            0x08A01CE0 to chapterStatusHelp.helpInfoTurnCount,
            0x08A01CFC to chapterStatusHelp.helpInfoFunds,
            0x08A01D18 to chapterStatusHelp.helpInfoAllyUnits,
            0x08A01D34 to chapterStatusHelp.helpInfoEnemyUnits,
            0x08A01D50 to chapterStatusHelp.helpInfoLeader,
            0x08A01D6C to chapterStatusHelp.helpInfoTimePlayed,
        )

        private fun unitIdFromPtr(ptr: Int): Int {
            if (ptr == 0) return 0
            val off = ptr - UnitTable.BLUE_ADDRESS
            val slot = off / UnitTable.UNIT_SIZE
            return when {
                slot < UnitTable.BLUE_COUNT -> 0x01 + slot
                slot < UnitTable.BLUE_COUNT + UnitTable.RED_COUNT ->
                    0x81 + (slot - UnitTable.BLUE_COUNT)
                else -> 0
            }
        }
    }

    private object NoNodes : BattleMapNodes {
        override fun chapterId(node: Int): Int = error("story chapter reads no node")
        override fun isCleared(node: Int): Boolean = error("story chapter reads no node")
        override fun encounters(node: Int): Int = error("story chapter reads no node")
        override fun placementFlag(node: Int): Int = error("story chapter reads no node")
    }

    private companion object {
        const val RUN = "ram_trace_prologue_status"
        const val EWRAM = 0x02000000
        const val IWRAM = 0x03000000
        const val VRAM_BASE = 0x06000000
        const val ROM_BASE = 0x08000000

        const val FADE_STEP = 0x02022288
        const val FADE_COMPONENTS = 0x020222A8
        const val PALETTE_BUFFER = 0x020228A8
        const val BG0_BUFFER = 0x02022CA8
        const val KEY_STATUS = 0x02024CC0
        const val DEFAULT_FONT = 0x02028E58
        const val SPECIAL_CHAR_LIST = 0x02028E78
        const val BM_ST = 0x0202BCB0
        const val PLAY_ST = 0x0202BCF0
        const val HAND_PREV = 0x0203DDE0
        const val STATSCREEN_INFO = 0x0203E764
        const val LCD_BUFFER = 0x03003080
        const val CLOCK = 0x03000014

        const val PAL_TEXT = 0x0859EF00

        val PROC_NAMES = mapOf(
            0x08A01B54 to "gProcScr_ChapterStatusScreen",
            0x08A01CA4 to "ProcScr_StatusScreenSpriteDraw",
            0x08A00B20 to "gProcScr_HelpPromptSpr",
            0x08A006E4 to "ProcScr_SlidingWallBg",
            0x08A00AD0 to "gProcScr_HelpBoxMoveCtrl",
            0x08A00A98 to "gProcScr_HelpBox",
            0x0859A0A4 to "ProcScr_FadeCore",
            0x0859AE18 to "gProcScr_ADJUSTSFROMXI",
        )

        fun u8(b: ByteArray, o: Int) = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int) = u8(b, o) or (u8(b, o + 1) shl 8)
        fun s16(b: ByteArray, o: Int): Int = u16(b, o).toShort().toInt()
        fun u32(b: ByteArray, o: Int) = u16(b, o) or (u16(b, o + 2) shl 16)

        fun findOwnUiHand(oam: OamBuffer): List<Int>? {
            for (i in 0 until oam.hiPut / 4) {
                val a0 = oam.buffer[i * 4].toInt() and 0xFFFF
                val a1 = oam.buffer[i * 4 + 1].toInt() and 0xFFFF
                val a2 = oam.buffer[i * 4 + 2].toInt() and 0xFFFF
                if ((a0 and 0x0300) != 0x0200 && a2 == 0 && (a1 and 0xC000) == 0x4000) {
                    var x = a1 and 0x1FF
                    if (x >= 256) x -= 512
                    return listOf(x, a0 and 0xFF, a2)
                }
            }
            return null
        }

        fun findCapUiHand(oam: ByteArray): List<Int>? {
            for (i in 0 until 128) {
                val a0 = u16(oam, i * 8)
                if ((a0 and 0x0300) == 0x0200) continue
                val a1 = u16(oam, i * 8 + 2)
                val a2 = u16(oam, i * 8 + 4)
                if (a2 == 0 && (a1 and 0xC000) == 0x4000) {
                    var x = a1 and 0x1FF
                    if (x >= 256) x -= 512
                    return listOf(x, a0 and 0xFF, a2)
                }
            }
            return null
        }
    }
}
