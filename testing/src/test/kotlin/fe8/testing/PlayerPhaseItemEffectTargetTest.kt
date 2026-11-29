package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.bm.BMapMain
import fe8.game.bm.BattleUnit
import fe8.game.bm.BmBattle
import fe8.game.bm.BmMap
import fe8.game.bm.PlayerPhase
import gba.core.VerifiesPort
import gba.core.sram.SaveStorage
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import gbafe.proc.ProcBoolFunc
import java.io.File
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * Verifies `PlayerPhase_PrepareAction` (`BUG-itemefftgt`, `src/playerphase.c:772`) clearing
 * `gBattleActor.hasItemEffectTarget = 0` via [PlayerPhase.Hooks.clearBattleActorItemEffectTarget]
 * as wired by `PlayerPhaseWiring`, against `ram_trace_prologue_levelup` at `f4200 -> r4201`
 * (`UNIT_ACTION_USE_ITEM` = `0x1A`, `ITEM_VULNERARY` = `0x6C`, unit `CHARACTER_SETH`).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(120)
class PlayerPhaseItemEffectTargetTest {
    private var ref: ReferenceData? = ReferenceData.fromEnvironment()
    private var run: ReferenceData.Run? = null
    private var romBytes: ByteArray? = null
    private var names: Map<Int, String>? = null
    private var boot: Fe8Boot? = null

    /** Releases cached capture, ROM, symbol table, and boot state once tests complete. */
    @AfterAll
    fun cleanup() {
        boot = null
        run = null
        romBytes = null
        names = null
        ref = null
    }

    private fun ensureFixtures(): Triple<ReferenceData.Run, ByteArray, Map<Int, String>> {
        val currentRef = ref ?: error("ReferenceData cleared")
        val dir = System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets"
        val romFile = File(dir, "baserom.gba")
        val loadedNames = names ?: ProcArrayDump.romNames().also { names = it }
        assumeTrue(currentRef.available && romFile.isFile, "ROM / mGBA reference data not present")
        assumeTrue(loadedNames.isNotEmpty(), "decomp nm file not present")
        val loadedRun = run ?: currentRef.run(RUN_NAME).also { run = it }
        val loadedRom = romBytes ?: romFile.readBytes().also { romBytes = it }
        return Triple(loadedRun, loadedRom, loadedNames)
    }

    private fun newWiredRig(
        runData: ReferenceData.Run,
        romData: ByteArray,
    ): WiredHandles {
        var sramWrites = 0
        lateinit var handles: WiredHandles
        val storage = object : SaveStorage {
            override fun load(dest: ByteArray): Boolean = false
            override fun store(src: ByteArray) {
                handles.sramWrites++
            }
        }
        val b = Fe8Boot(
            RomView.ofRom(romData),
            { 0 },
            RngService(),
            saveStorage = storage,
        )
        boot = b
        // Access bmapMain so lazy PlayerPhaseWiring.wire(phase, main, infos) runs.
        val main = b.bmapMain
        val origWriteSuspend = main.hooks.writeSuspendSave
        val saveSlots = mutableListOf<Int>()
        main.hooks.writeSuspendSave = { slot ->
            saveSlots += slot
            origWriteSuspend(slot)
        }

        val phase = Fe8Boot::class.java.getDeclaredField("playerPhaseOrNull")
            .also { it.isAccessible = true }
            .get(b) as PlayerPhase
        val wiring = Fe8Boot::class.java.getDeclaredField("playerWiring")
            .also { it.isAccessible = true }
            .get(b) ?: error("playerWiring must be initialized by bmapMain")
        val battle = wiring.javaClass.getDeclaredField("battle")
            .also { it.isAccessible = true }
            .get(wiring) as BmBattle

        handles = WiredHandles(b, phase, battle, saveSlots, sramWrites)

        seedFromStep(runData, b, phase, battle, SEED_STEP)
        handles.saveSlots.clear()
        handles.sramWrites = 0
        return handles
    }

