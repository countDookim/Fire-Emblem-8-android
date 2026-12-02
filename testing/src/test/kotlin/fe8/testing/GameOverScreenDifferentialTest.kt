package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.bm.GameOverScreen
import fe8.game.bm.ScreenFogEffect
import gba.core.VerifiesPort
import gba.core.sram.SaveStorage
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.block
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.yield
import gbafe.render.BgHardware
import gbafe.render.ColorFade
import gbafe.render.LcdControl
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/**
 * Differential test of the game over screen set-up and scroll (`PC-8a`) on
 * `ram_trace_prologue_gameover` (PC-cap2), `f5953..6293` (the scroll runs to the pass of `f6292`,
 * the screen proc ends in the next, PC-8b). The fades (`LoopFadeIn` from f5954 on,
 * `LoopFadeOut`) and the teardown are PC-8b and `GameOverScreenHBlank` is PC-8h: stand-ins here,
 * so the palette is compared only where no fade step has run yet (the state after the set-up) and
 * the screen proc is never ended.
 *
 * Alignment: the capture's `f5953` is taken inside the long pass that starts the screen
 * (`StartGameOverScreen` runs `GameOverScreen_Init`, which spans a VBlank: `GameOverScreen`
 * exists but not its scroll child, the `BmGameOver` cursor is still on `PROC_YIELD`). The port
 * runs that pass atomically in step 5953, which is compared with the dump of `f5954`, and every
 * later step `f` with the dump of `f + 1` (the same shift as the chapter intro's
 * `ChapterIntroDifferentialTest`); the I/O register watch is one dump later again (the buffer is
 * copied to the registers in the following VBlank). The sim starts from the dump of `f5952`
 * (VRAM, palette, tilemap buffers, `gLCDControlBuffer`, fade state) and starts the screen from a
 * stand-in for `ProcScr_BmGameOver` (a child of a blocking stand-in for the event engine) the
 * frame after, as the real script does.
 */
