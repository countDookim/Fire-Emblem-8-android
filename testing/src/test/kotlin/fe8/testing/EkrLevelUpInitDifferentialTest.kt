package fe8.testing

import fe8.game.bm.EkrLevelUpInit
import gba.core.VerifiesPort
import gbafe.anim.Anim
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification for `BA-level-p2` (`EkrLevelUpInit`: `NewEkrLevelup`,
 * `EkrLvup_OnPrepare`, `EkrLvup_InitScreen`, `EkrLvup_InitLevelUpBox`, `EkrLvup_SetBgs`,
 * `EkrLvup_InitPalette`, `EkrLvup_InitStatusText`, `EkrLvup_DrawUnitName`) against
 * `ram_trace_prologue_levelup_anim` (`BA-level-cap`).
 */
class EkrLevelUpInitDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_prologue_levelup_anim",
    )

    private fun readProcPresent(procs: ByteBuffer, frame: Int, addr: Int): Boolean {
        val base = frame * 0x1B00
        for (i in 0 until 64) {
            if (procs.getInt(base + i * 0x6C) == addr) return true
        }
        return false
    }

    private class FakeEnv(
        val coreAnim: Anim,
        val snapshot: EkrLevelUpInit.UnitStatSnapshot,
    ) : EkrLevelUpInit.Env {
        val events = mutableListOf<String>()
        var bgPriorities: List<Int>? = null
        var scrollPos: Pair<Int, Int>? = null
        var bgSyncMask = 0
        var palSyncCount = 0
        var preLevel = -1
        var postLevel = -1
        val baseStats = IntArray(8)
        val postStats = IntArray(8)
        var faceArgs: List<Int>? = null
        var drawnUnitName: Triple<Int, Int, Int>? = null

        var animPos: Int = 1

        override fun animAnotherSide(ais: Anim): Anim = coreAnim
        override fun animPosition(ais: Anim): Int = animPos
        override fun levelUpUnitStats(isRight: Boolean): EkrLevelUpInit.UnitStatSnapshot = snapshot
        override fun newEfxSpellCast() { events.add("spellCast") }
        override fun newEfxLvupObj2(ais: Anim?, x: Int, y: Int) { events.add("obj2:$x,$y") }
        override fun newEfxLvupBg2(ais: Anim?) { events.add("bg2") }
        override fun newEfxLvupBgCol(ais: Anim?) { events.add("bgCol") }
        override fun newEfxLvupBg(ais: Anim?) { events.add("bg") }
        override fun registerEfxSpellCastEnd() { events.add("spellEnd") }
        override fun clearAndMoveBgTilemaps() { events.add("clearBg") }
        override fun startTerrainFx() { events.add("terrainFx") }
        override fun setBgPriorities(bg0: Int, bg1: Int, bg2: Int, bg3: Int) {
            bgPriorities = listOf(bg0, bg1, bg2, bg3)
        }
        override fun setLvupScrollPositions(pos1: Int, pos2: Int) { scrollPos = pos1 to pos2 }
        override fun setBgPosition(bg: Int, x: Int, y: Int) { events.add("bgPos:$bg,$x,$y") }
        override fun setBgMapDataOffset(bg: Int, offset: Int) {
            events.add("bgOff:$bg,${offset.toString(16)}")
        }
        override fun setBgScreenSize(bg: Int, size: Int) { events.add("bgSize:$bg,$size") }
        override fun startScrollAndHBlankProcs() { events.add("scrollHb") }
        override fun ekrGaugeSetup44(mode: Int) { events.add("gauge:$mode") }
        override fun disableBattleHudEffects() { events.add("disableHud") }
        override fun resetWindowsAndBlend() { events.add("resetWin") }
        override fun loadLevelUpBoxAndApGfx() { events.add("loadBox") }
        override fun startUnitFace(portraitId: Int, x: Int, y: Int, disp: Int, yPos: Int) {
            faceArgs = listOf(portraitId, x, y, disp, yPos)
        }
        override fun setPrimaryHBlankHandler() { events.add("hblank") }
        override fun enableBgSync(mask: Int) { bgSyncMask = bgSyncMask or mask }
        override fun enablePaletteSync() { palSyncCount++ }
        override fun backupBgPalette() { events.add("backupPal") }
        override fun setLevels(preLevel: Int, postLevel: Int) {
            this.preLevel = preLevel
            this.postLevel = postLevel
        }
        override fun setStat(index: Int, baseValue: Int, postValue: Int) {
            baseStats[index] = baseValue
            postStats[index] = postValue
        }
        override fun drawInitialStatusTexts(
            snapshot: EkrLevelUpInit.UnitStatSnapshot,
            preLevel: Int,
        ) {
            events.add("initText:$preLevel")
        }
        override fun drawUnitNameText(nameTextId: Int, tileX: Int, tileY: Int) {
            drawnUnitName = Triple(nameTextId, tileX, tileY)
        }
    }

    @Test
    @VerifiesPort(
        "NewEkrLevelup",
        "EkrLvup_OnPrepare",
        "EkrLvup_InitScreen",
        "EkrLvup_InitLevelUpBox",
        "EkrLvup_SetBgs",
        "EkrLvup_InitPalette",
        "EkrLvup_InitStatusText",
    )
    fun matchesLevelUpInitSequenceAgainstCapture() {
        val procs = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val unit1 = Files.readAllBytes(runDir.resolve("unit1.watch.bin"))
        val preBase = 10000 * 0x48
        val postBase = 10500 * 0x48

        val beforeStats = intArrayOf(
            unit1[preBase + 0x12].toInt() and 0xFF, // maxHP
            unit1[preBase + 0x14].toInt() and 0xFF, // pow
            unit1[preBase + 0x15].toInt() and 0xFF, // skl
            unit1[preBase + 0x18].toInt() and 0xFF, // lck
            unit1[preBase + 0x16].toInt() and 0xFF, // spd
            unit1[preBase + 0x17].toInt() and 0xFF, // def
            unit1[preBase + 0x19].toInt() and 0xFF, // res
            0, // con
        )
        val afterStats = intArrayOf(
            unit1[postBase + 0x12].toInt() and 0xFF,
            unit1[postBase + 0x14].toInt() and 0xFF,
            unit1[postBase + 0x15].toInt() and 0xFF,
            unit1[postBase + 0x18].toInt() and 0xFF,
            unit1[postBase + 0x16].toInt() and 0xFF,
            unit1[postBase + 0x17].toInt() and 0xFF,
            unit1[postBase + 0x19].toInt() and 0xFF,
            0,
        )
        val deltas = IntArray(8) { afterStats[it] - beforeStats[it] }
        val preLevel = unit1[preBase + 8].toInt() and 0xFF
        val postLevel = unit1[postBase + 8].toInt() and 0xFF
        assertEquals(1, preLevel)
        assertEquals(2, postLevel)

        val mainAnim = Anim().apply { oam2Base = 0x9B00 }
        val coreAnim = Anim().apply { oam2Base = 0x7A00 }
        val snapshot = EkrLevelUpInit.UnitStatSnapshot(
            levelPrevious = preLevel,
            baseStats = beforeStats,
            statChanges = deltas,
            portraitId = 0x02,
            classNameTextId = 0x2BE,
            hasMagicRank = false,
        )
        val env = FakeEnv(coreAnim, snapshot)

        // 1. NewEkrLevelup matches ProcScr_EkrLevelup start frame (f10074).
        assertTrue(readProcPresent(procs, 10074, 0x0875932C))
        val proc = EkrLevelUpInit.newEkrLevelup(env, mainAnim)
        assertEquals(mainAnim, proc.aisMain)
        assertEquals(coreAnim, proc.aisCore)
        assertFalse(proc.isPromotion)
        assertEquals(0, proc.timer)

        // 2. EkrLvup_OnPrepare matches sub-proc spawn frames (OBJ2 f10075, BG2/COL f10099,
        //    Efxlvupbg f10133) -> exact delta +0, +24, +58 ticks!
        assertTrue(readProcPresent(procs, 10075, 0x08759524)) // efxLvupOBJ2
        assertTrue(readProcPresent(procs, 10099, 0x087594F4)) // efxLvupBG2
        assertTrue(readProcPresent(procs, 10099, 0x08759544)) // efxLvupBGCOL
        assertTrue(readProcPresent(procs, 10133, 0x08759484)) // Efxlvupbg
        for (tick in 1..83) {
            EkrLevelUpInit.ekrLvupOnPrepare(env, proc)
            if (tick == 1) assertEquals(listOf("spellCast", "obj2:120,88"), env.events)
            if (tick == 25) assertEquals(4, env.events.size)
            if (tick == 59) assertEquals(5, env.events.size)
            if (tick == 73) assertEquals(6, env.events.size)
            if (tick < 83) assertFalse(proc.broken)
        }
        assertTrue(proc.broken)
        assertEquals(0, proc.timer)
        assertEquals(
            listOf("spellCast", "obj2:120,88", "bg2", "bgCol", "bg", "spellEnd"),
            env.events,
        )

        // 3. EkrLvup_InitScreen sets layer 3, BG priorities, scroll pos 0x90, and gauge mode 2.
        proc.broken = false
        env.events.clear()
        EkrLevelUpInit.ekrLvupInitScreen(env, proc)
        assertTrue(proc.broken)
        assertEquals(0x3 shl 10, mainAnim.oam2Base and EkrLevelUpInit.OAM2_LAYER_MASK)
        assertEquals(0x3 shl 10, coreAnim.oam2Base and EkrLevelUpInit.OAM2_LAYER_MASK)
        assertEquals(listOf(2, 1, 0, 3), env.bgPriorities)
        assertEquals(0x90 to 0x90, env.scrollPos)
        assertTrue(env.events.contains("gauge:2"))
        assertTrue(env.events.contains("scrollHb"))

        // 4. EkrLvup_InitLevelUpBox + EkrLvup_InitStatusText populate exact Eirika stats.
        proc.broken = false
        env.events.clear()
        EkrLevelUpInit.ekrLvupInitLevelUpBox(env, proc)
        assertTrue(proc.broken)
        assertEquals(EkrLevelUpInit.EKR_LVUP_UI_BASE, proc.timer)
        assertEquals(listOf(0x02, 0xBC, 0x18, 0x1042, 0xA0), env.faceArgs)
        assertEquals(preLevel, env.preLevel)
        assertEquals(postLevel, env.postLevel)
        for (i in 0 until 8) {
            assertEquals(beforeStats[i], env.baseStats[i])
            assertEquals(afterStats[i], env.postStats[i])
        }
        assertTrue(env.events.contains("initText:$preLevel"))

        // 5. EkrLvup_SetBgs enables BG0/BG1/BG2 sync + HBlank + palette sync.
        proc.broken = false
        env.events.clear()
        val prevPalSync = env.palSyncCount
        EkrLevelUpInit.ekrLvupSetBgs(env, proc)
        assertTrue(proc.broken)
        assertEquals(0b111, env.bgSyncMask)
        assertEquals(prevPalSync + 1, env.palSyncCount)
        assertTrue(env.events.contains("hblank"))

        // 6. EkrLvup_InitPalette resets unk_44..50 and backs up PAL_BG(0..15).
        proc.broken = false
        env.events.clear()
        proc.timer = EkrLevelUpInit.EKR_LVUP_UI_BASE
        EkrLevelUpInit.ekrLvupInitPalette(env, proc)
        assertTrue(proc.broken)
        assertEquals(0, proc.timer)
        assertEquals(-2, proc.unk4C)
        assertEquals(-4, proc.unk50)
        assertTrue(env.events.contains("backupPal"))

        // 7. Verify animPosition == 0 selects the left unit portrait (isRight = false).
        val leftSides = mutableListOf<Boolean>()
        val sideEnv = object : EkrLevelUpInit.Env by env {
            override fun animPosition(ais: Anim): Int = 0
            override fun levelUpUnitStats(isRight: Boolean): EkrLevelUpInit.UnitStatSnapshot {
                leftSides.add(isRight)
                return snapshot
            }
        }
        proc.broken = false
        EkrLevelUpInit.ekrLvupInitLevelUpBox(sideEnv, proc)
        assertEquals(false, leftSides.first())

        // EkrLvup_DrawUnitName is promotion-only (Transcribed, not @VerifiesPort).
        EkrLevelUpInit.ekrLvupDrawUnitName(env, proc)
        assertEquals(Triple(0x2BE, 2, 7), env.drawnUnitName)
    }
}