    private fun seedFromStep(
        runData: ReferenceData.Run,
        b: Fe8Boot,
        phase: PlayerPhase,
        battle: BmBattle,
        step: Int,
    ) {
        val ew = region(runData, step, "ewram")
        val iw = region(runData, step, "iwram")

        b.engine.init()
        b.control.playSt.decode(ew, PLAY_ST - EWRAM)
        b.loop.bmSt.decode(ew, BM_ST - EWRAM)
        b.battleMap.hooks.readGameSaveCoreGfx()
        b.units.loadFrom(ew)
        b.battleBmMap.initChapterMap(b.control.playSt.chapterIndex)
        readPool(ew, iw, GBM_MAP_TERRAIN, b.battleBmMap, b.battleBmMap.terrain)
        readPool(ew, iw, GBM_MAP_UNIT, b.battleBmMap, b.battleBmMap.unit)
        readPool(ew, iw, GBM_MAP_MOVEMENT, b.battleBmMap, b.battleBmMap.movement)
        b.flags.copyIn(iw, FLAGS - IWRAM)

        val active = phase.active
        active.unit = unitIdAt(b.units, word(iw, GACTIVEUNIT - IWRAM))
        active.unitId = ew[GACTIVEUNIT_ID - EWRAM].toInt() and 0xFF
        active.moveOriginX = half(ew, GACTIVEUNIT_ORIGIN - EWRAM)
        active.moveOriginY = half(ew, GACTIVEUNIT_ORIGIN - EWRAM + 2)
        readAction(ew, active)

        ew.copyInto(battle.actor.bytes, 0, BATTLE_ACTOR - EWRAM, BATTLE_ACTOR - EWRAM + BattleUnit.SIZE)
        ew.copyInto(battle.target.bytes, 0, BATTLE_TARGET - EWRAM, BATTLE_TARGET - EWRAM + BattleUnit.SIZE)
    }

    @Test
    @VerifiesPort("PlayerPhase_PrepareAction")
    fun `playerPhasePrepareAction clears dirty hasItemEffectTarget and writes suspend save at f4200 to r4201`() {
        val (runData, romData, symNames) = ensureFixtures()
        val rig = newWiredRig(runData, romData)

        val procsTrace = runData.watch("procs")
        val actionTrace = runData.watch("actiondata")
        val bactorTrace = runData.watch("bactor")
        val bmStTrace = runData.watch("gbmst")

        assertEquals(
            PLAYER_PHASE_CMD_LABEL7,
            ProcArrayDump.ofWatch(procsTrace, SEED_STEP, symNames).find("gProcScr_PlayerPhase")!!.scrCur,
            "capture at f$SEED_STEP must be at label 7 before PlayerPhase_PrepareAction",
        )
        assertEquals(UNIT_ACTION_USE_ITEM, actionTrace.u8(SEED_STEP, 0x11), "f$SEED_STEP unitActionType")
        assertEquals(0, actionTrace.u8(SEED_STEP, 0x16), "f$SEED_STEP suspendPointType before PrepareAction")
        assertEquals(0, bactorTrace.u8(SEED_STEP, 0x7E), "f$SEED_STEP bactor+0x7E")

        for (step in AFTER_STEP..4205) {
            assertEquals(
                0,
                bactorTrace.u8(step, 0x7E),
                "capture step $step must have gBattleActor.hasItemEffectTarget == 0",
            )
        }

        // Simulate leftover post-battle item-effect state on gBattleActor.
        rig.battle.actor.hasItemEffectTarget = 1
        assertEquals(1, rig.battle.actor.hasItemEffectTarget)

        val proc = rig.boot.engine.start(rig.boot.playerPhaseScript, 2)
        proc.scrCur = PLAYER_PHASE_CMD_LABEL7

        val cameraReturn = rig.phase.playerPhasePrepareAction(proc)

        val afterEw = region(runData, AFTER_STEP, "ewram")
        val wantHasItemEffectTarget = afterEw[BATTLE_ACTOR - EWRAM + 0x7E].toInt()
        val wantTakenAction = bmStTrace.u8(AFTER_STEP, 0x3D)
        val wantUnitActionType = actionTrace.u8(AFTER_STEP, 0x11)
        val wantSuspendPointType = actionTrace.u8(AFTER_STEP, 0x16)

        assertTrue(cameraReturn, "cameraReturn must be true when camera does not move")
        assertEquals(
            wantHasItemEffectTarget,
            rig.battle.actor.hasItemEffectTarget,
            "battle.actor.hasItemEffectTarget must be cleared to match r$AFTER_STEP bactor+0x7E",
        )
        assertEquals(wantTakenAction, rig.boot.loop.bmSt.takenAction, "gBmSt.takenAction at r$AFTER_STEP")
        assertEquals(wantUnitActionType, rig.phase.active.action.unitActionType, "unitActionType at r$AFTER_STEP")
        assertEquals(
            wantSuspendPointType,
            rig.phase.active.action.suspendPointType,
            "suspendPointType at r$AFTER_STEP",
        )
        assertEquals(SUSPEND_POINT_DURINGACTION, rig.phase.active.action.suspendPointType)
        assertEquals(SUSPEND_POINT_DURINGACTION, rig.boot.bmapMain.suspendPointType)
        assertEquals(listOf(BMapMain.SAVE_ID_SUSPEND), rig.saveSlots, "WriteSuspendSave(SAVE_ID_SUSPEND) triggered")
        assertEquals(1, rig.sramWrites, "suspend save flushed to SRAM")
        assertNull(
            rig.boot.engine.procs.firstOrNull { it.script?.name == "ProcScr_CamMove" },
            "no camera move proc started",
        )
    }

