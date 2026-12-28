package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.DoorAndChestKey
import fe8.game.bm.FogMap
import fe8.game.bm.GreenPhase
import fe8.game.bm.PlaySt
import fe8.game.bm.StealMenu
import fe8.game.bm.UnitTable
import gba.core.sram.SaveStorage
import gba.testkit.AllocationMeter
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * `C14-w` WIRE: `M6-H` milestone closing gate verifying that Chapters 1–4 gameplay
 * components (`FogMap`, `GreenPhase`, `StealMenu`, `DoorAndChestKey`, etc.) integrate cleanly
 * with captured retail EWRAM fixtures and that steady-state `Fe8Boot` idle and per-frame
 * `M6-H` queries allocate `0 B/frame`.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class M6HEarlyChaptersCloseWireTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )
    private val romFile = File(assets, "baserom.gba")
    private var cachedRomBytes: ByteArray? = null

    @AfterAll
    fun release() {
        cachedRomBytes = null
    }

    private fun romBytes(): ByteArray =
        cachedRomBytes ?: romFile.readBytes().also { cachedRomBytes = it }

    private fun assumeInputs() {
        assumeTrue(ref.available && romFile.isFile, "reference data / ROM not present")
    }

    private class Image(private val image: ByteArray) : SaveStorage {
        override fun load(dest: ByteArray): Boolean {
            image.copyInto(dest)
            return true
        }

        override fun store(src: ByteArray) {}
    }

    private fun bootToIdle(): Fe8Boot {
        val pulse = arrayOf<Any>(0, 1)
        var frame = 0
        var idle = false
        val keyFn = @Suppress("UNCHECKED_CAST") ({
            if (!idle) pulse[if (frame % 20 in 5..8) 1 else 0] else 0
        } as () -> Int)
        val boot = Fe8Boot(
            RomView.ofRom(romBytes()),
            keyFn,
            RngService(),
            saveStorage = Image(ref.run(RUN_RESUME).sram("s01001")),
        )
        boot.gpuFrame
        var guard = 0
        while (boot.engine.find(boot.playerPhaseScript)?.scrCur != IDLE_POSITION) {
            check(guard++ < 10_000) { "did not reach PlayerPhase idle" }
            boot.frame()
            frame++
        }
        idle = true
        return boot
    }

    @Test
    fun `early chapter M6-H components are wired into Fe8Boot and coexist over captured EWRAM`() {
        assumeInputs()
        val boot = bootToIdle()
        val refOut: Path = assets.toPath().resolve("reference/out")

        // Verify Fe8Boot exposes wired M6-H subsystems.
        assertNotNull(boot.fogMap)
        assertNotNull(boot.greenPhase)
        assertNotNull(boot.muFogBump)
        assertNotNull(boot.carrierDeathDrop)
        assertNotNull(boot.itemUse)
        assertNotNull(boot.doorAndChestKey)
        assertNotNull(boot.stealMenu)

        // Verify PlayerPhaseWiring routes UnitActionMenu M6-H hooks to real ports.
        val menuHooks = boot.unitActionMenu?.hooks
        assertNotNull(menuHooks, "unitActionMenu must be wired at PlayerPhase idle")
        val eirikaId = 1
        val off = boot.units.unitOffset(eirikaId)
        val savedCurHp = boot.units.bytes[off + 0x13]
        val maxHp = boot.units.bytes[off + 0x12].toInt() and 0xFF
        boot.units.bytes[off + 0x13] = maxHp.toByte()
        assertEquals(false, menuHooks!!.canUnitUseItem(eirikaId, 0x056C)) // Vulnerary at full HP
        if (maxHp > 1) {
            boot.units.bytes[off + 0x13] = (maxHp - 1).toByte()
            assertEquals(true, menuHooks.canUnitUseItem(eirikaId, 0x056C)) // Vulnerary injured
        }
        boot.units.bytes[off + 0x13] = savedCurHp

        // Door / chest / steal hook queries run against live map without crashing.
        assertEquals(0, menuHooks.doorTargetCount(eirikaId))
        assertEquals(false, menuHooks.canUnitUseChestKeyItem(eirikaId))
        assertTrue(menuHooks.stealTargetCount(eirikaId) >= 0)

        // Verify boot.muFogBump initializes proc state cleanly (wired into Fe8Boot.mu).
        var apCreated = 0
        boot.muFogBump.hooks.createApHandle = { apCreated++; 7 }
        val bumpState = boot.muFogBump.startMuFogBump(16, 32)
        assertEquals(1, apCreated, "boot.muFogBump must invoke createApHandle")
        assertEquals(7, bumpState.spriteAnim)
        assertEquals(false, boot.muFogBump.isFogBumpFxActive())

        // Verify BmBattle.dropRescueOnDeath invokes the real wired Fe8Boot.carrierDeathDrop
        // (with refreshed map dimensions, movementAt, and RescueActions.unitDrop).
        val rescueeId = 2
        val rescueeOff = boot.units.unitOffset(rescueeId)
        val savedState = boot.units.state(eirikaId)
        val savedRescueLink = boot.units.bytes[off + 0x1B]
        val savedRescueeState = boot.units.state(rescueeId)
        val savedRescueeLink = boot.units.bytes[rescueeOff + 0x1B]
        val savedRescueeX = boot.units.bytes[rescueeOff + 0x10]
        val savedRescueeY = boot.units.bytes[rescueeOff + 0x11]
        val carrierX = boot.units.bytes[off + 0x10].toInt() and 0xFF
        val carrierY = boot.units.bytes[off + 0x11].toInt() and 0xFF
        val dropX = if (carrierX + 1 < boot.battleBmMap.sizeX) carrierX + 1 else carrierX - 1
        val dropY = carrierY
        val savedMove = boot.battleBmMap.movement[dropY, dropX]
        val savedUnitMap = boot.battleBmMap.unit[dropY, dropX]
        val savedHiddenMap = boot.battleBmMap.hidden[dropY, dropX]
        val savedCarrierUnitMap = boot.battleBmMap.unit[carrierY, carrierX]

        boot.units.bytes[off + 0x13] = 0
        boot.units.setState(eirikaId, savedState or fe8.game.bm.CarrierDeathDrop.US_RESCUING)
        boot.units.bytes[off + 0x1B] = rescueeId.toByte()
        boot.units.setState(
            rescueeId,
            savedRescueeState or fe8.game.bm.RescueActions.US_RESCUED or fe8.game.bm.RescueActions.US_HIDDEN,
        )
        boot.units.bytes[rescueeOff + 0x1B] = eirikaId.toByte()
        boot.battleBmMap.movement[dropY, dropX] = 1
        boot.battleBmMap.unit[dropY, dropX] = 0
        boot.battleBmMap.hidden[dropY, dropX] = 0

        boot.sharedBattle.dropRescueOnDeath(eirikaId)

        assertEquals(
            0,
            boot.units.state(eirikaId) and fe8.game.bm.CarrierDeathDrop.US_RESCUING,
            "US_RESCUING must be cleared on carrier after real dropRescueOnDeath",
        )
        assertEquals(
            0,
            boot.units.state(rescueeId) and
                (fe8.game.bm.RescueActions.US_RESCUED or fe8.game.bm.RescueActions.US_HIDDEN),
            "US_RESCUED and US_HIDDEN must be cleared on rescuee after real dropRescueOnDeath",
        )
        assertEquals(0, boot.units.bytes[off + 0x1B].toInt() and 0xFF, "carrier rescue link cleared")
        assertEquals(0, boot.units.bytes[rescueeOff + 0x1B].toInt() and 0xFF, "rescuee rescue link cleared")

        // Restore unit and map state.
        boot.units.bytes[off + 0x13] = savedCurHp
        boot.units.setState(eirikaId, savedState)
        boot.units.bytes[off + 0x1B] = savedRescueLink
        boot.units.setState(rescueeId, savedRescueeState)
        boot.units.bytes[rescueeOff + 0x1B] = savedRescueeLink
        boot.units.bytes[rescueeOff + 0x10] = savedRescueeX
        boot.units.bytes[rescueeOff + 0x11] = savedRescueeY
        boot.battleBmMap.movement[dropY, dropX] = savedMove
        boot.battleBmMap.unit[dropY, dropX] = savedUnitMap
        boot.battleBmMap.hidden[dropY, dropX] = savedHiddenMap
        boot.battleBmMap.unit[carrierY, carrierX] = savedCarrierUnitMap

        // Also validate coexistence over captured Ch6 fog & Ch8 steal/key EWRAM fixtures.
        val rom = RomView.ofRom(romBytes())
        val fogEwram = Files.readAllBytes(refOut.resolve("ram_trace_ch6_fog/f01170.ewram.bin"))
        val fogUnits = UnitTable(rom).apply { loadFrom(fogEwram) }
        val fogPlaySt = PlaySt().apply {
            chapterIndex = fogEwram[0x2BCF0 + 0x0E].toInt() and 0xFF
            chapterVisionRange = fogEwram[0x2BCF0 + 0x0D].toInt() and 0xFF
        }
        val fog = FogMap(fogUnits, fogPlaySt, ActiveUnit())
        assertEquals(3, fogPlaySt.chapterVisionRange)
        assertEquals(3, fog.getUnitFogViewRange(1))

        val stealEwram = Files.readAllBytes(refOut.resolve("ram_trace_ch8_steal/steal_menu.ewram.bin"))
        val stealUnits = UnitTable(rom).apply { loadFrom(stealEwram) }
        val stealActive = ActiveUnit().apply {
            unitId = 8
            action.subjectIndex = 8
            action.targetIndex = 0x8A
        }
        val steal = StealMenu(stealUnits, stealActive)
        steal.hooks.getItemType = { item -> if ((item and 0xFF) == 0x6A) StealMenu.ITYPE_ITEM else 1 }
        assertTrue(steal.isItemStealable(0x16A))

        val keyEwram = Files.readAllBytes(refOut.resolve("ram_trace_ch8_key/colm_at_door.ewram.bin"))
        val keyUnits = UnitTable(rom).apply { loadFrom(keyEwram) }
        val keyActive = ActiveUnit().apply { unitId = 8 }
        val key = DoorAndChestKey(keyUnits, keyActive)
        key.hooks.getUnitKeyItemSlotForTerrain = { _, terrain ->
            if (terrain == DoorAndChestKey.TERRAIN_DOOR) 1 else -1
        }
        assertEquals(0x17, key.doorCommandEffect())
        assertEquals(DoorAndChestKey.UNIT_ACTION_DOOR, keyActive.action.unitActionType)

        val green = GreenPhase(fogUnits, fogPlaySt)
        assertTrue(green.countGreenUnits() >= 0)
    }

    @Test
    @Tag("serial")
    fun `steady state Fe8Boot idle and M6-H per-frame queries allocate zero bytes per frame`() {
        assumeInputs()
        val boot = bootToIdle()
        assertNotNull(boot.engine.find(boot.playerPhaseScript), "PlayerPhase proc alive")
        assertEquals(0, boot.loop.bmSt.lock, "Game unlocked in idle")

        val rom = RomView.ofRom(romBytes())
        val fogEwram = Files.readAllBytes(
            assets.toPath().resolve("reference/out/ram_trace_ch6_fog/f01170.ewram.bin"),
        )
        val units = UnitTable(rom).apply { loadFrom(fogEwram) }
        val playSt = PlaySt().apply { chapterVisionRange = 3 }
        val fog = FogMap(units, playSt, ActiveUnit())
        val green = GreenPhase(units, playSt)

        // Warm up JIT/caches.
        repeat(2) {
            boot.frame()
            fog.getUnitFogViewRange(1)
            green.countGreenUnits()
        }
        val before = AllocationMeter.current()
        repeat(10) {
            boot.frame()
            fog.getUnitFogViewRange(1)
            green.countGreenUnits()
        }
        val after = AllocationMeter.current()
        assertEquals(0L, after - before, "Steady-state M6-H idle + queries allocated ${after - before} B")
    }

    private companion object {
        const val RUN_RESUME = "ram_trace_prologue_resume"
        const val IDLE_POSITION = 16
    }
}