@Timeout(120)
class GameOverScreenDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    private inner class Sim(
        runName: String = RUN,
        private val clockShift: Int = CLOCK_SHIFT,
        private val keysShift: Int = KEYS_SHIFT,
    ) {
        val run = ref.run(runName)
        val dumps = run.dumps.entries.associate { it.value to it.key }
        val procNames = ProcArrayDump.romNames()
        val procs = run.watch("procs")
        val io = run.watch("displayio")
        val rom = RomView.ofRom(romFile.readBytes())
        val engine = ProcEngine()
        val hardware = BgHardware()
        val colorFade = ColorFade(hardware.palette)
        val clock = run.watch("clock")
        val keys = run.watch("keys")
        val pal = run.watch("pal")

        /** The port's step being run; the capture's clock and keys may be shifted by one dump. */
        var now = FIRST
        var steps = FIRST
        var suspends = 0
        var fadeOuts = 0
        var bgms = 0
        var endAllMus = 0
        val screen = GameOverScreen(
            engine, hardware, colorFade, rom,
            object : GameOverScreen.Hooks {
                override fun bMapDispSuspend() {
                    suspends++
                }

                override fun startGameOverBgm() {
                    bgms++
                }

                override fun endAllMus() {
                    endAllMus++
                }

                override fun gameClock(): Int = clock.u32(now + clockShift, 0)

                override fun newKeys(): Int = keys.u16(now + keysShift, 8)

                override fun fadeOutBgm(speed: Int) {
                    assertEquals(4, speed, "Sound_FadeOutBGM speed")
                    fadeOuts++
                }
            },
        )

        fun ewram(frame: Int): ByteArray = run.region(dumps.getValue(frame), "ewram")

        private fun loadBuffersFromDump(ewramDump: ByteArray, iwramDump: ByteArray) {
            hardware.setupBackgrounds(null) // the tilemap destinations; the rest is overwritten
            hardware.lcd.readFrom(iwramDump, LCD_BUFFER - IWRAM)
            for (i in 0 until 512) {
                hardware.palette[i] = u16(ewramDump, PALETTE - EWRAM + 2 * i).toShort()
            }
            for (bg in 0..3) {
                val at = BG_BUFFERS[bg] - EWRAM
                for (i in 0 until 0x400) {
                    hardware.mapBuffer(bg)[i] = u16(ewramDump, at + 2 * i).toShort()
                }
            }
            ewramDump.copyInto(colorFade.step, 0, FADE_STEP - EWRAM, FADE_STEP - EWRAM + 32)
            ewramDump.copyInto(
                colorFade.components, 0, FADE_COMPONENTS - EWRAM,
                FADE_COMPONENTS - EWRAM + 0x600,
            )
        }

        fun seed() {
            val e = ewram(SEED)
            loadBuffersFromDump(e, run.region(dumps.getValue(SEED), "iwram"))
            // The capture has no running fades at f5952: poison every step so that only
            // MaybeResetSomePal can clear the ones the set-up does not restart.
            colorFade.step.fill(1)
            run.region(dumps.getValue(SEED), "vram").copyInto(hardware.vram)
            val parent = engine.start(ProcScript("event", listOf(block(), end())), 3)
            // ProcScr_BmGameOver at its StartGameOverScreen call: runs in the next walk.
            engine.startBlocking(
                ProcScript(
                    "BmGameOver",
                    listOf(
                        yield(),
                        call(ProcFunc { screen.startGameOverScreen(it) }),
                        block(),
                        end(),
                    ),
                ),
                parent,
            )
        }

        fun seedTimeout() {
            val e = ewram(TIMEOUT_SEED)
            val iw = run.region(dumps.getValue(TIMEOUT_SEED), "iwram")
            val parent = engine.start(ProcScript("event", listOf(block(), end())), 3)
            val bmGameOver = engine.startBlocking(
                ProcScript("BmGameOver", listOf(block(), end())),
                parent,
            )!!
            screen.startGameOverScreen(bmGameOver)
            suspends = 0
            bgms = 0
            endAllMus = 0

            // Overwrite hardware/fade buffers with the r06119 snapshot after init() ran.
            loadBuffersFromDump(e, iw)
            val palSeed = pal.step(TIMEOUT_FIRST)
            for (i in 0 until 512) hardware.paletteRam[i] = u16(palSeed, 2 * i).toShort()
            run.region(dumps.getValue(6130), "vram").copyInto(hardware.vram)
            hardware.modifiedBgs = 0
            hardware.modifiedPalette = false

            val capProcs = ProcArrayDump.ofEwram(e, procNames)
            val capScreen = capProcs.find("ProcScr_GameOverScreen")!!
            val ourScreen = engine.find(screen.script)!!
            assertEquals(capScreen.scrCur, ourScreen.scrCur, "seed screen scrCur")
            (ourScreen.state as GameOverScreen.State).apply {
                counter1 = s16(capScreen.u16(0x4C))
                counter2 = s16(capScreen.u16(0x4E))
            }

            val capScroll = capProcs.find("ProcScr_GameOverScreen_RandomScroll")!!
            val ourScroll = engine.find(screen.scrollScript)!!
            assertEquals(capScroll.scrCur, ourScroll.scrCur, "seed scroll scrCur")
            (ourScroll.state as GameOverScreen.ScrollState).apply {
                bg2Xdiff = capScroll.u32(0x34)
                bg2Ydiff = capScroll.u32(0x38)
                bg3Xdiff = capScroll.u32(0x3C)
                bg3Ydiff = capScroll.u32(0x40)
                bg2Xpos = s16(capScroll.u16(0x64))
                bg2Ypos = s16(capScroll.u16(0x66))
                bg3Xpos = s16(capScroll.u16(0x68))
                bg3Ypos = s16(capScroll.u16(0x6A))
            }

            steps = TIMEOUT_FIRST
            now = TIMEOUT_FIRST
        }

        /** One pass: the proc trees, then the VBlank sync. */
        fun step() {
            now = steps++
            for (tree in 0 until 8) engine.run(engine.root(tree))
            hardware.flushBackgrounds()
        }

        fun assertPaletteRam(palStep: Int, at: String) {
            val palRam = pal.step(palStep)
            for (i in 0 until 512) {
                assertEquals(
                    u16(palRam, 2 * i),
                    hardware.paletteRam[i].toInt() and 0xFFFF,
                    "$at palette RAM[$i]",
                )
            }
        }

        fun assertScrollIo(ioStep: Int, at: String) {
            val lcd = hardware.lcd
            assertEquals(io.u16(ioStep, IO_BG2HOFS), lcd.bgHofs[2] and 0x1FF, "$at BG2HOFS")
            assertEquals(io.u16(ioStep, IO_BG2HOFS + 2), lcd.bgVofs[2] and 0x1FF, "$at BG2VOFS")
            assertEquals(io.u16(ioStep, IO_BG3HOFS), lcd.bgHofs[3] and 0x1FF, "$at BG3HOFS")
            assertEquals(io.u16(ioStep, IO_BG3HOFS + 2), lcd.bgVofs[3] and 0x1FF, "$at BG3VOFS")
        }

        fun assertDisplayIo(ioStep: Int, at: String) {
            val lcd = hardware.lcd
            assertEquals(io.u16(ioStep, IO_DISPCNT), lcd.dispcnt, "$at DISPCNT")
            assertEquals(io.u16(ioStep, IO_BLDY), lcd.blendY, "$at BLDY")
        }

        fun assertColorFadeAndPalette(ewramDump: ByteArray, at: String) {
            for (i in 0 until 512) {
                assertEquals(
                    u16(ewramDump, PALETTE - EWRAM + 2 * i),
                    hardware.palette[i].toInt() and 0xFFFF,
                    "$at palette buffer[$i]",
                )
            }
            for (i in 0 until 32) {
                assertEquals(ewramDump[FADE_STEP - EWRAM + i], colorFade.step[i], "$at fade step $i")
            }
            for (i in 0 until 0x600) {
                assertEquals(
                    ewramDump[FADE_COMPONENTS - EWRAM + i],
                    colorFade.components[i],
                    "$at fade component $i",
                )
            }
        }

        fun dumpOrNull(f: Int) = dumps[f]

        fun dump(f: Int) = ProcArrayDump.ofWatch(procs, f, procNames)
    }

    @Test
    @VerifiesPort(
        "StartGameOverScreen", "GameOverScreen_RandomScroll_Init",
        "GameOverScreen_RandomScroll_Loop",
    )
    fun `screen start and scroll match PC-cap2 procs and BG2 BG3 scroll every frame`() {
        val sim = begin() ?: return
        for (f in FIRST..LAST) {
            sim.step()
            val d = sim.dump(f + 1)
            val at = "f$f"
            assertNotNull(sim.engine.find(sim.screen.script), "$at screen proc")
            val scrollProc = d.find("ProcScr_GameOverScreen_RandomScroll")
            assertNotNull(scrollProc, "$at captured scroll proc (dump ${f + 1})")
            val ours = sim.engine.find(sim.screen.scrollScript)
            assertNotNull(ours, "$at scroll proc")
            val state = ours!!.state as GameOverScreen.ScrollState
            val orig = scrollProc!!
            assertEquals(orig.u32(0x34), state.bg2Xdiff, "$at bg2_xdiff")
            assertEquals(orig.u32(0x38), state.bg2Ydiff, "$at bg2_ydiff")
            assertEquals(orig.u32(0x3C), state.bg3Xdiff, "$at bg3_xdiff")
            assertEquals(orig.u32(0x40), state.bg3Ydiff, "$at bg3_ydiff")
            assertEquals(s16(orig.u16(0x64)), state.bg2Xpos, "$at bg2_xpos")
            assertEquals(s16(orig.u16(0x66)), state.bg2Ypos, "$at bg2_ypos")
            assertEquals(s16(orig.u16(0x68)), state.bg3Xpos, "$at bg3_xpos")
            assertEquals(s16(orig.u16(0x6A)), state.bg3Ypos, "$at bg3_ypos")
            // The registers follow the buffer one dump later.
            sim.assertScrollIo(f + 2, at)
            // Start 1234,5678 / 6346,8536, steps 46,-90 / -16,-53, one step per frame.
            val k = f - FIRST + 1
            assertEquals(1234 + 46 * k, state.bg2Xpos, "$at formula")
            assertEquals(8536 - 53 * k, state.bg3Ypos, "$at formula")
        }
        assertEquals(1, sim.suspends, "BMapDispSuspend once")
        assertEquals(1, sim.bgms, "StartBgm once")
        assertEquals(1, sim.endAllMus, "EndAllMus once")
    }

    @Test
    @VerifiesPort(
        "GameOverScreen_LoopFadeIn", "GameOverScreen_BeginIdle", "GameOverScreen_LoopIdle",
        "GameOverScreen_BeginFadeOut", "GameOverScreen_LoopFadeOut", "GameOverScreen_End",
    )
    fun `fades idle and teardown match PC-cap2 counters palette fade state and procs`() {
        val sim = begin() ?: return
        var fadeSteps = 0
        var palettesCompared = 0
        var fadeStateCompared = 0
        var lastCounter1 = Int.MIN_VALUE
        var endedAt = -1
        for (f in FIRST..LAST_TEARDOWN) {
            sim.step()
            val at = "f$f"
            val d = sim.dump(f + 1)
            val want = d.find("ProcScr_GameOverScreen")
            val ours = sim.engine.find(sim.screen.script)
            assertEquals(want != null, ours != null, "$at screen proc presence (dump ${f + 1})")
            assertEquals(
                d.find("ProcScr_GameOverScreen_RandomScroll") != null,
                sim.engine.find(sim.screen.scrollScript) != null, "$at scroll proc presence",
            )
            if (want != null) {
                val state = ours!!.state as GameOverScreen.State
                assertEquals(s16(want.u16(0x4C)), state.counter1, "$at counter1")
                if (state.counter2 != 0) {
                    assertEquals(s16(want.u16(0x4E)), state.counter2, "$at counter2")
                }
                if (state.counter1 != lastCounter1) fadeSteps++
                lastCounter1 = state.counter1
            } else if (endedAt < 0) {
                endedAt = f + 1
            }
            // The palette RAM follows the buffer one dump later.
            // Past f6293 the capture's palette belongs to the next scene (not this screen's).
            if (f <= LAST_PALETTE) {
                sim.assertPaletteRam(f + 2, at)
                palettesCompared++
            }
            sim.assertDisplayIo(f + 2, at)
            sim.dumpOrNull(f + 1)?.takeIf { f <= LAST_PALETTE }?.let { key ->
                sim.assertColorFadeAndPalette(sim.run.region(key, "ewram"), at)
                fadeStateCompared++
            }
        }
        assertNull(sim.hardware.hblank.primary, "End removes the primary HBlank handler")
        assertNull(sim.hardware.hblank.secondary, "secondary HBlank handler")
        assertEquals(6294, endedAt, "the screen proc is gone at the dump of f6294")
        assertEquals(1, sim.fadeOuts, "Sound_FadeOutBGM once")
        assertTrue(fadeSteps >= 22 + 33, "counter1 changes: $fadeSteps")
        assertTrue(palettesCompared > 300 && fadeStateCompared > 50,
            "compared $palettesCompared palettes, $fadeStateCompared fade states")
    }

    @Test
    @VerifiesPort(
        "GameOverScreen_Init", "PutScreenFogEffect", "PutScreenFogEffectOverlayed",
        "MaybeResetSomePal", "MaybeSmoothChangeSomePal",
    )
    fun `init matches PC-cap2 tilemaps VRAM palette fade state LCD and procs`() {
        val sim = begin() ?: return
        sim.step() // f5953
        val key = sim.dumps.getValue(FIRST + 1)
        val e = sim.run.region(key, "ewram")
        val lcdWant = LcdControl().also {
            it.readFrom(sim.run.region(key, "iwram"), LCD_BUFFER - IWRAM)
        }
        val lcd = sim.hardware.lcd
        assertEquals(lcdWant.dispcnt, lcd.dispcnt, "dispcnt")
        assertEquals(lcdWant.dispstat, lcd.dispstat, "dispstat (HBlank IRQ enable)")
        for (bg in 0..3) {
            assertEquals(lcdWant.bgCnt[bg], lcd.bgCnt[bg], "bgcnt$bg")
            assertEquals(lcdWant.bgHofs[bg], lcd.bgHofs[bg], "hofs$bg")
            assertEquals(lcdWant.bgVofs[bg], lcd.bgVofs[bg], "vofs$bg")
        }
        assertEquals(lcdWant.wincnt, lcd.wincnt, "wincnt")
        assertEquals(lcdWant.bldcnt, lcd.bldcnt, "bldcnt")
        assertEquals(lcdWant.blendCoeffA, lcd.blendCoeffA, "blendCoeffA")
        assertEquals(lcdWant.blendCoeffB, lcd.blendCoeffB, "blendCoeffB")
        assertEquals(lcdWant.blendY, lcd.blendY, "blendY")
        for (bg in 0..3) {
            val at = BG_BUFFERS[bg] - EWRAM
            for (i in 0 until 0x400) {
                assertEquals(u16(e, at + 2 * i), sim.hardware.mapBuffer(bg)[i].toInt() and 0xFFFF,
                    "BG$bg tilemap[$i]")
            }
        }
        sim.assertColorFadeAndPalette(e, "init")
        // The palette RAM and VRAM (tilemaps) are copied in the following VBlank: one dump later.
        val syncKey = sim.dumps.getValue(FIRST + 2)
        val palRam = sim.run.region(syncKey, "pal")
        for (i in 0 until 512) {
            assertEquals(u16(palRam, 2 * i), sim.hardware.paletteRam[i].toInt() and 0xFFFF,
                "palette RAM[$i]")
        }
        val vram = sim.run.region(syncKey, "vram")
        for (i in 0 until BgHardware.VRAM_SIZE) {
            assertEquals(vram[i], sim.hardware.vram[i], "VRAM +${Integer.toHexString(i)}")
        }
        val screen = sim.dump(FIRST + 1).find("ProcScr_GameOverScreen")!!
        assertEquals(21, s16(screen.u16(0x4C)), "counter1 after the set-up")
        val ourScreen = sim.engine.find(sim.screen.script)!!.state as GameOverScreen.State
        assertEquals(21, ourScreen.counter1)
    }

    @Test
    @VerifiesPort("PutScreenFogEffect", "PutScreenFogEffectOverlayed")
    fun `fog tilemaps match the BG2 and BG3 buffers of PC-cap2`() {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val run = ref.run(RUN)
        val dumps = run.dumps.entries.associate { it.value to it.key }
        val e = run.region(dumps.getValue(FIRST + 1), "ewram")
        val bg2 = ShortArray(0x400)
        val bg3 = ShortArray(0x400)
        ScreenFogEffect.putScreenFogEffectOverlayed(bg2)
        ScreenFogEffect.putScreenFogEffect(bg3)
        for (i in 0 until 0x400) {
            val at2 = BG_BUFFERS[2] - EWRAM + 2 * i
            val at3 = BG_BUFFERS[3] - EWRAM + 2 * i
            assertEquals(u16(e, at2), bg2[i].toInt() and 0xFFFF, "BG2[$i]")
            assertEquals(u16(e, at3), bg3[i].toInt() and 0xFFFF, "BG3[$i]")
        }
    }

    @Test
    fun `lcd buffer matches the dumps in the scroll window`() {
        val sim = begin() ?: return
        var compared = 0
        for (f in FIRST..LAST) {
            sim.step()
            val key = sim.dumps[f + 1] ?: continue
            val want = LcdControl().also {
                it.readFrom(sim.run.region(key, "iwram"), LCD_BUFFER - IWRAM)
            }
            val lcd = sim.hardware.lcd
            for (bg in 2..3) {
                assertEquals(want.bgHofs[bg], lcd.bgHofs[bg], "f$f hofs$bg")
                assertEquals(want.bgVofs[bg], lcd.bgVofs[bg], "f$f vofs$bg")
            }
            assertEquals(want.bldcnt, lcd.bldcnt, "f$f bldcnt")
            assertEquals(want.blendCoeffA, lcd.blendCoeffA, "f$f blendCoeffA")
            assertEquals(want.blendCoeffB, lcd.blendCoeffB, "f$f blendCoeffB")
            assertEquals(want.dispcnt, lcd.dispcnt, "f$f dispcnt")
            compared++
        }
        assertTrue(compared > 60, "dumps compared: $compared")
    }

    @Test
    @VerifiesPort("GameOverScreen_LoopIdle", "ProcScr_GameOverScreen")
    fun `idle timeout path and teardown match ram_trace_prologue_gameover_timeout`() {
        val sim = beginTimeout() ?: return
        sim.assertPaletteRam(TIMEOUT_FIRST, "seed")
        var endedAt = -1
        var seen1499 = false
        var seen0 = false
        var seenNeg1 = false
        val checkedDumps = HashSet<Int>()
        for (f in TIMEOUT_FIRST..TIMEOUT_LAST_TEARDOWN) {
            sim.step()
            val at = "f$f"
            val d = sim.dump(f)
            val want = d.find("ProcScr_GameOverScreen")
            val ours = sim.engine.find(sim.screen.script)
            assertEquals(want != null, ours != null, "$at screen proc presence")
            val wantScroll = d.find("ProcScr_GameOverScreen_RandomScroll")
            val ourScroll = sim.engine.find(sim.screen.scrollScript)
            assertEquals(wantScroll != null, ourScroll != null, "$at scroll proc presence")
            if (want != null) {
                val state = ours!!.state as GameOverScreen.State
                assertEquals(want.scrCur, ours.scrCur, "$at screen scrCur")
                assertEquals(s16(want.u16(0x4C)), state.counter1, "$at counter1")
                assertEquals(s16(want.u16(0x4E)), state.counter2, "$at counter2")
                if (f == 6124 && state.counter2 == 1499) seen1499 = true
                if (f == 7623 && state.counter2 == 0) seen0 = true
                if (f == 7624 && state.counter2 == -1) seenNeg1 = true
            } else if (endedAt < 0) {
                endedAt = f
                assertNull(sim.hardware.hblank.primary, "$at primary HBlank cleared")
                assertNull(sim.hardware.hblank.secondary, "$at secondary HBlank cleared")
                assertEquals(0, sim.hardware.lcd.dispcnt, "$at DISPCNT cleared")
            }
            if (wantScroll != null) {
                assertEquals(wantScroll.scrCur, ourScroll!!.scrCur, "$at scroll scrCur")
            }
            // VBlank copies palette RAM and shadow LCD registers into I/O at step f + 1.
            if (f <= TIMEOUT_LAST_PALETTE) {
                sim.assertPaletteRam(f + 1, at)
            }
            sim.assertDisplayIo(f + 1, at)
            sim.assertScrollIo(f + 1, at)
            sim.dumpOrNull(f)?.takeIf { f <= TIMEOUT_END_FRAME }?.let { key ->
                sim.assertColorFadeAndPalette(sim.run.region(key, "ewram"), at)
                checkedDumps += f
            }
        }
        assertEquals(TIMEOUT_END_FRAME, endedAt, "screen proc ends at f$TIMEOUT_END_FRAME")
        assertEquals(1, sim.fadeOuts, "Sound_FadeOutBGM once")
        assertTrue(seen1499, "counter2 started idle at 1499 on f6124")
        assertTrue(seen0, "counter2 reached 0 on f7623")
        assertTrue(seenNeg1, "counter2 reached -1 on f7624")
        assertTrue(
            checkedDumps.containsAll(listOf(7624, 7625, 7641, 7658)),
            "ColorFade checked at key dumps: $checkedDumps",
        )
    }

    @Test
    fun `live Fe8Boot game over times out with no keys and returns to title and main theme`() {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        assumeTrue(romFile.isFile, "ROM not present (run tools/setup.sh)")
        val run = ref.run(RUN)
        assumeTrue(run.hasWatch("procs"), "$RUN procs watch missing")
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        val resumeRun = ref.run("ram_trace_prologue_resume")
        assumeTrue(resumeRun.hasSram, "ram_trace_prologue_resume SRAM missing")

        val trace = run.watch("procs")
        val idleFrame = (1100 until 1525).first {
            ProcArrayDump.ofWatch(trace, it, names).find("gProcScr_PlayerPhase")?.scrCur == 16
        }
        val capEdges = ArrayList<Int>()
        var wasIdle = false
        for (st in idleFrame..2900) {
            val idle = ProcArrayDump.ofWatch(trace, st, names)
                .find("gProcScr_PlayerPhase")?.scrCur == 16
            if (idle && !wasIdle) capEdges.add(st)
            wasIdle = idle
        }
        check(capEdges.size >= 3) { "capture idle edges: $capEdges" }

        val inputs = Array<Any>(run.inputs.size) { run.inputs[it] }
        val pulse = arrayOf<Any>(0, 1)
        val save = resumeRun.sram("s01001")
        var frame = 0
        var started = -1
        var shift = Int.MIN_VALUE
        val boot = Fe8Boot(
            RomView.ofRom(romFile.readBytes()),
            @Suppress("UNCHECKED_CAST")
            ({
                if (shift == Int.MIN_VALUE) pulse[if (frame % 20 in 5..8) 1 else 0]
                else if (started < 0) inputs.getOrElse(frame + shift) { 0 }
                else 0
            } as () -> Int),
            RngService(),
            saveStorage = object : SaveStorage {
                override fun load(dest: ByteArray): Boolean {
                    save.copyInto(dest)
                    return true
                }

                override fun store(src: ByteArray) {}
            },
        )

        var edge = 0
        var portIdle = false
        while (frame < LIVE_START_LIMIT && started < 0) {
            boot.frame()
            frame++
            val idle = boot.engine.find(boot.playerPhaseScript)?.scrCur == 16
            if (idle && !portIdle) {
                if (edge < 3) shift = capEdges[edge] - frame
                if (edge == 2) boot.flags.setFlag(EVFLAG_GAMEOVER)
                edge++
            }
            portIdle = idle
            if (boot.engine.procs.any { it.script?.name == "ProcScr_BmGameOver" }) {
                started = frame
            }
        }
        check(started > 0) { "the game over did not start within $LIVE_START_LIMIT frames" }

        var screenStartFrame = -1
        var screenEndFrame = -1
        var sawTitle = false
        var sawMainTheme = false
        for (k in 1..LIVE_TIMEOUT_WINDOW) {
            boot.frame()
            val hasScreen = boot.engine.procs.any {
                it.script?.name == "ProcScr_GameOverScreen"
            }
            if (hasScreen && screenStartFrame < 0) screenStartFrame = k
            if (!hasScreen && screenStartFrame >= 0 && screenEndFrame < 0) screenEndFrame = k
            if (boot.engine.procs.any { it.script?.name == "gProcScr_TitleScreen" }) {
                sawTitle = true
            }
            if (sawTitle && boot.control.sound.songId == SONG_MAIN_THEME) {
                sawMainTheme = true
                break
            }
        }

        assertTrue(screenStartFrame > 0, "ProcScr_GameOverScreen started")
        assertTrue(screenEndFrame > screenStartFrame, "ProcScr_GameOverScreen ended")
        assertTrue(
            screenEndFrame - screenStartFrame >= 1500,
            "GameOverScreen waited for 1500f idle timeout " +
                "(duration=${screenEndFrame - screenStartFrame})",
        )
        assertFalse(
            boot.engine.procs.any { it.script?.name == "ProcScr_GameOverScreen" },
            "ProcScr_GameOverScreen gone",
        )
        assertFalse(
            boot.engine.procs.any { it.script?.name == "ProcScr_GameOverScreen_RandomScroll" },
            "ProcScr_GameOverScreen_RandomScroll gone",
        )
        assertTrue(sawTitle, "returned to gProcScr_TitleScreen")
        assertTrue(sawMainTheme, "SONG_MAIN_THEME (0x43) playing on title screen")
    }

    private fun begin(): Sim? {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        assumeTrue(romFile.isFile, "ROM not present (run tools/setup.sh)")
        val run = ref.run(RUN)
        assumeTrue(run.hasWatch("procs") && run.hasWatch("displayio"), "$RUN watches missing")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file not present")
        return Sim().also { it.seed() }
    }

    private fun beginTimeout(): Sim? {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        assumeTrue(romFile.isFile, "ROM not present (run tools/setup.sh)")
        val run = ref.run(TIMEOUT_RUN)
        assumeTrue(
            run.hasWatch("procs") && run.hasWatch("displayio") &&
                run.hasWatch("pal") && run.hasWatch("clock") && run.hasWatch("keys"),
            "$TIMEOUT_RUN watches missing",
        )
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file not present")
        return Sim(TIMEOUT_RUN, clockShift = 0, keysShift = 0).also { it.seedTimeout() }
    }

    private companion object {
        const val RUN = "ram_trace_prologue_gameover"
        const val TIMEOUT_RUN = "ram_trace_prologue_gameover_timeout"
        const val TIMEOUT_SEED = 6119
        const val TIMEOUT_FIRST = 6120
        const val TIMEOUT_LAST_PALETTE = 7657
        const val TIMEOUT_END_FRAME = 7658
        const val TIMEOUT_LAST_TEARDOWN = 7659
        const val LIVE_START_LIMIT = 4000
        const val LIVE_TIMEOUT_WINDOW = 2200
        const val EVFLAG_GAMEOVER = 0x65
        const val SONG_MAIN_THEME = 0x43
        const val SEED = 5952
        const val FIRST = 5953
        const val LAST = 6292
        const val LAST_TEARDOWN = 6295
        const val LAST_PALETTE = 6293
        // Evidence (mutation runs): 0 fails at f5954 counter1 (21 instead of 20), 2 fails at
        // f5953 counter1; the capture's clock and keys watches are one dump ahead of the step.
        const val CLOCK_SHIFT = 1

        // 0 ends the idle one step early (f6260 counter1 -1 instead of 0), 2 one step late.
        const val KEYS_SHIFT = 1
        const val IO_DISPCNT = 0
        const val IO_BLDY = 0x54
        const val EWRAM = 0x02000000
        const val IWRAM = 0x03000000
        const val LCD_BUFFER = 0x03003080
        const val PALETTE = 0x020228A8
        const val FADE_STEP = 0x02022288
        const val FADE_COMPONENTS = 0x020222A8
        val BG_BUFFERS = intArrayOf(0x02022CA8, 0x020234A8, 0x02023CA8, 0x020244A8)
        const val IO_BG2HOFS = 0x18
        const val IO_BG3HOFS = 0x1C

        fun u16(b: ByteArray, at: Int): Int =
            (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

        fun s16(v: Int): Int = v.toShort().toInt()
    }
}