    @Test
    @VerifiesPort("PlayerPhase_PrepareAction")
    fun `gProcScr_PlayerPhase steps label 7 through PlayerPhase_PrepareAction clearing hasItemEffectTarget`() {
        val (runData, romData, symNames) = ensureFixtures()
        val rig = newWiredRig(runData, romData)

        val procsTrace = runData.watch("procs")
        val actionTrace = runData.watch("actiondata")
        val bactorTrace = runData.watch("bactor")
        val bmStTrace = runData.watch("gbmst")

        val wantProcDuringSuspend = ProcArrayDump.ofWatch(procsTrace, AFTER_STEP, symNames)
            .find("gProcScr_PlayerPhase")!!
        val wantProcAfterApply = ProcArrayDump.ofWatch(procsTrace, APPLY_STEP, symNames)
            .find("gProcScr_PlayerPhase")!!
        assertEquals(PLAYER_PHASE_CMD_APPLY_ACTION, wantProcDuringSuspend.scrCur, "r$AFTER_STEP capture scrCur")
        assertEquals(PLAYER_PHASE_CMD_POST_TRAPS, wantProcAfterApply.scrCur, "r$APPLY_STEP capture scrCur")

        // Seed dirty item-effect flag prior to running gProcScr_PlayerPhase from label 7.
        rig.battle.actor.hasItemEffectTarget = 1

        val proc = rig.boot.engine.start(rig.boot.playerPhaseScript, 2)
        proc.scrCur = PLAYER_PHASE_CMD_LABEL7

        // Observe state at the moment PlayerPhase_PrepareAction calls WriteSuspendSave (r4201..r4203).
        var scrCurAtSuspend = -1
        var effAtSuspend = -1
        var suspAtSuspend = -1
        val origMainWriteSuspend = rig.boot.bmapMain.hooks.writeSuspendSave
        rig.boot.bmapMain.hooks.writeSuspendSave = { slot ->
            scrCurAtSuspend = proc.scrCur
            effAtSuspend = rig.battle.actor.hasItemEffectTarget
            suspAtSuspend = rig.phase.active.action.suspendPointType
            origMainWriteSuspend(slot)
        }

        // Yield at ApplyUnitAction (action 0x1A is not ported in ApplyUnitAction yet),
        // keeping prepareAction, clearBattleActorItemEffectTarget, and writeSuspendSave wired.
        val origApply = rig.phase.hooks.applyUnitAction
        try {
            rig.phase.hooks.applyUnitAction = ProcBoolFunc { false }
            rig.boot.engine.run(rig.boot.engine.root(2))
        } finally {
            rig.phase.hooks.applyUnitAction = origApply
            rig.boot.bmapMain.hooks.writeSuspendSave = origMainWriteSuspend
        }

        assertEquals(wantProcDuringSuspend.scrCur, scrCurAtSuspend, "PlayerPhase scrCur during suspend matches r$AFTER_STEP")
        assertEquals(wantProcDuringSuspend.u8(0x28), proc.lockCnt, "PlayerPhase lockCnt matches r$AFTER_STEP")
        assertEquals(bactorTrace.u8(AFTER_STEP, 0x7E), effAtSuspend, "hasItemEffectTarget cleared before WriteSuspendSave")
        assertEquals(actionTrace.u8(AFTER_STEP, 0x16), suspAtSuspend, "suspendPointType set before WriteSuspendSave")

        assertEquals(wantProcAfterApply.scrCur, proc.scrCur, "PlayerPhase scrCur after ApplyUnitAction yield matches r$APPLY_STEP")
        assertEquals(
            bactorTrace.u8(AFTER_STEP, 0x7E),
            rig.battle.actor.hasItemEffectTarget,
            "PlayerPhaseWiring hook cleared battle.actor.hasItemEffectTarget at r$AFTER_STEP",
        )

        val a = rig.phase.active.action
        assertEquals(actionTrace.u8(AFTER_STEP, 0x0C), a.subjectIndex, "subjectIndex at r$AFTER_STEP")
        assertEquals(actionTrace.u8(AFTER_STEP, 0x0D), a.targetIndex, "targetIndex at r$AFTER_STEP")
        assertEquals(actionTrace.u8(AFTER_STEP, 0x0E), a.xMove, "xMove at r$AFTER_STEP")
        assertEquals(actionTrace.u8(AFTER_STEP, 0x0F), a.yMove, "yMove at r$AFTER_STEP")
        assertEquals(actionTrace.u8(AFTER_STEP, 0x10), a.moveCount, "moveCount at r$AFTER_STEP")
        assertEquals(actionTrace.u8(AFTER_STEP, 0x11), a.unitActionType, "unitActionType at r$AFTER_STEP")
        assertEquals(actionTrace.u8(AFTER_STEP, 0x12), a.itemSlotIndex, "itemSlotIndex at r$AFTER_STEP")
        assertEquals(actionTrace.u8(AFTER_STEP, 0x15), a.trapType, "trapType at r$AFTER_STEP")
        assertEquals(actionTrace.u8(AFTER_STEP, 0x16), a.suspendPointType, "suspendPointType at r$AFTER_STEP")

        assertEquals(bmStTrace.u8(AFTER_STEP, 0x3D), rig.boot.loop.bmSt.takenAction, "takenAction at r$AFTER_STEP")
        assertEquals(bmStTrace.u8(AFTER_STEP, 0x3C), rig.boot.loop.bmSt.justResumed, "justResumed at r$AFTER_STEP")
        assertEquals(listOf(BMapMain.SAVE_ID_SUSPEND), rig.saveSlots, "WriteSuspendSave slot at r$AFTER_STEP")
        assertEquals(1, rig.sramWrites, "suspend save flushed at r$AFTER_STEP")
    }

