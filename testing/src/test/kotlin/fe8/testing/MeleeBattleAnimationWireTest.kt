package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.bm.BattleStats
import fe8.game.bm.EkrBanimBg
import fe8.game.bm.EkrBattleMainLoop
import fe8.game.bm.MeleeBattleAnimPlayer
import fe8.game.bm.MeleeBattleAnimationDispatcher
import gbafe.render.OamBuffer
import gba.core.sram.SaveStorage
import gba.testkit.AllocationMeter
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * End-to-end wire test for `BA-w` (`MeleeBattleAnimationDispatcher`) covering `PLAY_ANIMCONF_*`
 * dispatch (ON, OFF fallback, UNIQUE_BG), level-up trigger from `ram_trace_prologue_levelup_anim`,
 * and `@Tag("serial")` steady-state `0 B/frame` allocation check.
 */
class MeleeBattleAnimationWireTest {
    private val assetsDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
    )

    private class FakeLoopEnv : EkrBattleMainLoop.Env {
        override val isArenaBattle: Boolean = false
        override val isHensei: Boolean = false
        override val debugMode: Int = 0
        override val gameLock: Int = 0
        var startedCount = 0
        var endingStartedCount = 0
        var vblankCount = 0

        override fun banimInitPosReal(): Int = 1
        override fun startBattleDeamonProc() { startedCount++ }
        override fun endBattleDeamonProc() {}
        override fun startEkrBattleStarting() {}
        override fun startEkrBattleEnding() { endingStartedCount++ }
        override fun startEkrBattleProc() {}
        override fun endEkrBattleProc() {}
        override fun animClearAll() {}
        override fun setMainUpdateRoutine(routine: EkrBattleMainLoop.MainUpdate) {}
        override fun clearPrimaryHBlankHandler() {}
        override fun clearEkrEfxStatus() {}
        override fun playMainBgm() {}
        override fun lockGame() {}
        override fun unlockGame() {}
        override fun updateKeyStatus() {}
        override fun clearSprites() {}
        override fun unregisterEfxSoundSeExist() {}
        override fun runProcTree(tree: Int) {}
        override fun pushSpriteLayerObjects(layer: Int) {}
        override fun animUpdateAll() {}
        override fun execBattleAisCommands() {}
        override fun waitVBlank() { vblankCount++ }
    }

    @Test
    fun dispatchesOnOffUniqueBgAndLevelUpAgainstCaptures() {
        val env = FakeLoopEnv()
        val mainLoop = EkrBattleMainLoop(env)
        var mapFallbackCalls = 0
        val uniqueBgs = mutableListOf<Int>()
        var levelUpCalls = 0

        val dispatcher = MeleeBattleAnimationDispatcher(
            mainLoop = mainLoop,
            onMapFallback = { mapFallbackCalls++ },
            onUniqueBgRequested = { uniqueBgs.add(it) },
            onLevelUpStarted = { levelUpCalls++ },
        )

        // PLAY_ANIMCONF_OFF dispatches to map fallback.
        dispatcher.beginBattle(MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_OFF)
        assertEquals(MeleeBattleAnimationDispatcher.Mode.MAP_FALLBACK, dispatcher.mode)
        assertEquals(1, mapFallbackCalls)
        assertEquals(0, env.startedCount)
        assertFalse(dispatcher.maybeStartLevelUp(87, 80))
        dispatcher.endBattle()

        // PLAY_ANIMCONF_SOLO_ANIM falls back when soloEnabled is false, full-screen when true.
        dispatcher.beginBattle(
            MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_SOLO_ANIM,
            soloEnabled = false,
        )
        assertEquals(MeleeBattleAnimationDispatcher.Mode.MAP_FALLBACK, dispatcher.mode)
        assertEquals(2, mapFallbackCalls)
        dispatcher.endBattle()

        dispatcher.beginBattle(
            MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_SOLO_ANIM,
            banimBg = 3,
            soloEnabled = true,
            soloUniqueBg = true,
        )
        assertEquals(MeleeBattleAnimationDispatcher.Mode.FULL_SCREEN, dispatcher.mode)
        assertTrue(dispatcher.usingUniqueBg)
        assertEquals(listOf(2), uniqueBgs)
        uniqueBgs.clear()
        dispatcher.endBattle()
        env.startedCount = 0
        env.endingStartedCount = 0

        // PLAY_ANIMCONF_ON_UNIQUE_BG reads gBanimBG=3 from BA-cap4 capture and passes index 2.
        val bgPath = "reference/out/ram_trace_banim_left_exp_and_bg/banimbg.watch.bin"
        val bgWatch = ByteBuffer.wrap(Files.readAllBytes(assetsDir.resolve(bgPath)))
            .order(ByteOrder.LITTLE_ENDIAN)
        val capturedBg = bgWatch.getShort(1678 * 2).toInt()
        assertEquals(3, capturedBg)

        dispatcher.beginBattle(
            MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_ON_UNIQUE_BG,
            banimBg = capturedBg,
        )
        assertEquals(MeleeBattleAnimationDispatcher.Mode.FULL_SCREEN, dispatcher.mode)
        assertTrue(dispatcher.usingUniqueBg)
        assertEquals(listOf(capturedBg - 1), uniqueBgs)
        assertEquals(1, env.startedCount)

        // Level-up trigger uses captured Eirika exp (87 + 80 = 167 >= 100).
        val calls = Files.readAllLines(
            assetsDir.resolve("reference/out/ram_trace_prologue_levelup_anim/calls.txt"),
        )
        val fanCall = calls.first { it.startsWith("call_NewEkrLvlupFan_1_entry ") }.split(" ")
        val gain = fanCall[3].toInt(16)
        val total = fanCall[4].toInt(16)
        assertFalse(dispatcher.maybeStartLevelUp(0, 32))
        assertTrue(dispatcher.maybeStartLevelUp(total - gain, gain))
        assertEquals(1, levelUpCalls)

        dispatcher.stepFrame()
        assertEquals(1, env.vblankCount)
        dispatcher.endBattle()
        assertEquals(MeleeBattleAnimationDispatcher.Mode.IDLE, dispatcher.mode)
        assertEquals(1, env.endingStartedCount)
    }

    @Test
    @Tag("serial")
    fun steadyBattleFrameAllocatesZeroBytes() {
        val env = FakeLoopEnv()
        val mainLoop = EkrBattleMainLoop(env)
        val dispatcher = MeleeBattleAnimationDispatcher(
            mainLoop = mainLoop,
            onMapFallback = {},
            onUniqueBgRequested = {},
            onLevelUpStarted = {},
        )
        dispatcher.beginBattle(MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_ON)
        repeat(4) { dispatcher.stepFrame() }

        if (AllocationMeter.supported) {
            val bytes = AllocationMeter.measureMin(warmup = 10, iterations = 10) {
                dispatcher.stepFrame()
            }
            assertEquals(0L, bytes, "Steady battle frame allocated $bytes B")
        }
    }

    /** A boot idle in the Prologue with a battle of Eirika against a brigand filled in by hand. */
    private fun bootWithFakedBattle(): Fe8Boot {
        val ref = ReferenceData.fromEnvironment()
        val romFile = assetsDir.resolve("baserom.gba").toFile()
        assumeTrue(ref.available && romFile.isFile, "reference data / ROM not present")

        val sramImage = ref.run("ram_trace_prologue_resume").sram("s01001")
        val storage = object : SaveStorage {
            override fun load(dest: ByteArray): Boolean {
                sramImage.copyInto(dest)
                return true
            }
            override fun store(src: ByteArray) {}
        }
        val pulse = arrayOf<Any>(0, 1)
        var frame = 0
        var idle = false
        val keyFn = @Suppress("UNCHECKED_CAST") ({
            if (!idle) pulse[if (frame % 20 in 5..8) 1 else 0] else 0
        } as () -> Int)
        val boot = Fe8Boot(
            RomView.ofRom(romFile.readBytes()),
            keyFn,
            RngService(),
            saveStorage = storage,
        )
        boot.gpuFrame
        var guard = 0
        while (boot.engine.find(boot.playerPhaseScript)?.scrCur != 16) {
            check(guard++ < 10_000) { "did not reach PlayerPhase idle" }
            boot.frame()
            frame++
        }
        idle = true

        boot.control.playSt.animationType = MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_ON
        val battle = boot.sharedBattle
        battle.stats.config = 0
        // CLASS_EIRIKA_LORD (0x01) + ITEM_RAPIER (0x09) vs CLASS_BRIGAND (0x3E) + ITEM_AXE_IRON.
        val classTable = 0x08807164
        val classStride = 0x54
        // The battle screen reads the names and palettes of the ROM's characters.
        val characterTable = 0x08803D64
        val characterStride = 0x34
        writeLe32(battle.actor.bytes, 0x00, characterTable) // Eirika
        writeLe32(battle.actor.bytes, 0x04, classTable + 0x01 * classStride)
        battle.actor.bytes[0x0B] = 0x01 // FACTION_BLUE
        battle.actor.bytes[0x12] = 16
        battle.actor.hpInitial = 16
        battle.actor.bytes[0x13] = 14
        battle.actor.weaponBefore = 0x09
        battle.actor.battleEffectiveHitRate = 90
        battle.actor.battleEffectiveCritRate = 0
        battle.actor.expPrevious = 0
        battle.actor.expGain = 30
        writeLe32(battle.target.bytes, 0x00, characterTable + 0x67 * characterStride)
        writeLe32(battle.target.bytes, 0x04, classTable + 0x3E * classStride)
        battle.target.bytes[0x0B] = 0x81.toByte() // FACTION_RED
        battle.target.bytes[0x12] = 24
        battle.target.hpInitial = 24
        battle.target.bytes[0x13] = 18
        battle.target.weaponBefore = 0x1F
        battle.target.battleEffectiveHitRate = 60
        battle.target.battleEffectiveCritRate = 0
        return boot
    }

    @Test
    fun aFightAtARangePlaysItsBlowsAndEnds() {
        val boot = bootWithFakedBattle()
        boot.sharedBattle.target.bytes[0x10] = 2 // xPos: two tiles from the attacker.
        checkNotNull(boot.mapAnim).hooks.startFullScreenBattleAnim()
        var frames = 0
        var round = 0
        while (boot.engine.procs.any { it.script?.name == "sProcScr_Fe8MeleeBattleAnim" }) {
            boot.frame()
            round = maxOf(round, boot.battleAnim?.anims?.get(0)?.nextRoundId ?: 0)
            check(++frames < FIGHT_LIMIT) { "the ranged battle screen did not end" }
        }
        // The scripts ran their rounds; the faked battle's hits are whatever the struct held.
        assertTrue(round > 0, "no round was played")
        assertTrue(frames > STANDING_FRAMES, "frames of the fight: $frames")
    }

    /** Starts the faked battle's animation and says whether it took the full screen. */
    private fun fullScreenStarted(boot: Fe8Boot): Boolean {
        checkNotNull(boot.mapAnim).beginBattleAnimations()
        val names = boot.engine.procs.mapNotNull { it.script?.name }
        val screen = "sProcScr_Fe8MeleeBattleAnim" in names
        val map = (boot.sharedBattle.stats.config and BattleStats.CONFIG_MAPANIMS) != 0
        assertEquals(!screen, map, "the map animation, and only it, is marked")
        assertEquals(!screen, "ProcScr_Mu" in names, "battle figures stand only on the map")
        return screen
    }

    @Test
    fun aBerserkFighterIsShownOnTheMap() {
        val boot = bootWithFakedBattle()
        boot.sharedBattle.target.bytes[OFF_STATUS] = STATUS_BERSERK

        assertFalse(fullScreenStarted(boot), "PrepareBattleGraphicsMaybe refuses the fight")
    }

    @Test
    fun theSoloSettingAsksThePlayerUnit() {
        val off = bootWithFakedBattle()
        off.control.playSt.animationType = MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_SOLO_ANIM
        assertFalse(fullScreenStarted(off), "a unit with no setting of its own")

        val on = bootWithFakedBattle()
        on.control.playSt.animationType = MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_SOLO_ANIM
        // `US_SOLOANIM_1`, bit 14 of the unit state.
        on.sharedBattle.actor.bytes[OFF_STATE + 1] = (1 shl 6).toByte()
        assertTrue(fullScreenStarted(on), "the attacker's own setting is on")
    }

    @Test
    @Tag("serial")
    fun fe8BootPrologueCombatWithAnimOnRunsMultiFrameAndZeroSteadyAlloc() {
        val boot = bootWithFakedBattle()
        val mapAnim = checkNotNull(boot.mapAnim)
        val battle = boot.sharedBattle

        // BUG-dev2b: ON enables full-screen melee battle animations; OFF falls back to map anims.
        assertEquals(0x0875A794, EkrBanimBg.BATTLE_BG_DATA_TABLE_ADDR)
        boot.control.playSt.animationType = MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_OFF
        assertFalse(mapAnim.hooks.battleAnimationsOn())
        boot.control.playSt.animationType = MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_ON
        assertTrue(mapAnim.hooks.battleAnimationsOn())
        boot.control.playSt.animationType =
            MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_ON_UNIQUE_BG
        assertTrue(mapAnim.hooks.battleAnimationsOn())
        boot.control.playSt.animationType = MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_ON

        val hw = boot.ui.env.hardware
        val savedBg3Cnt = hw.lcd.bgCnt[3]
        mapAnim.hooks.startFullScreenBattleAnim()
        assertEquals(
            0,
            battle.stats.config and BattleStats.CONFIG_MAPANIMS,
            "CONFIG_MAPANIMS must NOT be set when battleAnimationsOn() is true (src/bmbattle.c)",
        )
        assertEquals(
            2,
            (hw.lcd.bgCnt[3] shr 2) and 0x3,
            "BG3 charBase must be set to 2 (0x8000) during full-screen battle anim",
        )

        // Verify it did NOT end in 0 frames — battle animation proc is live on PROC_TREE_3.
        val activeProc = boot.engine.procs.firstOrNull {
            it.script?.name == "sProcScr_Fe8MeleeBattleAnim"
        }
        assertTrue(activeProc != null, "Expected live multi-frame melee battle anim proc")

        // Step entry frames and verify non-empty VRAM, BG0/BG3 tilemap, palette, and OAM.
        var sawNonEmptyBg0 = false
        var sawNonEmptyBg3 = false
        var sawNonEmptyVram = false
        var sawNonEmptyFighterSheet = false
        var sawNonEmptyPal = false
        var sawNonEmptyOam = false
        var battleFrames = 0
        var steadyMeasured = false
        var steadyDelta = 0L

        while (boot.engine.procs.any { it.script?.name == "sProcScr_Fe8MeleeBattleAnim" }) {
            if (!steadyMeasured && battleFrames == STEADY_FRAME && AllocationMeter.supported) {
                steadyDelta = AllocationMeter.measureMin(warmup = 3, iterations = 1) {
                    boot.frame()
                }
                battleFrames += 4
                steadyMeasured = true
            } else {
                boot.frame()
                battleFrames++
            }
            if (hw.mapBuffer(0).any { it != 0.toShort() }) sawNonEmptyBg0 = true
            if (hw.mapBuffer(3).any { it != 0.toShort() }) sawNonEmptyBg3 = true
            if (hw.vram[0x13800] != 0.toByte()) sawNonEmptyVram = true
            if (hw.vram.copyOfRange(0x16000, 0x18000).any { it != 0.toByte() } &&
                hw.vram.copyOfRange(0x14000, 0x16000).any { it != 0.toByte() }
            ) {
                sawNonEmptyFighterSheet = true
            }
            if (hw.palette.any { it != 0.toShort() }) sawNonEmptyPal = true
            if (boot.loop.oam.oam.any { it != 0.toShort() } ||
                boot.loop.oam.buffer.any { it != 0.toShort() }
            ) {
                sawNonEmptyOam = true
            }
            // The faked battle has no hit list, so it plays a string of blows without damage;
            // it must still end by itself, before the player's own limit.
            check(battleFrames < 1500) { "Battle animation did not terminate cleanly" }
        }

        assertTrue(battleFrames >= 100, "Expected the fighters' blows, ran only $battleFrames")
        assertTrue(sawNonEmptyBg0, "Expected non-empty battle BG0 gauge tilemap")
        assertTrue(sawNonEmptyBg3, "Expected non-empty battle BG3 background tilemap")
        assertTrue(sawNonEmptyVram, "Expected non-empty battle OBJ VRAM")
        assertTrue(sawNonEmptyFighterSheet, "Expected real ROM fighter sheet at 0x16000")
        assertTrue(sawNonEmptyPal, "Expected non-empty battle palette")
        assertTrue(sawNonEmptyOam, "Expected non-empty battle OAM entries")
        assertEquals(
            savedBg3Cnt,
            hw.lcd.bgCnt[3],
            "BG3 control register must be restored after battle animation exits",
        )
        assertEquals(0L, steadyDelta, "Steady battle anim Fe8Boot.frame() allocated $steadyDelta B")
    }

    @Test
    fun putBanimOamHandlesAffineHeaderNegativeCoordsAndPriorityBits() {
        val oam = OamBuffer()
        // Entry 0 (12 B): affine header 0xFFFF0001 (a0=1, a1=0xFFFF)
        // Entry 1 (12 B): object with negative (ox=-10, oy=-12), a2=0x0C05 (prio 3, tile 5)
        // Entry 2 (12 B): terminator header 0x00000001 (a0=1, a1=0)
        val buf = ByteArray(36)
        writeLe16(buf, 0, 1)
        writeLe16(buf, 2, 0xFFFF)
        // Object entry
        writeLe16(buf, 12, 0x4000) // wide shape
        writeLe16(buf, 14, 0x8000) // size 2
        writeLe16(buf, 16, 0x0C05) // priority bits (0x0C00) set + tile 5
        writeLe16(buf, 18, -10)    // ox = -10
        writeLe16(buf, 20, -12)    // oy = -12
        // Terminator
        writeLe16(buf, 24, 1)
        writeLe16(buf, 26, 0)

        val chrBase = 0x0200
        val palBank = 0x07
        MeleeBattleAnimPlayer.putBanimOam(
            oam = oam,
            oamBytes = buf,
            oamOff = 0,
            x = 5,
            y = 4,
            chrBase = chrBase,
            palBank = palBank,
        )

        // Exactly 1 OAM object should be emitted (affine header skipped, terminator stopped).
        val base = oam.loCount * 4
        assertEquals(base + 4, oam.hiPut)
        val attr0 = oam.buffer[base].toInt() and 0xFFFF
        val attr1 = oam.buffer[base + 1].toInt() and 0xFFFF
        val attr2 = oam.buffer[base + 2].toInt() and 0xFFFF
        // sy = (4 - 12) & 0xFF = 0xF8; high byte must stay 0x4000 (4bpp, no mosaic/affine).
        assertEquals(0x40F8, attr0)
        // sx = (5 - 10) & 0x1FF = 0x1FB; high bits must stay 0x8000.
        assertEquals(0x81FB, attr1)
        // a2 masked with 0xF3FF -> 0x0005, plus chrBase(0x200) | palBank(7<<12) | prio(2<<10).
        val expectedAttr2 = 0x0005 + (chrBase or (palBank shl 12) or (2 shl 10))
        assertEquals(expectedAttr2, attr2)
        assertEquals(palBank, (attr2 ushr 12) and 0xF)
    }

    private companion object {
        /** A frame of the battle proc's wait before the first blow, the fighters moving. */
        const val OFF_STATE = 0x0C
        const val OFF_STATUS = 0x30

        /** Berserk with three turns left. */
        const val STATUS_BERSERK: Byte = 0x34
        const val STEADY_FRAME = 44

        /** How long a screen with fighters that only stand lasts. */
        const val STANDING_FRAMES = 80

        /** More frames than any fight takes. */
        const val FIGHT_LIMIT = 1800
    }

    private fun writeLe16(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = value.toByte()
        bytes[offset + 1] = (value shr 8).toByte()
    }

    private fun writeLe32(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = value.toByte()
        bytes[offset + 1] = (value shr 8).toByte()
        bytes[offset + 2] = (value shr 16).toByte()
        bytes[offset + 3] = (value shr 24).toByte()
    }
}
