package fe8.game.bm

import fe8.game.RomView
import gbafe.anim.Anim
import gbafe.anim.AnimPool
import gbafe.render.BgHardware

/**
 * The weapons a fighter lets go of on the full-screen battle screen: the arrow, the javelin (drawn
 * for the class that throws it) and the thrown axe, which comes back. The view pans to the struck
 * side as the weapon leaves, and the blow lands on the next frame.
 *
 * Spec: `src/banim-efxmagic-phywpn.c`, `src/banim-efxmagic.c`, `src/banim-ekrutils.c`.
 *
 * @param pool the fighters' anims, which the weapon joins.
 * @param hpBar holds `gEfxBgSemaphore` and `gEfxSpellAnimExists`, which the HP bar waits on.
 * @param host the rest of the blow.
 */
internal class BattleProjectiles(
    private val rom: RomView,
    private val hw: BgHardware,
    private val pool: AnimPool,
    private val hpBar: EfxHpBar,
    private val host: Host,
) {
    /** What a weapon in flight asks of the battle. */
    interface Host {
        /** `NewEfxFarAttackWithDistance`: pans the view away from [anim]'s side. */
        fun panFrom(anim: Anim)

        /** The weapon of [attacker] reaches the other fighter, or flies past it ([miss]). */
        fun land(attacker: Anim, miss: Boolean)

        /** `PlaySFX` of [songId] at screen column [x]. */
        fun playSound(songId: Int, x: Int)

        /** `GetProperAnimSoundLocation` of the weapon's picture. */
        fun soundLocation(anim: Anim): Int

        /** Adds a proc of `PROC_TREE_3`, which returns true when it ends. */
        fun startEffect(effect: () -> Boolean)

        /** `EfxGetCamMovDuration`: how long the view takes to pan. */
        val panFrames: Int

        /** Whether the fighters are next to each other. */
        val isAdjacent: Boolean
    }

    /** `gEfxTeonoState`: a thrown axe is back in its owner's hand. */
    private var axeCaught = false
    private var axeInFlight = false

    /** Drops what was in flight, as the start of a battle does. */
    fun reset() {
        axeCaught = false
        axeInFlight = false
    }

    /** `ANIM_CMD_WAIT_13`: true once the axe is back, or when none was thrown. */
    fun takeReturnedAxe(): Boolean {
        if (axeInFlight && !axeCaught) return false
        axeCaught = false
        axeInFlight = false
        return true
    }

    /**
     * `StartSpellAnimation` of the physical weapons: starts the flight of [anim]'s weapon. Returns
     * false for the other entries of `gEkrSpellAnimLut`, which are spells.
     */
    fun start(spell: Int, anim: Anim, miss: Boolean): Boolean {
        when {
            spell == SPELL_HAND_AXE -> startAxe(anim, miss)
            spell == SPELL_ARROW -> startArrow(anim, miss)
            spell >= SPELL_JAVELIN && spell < SPELL_JAVELIN + JAVELINS.size ->
                startJavelin(anim, miss, JAVELINS[spell - SPELL_JAVELIN])
            else -> return false
        }
        // `SpellFx_Begin` and `SpellFx_ClearBG1Position`.
        hpBar.spellAnimExists = 1
        hw.lcd.setBgPosition(1, 0, 0)
        return true
    }

    private fun finish() {
        hpBar.spellAnimExists = 0
    }

    /** `ProcScr_efxTeyari` and `NewEfxTeyariOBJ`. */
    private fun startJavelin(anim: Anim, miss: Boolean, javelin: Javelin) {
        var timer = 0
        host.startEffect {
            when (++timer) {
                1 -> {
                    host.panFrom(anim)
                    host.playSound(SONG_JAVELIN, anim.xPosition)
                    host.land(anim, miss)
                }
                JAVELIN_FRAMES -> finish()
            }
            timer == JAVELIN_FRAMES
        }

        val left = position(anim) == 0
        val scripts = if (javelin.small) JAVELIN_SMALL else JAVELIN_LARGE
        val weapon = frontAnim(anim, if (left) scripts[0] else scripts[1])
        weapon.xPosition += if (left) JAVELIN_HAND else -JAVELIN_HAND
        hpBar.bgSemaphore++
        var flight = 0
        host.startEffect {
            val done = ++flight == JAVELIN_PICTURE_FRAMES
            if (done) {
                hpBar.bgSemaphore--
                pool.delete(weapon)
            }
            done
        }
        register(javelin.image, javelin.palette)
    }

    /** `ProcScr_efxArrow` and `NewEfxArrowOBJ`. */
    private fun startArrow(anim: Anim, miss: Boolean) {
        val end = host.panFrames + ARROW_TAIL
        var timer = 0
        host.startEffect {
            if (++timer == 1) {
                host.panFrom(anim)
                startArrowPicture(anim)
                host.playSound(SONG_ARROW, anim.xPosition)
                host.land(anim, miss)
            } else if (timer == end) {
                finish()
            }
            timer == end
        }
    }

    private fun startArrowPicture(anim: Anim) {
        val arrow = closeOrFarAnim(anim, ARROW_SCRIPTS)
        hpBar.bgSemaphore++
        var flight = 0
        host.startEffect {
            val done = ++flight == ARROW_PICTURE_FRAMES
            if (done) {
                hpBar.bgSemaphore--
                pool.delete(arrow)
            }
            done
        }
        register(ARROW_IMAGE, AXE_PALETTE)
    }

    /** `ProcScr_efxTeono`, `NewEfxTeonoOBJ` and `NewEfxTeonoOBJ2`. */
    private fun startAxe(anim: Anim, miss: Boolean) {
        axeInFlight = true
        axeCaught = false
        var timer = 0
        host.startEffect {
            if (++timer == 1) {
                host.panFrom(anim)
                startAxeOutward(anim)
                host.land(anim, miss)
            } else if (timer == AXE_FRAMES) {
                finish()
            }
            timer == AXE_FRAMES
        }
    }

    private fun startAxeOutward(anim: Anim) {
        val axe = closeOrFarAnim(anim, AXE_SCRIPTS)
        axe.xPosition += if (position(anim) == 0) AXE_HAND else -AXE_HAND
        val end = if (host.isAdjacent) AXE_CLOSE_FRAMES else AXE_FAR_FRAMES
        val sound = startAxeSound(anim, axe)
        hpBar.bgSemaphore++
        var flight = 0
        var gone = false
        host.startEffect {
            when {
                gone -> {
                    sound.stop()
                    startAxeReturn(anim)
                    true
                }
                ++flight == end -> {
                    hpBar.bgSemaphore--
                    pool.delete(axe)
                    if (host.isAdjacent) {
                        axeCaught = true
                        sound.stop()
                        true
                    } else {
                        gone = true
                        false
                    }
                }
                else -> false
            }
        }
        register(AXE_IMAGE, AXE_PALETTE)
    }

    /** The second leg of a ranged throw, back to the thrower. */
    private fun startAxeReturn(anim: Anim) {
        val left = position(anim) == 0
        val axe = frontAnim(anim, if (left) AXE_RETURN_LEFT else AXE_RETURN_RIGHT)
        axe.xPosition += if (left) AXE_HAND else -AXE_HAND
        hpBar.bgSemaphore++
        register(AXE_IMAGE, AXE_PALETTE)
        val sound = startAxeSound(anim, axe)
        var flight = 0
        host.startEffect {
            val done = ++flight == AXE_RETURN_FRAMES
            if (done) {
                hpBar.bgSemaphore--
                axeCaught = true
                sound.stop()
                pool.delete(axe)
            }
            done
        }
    }

    /** `ProcScr_efxTeonoSE`: the axe whirs every eight frames until it is stopped. */
    private inner class AxeSound(private val axe: Anim) : () -> Boolean {
        private var timer = 0
        private var stopped = false

        fun stop() {
            if (stopped) return
            stopped = true
            hpBar.bgSemaphore--
        }

        override fun invoke(): Boolean {
            if (!stopped && ++timer == AXE_SOUND_PERIOD) {
                val x = (axe.xPosition + host.soundLocation(axe)).toShort().toInt()
                host.playSound(SONG_AXE, x)
                timer = 0
            }
            return stopped
        }
    }

    private fun startAxeSound(anim: Anim, axe: Anim): AxeSound {
        hpBar.bgSemaphore++
        host.playSound(SONG_AXE, anim.xPosition)
        return AxeSound(axe).also(host::startEffect)
    }

    /** `EfxCreateFrontAnim` with the adjacent and the ranged scripts of [table]. */
    private fun closeOrFarAnim(anim: Anim, table: IntArray): Anim {
        val first = if (host.isAdjacent) 0 else 2
        return frontAnim(anim, table[first + position(anim)])
    }

    private fun frontAnim(anim: Anim, script: Int): Anim {
        val weapon = checkNotNull(pool.create(script, FRONT_PRIORITY)) { "AnimCreate: pool full" }
        weapon.oam2Base = WEAPON_OAM2
        weapon.xPosition = anim.xPosition
        weapon.yPosition = anim.yPosition
        weapon.pSpriteData = 0
        return weapon
    }

    /** `SpellFx_RegisterObjGfx` and `SpellFx_RegisterObjPal`. */
    private fun register(image: Int, palette: Int) {
        rom.decompressInto(image, hw.vram, SPELL_OBJ_VRAM)
        for (i in 0 until 16) {
            hw.palette[SPELL_OBJ_BANK * 16 + i] = rom.u16(palette + i * 2).toShort()
        }
        hw.enablePaletteSync()
    }

    private fun position(anim: Anim): Int = if (anim.state2 and POS_RIGHT == 0) 0 else 1

    /** The tiles, colours and script pair of one class's javelin. */
    private class Javelin(val image: Int, val palette: Int, val small: Boolean = false)

    private companion object {
        const val POS_RIGHT = 1 shl 9

        const val SPELL_HAND_AXE = 1
        const val SPELL_ARROW = 2

        /** The first of the javelin entries of `gEkrSpellAnimLut`. */
        const val SPELL_JAVELIN = 3

        const val SONG_JAVELIN = 0xCA
        const val SONG_ARROW = 0xCC
        const val SONG_AXE = 0xCD

        const val JAVELIN_FRAMES = 0x10
        const val JAVELIN_PICTURE_FRAMES = 0xC
        const val JAVELIN_HAND = 0x38
        const val ARROW_TAIL = 10
        const val ARROW_PICTURE_FRAMES = 4
        const val AXE_FRAMES = 0x50
        const val AXE_CLOSE_FRAMES = 35
        const val AXE_FAR_FRAMES = 10
        const val AXE_RETURN_FRAMES = 17
        const val AXE_SOUND_PERIOD = 8
        const val AXE_HAND = 0x48

        const val FRONT_PRIORITY = 0x78

        /** OBJ palette bank 2, layer 2, and the tiles from `VRAMOFF_BANIM_SPELL_OBJ`. */
        const val WEAPON_OAM2 = (2 shl 12) or (2 shl 10) or 0x40
        const val SPELL_OBJ_BANK = 16 + 2
        const val SPELL_OBJ_VRAM = 0x10800

        const val AXE_IMAGE = 0x085D9C5C
        const val AXE_PALETTE = 0x085DA05C
        const val ARROW_IMAGE = 0x085DA7AC

        /** Adjacent left and right, then ranged left and right. */
        val AXE_SCRIPTS = intArrayOf(0x085DA6FC, 0x085DA364, 0x085DA758, 0x085DA3C0)
        val ARROW_SCRIPTS = intArrayOf(0x085DA8E0, 0x085DA854, 0x085DA8F0, 0x085DA864)

        const val AXE_RETURN_LEFT = 0x085DA778
        const val AXE_RETURN_RIGHT = 0x085DA3E0

        /** `AnimScr_EfxTeyariObjType0Left` / `Right` and the type 1 pair. */
        val JAVELIN_SMALL = intArrayOf(0x085DC498, 0x085DC244)
        val JAVELIN_LARGE = intArrayOf(0x085DC958, 0x085DC6F8)

        /** `StartSpellAnimJavelin` to `StartSpellAnimJavelinPaladinF`. */
        val JAVELINS = arrayOf(
            Javelin(0x085DA900, 0x085DAB30, small = true),
            Javelin(0x085DAB50, 0x085DAD6C),
            Javelin(0x085DAD8C, 0x085DAFA4, small = true),
            Javelin(0x085DAFC4, 0x085DB1E0),
            Javelin(0x085DB200, 0x085DB42C),
            Javelin(0x085DB44C, 0x085DB694),
            Javelin(0x085DB6B4, 0x085DB8EC),
            Javelin(0x085DB90C, 0x085DBB70),
            Javelin(0x085DBB90, 0x085DBE00),
            Javelin(0x085DBE20, 0x085DC050),
            Javelin(0x085DAFC4, 0x085DB1E0),
        )
    }
}
