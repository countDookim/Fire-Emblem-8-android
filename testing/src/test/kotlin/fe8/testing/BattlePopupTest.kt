package fe8.testing

import fe8.game.bm.EkrPopup
import gba.testkit.ReferenceData
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.util.zip.CRC32

/** The anim script of a popup's icon. */
internal const val POPUP_ICON_SCRIPT = 0x0878D518

/** The Rapier's id, and where `struct ItemData` of it keeps the weapon exp a hit gives. */
private const val RAPIER = 0x09
private const val RAPIER_WEXP = 0x809B10 + RAPIER * 0x24 + 0x20

/** Eirika's `struct CharacterData`, and `struct Unit`'s five item halfwords. */
private const val EIRIKA_DATA = 0x08803D64
private const val ITEMS = 0x1E

/** Whether a popup's icon is on the battle screen of [replay]. */
internal fun popupShown(replay: AttackReplay): Boolean = replay.game.battleAnim?.animPool?.slots
    ?.any { it.state != 0 && it.pScrStart == POPUP_ICON_SCRIPT } == true

/**
 * The Prologue's attack of `ram_trace_prologue_attack_gfx` at its first idle player phase, changed
 * so that it ends in a popup: with [broken] Eirika's Rapier has one use left, else its hits give
 * so much weapon exp that her sword rank rises.
 */
internal fun popupFightAtIdle(
    ref: ReferenceData,
    assets: File,
    broken: Boolean,
    withSound: Boolean = false,
): AttackReplay {
    val replay = AttackReplay(
        ref, assets, "ram_trace_prologue_attack_gfx", 1600, withSound = withSound,
        patchRom = { rom -> if (!broken) rom[RAPIER_WEXP] = 100 },
    )
    val boot = replay.game
    replay.runUntil {
        boot.engine.find(boot.playerPhaseScript)?.scrCur == AttackReplay.IDLE_POSITION
    }
    if (broken) {
        val units = boot.units
        val eirika = (1 until 0x40)
            .filter { units.isValid(it) }
            .map { units.unitOffset(it) }
            .single { at ->
                (0 until 4).all { units.bytes[at + it] == (EIRIKA_DATA shr 8 * it).toByte() }
            }
        val rapier = (0 until 5).map { eirika + ITEMS + 2 * it }
            .single { units.bytes[it].toInt() == RAPIER }
        units.bytes[rapier + 1] = 1
    }
    return replay
}

/**
 * The popups at the end of a fight on the full-screen battle screen (`BUG-dev13c6b`).
 *
 * No published capture holds one. The checksums were taken from local mGBA runs of
 * `ram_trace_prologue_attack_gfx`'s script with 250 more frames: one with the ROM patched as
 * [popupFightAtIdle] patches it, one with the Rapier's uses set to 1 in the save. Every frame of
 * both popups then matched this port's screen but for the weapon-triangle arrows.
 *
 * Spec: `src/banim-ekrpopup.c`.
 */
class BattlePopupTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )

    /** What a popup puts on screen, as checksums of the captured run. */
    private data class Picture(
        val pixels: String,
        val tiles: String,
        val map: String,
        val icon: String,
        val palettes: String,
        val sprite: Triple<Int, Int, Int>,
    )

    @Test
    fun `a rank gain shows its popup as the console does`() = assertPopup(
        broken = false,
        song = 0x5A,
        shown = 97,
        untilFullVolume = 5,
        Picture(
            "dae16daf", "98389f3d", "4db494e5", "ee39c5d5", "335a1e77",
            Triple(0x38, 0x403D, 0x2440),
        ),
    )

    @Test
    fun `a broken weapon shows its popup as the console does`() = assertPopup(
        broken = true,
        song = 0x5C,
        shown = 109,
        // The right fighter's broken weapon is the last popup, which restarts the timer.
        untilFullVolume = 17,
        Picture(
            "60401438", "d5ac9539", "63ae134d", "386b5fb2", "197ad20a",
            Triple(0x38, 0x4073, 0x2440),
        ),
    )

    private fun assertPopup(
        broken: Boolean,
        song: Int,
        shown: Int,
        untilFullVolume: Int,
        picture: Picture,
    ) {
        val replay = popupFightAtIdle(ref, assets, broken, withSound = true)
        val boot = replay.game
        val m4a = checkNotNull(boot.m4a)
        val music = m4a.players[0].tracks[0]
        val header = m4a.songs.header(song)
        var starts = 0
        var playing = 0
        var clock = 0
        var count = 0
        var removedAt = 0
        var fullAt = 0
        var steps = 0
        while (fullAt == 0) {
            assertTrue(steps++ < STEP_LIMIT, "the popup never ran (count $count)")
            replay.step()
            for (effect in m4a.players) {
                if (effect.songHeader == header && (playing != header || effect.clock < clock)) {
                    starts++
                }
                if (effect.songHeader == header) clock = effect.clock
            }
            playing = if (m4a.players.any { it.songHeader == header }) header else 0
            if (count == 0 && !popupShown(replay)) continue
            count++
            if (removedAt == 0 && !popupShown(replay)) removedAt = count
            if (removedAt == 0) {
                assertEquals(DUCKED, music.volX, "music volume at count $count")
            } else if (music.volX == FULL) {
                fullAt = count
            }
            if (count == FIRST_LOOK || count == LAST_LOOK) {
                assertEquals(picture, picture(replay), "count $count")
            }
        }
        assertEquals(shown + 1, removedAt, "the count the popup is gone on")
        assertEquals(untilFullVolume, fullAt - removedAt, "runs from the removal to full volume")
        assertEquals(1, starts, "starts of the popup's sound")
        val map = boot.ui.env.hardware.mapBuffer(1)
        assertTrue((0 until 4 * 32).all { map[it].toInt() == 0 }, "the box stayed on BG1")
        replay.runToCombatEnd()
        assertFalse(popupShown(replay), "the icon stayed")
    }

    private fun picture(replay: AttackReplay): Picture {
        val boot = replay.game
        val hardware = boot.ui.env.hardware
        boot.render()
        val pixels = ByteArray(240 * (LOOK_END - LOOK_TOP) * 3) {
            val color = boot.screen.pixels[(LOOK_TOP * 240 + it / 3)]
            (color shr (16 - it % 3 * 8) and 0xF8).toByte()
        }
        val vram = hardware.vram
        val icon = vram.copyOfRange(0x10800, 0x10840) + vram.copyOfRange(0x10C00, 0x10C40)
        val colors = (16 until 32) + (288 until 304)
        val palettes = ByteArray(colors.size * 2) {
            val color = hardware.paletteRam[colors[it / 2]].toInt() and 0x7FFF
            (color shr it % 2 * 8).toByte()
        }
        val oam = boot.loop.oam.oam
        val sprite = (0 until 128).map { i ->
            Triple(
                oam[i * 4].toInt() and 0xFFFF,
                oam[i * 4 + 1].toInt() and 0xFFFF,
                oam[i * 4 + 2].toInt() and 0xFFFF,
            )
        }.single { it.third == ICON_ATTR2 && it.first and 0x300 != 0x200 }
        return Picture(
            crc(pixels),
            crc(vram.copyOfRange(0x2000, 0x2800)),
            crc(vram.copyOfRange(0x6800, 0x7000)),
            crc(icon),
            crc(palettes),
            sprite,
        )
    }

    private fun crc(bytes: ByteArray): String =
        "%08x".format(CRC32().apply { update(bytes) }.value)

    /**
     * Each side's rank gain, then each side's broken weapon. A fight cannot earn more than one
     * (only one side is the player's, and a broken weapon gains no exp), so this asks [EkrPopup]
     * directly.
     */
    @Test
    fun `the popups of both sides follow one another`() {
        val events = ArrayList<String>()
        var run = 0
        val popup = EkrPopup(
            object : EkrPopup.Env {
                override val distanceType = 0
                override fun factionPal(pos: Int) = 0
                override fun hasGainedWeaponLevel(pos: Int) = true
                override fun didBreakWeapon(pos: Int) = true
                override fun weaponBefore(pos: Int) = pos + 1
                override fun setSeVolume(volume: Int) {
                    events += "$run volume $volume"
                }

                override fun showPopup(kind: EkrPopup.Kind, item: Int) {
                    events += "$run $kind $item"
                }

                override fun removePopup() {
                    events += "$run removed"
                }
            },
        )
        popup.newEkrPopup()
        while (!popup.checkEkrPopupEnded()) {
            run++
            popup.run()
            assertTrue(run < STEP_LIMIT, "the popups never ended")
        }
        assertEquals(
            listOf(
                "0 volume 128",
                "18 RANK_UP 1", "115 removed",
                "116 RANK_UP 2", "213 removed",
                "214 WEAPON_BROKE 1", "323 removed",
                "324 WEAPON_BROKE 2", "433 removed",
                "450 volume 256",
            ),
            events,
        )
    }

    /** An enemy's or an ally's rank and weapon are nobody's business. */
    @Test
    fun `only a player unit has popups`() {
        val volumes = ArrayList<Int>()
        val popup = EkrPopup(
            object : EkrPopup.Env {
                override val distanceType = 0
                override fun factionPal(pos: Int) = pos + 1
                override fun hasGainedWeaponLevel(pos: Int) = true
                override fun didBreakWeapon(pos: Int) = true
                override fun weaponBefore(pos: Int) = 1
                override fun setSeVolume(volume: Int) {
                    volumes += volume
                }
            },
        )
        popup.newEkrPopup()
        assertTrue(popup.checkEkrPopupEnded())
        assertNull(popup.activeProc)
        assertEquals(emptyList<Int>(), volumes)
    }

    private companion object {
        const val STEP_LIMIT = 3000

        /** `volX` of a track at `Sound_SetSEVolume(0x80)` and `(0x100)`. */
        const val DUCKED = 32
        const val FULL = 64

        /** Counts from the icon's first frame on which the screen is checked. */
        const val FIRST_LOOK = 6
        const val LAST_LOOK = 42

        /** The scanlines of the box. */
        const val LOOK_TOP = 48
        const val LOOK_END = 80

        const val ICON_ATTR2 = 0x2440
    }
}