    private data class WiredHandles(
        val boot: Fe8Boot,
        val phase: PlayerPhase,
        val battle: BmBattle,
        val saveSlots: MutableList<Int>,
        var sramWrites: Int,
    )

    private fun region(runData: ReferenceData.Run, step: Int, kind: String): ByteArray {
        val fTag = "f%05d".format(step)
        val tag = if (runData.dumps.containsKey(fTag)) fTag else "r%05d".format(step)
        return runData.region(tag, kind)
    }

    private fun readAction(e: ByteArray, active: fe8.game.bm.ActiveUnit) {
        val d = ACTION_DATA - EWRAM
        active.action.subjectIndex = e[d + 0x0C].toInt() and 0xFF
        active.action.targetIndex = e[d + 0x0D].toInt() and 0xFF
        active.action.xMove = e[d + 0x0E].toInt() and 0xFF
        active.action.yMove = e[d + 0x0F].toInt() and 0xFF
        active.action.moveCount = e[d + 0x10].toInt() and 0xFF
        active.action.unitActionType = e[d + 0x11].toInt() and 0xFF
        active.action.itemSlotIndex = e[d + 0x12].toInt() and 0xFF
        active.action.trapType = e[d + 0x15].toInt() and 0xFF
        active.action.suspendPointType = e[d + 0x16].toInt() and 0xFF
    }

