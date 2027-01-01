package fe8.game.bm

import fe8.game.RomView
import fe8.game.SoundWrapper
import fe8.game.ui.ItemIcon
import gbafe.anim.Anim
import gbafe.anim.AnimPool
import gbafe.render.BgHardware
import gbafe.text.Font
import gbafe.text.MsgStrings
import gbafe.text.Text
import gbafe.text.TextSystem

/**
 * The popups at the end of a fight on the full-screen battle screen: a box over the fighters that
 * says a player unit's weapon rank has risen or its weapon has broken, with an icon, a sound and
 * quieter music. [EkrPopup] decides which are shown and for how long; this class draws them.
 *
 * Spec: `src/banim-ekrpopup.c` (`DrawBattlePopup`).
 *
 * @param pool the fighters' anim slots, where the icon's sprite goes.
 */
internal class BattlePopup(
    private val rom: RomView,
    private val hw: BgHardware,
    private val prep: BanimPrepare,
    private val battle: BmBattle,
    private val items: ItemInfo,
    private val pool: AnimPool,
    private val effects: BattleFighterEffects,
    private val music: SoundWrapper,
    private val text: TextSystem,
    private val messages: MsgStrings,
) : EkrPopup.Env {
    private val popup = EkrPopup(this)
    private var icon: Anim? = null

    /** `gBanimFont` and `gBanimText[0]`. */
    private val font = Font()
    private val line = Text()

    /** `gEkrTsaBuffer`: the box's tilemap. */
    private val tsa = ByteArray(TSA_BYTES)

    /** `CheckEkrPopupEnded`. */
    val isEnded: Boolean get() = popup.checkEkrPopupEnded()

    /** `NewEkrPopup`: starts the popups the fight has earned, if any. */
    fun start() {
        popup.newEkrPopup()
        val proc = popup.activeProc ?: return
        effects.addEffect {
            popup.run()
            popup.activeProc !== proc
        }
    }

    /** `DeleteAnimsOnPopup`. */
    fun delete() = popup.deleteAnimsOnPopup()

    override val distanceType: Int get() = prep.distanceType

    override fun factionPal(pos: Int): Int = prep.factionPal[pos]

    override fun hasGainedWeaponLevel(pos: Int): Boolean =
        battle.hasBattleUnitGainedWeaponLevel(unit(pos))

    override fun didBreakWeapon(pos: Int): Boolean = battle.didBattleUnitBreakWeapon(unit(pos))

    override fun weaponBefore(pos: Int): Int = unit(pos).weaponBefore

    override fun setSeVolume(volume: Int) = music.setSeVolume(volume)

    override fun showPopup(kind: EkrPopup.Kind, item: Int) {
        val rankUp = kind == EkrPopup.Kind.RANK_UP
        draw(rankUp, item)
        effects.sound.efxPlaySe(if (rankUp) SONG_RANK_UP else SONG_BROKE, SOUND_VOLUME)
    }

    override fun removePopup() {
        icon?.let { pool.delete(it) }
        icon = null
        effects.pictures.clearBg1()
    }

    /** `gpEkrBattleUnitLeft` / `Right`. */
    private fun unit(side: Int): BattleUnit =
        if ((side == 0) == prep.leftIsActor) battle.actor else battle.target

    /**
     * The box, as wide as its text and centred, with [item]'s weapon type icon before the words
     * of a rank gain or the weapon's icon inside those of a broken weapon.
     */
    private fun draw(rankUp: Boolean, item: Int) {
        rom.decompressInto(IMG_BOX, hw.vram, BOX_VRAM)
        rom.decompressInto(TSA_BOX, tsa, 0)
        text.initTextFont(font, 0x06000000 + TEXT_VRAM, TEXT_VRAM / TILE_BYTES, TEXT_PAL)
        text.setTextDrawNoClear()
        for (i in 0 until 16) {
            hw.palette[TEXT_PAL * 16 + i] = rom.u16(PAL_BOX + i * 2).toShort()
        }

        // The words before the icon, then where the words after it start, then the whole width.
        val first: ByteArray
        val second: ByteArray
        val before: Int
        val after: Int
        val width: Int
        if (rankUp) {
            first = messages.getStringFromIndex(MSG_RANK_BEFORE).copyOf()
            second = messages.getStringFromIndex(MSG_RANK_AFTER).copyOf()
            before = text.getStringTextLen(first)
            after = before + ICON_WIDTH
            width = text.getStringTextLen(second) + after
        } else {
            first = items.getItemNameWithArticle(item, true, messages)
            second = messages.getStringFromIndex(MSG_BROKE).copyOf()
            before = 0
            after = text.getStringTextLen(first) + ICON_WIDTH
            width = text.getStringTextLen(second) + after + BROKE_MARGIN
        }

        val tiles = (width + 7) shr 3
        putBox(tiles)
        text.initText(line, tiles)
        val cursor = (tiles * 8 - width) shr 1
        text.setCursor(line, cursor)
        rom.decompressInto(IMG_TEXT_BACK, hw.vram, TEXT_VRAM)
        text.setColor(line, if (rankUp) COLOR_WHITE else COLOR_GRAY)
        text.drawString(line, first)
        text.setCursor(line, text.getCursor(line) + if (rankUp) ICON_WIDTH else BROKE_GAP)
        text.setColor(line, COLOR_WHITE)
        text.drawString(line, second)
        text.setTextFont(null)

        val left = (BOX_SPAN - (tiles + 2) * 8) / 2
        hw.lcd.setBgPosition(1, -left, BOX_SCROLL_Y)
        hw.enableBgSyncByMask(1 shl 1)

        ItemIcon.loadIconPalette(hw, rom, if (rankUp) 1 else 0, ICON_PAL_SLOT)
        val iconId = if (rankUp) {
            items.getItemType(item) + FIRST_TYPE_ICON
        } else {
            items.getItemIconId(item)
        }
        ItemIcon.loadIconObjectGraphics(hw, rom, iconId, ICON_CHR)

        val sprite = checkNotNull(pool.create(SCRIPT_ICON, ICON_PRIORITY)) {
            "AnimCreate: pool full"
        }
        sprite.oam2Base = ICON_OAM2
        val iconLeft = if (rankUp) left else left - BROKE_ICON_SHIFT + after
        sprite.xPosition = iconLeft + cursor + ICON_WIDTH + before
        sprite.yPosition = ICON_Y
        icon = sprite

        hw.enablePaletteSync()
        hw.lcd.setBlendConfig(0, 0x10, 0, 0)
        hw.lcd.setWinEnable(0, 0, 0)
    }

    /**
     * `MakeBattlePopupTileMapFromTSA`: the four rows of the box into BG1: the two left columns,
     * [tiles] columns of the middle and the two right ones.
     */
    private fun putBox(tiles: Int) {
        val map = hw.mapBuffer(1)
        for (row in 0 until BOX_ROWS) {
            for (column in 0 until tiles + 4) {
                val from = if (column < tiles + 2) column else TSA_RIGHT + column - (tiles + 2)
                val at = (row * TSA_COLUMNS + from) * 2
                val entry = (tsa[at].toInt() and 0xFF) or ((tsa[at + 1].toInt() and 0xFF) shl 8)
                map[row * 32 + column] = (entry + BOX_TILE_BASE).toShort()
            }
        }
    }

    private companion object {
        const val TILE_BYTES = 0x20

        const val IMG_BOX = 0x08803B30
        const val IMG_TEXT_BACK = 0x08803BD0
        const val PAL_BOX = 0x08803CB0
        const val TSA_BOX = 0x08803CD0
        const val SCRIPT_ICON = 0x0878D518

        const val BOX_VRAM = 0x2000
        const val TEXT_VRAM = 0x2100
        const val TEXT_PAL = 1

        /** Palette 1 and tile 0x100 on every entry of the box's tilemap. */
        const val BOX_TILE_BASE = 0x1100
        const val TSA_BYTES = 0xD0
        const val TSA_COLUMNS = 0x1A
        const val TSA_RIGHT = 0x18
        const val BOX_ROWS = 4

        /** The box is centred in this width and drawn 48 lines down. */
        const val BOX_SPAN = 0xE0
        const val BOX_SCROLL_Y = -48

        const val MSG_RANK_BEFORE = 0x01
        const val MSG_RANK_AFTER = 0x02
        const val MSG_BROKE = 0x03

        const val COLOR_WHITE = 0
        const val COLOR_GRAY = 1

        const val ICON_WIDTH = 0x10
        const val BROKE_GAP = 0x14
        const val BROKE_MARGIN = 0x04
        const val BROKE_ICON_SHIFT = 0x0E
        const val FIRST_TYPE_ICON = 0x70
        const val ICON_PAL_SLOT = 0x12
        const val ICON_CHR = 0x40

        /** Sprite palette 2, priority 1, tile 0x40. */
        const val ICON_OAM2 = 0x2440
        const val ICON_PRIORITY = 0x96
        const val ICON_Y = 0x38

        const val SONG_RANK_UP = 0x5A
        const val SONG_BROKE = 0x5C
        const val SOUND_VOLUME = 0x100
    }
}
