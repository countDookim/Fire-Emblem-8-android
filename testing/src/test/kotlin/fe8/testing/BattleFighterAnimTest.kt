package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.bm.EkrBattleMainLoop
import fe8.game.bm.EkrBattleRound
import gba.audio.M4aPlayer
import gba.audio.M4aSongTable
import gba.audio.M4aTrack
import gba.render.FrameBuffer
import gba.testkit.ReferenceData
import gbafe.anim.Anim
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * The fighters of the full-screen battle screen through the real boot, against mGBA's RAM of
 * `ram_trace_prologue_attack` (Eirika attacks a soldier and is countered, animations on).
 *
 * From the frame the battle proc creates the fighters (the game's f1498) every frame's four anims
 * and both HP gauges are compared with the capture until the experience bar is due (f1861).
 */
class BattleFighterAnimTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )

    @Test
    fun `the fighters play the fight as the capture does`() {
        assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file")
        val replay = AttackReplay(ref, assets, RUN, END_FRAME)
        val boot = replay.game
        val run = replay.run
        val byStep = run.dumps.entries.associate { it.value to it.key }
        replay.runUntil {
            boot.battleAnim?.currentMainUpdate == EkrBattleMainLoop.MainUpdate.IN_BATTLE
        }
        val player = checkNotNull(boot.battleAnim)

        val hardware = boot.ui.env.hardware
        val pictureFrames = ArrayList<Int>()
        var whiteFrames = 0
        val differences = ArrayList<String>()
        for (frame in FIRST_FRAME..LAST_FRAME) {
            if (frame in LAG_FRAMES) continue
            replay.step()
            val ewram = run.region(byStep.getValue(frame), "ewram")
            fun u8(at: Int) = ewram[at - EWRAM].toInt() and 0xFF
            fun u16(at: Int) = u8(at) or (u8(at + 1) shl 8)
            fun u32(at: Int) = u16(at) or (u16(at + 2) shl 16)

            fun compare(what: String, want: Int, got: Int) {
                if (want != got) {
                    differences += "f$frame $what want ${want.toString(16)} got ${got.toString(16)}"
                }
            }
            for (i in 0 until 4) {
                val p = u32(G_ANIMS + 4 * i)
                val anim = checkNotNull(player.anims[i]) { "anim $i at f$frame" }
                compare("anim $i state", u16(p), anim.state)
                compare("anim $i x", u16(p + 0x02), anim.xPosition and 0xFFFF)
                compare("anim $i y", u16(p + 0x04), anim.yPosition and 0xFFFF)
                compare("anim $i timer", u16(p + 0x06), anim.timer and 0xFFFF)
                compare("anim $i state2", u16(p + 0x0C), anim.state2)
                compare("anim $i round", u8(p + 0x0E), anim.nextRoundId)
                compare("anim $i state3", u16(p + 0x10), anim.state3)
                compare("anim $i round type", u8(p + 0x12), anim.currentRoundType)
                compare("anim $i script", u32(p + 0x20), anim.pScrCurrent)
                compare("anim $i sprites", u32(p + 0x3C), anim.pSpriteData)
            }
            for (side in 0..1) {
                compare("gauge $side", u16(GAUGE_HP + 2 * side), player.gaugeHp[side])
            }
            // The impact picture's tilemap and palette, and the two pulsing HP bar palettes.
            val bg1 = hardware.mapBuffer(1)
            for (at in bg1.indices) {
                compare("BG1 entry $at", u16(BG1_MAP + 2 * at), bg1[at].toInt() and 0xFFFF)
            }
            if (hardware.paletteRam.all { it == WHITE }) whiteFrames++
            // The run also holds every tenth screen: the three impact pictures, and the panels
            // shaking under a blow with the running HP figure large.
            if (frame % 10 == 0 && frame != AFTER_LAG_FRAME) {
                boot.render()
                val screen = run.frameRgb("f%05d".format(frame))
                compare("pixels of the screen", 0, differentPixels(boot, screen))
            }
            val pictured = bg1.any { it.toInt() != 0 }
            if (pictured) pictureFrames += frame
            val rows = if (pictured) listOf(1, HP_BAR_ROW, HP_BAR_ROW + 1) else PULSE_ROWS
            for (row in rows) {
                for (i in row * 16 until row * 16 + 16) {
                    val color = hardware.palette[i].toInt() and 0xFFFF
                    compare("colour $i", u16(PALETTE + 2 * i), color)
                }
            }
            if (differences.size > 20) break
        }
        assertEquals(emptyList<String>(), differences.take(20), "differences from the capture")
        assertTrue(pictureFrames.size >= MIN_PICTURE_FRAMES, "impacts seen on $pictureFrames")
        assertEquals(BLOWS * FLASH_LENGTH, whiteFrames, "frames of white flash")

        replay.runToCombatEnd()
    }

    @Test
    fun `the experience bar opens, fills and closes as the capture does`() {
        assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file")
        val replay = AttackReplay(ref, assets, RUN, END_FRAME)
        val boot = replay.game
        replay.runUntil { inBattle(replay) }

        val differences = ArrayList<String>()
        var compared = 0
        for (frame in FIRST_FRAME..EXP_LAST_FRAME) {
            if (frame in LAG_FRAMES) continue
            replay.step()
            if (frame <= LAST_FRAME || frame % 10 != 0) continue
            boot.render()
            val screen = replay.run.frameRgb("f%05d".format(frame))
            val different = differentPixels(boot, screen)
            if (different != 0) differences += "f$frame: $different pixels"
            compared++
        }
        assertEquals(emptyList<String>(), differences, "differences from the capture")
        assertEquals((EXP_LAST_FRAME - LAST_FRAME) / 10, compared)
        // The popup's procs pass and the screen starts to close on the captured frame.
        var frame = EXP_LAST_FRAME
        while (inBattle(replay)) {
            replay.step()
            frame++
        }
        assertEquals(CLOSE_FRAME, frame, "the frame the screen starts to close")
        replay.runToCombatEnd()
    }

    @Test
    fun `a fight that levels up shuts the experience bar and ends`() {
        var filled = 0
        fight(
            setUp = { unit(it, EIRIKA)[EXP] = 99 },
            eachFrame = { boot -> if (barTiles(boot) != 0) filled++ },
        )
        assertTrue(filled > 0, "no experience bar was shown")
    }

    /** The number of non-zero entries the experience panel leaves on BG1. */
    private fun barTiles(boot: Fe8Boot): Int {
        val bg1 = boot.ui.env.hardware.mapBuffer(1)
        return (17 * 32 + 6 until 17 * 32 + 24).count { bg1[it].toInt() != 0 }
    }

    @Test
    fun `the fight starts the captured sounds on their frames`() {
        assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file")
        val replay = AttackReplay(ref, assets, RUN, END_FRAME, withSound = true)
        val boot = replay.game
        val run = replay.run
        val byStep = run.dumps.entries.associate { it.value to it.key }
        replay.runUntil { inBattle(replay) }
        val m4a = checkNotNull(boot.m4a)
        fun captured(frame: Int) =
            M4aRam.sound(run.region(byStep.getValue(frame), "iwram")).first

        val want = SongStarts(captured(FIRST_FRAME - 1))
        val got = SongStarts(m4a.players)
        val wantPans = ArrayList<String>()
        val gotPans = ArrayList<String>()
        var panned = 0
        for (frame in FIRST_FRAME..EXP_LAST_FRAME) {
            if (frame in LAG_FRAMES) continue
            replay.step()
            val theirs = captured(frame)
            want.add(frame, theirs)
            got.add(frame, m4a.players)
            for (i in FIRST_EFFECT_PLAYER until theirs.size) {
                for (t in 0 until theirs[i].trackCount) {
                    val track = theirs[i].tracks[t]
                    if (track.flags and M4aTrack.FLG_EXIST == 0) continue
                    if (track.panX != 0) panned++
                    wantPans += "f$frame player $i track $t pan ${track.panX}"
                    gotPans += "f$frame player $i track $t pan ${m4a.players[i].tracks[t].panX}"
                }
            }
        }
        assertTrue(want.starts.size >= MIN_STARTS, "captured starts: ${want.starts}")
        val barSong = m4a.songs.header(SONG_EXP_BAR).toString(16)
        assertTrue(want.starts.any { it.endsWith(" $barSong") }, "the bar's song: ${want.starts}")
        assertEquals(want.starts, got.starts, "songs started (frame, player, song header)")
        assertTrue(panned > 0, "the capture pans no effect track")
        val wrong = wantPans.indices.filter { wantPans[it] != gotPans[it] }
        assertEquals(emptyList<String>(), wrong.take(8).map { "${wantPans[it]}: ${gotPans[it]}" })
    }

    @Test
    fun `a second sound of one frame starts a frame later, centred`() {
        // A critical blow asks for its own sound and the hit's in the same command; the game
        // queues the second, after it was panned, and its start clears the pan.
        val starts = ArrayList<Pair<Int, Int>>()
        val pans = HashMap<Int, Int>()
        var headers = IntArray(0)
        var frame = 0
        var critFrame = -1
        var hitFrame = -1
        fight(withSound = true, eachFrame = { boot ->
            val m4a = checkNotNull(boot.m4a)
            val players = m4a.players
            if (headers.isEmpty()) headers = IntArray(players.size) { players[it].songHeader }
            for (i in FIRST_EFFECT_PLAYER until players.size) {
                val header = players[i].songHeader
                if (header == headers[i]) continue
                headers[i] = header
                val pan = players[i].tracks[0].panX
                if (critFrame < 0 && header == m4a.songs.header(SONG_CRITICAL_HIT)) {
                    critFrame = frame
                    pans[SONG_CRITICAL_HIT] = pan
                }
                if (hitFrame < 0 && critFrame >= 0 &&
                    header == m4a.songs.header(SONG_FIRST_HIT)
                ) {
                    hitFrame = frame
                    pans[SONG_FIRST_HIT] = pan
                }
                starts += frame to header
            }
            frame++
        }) { boot, enemy -> boot.units.bytes[enemy + LUCK] = -100 }
        assertTrue(critFrame >= 0 && hitFrame >= 0, "the critical hit's songs: $starts ")
        assertEquals(critFrame + 1, hitFrame, "the hit's song waits a frame")
        assertTrue(pans.getValue(SONG_CRITICAL_HIT) != 0, "the critical's song is panned")
        assertEquals(0, pans.getValue(SONG_FIRST_HIT), "the queued song is centred")
    }

    /** The songs the sound effect players start: a new header, or its clock starting over. */
    private class SongStarts(players: List<M4aPlayer>) {
        private val headers = IntArray(players.size) { players[it].songHeader }
        private val clocks = IntArray(players.size) { players[it].clock }
        val starts = ArrayList<String>()

        fun add(frame: Int, players: List<M4aPlayer>) {
            for (i in FIRST_EFFECT_PLAYER until players.size) {
                val player = players[i]
                if (player.songHeader != headers[i] || player.clock < clocks[i]) {
                    starts += "f$frame player $i song ${player.songHeader.toString(16)}"
                }
                headers[i] = player.songHeader
                clocks[i] = player.clock
            }
        }
    }

    @Test
    fun `the screen with attacking fighters matches the captured frames`() {
        assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file")
        val replay = AttackReplay(ref, assets, GFX_RUN, END_FRAME)
        val boot = replay.game
        replay.runUntil { inBattle(replay) }

        var compared = 0
        for (frame in FIRST_FRAME..LAST_FRAME) {
            if (frame in LAG_FRAMES) continue
            replay.step()
            if (frame !in SCREEN_FRAMES) continue
            boot.render()
            val want = replay.run.frameRgb("f%05d".format(frame))
            // The white flash covers the whole screen, the river included.
            val different = differentPixels(boot, want, masked = frame !in FLASH_FRAMES)
            assertEquals(0, different, "pixels of f$frame differ")
            compared++
        }
        assertEquals(SCREEN_FRAMES.size, compared)
    }

    @Test
    fun `a killing blow drains the bar and fades the loser out`() {
        val player = fight { boot, enemy -> boot.units.bytes[enemy + CUR_HP] = 1 }
        assertEquals(0, player.gaugeHp[0], "HP of the soldier")
        val faded = player.lastAnimStates.take(2).all { it and ANIM_HIDDEN != 0 }
        assertTrue(faded, "the soldier is still on screen: ${player.lastAnimStates}")
    }

    @Test
    fun `blows that take no HP still let the fight end`() {
        var letters = 0
        val player = fight(eachFrame = { boot ->
            if (objects(boot).containsAll(LETTERS_ND)) letters++
        }) { boot, enemy -> boot.units.bytes[enemy + DEFENSE] = 100 }
        assertTrue(letters > 0 && letters % LETTER_FRAMES == 0, "frames of NO DAMAGE: $letters")
        // Only Eirika loses HP; the soldier's armour holds.
        assertEquals(player.startHp0, player.gaugeHp[0], "HP of the soldier")
    }

    @Test
    fun `missed blows show MISS and still let the fight end`() {
        var letters = 0
        val player = fight(eachFrame = { boot ->
            if (LETTER_M in objects(boot)) letters++
        }) { boot, enemy -> boot.units.bytes[enemy + SPEED] = 100 }
        assertEquals(player.startHp0, player.gaugeHp[0], "HP of the soldier")
        // Eirika's one blow; the letters over the soldier stay for their 50 frames.
        assertEquals(LETTER_FRAMES, letters, "frames of MISS")
    }

    @Test
    fun `MISS stands over the soldier who dodged`() {
        letters(SCRIPT_MISS, LEFT) { boot, enemy -> boot.units.bytes[enemy + SPEED] = 100 }
    }

    @Test
    fun `NO DAMAGE stands over the soldier whose armour held`() {
        letters(SCRIPT_NO_DAMAGE, LEFT) { boot, enemy -> boot.units.bytes[enemy + DEFENSE] = 100 }
    }

    @Test
    fun `NO DAMAGE over Eirika takes the right side's palette`() {
        letters(SCRIPT_NO_DAMAGE, RIGHT, setUp = { unit(it, EIRIKA)[DEFENSE] = 100 })
    }

    /**
     * Runs a fight and checks that on each frame with letters in [side]'s palette they are one of
     * the sprite lists of the ROM animation [script], 0x28 above that side's fighter
     * (`Spec: src/banim-efxhit.c`, `NewEfxDamageMojiEffectOBJ`), with their tiles loaded.
     */
    private fun letters(
        script: Int,
        side: Int,
        setUp: (AttackReplay) -> Unit = {},
        change: (Fe8Boot, Int) -> Unit = { _, _ -> },
    ) {
        assumeTrue(File(assets, "baserom.gba").isFile, "ROM")
        val rom = RomView.ofRom(File(assets, "baserom.gba").readBytes())
        val sprites = generateSequence(script) { it + 4 }.map { rom.u32(it) }
            .takeWhile { it != ANIM_STOP }.filter { it >= 0 }.map { it and SPRITE_ADDRESS }
            .toSet()
        val tiles = ByteArray(rom.u32(IMG_LETTERS) ushr 8)
        rom.decompressInto(IMG_LETTERS, tiles, 0)
        val attribute = if (side == LEFT) LETTERS_LEFT else LETTERS_RIGHT
        var x = 0
        var y = 0
        var frames = 0
        fight(setUp = setUp, eachFrame = { boot ->
            val oam = boot.loop.oam.oam
            val shown = (0 until 128).filter {
                oam[it * 4 + 2].toInt() and LETTERS_MASK == attribute
            }.map { at -> List(3) { oam[at * 4 + it].toInt() and 0xFFFF } }
            if (shown.isNotEmpty()) {
                // The objects on screen are those of the frame before.
                val want = sprites.map { objectsOf(rom, it, x, y - LETTERS_HEIGHT, attribute) }
                assertTrue(shown in want, "letters $shown over ($x, $y), want one of $want")
                val vram = boot.ui.env.hardware.vram
                val loaded = vram.copyOfRange(LETTERS_VRAM, LETTERS_VRAM + tiles.size)
                assertTrue(loaded.contentEquals(tiles), "the letters' tiles are not loaded")
                frames++
            }
            boot.battleAnim?.anims?.get(side * 2)?.let {
                x = it.xPosition
                y = it.yPosition
            }
        }, change = change)
        assertTrue(frames > 0 && frames % LETTER_FRAMES == 0, "frames of letters: $frames")
    }

    /** The three attributes of each object of the sprite list at [address], put at [x], [y]. */
    private fun objectsOf(
        rom: RomView,
        address: Int,
        x: Int,
        y: Int,
        attr2: Int,
    ): List<List<Int>> = generateSequence(address) { it + 12 }
        .takeWhile { rom.u16(it) != 1 || rom.u16(it + 2) != 0 }
        .map { at ->
            listOf(
                (rom.u16(at) and 0xC000) or ((y + rom.u16(at + 8)) and 0xFF),
                (rom.u16(at + 2) and 0xF000) or ((x + rom.u16(at + 6)) and 0x1FF),
                (rom.u16(at + 4) and 0xF3FF) + attr2,
            )
        }.toList()

    @Test
    fun `a critical blow plays the critical attack and its picture`() {
        // Luck this far below zero makes every blow against the soldiers critical.
        val picture = picture(CRITICAL_MAP, mirrored = true)
        val shown = ArrayList<List<Short>>()
        var showing = false
        val blendsAfter = ArrayList<Int>()
        val player = fight(eachFrame = { boot ->
            val hardware = boot.ui.env.hardware
            val shows = hardware.mapBuffer(1).contentEquals(picture)
            if (shows) shown += hardware.palette.copyOfRange(16, 32).toList()
            if (showing && !shows) blendsAfter += hardware.lcd.bldcnt shr 6 and 3
            showing = shows
        }) { boot, enemy -> boot.units.bytes[enemy + LUCK] = -100 }
        assertTrue(ROUND_CRIT_CLOSE in player.roundTypes, "no critical: ${player.roundTypes}")
        // The picture stands for 17 frames while its palette runs through 16 rows.
        assertTrue(shown.isNotEmpty(), "no critical picture")
        val rows = (listOf(0) + (0..15)).map { paletteRow(CRITICAL_PALETTE, it) }
        assertEquals(rows, shown.take(CRITICAL_LENGTH), "palettes of the picture")
        assertEquals(0, shown.size % CRITICAL_LENGTH, "frames of the picture: ${shown.size}")
        // The picture's alpha blend ends with it (`Spec: src/banim-efxhit.c`,
        // `efxCriricalEffectBGMain`).
        val off = List(shown.size / CRITICAL_LENGTH) { 0 }
        assertEquals(off, blendsAfter, "blend modes on the frame after each picture")
    }

    @Test
    fun `a critical blow that takes no HP shows no picture`() {
        // `Spec: src/banim-main.c`, commands C08..C0C: none when the HP does not change.
        val picture = picture(CRITICAL_MAP, mirrored = true)
        var pictured = 0
        val outcome = fight(eachFrame = { boot ->
            if (boot.ui.env.hardware.mapBuffer(1).contentEquals(picture)) pictured++
        }) { boot, enemy ->
            boot.units.bytes[enemy + LUCK] = -100
            boot.units.bytes[enemy + DEFENSE] = 100
        }
        assertTrue(ROUND_CRIT_CLOSE in outcome.roundTypes, "no critical: ${outcome.roundTypes}")
        assertEquals(0, pictured, "frames of the critical picture")
    }

    @Test
    fun `a Silencer kill shows no critical picture`() {
        // `Spec: src/banim-main.c`: `ANIM_ROUND_SILENCER` starts the chill instead. Eirika's luck
        // makes the Assassins' blows critical; their Silencer roll, on skill, cannot fail.
        val picture = picture(CRITICAL_MAP, mirrored = false)
        var pictured = 0
        // Eirika dies, so the action ends at the game over and not back on the map.
        val outcome = fight(combatEnds = false, setUp = { replay ->
            unit(replay, EIRIKA)[LUCK] = -100
            unit(replay, EIRIKA)[MAX_HP] = 60
            unit(replay, EIRIKA)[CUR_HP] = 60
        }, eachFrame = { boot ->
            if (boot.ui.env.hardware.mapBuffer(1).contentEquals(picture)) pictured++
        }) { boot, enemy ->
            becomes(boot, enemy, CLASS_ASSASSIN, ITEM_IRON_SWORD)
            boot.units.bytes[enemy + SKILL] = 95
            boot.units.bytes[enemy + SWORD_RANK] = -5 // Rank S.
            boot.units.bytes[enemy + MAX_HP] = 60
            boot.units.bytes[enemy + CUR_HP] = 60
        }
        assertTrue(outcome.roundFlags and ROUND_SILENCER != 0, "no Silencer round")
        assertTrue(ROUND_CRIT_CLOSE in outcome.roundTypes, "no critical: ${outcome.roundTypes}")
        assertEquals(0, pictured, "frames of the critical picture")
    }

    @Test
    fun `a devil weapon's blow lands on its own wielder`() {
        val devil = withWeaponEffect(ITEM_RAPIER, EFFECT_DEVIL)
        val outcome = fight(patchRom = devil, setUp = { replay ->
            // The devil always turns at this luck; the soldier's blows do nothing.
            unit(replay, EIRIKA)[LUCK] = -100
            unit(replay, EIRIKA)[DEFENSE] = 100
            unit(replay, EIRIKA)[MAX_HP] = 60
            unit(replay, EIRIKA)[CUR_HP] = 60
        })
        assertEquals(outcome.startHp0, outcome.gaugeHp[0], "HP of the soldier")
        assertTrue(outcome.gaugeHp[1] < 60, "Eirika was not hurt: ${outcome.gaugeHp[1]}")
        assertEquals(setOf(EIRIKA_SIDE), outcome.flashed, "the sides that flashed")
    }

    @Test
    fun `a draining blow fills the attacker's bar and the drainer can still die`() {
        val drain = withWeaponEffect(ITEM_RAPIER, EFFECT_HP_DRAIN)
        val outcome = fight(combatEnds = false, patchRom = drain, setUp = { replay ->
            unit(replay, EIRIKA)[MAX_HP] = 60
            unit(replay, EIRIKA)[CUR_HP] = 5
        }) { boot, enemy -> boot.units.bytes[enemy + POWER] = 100 }
        assertEquals(0, outcome.gaugeHp[1], "HP of Eirika")
        assertTrue(outcome.gauges1.max() > 5, "nothing was drained: ${outcome.gauges1}")
        val faded = outcome.lastAnimStates.drop(2).all { it and ANIM_HIDDEN != 0 }
        assertTrue(faded, "Eirika is still on screen: ${outcome.lastAnimStates}")
    }

    @Test
    fun `a draining blow that takes no HP keeps both bars in step`() {
        val drain = withWeaponEffect(ITEM_RAPIER, EFFECT_HP_DRAIN)
        val outcome = fight(patchRom = drain) { boot, enemy ->
            boot.units.bytes[enemy + DEFENSE] = 100
        }
        assertEquals(outcome.startHp0, outcome.gaugeHp[0], "HP of the soldier")
    }

    @Test
    fun `a Nosferatu counter drains through its spell animation`() {
        // Eirika dies, so the action ends at the game over and not back on the map.
        val outcome = fight(combatEnds = false) { boot, enemy ->
            becomes(boot, enemy, CLASS_SHAMAN, ITEM_NOSFERATU)
            boot.units.bytes[enemy + DARK_RANK] = -5 // Rank S.
            boot.units.bytes[enemy + MAX_HP] = 60
            boot.units.bytes[enemy + CUR_HP] = 30
            boot.units.bytes[enemy + SKILL] = 100
        }
        val soldier = outcome.gauges0
        assertTrue(
            soldier.zipWithNext().any { (before, after) -> after > before },
            "nothing was drained: $soldier",
        )
    }

    @Test
    fun `the dragonstone's fight stands and ends`() {
        // Its attack scripts hold no hit command, so it is not played (`LG-dragons`).
        val outcome = fight(checkGauges = false, combatEnds = false) { boot, enemy ->
            becomes(boot, enemy, CLASS_MANAKETE_MYRRH, ITEM_DRAGONSTONE)
        }
        assertTrue(outcome.frames <= STANDING_FRAMES, "ran ${outcome.frames} frames")
    }

    @Test
    fun `a Great Shield round waits for its skill background and ends`() {
        // The shield turns on the attacker's level% roll.
        val level100: (AttackReplay) -> Unit = { replay -> unit(replay, EIRIKA)[LEVEL] = 100 }
        val outcome = fight(setUp = level100) { boot, enemy ->
            becomes(boot, enemy, CLASS_GENERAL, ITEM_IRON_LANCE)
        }
        assertTrue(outcome.roundFlags and ROUND_GREAT_SHIELD != 0, "no Great Shield round")
    }

    @Test
    fun `a Pierce round shows the piercing impact and ends`() {
        // Eirika survives: the soldiers' level% roll pierces and her blows do not kill.
        val picture = picture(PIERCE_MAP, mirrored = false)
        var pierced = 0
        val outcome = fight(setUp = { replay ->
            unit(replay, EIRIKA)[MAX_HP] = 60
            unit(replay, EIRIKA)[CUR_HP] = 60
        }, eachFrame = { boot ->
            if (boot.ui.env.hardware.mapBuffer(1).contentEquals(picture)) pierced++
        }, change = ::piercingWyvern)
        assertTrue(outcome.roundFlags and ROUND_PIERCE != 0, "no Pierce round")
        assertTrue(pierced > 0, "the piercing impact's first tilemap was not shown")
    }

    @Test
    fun `a critical blow that pierces plays the piercing critical picture`() {
        // The soldiers always pierce, and Eirika's luck makes their blows critical.
        val picture = picture(PIERCE_CRITICAL_MAP, mirrored = false)
        var pictured = 0
        val shown = ArrayList<List<Short>>()
        val outcome = fight(setUp = { replay ->
            unit(replay, EIRIKA)[LUCK] = -100
            unit(replay, EIRIKA)[MAX_HP] = 60
            unit(replay, EIRIKA)[CUR_HP] = 60
        }, eachFrame = { boot ->
            val hardware = boot.ui.env.hardware
            val shows = hardware.mapBuffer(1).contentEquals(picture)
            if (shows) pictured++
            // The palette runs on after the picture is cleared; the last row then stays.
            if ((shows || shown.isNotEmpty()) && shown.size <= PIERCE_CRITICAL_TICKS) {
                shown += hardware.palette.copyOfRange(16, 32).toList()
            }
        }, change = ::piercingWyvern)
        assertTrue(ROUND_CRIT_CLOSE in outcome.roundTypes, "no critical: ${outcome.roundTypes}")
        assertTrue(outcome.roundFlags and ROUND_PIERCE != 0, "no Pierce round")
        assertEquals(CRITICAL_LENGTH, pictured, "frames of the piercing critical picture")
        // Row 0 comes with the picture; then each row lasts its ticks
        // (`Spec: src/banim-efxhit.c`, `NewEfxPierceCriticalEffectBGCOL`).
        val durations = listOf(2, 1, 1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 4, 4)
        val order = listOf(0) + durations.flatMapIndexed { row, ticks -> List(ticks) { row } }
        val rows = order.map { paletteRow(PIERCE_CRITICAL_PALETTE, it) }
        assertEquals(rows, shown, "palettes of the picture")
    }

    /** What one frame shows of the pictures behind the fighters. */
    private class Screen(
        /** BG1's tilemap, its palette and the first tiles of its picture. */
        val map: ShortArray,
        val colors: List<Short>,
        val tiles: ByteArray,
        /** The two fighters' palette rows. */
        val fighters: List<List<Short>>,
        /** Where each script stands. */
        val scripts: List<Int>,
        /** Whether each anim is frozen. */
        val frozen: List<Boolean>,
        /** The HP the two gauges show. */
        val gauges: List<Int>,
        /** The songs the sound effect players have. */
        val songs: List<Int>,
    )

    private fun screen(boot: Fe8Boot): Screen {
        val hardware = boot.ui.env.hardware
        val player = checkNotNull(boot.battleAnim)
        val palette = hardware.palette
        return Screen(
            hardware.mapBuffer(1).copyOf(),
            palette.copyOfRange(16, 32).toList(),
            hardware.vram.copyOfRange(SPELL_VRAM, SPELL_VRAM + PICTURE_TILES),
            List(2) { palette.copyOfRange(ROW_LEFT + it * 32, ROW_LEFT + it * 32 + 16).toList() },
            player.anims.map { it?.pScrCurrent ?: 0 },
            player.anims.map { it != null && it.state and ANIM_FROZEN != 0 },
            player.gaugeHp.toList(),
            boot.m4a?.players?.drop(FIRST_EFFECT_PLAYER)?.map { it.songHeader }.orEmpty(),
        )
    }

    private fun battleScreens(
        setUp: (AttackReplay) -> Unit = {},
        patchRom: (ByteArray) -> Unit = {},
        withSound: Boolean = false,
        closing: ((Fe8Boot) -> Unit)? = null,
        change: (Fe8Boot, Int) -> Unit,
    ): Pair<Outcome, List<Screen>> {
        val frames = ArrayList<Screen>()
        val outcome = fight(
            patchRom = patchRom, setUp = setUp, withSound = withSound,
            eachFrame = { frames += screen(it) }, closing = closing, change = change,
        )
        return outcome to frames
    }

    private fun romView(): RomView {
        assumeTrue(File(assets, "baserom.gba").isFile, "ROM")
        return RomView.ofRom(File(assets, "baserom.gba").readBytes())
    }

    /** The first frame on which BG1 shows [map], which must happen. */
    private fun firstShowing(frames: List<Screen>, map: ShortArray): Int {
        val first = frames.indexOfFirst { it.map.contentEquals(map) }
        assertTrue(first >= 0, "the picture's first tilemap was never shown")
        return first
    }

    /**
     * The 16 pictures of the skill background from frame [first], 2 frames each
     * (`FrameLut_EfxSkill`), on the left side when [mirrored], and BG1 empty after them.
     */
    private fun assertSkillPictures(frames: List<Screen>, first: Int, mirrored: Boolean) {
        val rom = romView()
        for (i in 0 until SKILL_PICTURES * 2) {
            val at = frames[first + i]
            val picture = i / 2
            assertTrue(at.map.contentEquals(skillMap(picture, mirrored)), "tilemap of frame $i")
            val palette = rom.u32(SKILL_PALETTES + picture * 4)
            assertEquals(paletteRow(palette, 0), at.colors, "palette of frame $i")
            val tiles = ByteArray(PICTURE_BUFFER)
            val size = rom.decompressInto(rom.u32(SKILL_IMAGES + picture * 4), tiles, 0)
            val shown = minOf(size, PICTURE_TILES)
            assertArrayEquals(tiles.copyOf(shown), at.tiles.copyOf(shown), "tiles of frame $i")
        }
        val after = frames[first + SKILL_PICTURES * 2]
        assertTrue(after.map.all { it == 0.toShort() }, "the picture was not cleared")
    }

    /** Picture [index] of the skill background, its last two columns repeating its first tile. */
    private fun skillMap(index: Int, mirrored: Boolean): ShortArray {
        val map = picture(romView().u32(SKILL_MAPS + index * 4), mirrored)
        for (row in 0 until 20) {
            map[row * 32 + 30] = map[0]
            map[row * 32 + 31] = map[0]
        }
        return map
    }

    private fun skillSoundStart(frames: List<Screen>, table: M4aSongTable): Int {
        val header = table.header(SONG_SKILL)
        val start = frames.indexOfFirst { header in it.songs }
        assertTrue(start >= 0, "the skill's sound never started")
        return start
    }

    @Test
    fun `a Pierce round plays the skill background while the fighters stand still`() {
        var songs: M4aSongTable? = null
        val (outcome, frames) = battleScreens(withSound = true, setUp = { replay ->
            unit(replay, EIRIKA)[MAX_HP] = 60
            unit(replay, EIRIKA)[CUR_HP] = 60
        }) { boot, enemy ->
            songs = checkNotNull(boot.m4a).songs
            piercingWyvern(boot, enemy)
        }
        assertTrue(outcome.roundFlags and ROUND_PIERCE != 0, "no Pierce round")
        // The Wyvern Knight attacks from the left.
        val first = firstShowing(frames, skillMap(0, mirrored = true))
        assertSkillPictures(frames, first, mirrored = true)
        // The sound starts with the proc, a frame before its first picture.
        assertEquals(first - 1, skillSoundStart(frames, checkNotNull(songs)), "sound frame")
        // A Pierce frees the right side's anims again as it starts (`Spec: src/banim-main.c`).
        assertFightersHeld(frames, first, frozen = listOf(true, true, false, false))
    }

    /**
     * For the skill pictures from [first] the anims are [frozen] (`Spec: src/banim-efxskill.c`,
     * `EfxSkillSetAnimState`), and the left fighter's scripts and both gauges stand still.
     */
    private fun assertFightersHeld(frames: List<Screen>, first: Int, frozen: List<Boolean>) {
        val during = frames.subList(first, first + SKILL_PICTURES * 2)
        assertEquals(setOf(frozen), during.map { it.frozen }.toSet(), "anims frozen")
        for (i in LEFT_SCRIPTS) {
            assertEquals(1, during.map { it.scripts[i] }.toSet().size, "script $i moved")
        }
        assertEquals(1, during.map { it.gauges }.toSet().size, "a blow landed under the picture")
    }

    @Test
    fun `a Great Shield round shows the background late and leaves its user pulsing yellow`() {
        var songs: M4aSongTable? = null
        val level100: (AttackReplay) -> Unit = { replay -> unit(replay, EIRIKA)[LEVEL] = 100 }
        val closing = ArrayList<List<Short>>()
        val (outcome, frames) = battleScreens(
            setUp = level100,
            withSound = true,
            closing = { closing += screen(it).fighters[LEFT] },
        ) { boot, enemy ->
            songs = checkNotNull(boot.m4a).songs
            becomes(boot, enemy, CLASS_GENERAL, ITEM_IRON_LANCE)
        }
        assertTrue(outcome.roundFlags and ROUND_GREAT_SHIELD != 0, "no Great Shield round")
        // The General stands on the left.
        val first = firstShowing(frames, skillMap(0, mirrored = true))
        assertSkillPictures(frames, first, mirrored = true)
        // The sound, then the ten frames of the pan's wait that the frame steps still count.
        val sound = skillSoundStart(frames, checkNotNull(songs))
        assertEquals(first - SHIELD_SOUND_LEAD, sound, "sound frame")
        assertFightersHeld(frames, first, frozen = List(4) { true })
        // `gFrameLut_EfxStatusUnit` with status 12: red and green, and a quarter of the blend
        // in blue. It starts the frame after the picture ends.
        val plain = frames[0].fighters[LEFT]
        val want = statusCycle().map { plain.tinted(it, it, (it + 1) shr 2) }
        val from = first + SKILL_PICTURES * 2 + 1
        val got = frames.drop(from).map { it.fighters[LEFT] }
        for (i in 0 until SHIELD_FRAMES_SEEN) assertEquals(want[i], got[i], "frame $i of pulse")
        // `UnitKakudaiPrepareAnimScript` ends the status colours as the screen closes.
        assertEquals(plain, closing[ZOOM_STEP], "the mark stayed on")
    }

    @Test
    fun `a poisoning blow leaves the struck fighter pulsing purple`() {
        val (_, frames) = battleScreens(
            patchRom = withWeaponEffect(ITEM_IRON_LANCE, EFFECT_POISON),
            setUp = { replay ->
                unit(replay, EIRIKA)[MAX_HP] = 60
                unit(replay, EIRIKA)[CUR_HP] = 60
            },
        ) { boot, enemy ->
            becomes(boot, enemy, CLASS_SOLDIER, ITEM_IRON_LANCE)
            boot.units.bytes[enemy + LANCE_RANK] = -5 // Rank S.
            boot.units.bytes[enemy + SKILL] = 100
            boot.units.bytes[enemy + MAX_HP] = 60
            boot.units.bytes[enemy + CUR_HP] = 60
        }
        val plain = frames[0].fighters[RIGHT]
        val cycle = statusCycle().map { plain.tinted(it, 0, it) }
        // The blend starts at none for 20 frames, then steps on.
        val start = frames.indexOfFirst { it.fighters[RIGHT] == cycle[STATUS_PLAIN] }
        assertTrue(start > STATUS_PLAIN, "Eirika never turned purple")
        for (i in 0 until POISON_FRAMES_SEEN) {
            assertEquals(cycle[STATUS_PLAIN + i], frames[start + i].fighters[RIGHT], "frame $i")
        }
        assertEquals(frames[0].fighters[LEFT], frames[start].fighters[LEFT], "the soldier")
    }

    @Test
    fun `a sleeping fighter pulses blue from the start of the fight`() {
        assertPulses(STATUS_SLEEP_FOR_THREE, SLEEP_FRAMES_SEEN) { tinted(0, 0, it) }
    }

    @Test
    fun `a silenced fighter pulses white`() {
        assertPulses(STATUS_SILENCE_FOR_THREE, SILENCE_FRAMES_SEEN) { tinted(it, it, it) }
    }

    @Test
    fun `a berserk fighter pulses red until an attack starts`() {
        // The attacker's `C03` ends berserk, so only the first frames of the pulse show. The game
        // shows a berserk unit's fight on the map, so the screen is opened here by hand.
        assertPulses(STATUS_BERSERK_FOR_THREE, BERSERK_FRAMES_SEEN, forceScreen = true) {
            tinted(it, 0, 0)
        }
    }

    /**
     * Fights soldiers who have [status]. Over [count] frames, starting where the pulse first
     * blends, the left palette must equal its plain colours under [tint]. With [forceScreen] the
     * full screen opens whatever `PrepareBattleGraphicsMaybe` says.
     */
    private fun assertPulses(
        status: Byte,
        count: Int,
        forceScreen: Boolean = false,
        tint: List<Short>.(Int) -> List<Short>,
    ) {
        val setUp: (AttackReplay) -> Unit = { replay ->
            if (forceScreen) checkNotNull(replay.game.mapAnim).hooks.battleAnimationsOn = { true }
        }
        val (_, frames) = battleScreens(setUp = setUp) { boot, enemy ->
            boot.units.bytes[enemy + STATUS] = status
        }
        val plain = frames[0].fighters[LEFT]
        val cycle = statusCycle().map { plain.tint(it) }
        val start = frames.indexOfFirst { it.fighters[LEFT] == cycle[STATUS_PLAIN] }
        assertTrue(start >= 0, "the soldier never took its status colour")
        // It is not hit until then; a hit's white flash shows for one frame over the blend.
        for (i in 0 until count) {
            assertEquals(cycle[STATUS_PLAIN + i], frames[start + i].fighters[LEFT], "frame $i")
        }
    }

    @Test
    fun `death stops a poisoned fighter's pulse`() {
        // `Spec: src/banim-efxdeath.c`, `NewEfxDead`. No `C03` ends poison, so only death does.
        val colors = ArrayList<List<Short>>()
        var died = -1
        fight(eachFrame = { boot ->
            // The death starts by blinking the loser.
            val state = boot.battleAnim?.anims?.get(0)?.state ?: 0
            if (died < 0 && state and ANIM_HIDDEN != 0) died = colors.size
            colors += screen(boot).fighters[LEFT]
        }) { boot, enemy ->
            boot.units.bytes[enemy + STATUS] = STATUS_POISON_FOR_THREE
            boot.units.bytes[enemy + CUR_HP] = 1
        }
        assertTrue(died >= 0, "the soldier did not die")
        val plain = colors.first()
        val purple = plain.tinted(FULL_BLEND, 0, FULL_BLEND)
        assertTrue(purple in colors.subList(0, died), "the soldier never pulsed")
        // Longer than any step of the pulse lasts, so a running one would change.
        val after = colors.subList(died, died + DEAD_FRAMES_SEEN)
        assertEquals(1, after.toSet().size, "colours after the death began")
    }

    @Test
    fun `a petrified fighter is grey until an attack starts and again while closing`() {
        val closing = ArrayList<List<Short>>()
        val frames = ArrayList<List<Short>>()
        fight(
            eachFrame = { frames += screen(it).fighters[LEFT] },
            closing = { closing += screen(it).fighters[LEFT] },
        ) { boot, enemy -> boot.units.bytes[enemy + STATUS] = STATUS_PETRIFIED }
        val grey = frames.first()
        assertTrue(
            grey.all { it.toInt() and 0x1F == it.toInt() shr 5 and 0x1F } &&
                grey.all { it.toInt() and 0x1F == it.toInt() shr 10 and 0x1F },
            "not grey: $grey",
        )
        // The attacker's `C03` ends every status with the bits 0xC, petrification among them
        // (`Spec: src/banim-main.c`).
        val cleared = frames.indexOfFirst { it != grey }
        assertTrue(cleared >= MIN_GREY_FRAMES, "grey for $cleared frames")
        // The last step is the one that ends the fight and starts to close.
        val back = frames.subList(cleared, frames.size - 1).count { it == grey }
        assertEquals(0, back, "grey frames after the attack began")
        // The units that shrink back to the map are greyed again
        // (`UnitKakudaiPrepareAnimScript`).
        assertTrue(closing.size > ZOOM_STEP, "closing frames: ${closing.size}")
        assertTrue(closing.take(ZOOM_STEP).none { it == grey }, "grey before the zoom")
        val zoomed = closing.drop(ZOOM_STEP)
        assertEquals(List(zoomed.size) { grey }, zoomed, "colour while closing")
    }

    @Test
    fun `a mage's cast shows its circle before the blow`() {
        assertCasting(CLASS_MAGE, MAGE_MAPS, CAST_MAGE, critical = false)
    }

    @Test
    fun `a mage's critical cast shows its own shorter circle`() {
        assertCasting(CLASS_MAGE, MAGE_MAPS, CAST_MAGE_CRITICAL, critical = true)
    }

    @Test
    fun `a sage's cast shows its own circle`() {
        assertCasting(CLASS_SAGE, SAGE_MAPS, CAST_SAGE, critical = false)
    }

    @Test
    fun `a sage's critical cast shows its longer circle and is heard`() {
        assertCasting(CLASS_SAGE, SAGE_MAPS, CAST_SAGE_CRITICAL, true, SONG_SAGE_CAST)
    }

    /**
     * The counter of an enemy of [classId] with a Fire tome: BG1 runs through [want], pairs of
     * tilemap and frames of the table at [maps], and no HP is lost while it is up. The circle's
     * [song], if it has one, starts with it.
     */
    private fun assertCasting(
        classId: Int,
        maps: Int,
        want: List<Pair<Int, Int>>,
        critical: Boolean,
        song: Int? = null,
    ) {
        var songs: M4aSongTable? = null
        val (outcome, frames) = battleScreens(withSound = song != null, setUp = { replay ->
            unit(replay, EIRIKA)[MAX_HP] = 60
            unit(replay, EIRIKA)[CUR_HP] = 60
            if (critical) unit(replay, EIRIKA)[LUCK] = -100
        }) { boot, enemy ->
            songs = boot.m4a?.songs
            becomes(boot, enemy, classId, ITEM_FIRE)
            boot.units.bytes[enemy + ANIMA_RANK] = -5 // Rank S.
            boot.units.bytes[enemy + MAX_HP] = 60
            boot.units.bytes[enemy + CUR_HP] = 60
            if (critical) boot.units.bytes[enemy + SKILL] = 100
        }
        // A spell's critical is the far one, however close the units stand.
        assertEquals(critical, ROUND_CRIT_FAR in outcome.roundTypes, "${outcome.roundTypes}")
        val rom = romView()
        val shown = want.flatMap { (map, ticks) ->
            List(ticks) { picture(rom.u32(maps + map * 4), mirrored = true) }
        }
        val first = firstShowing(frames, shown.first())
        if (song != null) {
            val header = checkNotNull(songs).header(song)
            // The sound starts with the proc, a frame before its first picture.
            assertEquals(first - 1, frames.indexOfFirst { header in it.songs }, "sound frame")
        }
        for ((i, map) in shown.withIndex()) {
            assertTrue(frames[first + i].map.contentEquals(map), "tilemap of frame $i")
            assertEquals(paletteRow(CASTING_PALETTE, 0), frames[first + i].colors, "frame $i")
        }
        assertTrue(frames[first + shown.size].map.all { it == 0.toShort() }, "not cleared")
        assertEquals(1, frames.subList(first, first + shown.size).map { it.gauges }.toSet().size)
    }

    /** The blend of each frame of one turn of `gFrameLut_EfxStatusUnit`, repeated. */
    private fun statusCycle(): List<Int> {
        val turn = listOf(0 to 20, 4 to 6, 8 to 5, 12 to 6, 16 to 20, 12 to 6, 8 to 5, 4 to 6)
            .flatMap { (value, ticks) -> List(ticks) { value } }
        return turn + turn + turn
    }

    /** Each colour blended towards red, green and blue by [red], [green] and [blue] of 16. */
    private fun List<Short>.tinted(red: Int, green: Int, blue: Int): List<Short> = map { color ->
        val steps = intArrayOf(red, green, blue)
        var out = 0
        for (channel in 0..2) {
            val value = color.toInt() shr channel * 5 and 0x1F
            out = out or (value + ((0x1F - value) * steps[channel] * 2 shr 5) shl channel * 5)
        }
        out.toShort()
    }

    @Test
    fun `the icon of an effective weapon flashes while the other stays`() {
        // The Rapier is effective against a General's armour; the General's lance is not against
        // Eirika (`Spec: src/banim-efxflashobj.c`, `efxWeaponIcon`).
        assertOnlyIconFlashes(RIGHT) { boot, enemy ->
            becomes(boot, enemy, CLASS_GENERAL, ITEM_IRON_LANCE)
        }
    }

    @Test
    fun `the icon of the left side's effective weapon flashes too`() {
        // The soldiers take a Hammer whose list of effective classes is made to name Eirika's;
        // her Rapier is not effective against them. Her armour holds, so she lives.
        assertOnlyIconFlashes(
            LEFT,
            patchRom = effectiveAgainst(ITEM_HAMMER, CLASS_EIRIKA_LORD),
            setUp = { unit(it, EIRIKA)[DEFENSE] = 100 },
        ) { boot, enemy ->
            becomes(boot, enemy, CLASS_FIGHTER, ITEM_HAMMER)
            boot.units.bytes[enemy + AXE_RANK] = -5 // Rank S.
        }
    }

    /**
     * Runs a fight in which only [side]'s weapon is effective: that icon runs through the blend
     * of the decomp's table, which starts over, the other stays plain, and both are plain while
     * the battle screen closes (`Spec: src/banim-ekrbattle.c`, `ekrBattle_PostPopup`).
     */
    private fun assertOnlyIconFlashes(
        side: Int,
        patchRom: (ByteArray) -> Unit = {},
        setUp: (AttackReplay) -> Unit = {},
        change: (Fe8Boot, Int) -> Unit,
    ) {
        val rows = List(2) { ArrayList<List<Short>>() }
        val closingRows = ArrayList<List<Short>>()
        fun row(boot: Fe8Boot, of: Int): List<Short> {
            val start = if (of == LEFT) ICON_ROW_LEFT else ICON_ROW_RIGHT
            return boot.ui.env.hardware.palette.copyOfRange(start, start + 16).toList()
        }
        fight(
            patchRom = patchRom,
            setUp = setUp,
            eachFrame = { boot -> for (of in LEFT..RIGHT) rows[of] += row(boot, of) },
            closing = { boot -> for (of in LEFT..RIGHT) closingRows += row(boot, of) },
            change = change,
        )
        val plain = paletteRow(ICON_PALETTE, 0)
        assertTrue(rows[1 - side].all { it == plain }, "the icon that is not effective changed")
        // The blend of each frame: (value, ticks) of the decomp's table, which starts over.
        val cycle = listOf(
            0 to 1, 4 to 2, 7 to 1, 10 to 1, 13 to 1, 16 to 2, 13 to 3, 10 to 3, 7 to 4, 4 to 5,
            0 to 9,
        ).flatMap { (value, ticks) -> List(ticks) { value } }
        val flashing = rows[side]
        val start = flashing.indexOfFirst { it != plain }
        assertTrue(start >= 0, "the effective weapon's icon never flashed")
        for (i in 0 until cycle.size * 2) {
            val want = plain.map { whiter(it, cycle[(i + 1) % cycle.size]) }
            assertEquals(want, flashing[start + i], "frame $i of the flash")
        }
        val closingFrames = closingRows.size / 2
        assertTrue(closingFrames > GAUGE_END_STEP, "closing frames seen: $closingFrames")
        val shown = closingRows.take(GAUGE_END_STEP * 2)
        assertEquals(List(shown.size) { plain }, shown, "icons while closing")
    }

    /** [color] blended towards white by [step] of 16. */
    private fun whiter(color: Short, step: Int): Short {
        var out = 0
        for (shift in 0..10 step 5) {
            val channel = color.toInt() shr shift and 0x1F
            out = out or (channel + ((0x1F - channel) * step * 2 shr 5) shl shift)
        }
        return out.toShort()
    }

    /** A soldier as a Wyvern Knight whose Pierce roll, on its level, cannot fail. */
    private fun piercingWyvern(boot: Fe8Boot, enemy: Int) {
        becomes(boot, enemy, CLASS_WYVERN_KNIGHT, ITEM_IRON_LANCE)
        boot.units.bytes[enemy + LEVEL] = 100
        boot.units.bytes[enemy + SKILL] = 100
        boot.units.bytes[enemy + LANCE_RANK] = -5 // Rank S.
        boot.units.bytes[enemy + MAX_HP] = 60
        boot.units.bytes[enemy + CUR_HP] = 60
    }

    /** Attribute 2 of every object in OAM. */
    private fun objects(boot: Fe8Boot): Set<Int> {
        val oam = boot.loop.oam.oam
        return (0 until 128).mapTo(HashSet()) { oam[it * 4 + 2].toInt() and 0xFFFF }
    }

    /** BG1 as `SpellFx_WriteBgMap` draws the compressed tilemap at [address]. */
    private fun picture(address: Int, mirrored: Boolean): ShortArray {
        assumeTrue(File(assets, "baserom.gba").isFile, "ROM")
        val rom = RomView.ofRom(File(assets, "baserom.gba").readBytes())
        val tsa = ByteArray(0x800)
        rom.decompressInto(address, tsa, 0)
        val map = ShortArray(0x400)
        for (row in 0 until 20) {
            for (column in 0 until 30) {
                val at = (row * 30 + column) * 2
                var entry = (tsa[at].toInt() and 0xFF) or ((tsa[at + 1].toInt() and 0xFF) shl 8)
                entry += 0x1100
                if (mirrored) entry = entry xor 0x400
                map[row * 32 + if (mirrored) 29 - column else column] = entry.toShort()
            }
        }
        return map
    }

    /** Row [row] of the ROM palettes at [address]. */
    private fun paletteRow(address: Int, row: Int): List<Short> {
        val rom = RomView.ofRom(File(assets, "baserom.gba").readBytes())
        return List(16) { rom.u16(address + row * 32 + it * 2).toShort() }
    }

    /** Gives the unit at [offset] the class [classId] and only the weapon [item]. */
    private fun becomes(boot: Fe8Boot, offset: Int, classId: Int, item: Int) {
        val address = CLASS_TABLE + (classId - 1) * CLASS_SIZE
        for (i in 0 until 4) boot.units.bytes[offset + CLASS_PTR + i] = (address shr 8 * i).toByte()
        boot.units.bytes[offset + ITEMS] = item.toByte()
        boot.units.bytes[offset + ITEMS + 1] = 40
        boot.units.bytes.fill(0, offset + ITEMS + 2, offset + ITEMS + 10)
    }

    /** A ROM change making the first class [item] is effective against [classId]. */
    private fun effectiveAgainst(item: Int, classId: Int): (ByteArray) -> Unit = { rom ->
        val pointer = ITEM_TABLE + item * ITEM_SIZE + ITEM_EFFECTIVENESS
        var list = 0
        for (i in 2 downTo 0) list = (list shl 8) or (rom[pointer + i].toInt() and 0xFF)
        rom[list] = classId.toByte()
    }

    /** A ROM change giving [item] the weapon effect [effect]. */
    private fun withWeaponEffect(item: Int, effect: Int): (ByteArray) -> Unit = { rom ->
        rom[ITEM_TABLE + item * ITEM_SIZE + ITEM_EFFECT] = effect.toByte()
    }

    /** The bytes of unit [id] as a view that writes into the unit table. */
    private fun unit(replay: AttackReplay, id: Int) = UnitBytes(
        replay.game.units.bytes,
        replay.game.units.unitOffset(id),
    )

    private class UnitBytes(private val bytes: ByteArray, private val offset: Int) {
        operator fun set(field: Int, value: Int) {
            bytes[offset + field] = value.toByte()
        }
    }

    @Test
    fun `the view waits for the other side to strike first`() {
        val anims = arrayOfNulls<Anim>(4)
        val env = object : EkrBattleRound.Env {
            override val initialHitSide = 0
            override val initPosReal = 1
            override val banimLinkArenaFlag = 0
            override val triangleUnitPresent = false
            override val battleConfigRefresh = false
            override val distanceType = 0
            override val bButtonHeld = false
            override val battleAnimArenaFlag = false
            override val hpBarCount = 0
            override val deadEventExist = 0
            override val namewinAppearUnexist = true
            override val dragonDead = false
            override val banimExpGain = IntArray(2)
            override var ctrlC01Blocking = 1
        }
        val round = EkrBattleRound(anims, BooleanArray(2), IntArray(2), env)
        round.idleCb = EkrBattleRound.IdleCb.POST_DRAGON_INTRO
        round.runIdle()
        repeat(7) { round.runIdle() }
        assertEquals(EkrBattleRound.IdleCb.WAIT_8050290, round.idleCb)
        round.runIdle()
        assertEquals(EkrBattleRound.IdleCb.SET_FLASHING_EFFECT, round.idleCb)
    }

    private class Outcome(
        val gaugeHp: IntArray,
        val startHp0: Int,
        val lastAnimStates: List<Int>,
        val roundTypes: Set<Int>,
        /** The HP each gauge showed, frame by frame. */
        val gauges0: List<Int>,
        val gauges1: List<Int>,
        /** The sides whose fighter took the flash palette. */
        val flashed: Set<Int>,
        /** The `ANIM_ROUND_*` flags of all the battle's rounds. */
        val roundFlags: Int,
        val frames: Int,
    )

    private fun inBattle(replay: AttackReplay) =
        replay.game.battleAnim?.currentMainUpdate == EkrBattleMainLoop.MainUpdate.IN_BATTLE

    /**
     * The captured attack with the soldiers changed by [change] (given the offset of a unit) and
     * anything else by [setUp], run to the end of its battle screen. With [checkGauges] the bars
     * must end on the HP the battle worked out; [combatEnds] also runs the action to its end.
     * [closing] also steps the closing screen away and sees each of its frames.
     */
    private fun fight(
        checkGauges: Boolean = true,
        combatEnds: Boolean = true,
        patchRom: (ByteArray) -> Unit = {},
        setUp: (AttackReplay) -> Unit = {},
        withSound: Boolean = false,
        eachFrame: (Fe8Boot) -> Unit = {},
        closing: ((Fe8Boot) -> Unit)? = null,
        change: (Fe8Boot, Int) -> Unit = { _, _ -> },
    ): Outcome {
        assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file")
        val replay = AttackReplay(ref, assets, RUN, END_FRAME, withSound, patchRom)
        val boot = replay.game
        replay.runUntil {
            boot.engine.find(boot.playerPhaseScript)?.scrCur == AttackReplay.IDLE_POSITION
        }
        setUp(replay)
        for (id in FIRST_ENEMY until LAST_ENEMY) {
            if (boot.units.isValid(id)) change(boot, boot.units.unitOffset(id))
        }
        replay.runUntil { inBattle(replay) }
        val player = checkNotNull(boot.battleAnim)
        val startHp0 = player.gaugeHp[0]
        val palette = boot.ui.env.hardware.palette
        val flash = ShortArray(16) { i ->
            val at = FLASH_PALETTE + 2 * i
            val low = replay.romBytes[at].toInt() and 0xFF
            (low or (replay.romBytes[at + 1].toInt() shl 8)).toShort()
        }
        var states = emptyList<Int>()
        val roundTypes = HashSet<Int>()
        val gauges = listOf(ArrayList<Int>(), ArrayList<Int>())
        val flashed = HashSet<Int>()
        var frames = 0
        val roundFlags = player.animRoundData.filter { it != NO_ROUND }.fold(0, Int::or) and 0xFF00
        while (inBattle(replay)) {
            if (player.anims[0] != null) states = player.anims.map { it?.state ?: 0 }
            for (anim in player.anims) anim?.let { roundTypes += it.currentRoundType }
            for (side in 0..1) {
                gauges[side] += player.gaugeHp[side]
                val row = FIGHTER_PALETTE + side * 2 * 16
                if (flash.indices.all { palette[row + it] == flash[it] }) flashed += side
            }
            replay.step()
            eachFrame(boot)
            assertTrue(++frames < FIGHT_LIMIT, "the fight did not end by itself")
        }
        val battle = boot.sharedBattle
        val got = player.gaugeHp.copyOf()
        if (checkGauges) {
            assertEquals(battle.target.bytes[CUR_HP].toInt(), got[0], "gauge of the soldier")
            assertEquals(battle.actor.bytes[CUR_HP].toInt(), got[1], "gauge of Eirika")
        }
        if (closing != null) {
            // The frame that ended the loop is the first of the closing screen.
            while (player.isActive) {
                closing(boot)
                replay.step()
            }
        }
        if (combatEnds) replay.runToCombatEnd()
        return Outcome(
            got, startHp0, states, roundTypes, gauges[0], gauges[1], flashed, roundFlags, frames,
        )
    }

    /** The pixels that are not the captured [want]. */
    private fun differentPixels(boot: Fe8Boot, want: ByteArray, masked: Boolean = true): Int {
        var different = 0
        for (y in 0 until FrameBuffer.GBA_HEIGHT) {
            for (x in 0 until FrameBuffer.GBA_WIDTH) {
                if (masked && isMasked(x, y)) continue
                val at = (y * FrameBuffer.GBA_WIDTH + x) * 3
                val color = ((want[at].toInt() and 0xF8) shl 16) or
                    ((want[at + 1].toInt() and 0xF8) shl 8) or (want[at + 2].toInt() and 0xF8)
                if (boot.screen.pixels[y * boot.screen.width + x] and 0xF8F8F8 != color) {
                    different++
                }
            }
        }
        return different
    }

    /** The river's animation and the weapon triangle arrows, which the game clock animates. */
    private fun isMasked(x: Int, y: Int): Boolean {
        val river = (x < 58 && y in 26 until 48) || (x in 58 until 130 && y < 26) ||
            (x in 58 until 90 && y in 26 until 40)
        val arrow = (x in 54 until 62 || x in 133 until 141) && y in 121 until 137
        return river || arrow
    }

    private companion object {
        const val RUN = "ram_trace_prologue_attack"
        const val END_FRAME = 2070
        const val GFX_RUN = "ram_trace_prologue_attack_gfx"

        /** Captured screens of the blows, two of them under the white flash. */
        val SCREEN_FRAMES = setOf(1582, 1611, 1659, 1692, 1784, 1789, 1818, 1860)
        val FLASH_FRAMES = setOf(1582, 1789)

        /** `gBG1TilemapBuffer`, `gPaletteBuffer` and the HP bars' rows of it. */
        const val BG1_MAP = 0x020234A8
        const val PALETTE = 0x020228A8
        const val HP_BAR_ROW = 16 + 0xB
        val PULSE_ROWS = listOf(HP_BAR_ROW, HP_BAR_ROW + 1)
        const val MIN_PICTURE_FRAMES = 40

        /** The port's third flash ends a frame after the console's, which lost one to lag. */
        const val AFTER_LAG_FRAME = 1790
        const val WHITE: Short = 0x7FFF
        const val BLOWS = 3
        const val FLASH_LENGTH = 4

        /** The first tiles of the letters over the left side (`AnimSprite_Miss*`, `NoDamage*`). */
        const val LETTER_M = 0x6108
        val LETTERS_ND = listOf(0x6100, 0x6102)
        const val LETTER_FRAMES = 50

        /** `AnimScr_Miss`, `AnimScr_NoDamage`, the word ending them and their sprite pointers. */
        const val SCRIPT_MISS = 0x085C8218
        const val SCRIPT_NO_DAMAGE = 0x085C81A4
        const val ANIM_STOP = 0x80000000.toInt()
        const val SPRITE_ADDRESS = 0x0FFFFFFC

        /** `Img_NODAMGEMIS`, where its tiles go, and the letters' attribute 2 on each side. */
        const val IMG_LETTERS = 0x085BA0B8
        const val LETTERS_VRAM = 0x12000
        const val LETTERS_HEIGHT = 0x28
        const val LETTERS_MASK = 0xFFE0
        const val LETTERS_LEFT = 0x6100
        const val LETTERS_RIGHT = 0x5100
        const val LEFT = 0
        const val RIGHT = 1

        /** `Tsa_EfxCriricalEffectBG_L`, its palettes and the first piercing impact tilemap. */
        const val CRITICAL_MAP = 0x085E8308
        const val CRITICAL_PALETTE = 0x085E8108
        const val PIERCE_MAP = 0x085D1490
        const val CRITICAL_LENGTH = 17

        /** `TsaL_EfxPierceCriticalEffectBG`, its palettes and the ticks of its 16 rows. */
        const val PIERCE_CRITICAL_MAP = 0x085D0A20
        const val PIERCE_CRITICAL_PALETTE = 0x085D0820
        const val PIERCE_CRITICAL_TICKS = 31
        const val FIRST_ENEMY = 0x81
        const val LAST_ENEMY = 0xC0
        const val CUR_HP = 0x13
        const val LUCK = 0x19
        const val SPEED = 0x16
        const val ROUND_CRIT_CLOSE = 1
        const val ROUND_CRIT_FAR = 3
        const val DEFENSE = 0x17
        const val MAX_HP = 0x12
        const val POWER = 0x14
        const val SKILL = 0x15
        const val CLASS_PTR = 0x04
        const val ITEMS = 0x1E
        const val DARK_RANK = 0x2F
        const val LEVEL = 0x08
        const val SWORD_RANK = 0x28
        const val LANCE_RANK = 0x29
        const val ITEM_IRON_SWORD = 0x01
        const val CLASS_ASSASSIN = 0x17
        const val ITEM_IRON_LANCE = 0x14
        const val CLASS_GENERAL = 0x0B
        const val CLASS_WYVERN_KNIGHT = 0x23
        const val CLASS_FIGHTER = 0x3F
        const val CLASS_EIRIKA_LORD = 0x02
        const val ITEM_HAMMER = 0x26
        const val AXE_RANK = 0x2A
        const val SONG_CRITICAL_HIT = 0xD8
        const val SONG_EXP_BAR = 0x74
        const val EXP = 0x09
        const val SONG_FIRST_HIT = 0xD2
        const val ROUND_PIERCE = 0x0200
        const val ROUND_GREAT_SHIELD = 0x0400
        const val ROUND_SILENCER = 0x1000
        const val NO_ROUND = 0xFFFF

        const val EIRIKA = 2
        const val EIRIKA_SIDE = 1
        const val ITEM_RAPIER = 0x09
        const val ITEM_NOSFERATU = 0x47
        const val ITEM_DRAGONSTONE = 0xAA
        const val CLASS_SHAMAN = 0x2D
        const val CLASS_MANAKETE_MYRRH = 0x3C
        const val EFFECT_HP_DRAIN = 2
        const val EFFECT_DEVIL = 4

        /** `gClassData` (an address) and `gItemData` (a ROM file offset). */
        const val CLASS_TABLE = 0x08807164
        const val CLASS_SIZE = 0x54
        const val ITEM_TABLE = 0x809B10
        const val ITEM_SIZE = 0x24
        const val ITEM_EFFECT = 0x1F
        const val ITEM_EFFECTIVENESS = 0x10

        /** BG1's picture in VRAM, and the part of it a comparison reads. */
        const val SPELL_VRAM = 0x2000
        const val PICTURE_TILES = 0x1000
        const val PICTURE_BUFFER = 0x8000

        /** `TsaLut_EfxSkill`, `ImgLut_EfxSkill`, `PalLut_EfxSkill` and the skills' song. */
        const val SKILL_MAPS = 0x085D9330
        const val SKILL_IMAGES = 0x085D9370
        const val SKILL_PALETTES = 0x085D93B0
        const val SKILL_PICTURES = 16
        const val SONG_SKILL = 0x3D1
        const val SHIELD_SOUND_LEAD = 11

        /** The left side's scripts, and the palette row of its fighter. */
        val LEFT_SCRIPTS = 0..1
        const val ROW_LEFT = 0x100 + 0x7 * 16

        /** `Unit.statusIndex` with its duration. */
        const val STATUS = 0x30
        const val STATUS_SLEEP_FOR_THREE: Byte = 0x32
        const val STATUS_PETRIFIED: Byte = 0x3B
        const val STATUS_POISON_FOR_THREE: Byte = 0x31
        const val STATUS_SILENCE_FOR_THREE: Byte = 0x33
        const val STATUS_BERSERK_FOR_THREE: Byte = 0x34
        const val EFFECT_POISON = 1

        /** The first frames of a status blend, which change nothing. */
        const val STATUS_PLAIN = 20
        const val POISON_FRAMES_SEEN = 40
        const val SLEEP_FRAMES_SEEN = 48
        const val SILENCE_FRAMES_SEEN = 48
        const val BERSERK_FRAMES_SEEN = 11
        const val DEAD_FRAMES_SEEN = 40

        /** The highest blend of the status pulse. */
        const val FULL_BLEND = 16
        const val SHIELD_FRAMES_SEEN = 40
        const val MIN_GREY_FRAMES = 20

        /** `TsaLut1_EfxMagfcastBG`, `TsaLut2`, the palette and the four frame tables. */
        const val MAGE_MAPS = 0x085D8FC4
        const val SAGE_MAPS = 0x085D8FDC
        const val CASTING_PALETTE = 0x085EF24C
        val CAST_MAGE = listOf(0 to 2, 1 to 3, 2 to 7, 3 to 3, 4 to 2)
        val CAST_MAGE_CRITICAL = listOf(5 to 3)
        val CAST_SAGE =
            listOf(0 to 7, 1 to 7, 2 to 8, 3 to 11, 4 to 2, 5 to 2, 6 to 2, 7 to 2)
        val CAST_SAGE_CRITICAL =
            listOf(8 to 3, 9 to 23, 10 to 4, 11 to 23, 12 to 4, 13 to 26, 14 to 4, 15 to 4)
        const val SONG_SAGE_CAST = 0x2F8
        const val CLASS_MAGE = 0x25
        const val CLASS_SAGE = 0x27
        const val CLASS_SOLDIER = 0x4E
        const val ITEM_FIRE = 0x38
        const val ANIMA_RANK = 0x2D

        const val FLASH_PALETTE = 0x802D24
        const val FIGHTER_PALETTE = 0x100 + 0x7 * 16

        /** `item_icon_palette`, and the palette rows of the two weapon icons. */
        const val ICON_PALETTE = 0x085996F4
        const val ICON_ROW_LEFT = 0x1D * 16
        const val ICON_ROW_RIGHT = 0x1E * 16

        /** Steps of the closing until the zoom starts (f1994) and the gauge ends (f2009). */
        const val ZOOM_STEP = 5
        const val GAUGE_END_STEP = 17

        /** Frames a screen of standing fighters stays in battle. */
        const val STANDING_FRAMES = 20
        const val ANIM_HIDDEN = 1 shl 1
        const val ANIM_FROZEN = 1 shl 3
        const val FIGHT_LIMIT = 1500

        /** The players before this one play the background music. */
        const val FIRST_EFFECT_PLAYER = 2
        const val MIN_STARTS = 10
        const val FIRST_FRAME = 1498
        const val LAST_FRAME = 1860

        /** The experience bar has shut and the popup is due (f1861 opens it). */
        const val EXP_LAST_FRAME = 1980

        /** `ekrBattle_PostDragonStatusEffect` starts `ekrBattleEnding`. */
        const val CLOSE_FRAME = 1989

        /** Frames the console took two VBlanks for, so the first dump is taken midway. */
        val LAG_FRAMES = setOf(1581, 1751, 1788)
        const val EWRAM = 0x02000000
        const val G_ANIMS = 0x02000000
        const val GAUGE_HP = 0x0203E1AC
    }
}