    private fun unitIdAt(units: fe8.game.bm.UnitTable, address: Int): Int {
        if (address == 0) return 0
        return units.bytes[address - fe8.game.bm.UnitTable.BLUE_ADDRESS + 0x0B].toInt() and 0xFF
    }

    private fun readByte(ew: ByteArray, iw: ByteArray, addr: Int): Int =
        if (addr >= IWRAM) {
            iw[addr - IWRAM].toInt() and 0xFF
        } else {
            ew[addr - EWRAM].toInt() and 0xFF
        }

    private fun readHalf(ew: ByteArray, iw: ByteArray, addr: Int): Int =
        readByte(ew, iw, addr) or (readByte(ew, iw, addr + 1) shl 8)

    private fun readWord(ew: ByteArray, iw: ByteArray, addr: Int): Int =
        readHalf(ew, iw, addr) or (readHalf(ew, iw, addr + 2) shl 16)

    private fun word(b: ByteArray, o: Int): Int = (b[o].toInt() and 0xFF) or
        ((b[o + 1].toInt() and 0xFF) shl 8) or ((b[o + 2].toInt() and 0xFF) shl 16) or
        ((b[o + 3].toInt() and 0xFF) shl 24)

    private fun half(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)).toShort().toInt()

    private fun readPool(ew: ByteArray, iw: ByteArray, handle: Int, map: BmMap, pool: BmMap.Pool) {
        val ptr = readWord(ew, iw, handle)
        for (y in -2 until map.sizeY + 2) {
            val row = readWord(ew, iw, ptr + 4 * y)
            for (x in 0 until map.sizeX + 2) {
                pool[y, x] = readByte(ew, iw, row + x)
            }
        }
    }

    private companion object {
        const val RUN_NAME = "ram_trace_prologue_levelup"
        const val SEED_STEP = 4200
        const val AFTER_STEP = 4201
        const val APPLY_STEP = 4204
        const val PLAYER_PHASE_CMD_LABEL7 = 29
        const val PLAYER_PHASE_CMD_APPLY_ACTION = 32
        const val PLAYER_PHASE_CMD_POST_TRAPS = 33
        const val UNIT_ACTION_USE_ITEM = 0x1A
        const val SUSPEND_POINT_DURINGACTION = 1
        const val EWRAM = 0x02000000
        const val IWRAM = 0x03000000
        const val BM_ST = 0x0202BCB0
        const val PLAY_ST = 0x0202BCF0
        const val BATTLE_ACTOR = 0x0203A4EC
        const val BATTLE_TARGET = 0x0203A56C
        const val ACTION_DATA = 0x0203A958
        const val GACTIVEUNIT = 0x03004E50
        const val GACTIVEUNIT_ID = 0x0202BE44
        const val GACTIVEUNIT_ORIGIN = 0x0202BE48
        const val GBM_MAP_UNIT = 0x0202E4D8
        const val GBM_MAP_TERRAIN = 0x0202E4DC
        const val GBM_MAP_MOVEMENT = 0x0202E4E0
        const val FLAGS = 0x03005250
    }
}
