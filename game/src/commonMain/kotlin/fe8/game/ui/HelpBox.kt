package fe8.game.ui

import fe8.game.RomView
import fe8.game.bm.ItemInfo
import gbafe.core.math.Interpolate
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.label
import gbafe.proc.ProcScripts.repeat
import gbafe.proc.ProcScripts.sleep
import gbafe.proc.ProcScripts.yield
import gbafe.render.BgHardware
import gbafe.render.SpriteLayers
import gbafe.render.SpriteObject
import gbafe.text.Font
import gbafe.text.MsgStrings
import gbafe.text.Text
import gbafe.text.TextSystem

/**
 * Per-proc state of `gProcScr_HelpBox` (`struct HelpBoxProc` at `+0x2C..` in
 * `include/statscreen.h`), also reused by `BoxDialogue` merge frames.
 */
public class HelpBoxState {
    /**
     * `info` (+0x2C): descriptor of the active help entry, or `null` when started directly via
     * [HelpBox.startHelpBoxExtNoHelpSprite].
     */
    public var info: HelpBoxInfo? = null

    /** `xBox` (+0x30): interpolated interior left X coordinate drawn this frame in pixels. */
    public var xBox: Int = 0
    /** `yBox` (+0x32): interpolated interior top Y coordinate drawn this frame in pixels. */
    public var yBox: Int = 0
    /** `wBox` (+0x34): interpolated interior width drawn this frame in pixels. */
    public var wBox: Int = 0
    /** `hBox` (+0x36): interpolated interior height drawn this frame in pixels. */
    public var hBox: Int = 0

    /** `xBoxInit` (+0x38): animation starting interior X coordinate in pixels. */
    public var xBoxInit: Int = 0
    /** `yBoxInit` (+0x3A): animation starting interior Y coordinate in pixels. */
    public var yBoxInit: Int = 0
    /** `xBoxFinal` (+0x3C): animation target interior X coordinate in pixels. */
    public var xBoxFinal: Int = 0
    /** `yBoxFinal` (+0x3E): animation target interior Y coordinate in pixels. */
    public var yBoxFinal: Int = 0

    /** `wBoxInit` (+0x40): animation starting interior width in pixels. */
    public var wBoxInit: Int = 0
    /** `hBoxInit` (+0x42): animation starting interior height in pixels. */
    public var hBoxInit: Int = 0
    /** `wBoxFinal` (+0x44): animation target interior width in pixels. */
    public var wBoxFinal: Int = 0
    /** `hBoxFinal` (+0x46): animation target interior height in pixels. */
    public var hBoxFinal: Int = 0

    /** `timer` (+0x48): current interpolation frame counter (`0..timerMax`). */
    public var timer: Int = 0
    /** `timerMax` (+0x4A): total interpolation duration in frames (`12` for help boxes). */
    public var timerMax: Int = 0

    /** `msgId` (+0x4C): text message ID (or item slot index prior to `populate`). */
    public var msgId: Int = 0
    /**
     * `item` (+0x4E): packed item ID, [HelpBox.SAVE_INFO_ITEM] (`0xFFFE`) for save-slot info, or
     * `0` for plain text help boxes.
     */
    public var item: Int = 0

    /**
     * `noHelpSprite` (+0x52): suppresses the `"HELP"` tab sprite above the top-left corner and
     * the `SONG_70` / `SONG_71` open/close sound effects.
     */
    public var noHelpSprite: Boolean = false
}

/**
 * Per-proc state of `ProcScr_HelpBoxIntro` (`struct ProcHelpBoxIntro` in `include/helpbox.h`),
 * waiting 6 frames for the box to expand before drawing header labels, stats, and text.
 */
public class HelpBoxIntroState {
    /**
     * `item` (+0x58): packed item ID or [HelpBox.SAVE_INFO_ITEM] selecting weapon, staff, or save
     * header lines (`0` for none).
     */
    public var item: Int = 0

    /** `msg` (+0x5C): message ID to scroll into the box after header lines are drawn. */
    public var msg: Int = 0

    /**
     * `pretext_lines` (+0x64): number of top text strips (`0..2`) reserved by item or save
     * header lines before description text begins.
     */
    public var pretextLines: Int = 0
}

/**
 * Per-proc state of `gProcScr_HelpBoxTextScroll` (`struct HelpBoxScrollProc` in
 * `include/helpbox.h`), controlling character-by-character help text rendering.
 */
public class HelpBoxScrollState {
    /**
     * `string` (+0x2C): expanded message byte buffer; [offset] tracks the current read cursor
     * (replacing pointer advancement in the original C).
     */
    public var string: ByteArray = ByteArray(1)

    /** Byte offset into [string] for the next character or control code to draw. */
    public var offset: Int = 0

    /** `texts[0..2]` (+0x34..): the three sprite text strips (`gHelpBoxSt.text[0..2]`). */
    public var texts: List<Text> = emptyList()

    /** `font` (+0x30): sprite [Font] used to draw the message glyphs into [texts]. */
    public var font: Font? = null

    /**
     * `pretext_lines` (+0x5C): zero-based strip index (`0..2`) receiving the next character;
     * incremented on `CHFE_L_NL`.
     */
    public var pretextLines: Int = 0

    /** `step` (+0x5E): frames remaining until the next character draw step. */
    public var step: Int = 0

    /** `speed` (+0x60): frames between character draw steps (`0`, `1`, or `2`). */
    public var speed: Int = 0

    /** `chars_per_step` (+0x62): characters drawn per step (`1`, `2`, or `0x7F` for instant). */
    public var charsPerStep: Int = 0
}

/**
 * Help-box node descriptor (`struct HelpBoxInfo` in `include/statscreen.h`): directional
 * adjacency links, screen anchor position, message ID, and optional [redirect] / [populate]
 * callbacks used by [HelpBox.startHelpBoxExt] and [HelpBoxMoveCtrl].
 */
public class HelpBoxInfo(
    /** `xDisplay`: horizontal anchor position on screen in pixels. */
    public var xDisplay: Int,
    /** `yDisplay`: vertical anchor position on screen in pixels. */
    public var yDisplay: Int,
    /** `msgId`: message ID (or item slot / weapon rank index read by [populate]). */
    public var msgId: Int,
    /** `populate`: optional callback to populate `HelpBoxState.item` and `msgId` before sizing. */
    public val populate: ((HelpBoxState) -> Unit)? = null,
) {
    /** `adjUp`: target help entry when pressing Up, or `null`. */
    public var adjUp: HelpBoxInfo? = null

    /** `adjDown`: target help entry when pressing Down, or `null`. */
    public var adjDown: HelpBoxInfo? = null

    /** `adjLeft`: target help entry when pressing Left, or `null`. */
    public var adjLeft: HelpBoxInfo? = null

    /** `adjRight`: target help entry when pressing Right, or `null`. */
    public var adjRight: HelpBoxInfo? = null

    /** `redirect`: optional redirect callback invoked on node entry or D-pad relocation. */
    public var redirect: ((HelpBoxMoveState) -> Unit)? = null

    /**
     * Full `DECL_INFO` constructor matching the field order of `struct HelpBoxInfo` in
     * `include/statscreen.h`.
     */
    public constructor(
        adjUp: HelpBoxInfo?,
        adjDown: HelpBoxInfo?,
        adjLeft: HelpBoxInfo?,
        adjRight: HelpBoxInfo?,
        xDisplay: Int,
        yDisplay: Int,
        msgId: Int,
        redirect: ((HelpBoxMoveState) -> Unit)? = null,
        populate: ((HelpBoxState) -> Unit)? = null,
    ) : this(xDisplay, yDisplay, msgId, populate) {
        this.adjUp = adjUp
        this.adjDown = adjDown
        this.adjLeft = adjLeft
        this.adjRight = adjRight
        this.redirect = redirect
    }
}

/**
 * The expanding/shrinking help tooltip box of the stat screen, save menu, and menus
 * (`src/statscreen.c`, `src/helpbox.c`, `PC-11e`): [startHelpBoxExtNoHelpSprite] and
 * [startHelpBoxExt] launch `gProcScr_HelpBox`, which interpolates from a 32x16 box to the
 * measured message size ([helpBoxOnLoop]) and, when closed via [closeHelpBox], shrinks back out
 * ([helpBoxWaitClose]).
 *
 * Text (`PC-11f`): [startHelpBoxTextInit] launches `ProcScr_HelpBoxIntro`, which waits 6 frames
 * for the frame to open, draws any weapon/staff/save-slot header lines via [Hooks], and starts
 * `gProcScr_HelpBoxTextScroll` to stream the message into [texts].
 *
 * @param engine proc scheduler running `gProcScr_HelpBox`
 * @param layers sprite layer lists receiving the box frame sprites (layer 0)
 * @param hardware OBJ tile and palette buffers for [loadHelpBoxGfx]
 * @param rom ROM view holding the box graphics (`gGfx_HelpTextBox*`) and `gObject_*` templates
 * @param text text system managing the box's sprite font and strips
 * @param helpPrompt the `"R is Info"` prompt sprite proc locked while a help box is open
 * @param messages the message table read for help box text
 * @param textSpeed provider returning `gPlaySt.config.textSpeed` (`0..3`)
 * @param hooks callbacks for external item/UI helpers outside `helpbox.c`
 */
public class HelpBox(
    private val engine: ProcEngine,
    private val layers: SpriteLayers,
    private val hardware: BgHardware,
    private val rom: RomView,
    private val text: TextSystem,
    private val helpPrompt: HelpPromptSprite,
    private val messages: MsgStrings,
    /**
     * `gPlaySt.config.textSpeed`: 0 two-frame step, 1 one-frame step, 2 two chars/frame, 3 instant.
     */
    private val textSpeed: () -> Int = { 0 },
    /** Callbacks for item/save extended info and sound effects owned outside this class. */
    public val hooks: Hooks = Hooks(),
) {
    /** External callbacks invoked by the help box for SFX, item stats, and cursor position. */
    public class Hooks(
        /** `PlaySoundEffect(songId)` (`SONG_70` on open, `SONG_71` on close). */
        public var playSoundEffect: (songId: Int) -> Unit = {},
        /**
         * `StringInsertSpecialPrefixByCtrl()`: returns the message just read by
         * `GetStringFromIndex` with control codes expanded.
         */
        public var stringInsertSpecialPrefix: (message: ByteArray) -> ByteArray = { it.copyOf() },
        /**
         * `GetHelpBoxItemInfoKind(item)` (`src/statscreen.c`): returns `HB_EXTINFO_NONE` (0),
         * `HB_EXTINFO_WEAPON` (1), `HB_EXTINFO_STAFF` (2), or `HB_EXTINFO_SAVEINFO` (3).
         * Defaults to [HelpBox.getHelpBoxItemInfoKind] backed by `ItemInfo(rom)`.
         */
        public var itemInfoKind: (item: Int) -> Int = DEFAULT_ITEM_INFO_KIND,
        /**
         * `GetStringTextLen(GetStringFromIndex(msgId))`, used in `ApplyHelpBoxContentSize` to check
         * whether a weapon has description text wider than 8 pixels. Defaults to measuring
         * `messages.getStringFromIndex(msgId)` via `text.getStringTextLen(...)` under
         * [TextSystem.GLYPHS_SYSTEM].
         */
        public var stringTextLen: (msgId: Int) -> Int = DEFAULT_STRING_TEXT_LEN,
        /**
         * `DrawHelpBoxWeaponLabels` / `DrawHelpBoxStaffLabels` / `DrawHelpBoxSaveMenuLabels` for
         * [kind] 1, 2, 3 (`HB_EXTINFO_*`). By default all arms are no-ops; save-slot info is wired
         * in `SaveMenuAssembly` and weapon/staff info in [HelpBoxExtInfo.wireExtInfo].
         */
        public var drawExtInfoLabels: (kind: Int, item: Int) -> Unit = { _, _ -> },
        /**
         * `DrawHelpBoxWeaponStats` / `DrawHelpBoxSaveMenuStats` for [kind] 1 (`HB_EXTINFO_WEAPON`)
         * and 3 (`HB_EXTINFO_SAVEINFO`). By default both arms are no-ops; save-slot info is wired
         * in `SaveMenuAssembly` and weapon info in [HelpBoxExtInfo.wireExtInfo].
         */
        public var drawExtInfoStats: (kind: Int, item: Int) -> Unit = { _, _ -> },
        /** `GetUiHandPrevDisplayX/Y` (`src/uiutils.c`), used when starting at negative coords. */
        public var uiHandPrevDisplay: () -> Pair<Int, Int> = { 0 to 0 },
        /**
         * `GetItemDescId(item)` (`src/bmitem.c`): description message ID resolved by
         * `HbPopulate_AutoItem`. Defaults to `ItemInfo(rom).getItemDescId`.
         */
        public var getItemDescId: (item: Int) -> Int = DEFAULT_GET_ITEM_DESC_ID,
    )

    /** `gHelpBoxSt.font` (`struct HelpBoxSt` in `include/helpbox.h`): sprite font for box text. */
    public val font: Font = Font()

    /** `gHelpBoxSt.text[0..2]`: the three horizontal sprite text strips rendered in the box. */
    public val texts: List<Text> = List(3) { Text() }

    /**
     * `gHelpBoxSt.oam2_base`: OAM attribute 2 base encoding the starting OBJ tile index and
     * palette bank for the box frame and text strips.
     */
    public var oam2Base: Int = 0
        private set

    /**
     * `sHbOrigin.x` (`src/statscreen.c`): horizontal tile-unit origin offset (multiplied by 8 px
     * in [setHelpBoxInitPosition] and [applyHelpBoxPosition]).
     */
    public var originX: Int = 0

    /**
     * `sHbOrigin.y` (`src/statscreen.c`): vertical tile-unit origin offset (multiplied by 8 px in
     * [setHelpBoxInitPosition] and [applyHelpBoxPosition]).
     */
    public var originY: Int = 0

    /** `sLastHbi` (`src/statscreen.c`): descriptor of the most recently started/retargeted box. */
    private var lastHelpBoxInfo: HelpBoxInfo? = null

    private val itemInfo = ItemInfo(rom)

    init {
        if (hooks.itemInfoKind === DEFAULT_ITEM_INFO_KIND) {
            hooks.itemInfoKind = { getHelpBoxItemInfoKind(it) }
        }
        if (hooks.getItemDescId === DEFAULT_GET_ITEM_DESC_ID) {
            hooks.getItemDescId = itemInfo::getItemDescId
        }
        if (hooks.stringTextLen === DEFAULT_STRING_TEXT_LEN) {
            hooks.stringTextLen = { msgId ->
                text.setTextFontGlyphs(TextSystem.GLYPHS_SYSTEM)
                text.getStringTextLen(messages.getStringFromIndex(msgId))
            }
        }
    }

    private val gObject8x8 = rom.objN(G_OBJECT_8X8)
    private val gObject16x16 = rom.objN(G_OBJECT_16X16)
    private val gObject32x16 = rom.objN(G_OBJECT_32X16)
    private val gObject16x8 = rom.objN(G_OBJECT_16X8)
    private val gObject32x8 = rom.objN(G_OBJECT_32X8)
    private val gObject8x16 = rom.objN(G_OBJECT_8X16)

    /** `sMutableHbi` (`src/statscreen.c`) for [startHelpBox] (`populate = null`). */
    private val plainHelpInfo = HelpBoxInfo(0, 0, 0)

    /** `sMutableHbi` (`src/statscreen.c`) for [startItemHelpBox] (`HbPopulate_AutoItem`). */
    private val itemHelpInfo = HelpBoxInfo(0, 0, 0, ::hbPopulateAutoItem)

    /**
     * `gProcScr_HelpBox`: yields 1 frame, opens, loops growing until [closeHelpBox] jumps to
     * label 99, closes, and loops shrinking.
     *
     * Transcribed from src/statscreen.c: gProcScr_HelpBox (not verified: the procs watch cannot
     * tag a script; the cursor positions match the capture every frame)
     */
    public val script: ProcScript = ProcScript(
        "gProcScr_HelpBox",
        listOf(
            yield(),
            call(ProcFunc { helpBoxOnOpen(it) }),
            repeat(ProcFunc { helpBoxOnLoop(it) }),
            label(LABEL_CLOSE),
            call(ProcFunc { helpBoxOnClose(it) }),
            repeat(ProcFunc { helpBoxWaitClose(it) }),
            end(),
        ),
        newState = { HelpBoxState() },
    )

    /**
     * Decompresses the five `gGfx_HelpTextBox*` blocks into OBJ VRAM at `vram + 0x360..0x1360`,
     * initialises the box's sprite font and three text strips, loads `Pal_HelpBox` into palette
     * bank `palId + 0x10`, and computes [oam2Base]. A [vram] of 0 selects `0x06013000`; a
     * negative [palId] selects bank 5.
     *
     * Ported from src/helpbox.c: LoadHelpBoxGfx
     * (verified for explicit `(0x06014000, 9)` in `PC-11e` at `f1154` and `f1175`, and for the
     * default `(0, -1)` arms -> `0x06013000`, palette bank `5` (`0x15`), and `oam2Base = 0x5180`
     * in `IS-2e` `HelpBoxGraphicsDifferentialTest` against `ram_trace_prologue_statscreen`)
     */
    public fun loadHelpBoxGfx(vram: Int, palId: Int) {
        val vramDest = if (vram == 0) DEFAULT_VRAM else vram
        val paletteBank =
            ((if (palId < 0) DEFAULT_PAL_ID else palId) and PAL_BANK_MASK) + OBJ_PAL_OFFSET
        val vramOffset = vramDest - VRAM_BASE
        for ((i, gfxAddress) in GFX_BLOCKS.withIndex()) {
            rom.decompressInto(gfxAddress, hardware.vram, vramOffset + GFX_OFFSETS[i])
        }
        text.initSpriteTextFont(font, vramDest, paletteBank)
        for (strip in texts) text.initSpriteText(strip)
        text.setTextFont(null)
        rom.pal(PAL_HELP_BOX, COLORS_PER_PALETTE)
            .copyInto(hardware.palette, paletteBank * COLORS_PER_PALETTE)
        hardware.enablePaletteSync()
        // Matches (((u32)vram << 17) >> 22) + (pal & 0xF) * 0x1000: extracts 10-bit OBJ tile ID.
        oam2Base = ((vramDest shl OAM2_VRAM_LSHIFT) ushr OAM2_VRAM_RSHIFT) +
            (paletteBank and PAL_BANK_MASK) * OAM2_PAL_STRIDE
    }

    /**
     * Starts a plain help box with `"HELP"` tab at `([x], [y])` displaying message [msgId]
     * (`sMutableHbi`, `sHbOrigin = (0, 0)`).
     *
     * Transcribed from src/statscreen.c: StartHelpBox (not verified: uncalled in IS-cap1 and
     * PC-11)
     */
    public fun startHelpBox(x: Int, y: Int, msgId: Int): Proc {
        plainHelpInfo.xDisplay = x
        plainHelpInfo.yDisplay = y
        plainHelpInfo.msgId = msgId
        originX = 0
        originY = 0
        return startHelpBoxExt(plainHelpInfo, noHelpSprite = false)
    }

    /**
     * Starts a help box with `"HELP"` tab at `([x], [y])` describing [item] (or save-slot info
     * when [item] is [SAVE_INFO_ITEM]) via [hbPopulateAutoItem].
     *
     * Ported from src/statscreen.c: StartItemHelpBox
     * (verified for `SAVE_INFO_ITEM` in `TitleMenuNavigationDifferentialTest` over
     * `ram_trace_title_slot_nav`, and for non-save items via `GetItemDescId` in
     * `MenuAutoHelpBoxDifferentialTest` over `ram_trace_prologue_help_contexts` Contexts A1 and
     * A2)
     */
    public fun startItemHelpBox(x: Int, y: Int, item: Int): Proc {
        itemHelpInfo.xDisplay = x
        itemHelpInfo.yDisplay = y
        itemHelpInfo.msgId = item and U16_MASK
        originX = 0
        originY = 0
        return startHelpBoxExt(itemHelpInfo, noHelpSprite = false)
    }

    /**
     * Starts `gProcScr_HelpBox` (or retargets the running box from its current rectangle) using
     * [info], calling `info.populate` if present, measuring and positioning the box, clearing old
     * text, launching `ProcScr_HelpBoxIntro`, and recording [info] in `sLastHbi`
     * ([getLastHelpBoxInfo]). Shows the `"HELP"` tab sprite unless [noHelpSprite] is true.
     *
     * Partially ported from src/statscreen.c: StartHelpBoxExt. Verified (`PC-11l`
     * `ram_trace_title_slot_nav`, and `IS-2b` `HelpBoxRetargetDifferentialTest` against
     * `ram_trace_prologue_statscreen` Windows A & B): starting a new box (`proc == null`) with
     * `noHelpSprite = false` and `populate`, retargeting an existing box (`proc != null`) from
     * `(xBox, yBox, wBox, hBox)`, and updating `sLastHbi`. Unverified: `noHelpSprite = true`.
     */
    public fun startHelpBoxExt(info: HelpBoxInfo, noHelpSprite: Boolean): Proc {
        var proc = engine.find(script)
        val state: HelpBoxState
        if (proc == null) {
            proc = engine.start(script, PROC_TREE_3)
            state = proc.state as HelpBoxState
            state.noHelpSprite = noHelpSprite
            setHelpBoxInitPosition(state, info.xDisplay, info.yDisplay)
            state.resetHelpBoxInitSize()
        } else {
            state = proc.state as HelpBoxState
            state.xBoxInit = state.xBox
            state.yBoxInit = state.yBox
            state.wBoxInit = state.wBox
            state.hBoxInit = state.hBox
        }
        state.info = info
        state.timer = 0
        state.timerMax = OPEN_ANIM_FRAMES
        state.item = 0
        state.msgId = info.msgId
        info.populate?.invoke(state)
        val (contentWidth, contentHeight) = getStringTextBox(state.msgId)
        applyHelpBoxContentSize(state, contentWidth, contentHeight)
        applyHelpBoxPosition(state, info.xDisplay, info.yDisplay)
        clearHelpBoxText()
        startHelpBoxTextInit(state.item, state.msgId)
        lastHelpBoxInfo = info
        return proc
    }

    /**
     * Returns the [HelpBoxInfo] passed to the most recent [startHelpBoxExt] call (`sLastHbi`), or
     * `null` before any help box has been started.
     *
     * Ported from src/statscreen.c: GetLastHelpBoxInfo
     */
    public fun getLastHelpBoxInfo(): HelpBoxInfo? = lastHelpBoxInfo

    /**
     * Returns the extended help-box header kind (`HB_EXTINFO_*`) for [item] using
     * [getItemAttributes] (defaulting to [ItemInfo.getItemAttributes] on `rom`):
     * [HB_EXTINFO_SAVEINFO] for [SAVE_INFO_ITEM], [HB_EXTINFO_NONE] for monster-locked
     * (`IA_LOCK_3`) or non-weapon/staff items, [HB_EXTINFO_WEAPON] for weapons (`IA_WEAPON`),
     * and [HB_EXTINFO_STAFF] for staves (`IA_STAFF`).
     *
     * Partially ported from src/statscreen.c: GetHelpBoxItemInfoKind. Verified (`IS-2b`
     * `HelpBoxRetargetDifferentialTest` against `ram_trace_prologue_statscreen` Window B and
     * `ram_trace_title_slot_nav`): `ITEM_SWORD_STEEL` / `ITEM_LANCE_SILVER` -> `HB_EXTINFO_WEAPON`,
     * `ITEM_VULNERARY` -> `HB_EXTINFO_NONE`, `SAVE_INFO_ITEM` -> `HB_EXTINFO_SAVEINFO`. Unverified:
     * `IA_LOCK_3` and `IA_STAFF` arms.
     */
    public fun getHelpBoxItemInfoKind(
        item: Int,
        getItemAttributes: (Int) -> Int = itemInfo::getItemAttributes,
    ): Int {
        if (item == SAVE_INFO_ITEM) return HB_EXTINFO_SAVEINFO
        val attrs = getItemAttributes(item)
        if ((attrs and ItemInfo.IA_LOCK_3) != 0) return HB_EXTINFO_NONE
        if ((attrs and ItemInfo.IA_WEAPON) != 0) return HB_EXTINFO_WEAPON
        if ((attrs and ItemInfo.IA_STAFF) != 0) return HB_EXTINFO_STAFF
        return HB_EXTINFO_NONE
    }

    /**
     * Populates [state] for an item or save-info help box (`HbPopulate_AutoItem` in
     * `src/statscreen.c`): copies `info.msgId` into `state.item`, sets `state.msgId` to `0` on
     * [HB_EXTINFO_SAVEINFO], else calls `GetItemDescId(item)`.
     *
     * Ported from src/statscreen.c: HbPopulate_AutoItem
     * (verified for `SAVE_INFO_ITEM` in `TitleMenuNavigationDifferentialTest` over
     * `ram_trace_title_slot_nav`, and for the `GetItemDescId` arm on `ITEM_SWORD_STEEL`,
     * `ITEM_LANCE_SILVER`, and `ITEM_VULNERARY` in `MenuAutoHelpBoxDifferentialTest` over
     * `ram_trace_prologue_help_contexts` Contexts A1 and A2)
     */
    private fun hbPopulateAutoItem(state: HelpBoxState) {
        val item = state.info!!.msgId
        state.item = item
        state.msgId = if (hooks.itemInfoKind(item) == HB_EXTINFO_SAVEINFO) {
            0
        } else {
            hooks.getItemDescId(item)
        }
    }

    /**
     * Starts a help box with no `"HELP"` tab sprite anchored directly at `([x] + 8, [y] + 8)`
     * without position sliding, growing in size from 32x16 to the measured size of [msgId].
     * When both [x] and [y] are negative, uses the previous UI hand cursor position from
     * [Hooks.uiHandPrevDisplay].
     *
     * Ported from src/statscreen.c: StartHelpBoxExt_NoHelpSprite
     * (verified for (48, 48); the negative-position arm is not exercised; the text starts through
     * [clearHelpBoxText] and [startHelpBoxTextInit])
     */
    public fun startHelpBoxExtNoHelpSprite(x: Int, y: Int, msgId: Int): Proc {
        val proc = engine.start(script, PROC_TREE_3)
        val state = proc.state as HelpBoxState
        state.noHelpSprite = true
        var anchorX = x
        var anchorY = y
        if (x < 0 && y < 0) {
            val (prevHandX, prevHandY) = hooks.uiHandPrevDisplay()
            anchorX = prevHandX
            anchorY = prevHandY
        }
        state.timer = 0
        state.timerMax = OPEN_ANIM_FRAMES
        state.item = 0
        state.msgId = msgId
        val (contentWidth, contentHeight) = getStringTextBox(msgId)
        state.resetHelpBoxInitSize()
        applyHelpBoxContentSize(state, contentWidth, contentHeight)
        state.xBoxInit = anchorX + FRAME_BORDER_PX
        state.yBoxInit = anchorY + FRAME_BORDER_PX
        state.xBoxFinal = anchorX + FRAME_BORDER_PX
        state.yBoxFinal = anchorY + FRAME_BORDER_PX
        clearHelpBoxText()
        startHelpBoxTextInit(state.item, state.msgId)
        return proc
    }

    /**
     * Locks the `"R is Info"` prompt sprite proc (`gProcScr_HelpPromptSpr`) while the help box
     * is open and, when [HelpBoxState.noHelpSprite] is false, plays `SONG_70` (help box open
     * SFX).
     *
     * Ported from src/statscreen.c: HelpBox_OnOpen
     * (verified for both the no-help-sprite box and the `R` save-info box with `SONG_70`)
     */
    public fun helpBoxOnOpen(proc: Proc) {
        val state = proc.state as HelpBoxState
        engine.find(helpPrompt.script)?.lockCnt = 1
        if (!state.noHelpSprite) hooks.playSoundEffect(SONG_70)
    }

    /**
     * Draws one opening-animation frame of the box using `INTERPOLATE_RCUBIC` and advances
     * `timer` up to `timerMax`.
     *
     * Ported from src/statscreen.c: HelpBox_OnLoop
     */
    public fun helpBoxOnLoop(proc: Proc) {
        val state = proc.state as HelpBoxState
        updateHelpBoxDisplay(state, Interpolate.RCUBIC)
        if (state.timer < state.timerMax) state.timer++
    }

    /**
     * Unlocks the `"R is Info"` prompt sprite proc and, when [HelpBoxState.noHelpSprite] is
     * false, plays `SONG_71` (help box close SFX) and resets the start rectangle so the box
     * shrinks back toward `info`'s anchor position.
     *
     * Ported from src/statscreen.c: HelpBox_OnClose
     * (verified for both the no-help-sprite box and the `R` save-info box with `SONG_71`)
     */
    public fun helpBoxOnClose(proc: Proc) {
        val state = proc.state as HelpBoxState
        engine.find(helpPrompt.script)?.lockCnt = 0
        if (!state.noHelpSprite) {
            hooks.playSoundEffect(SONG_71)
            state.resetHelpBoxInitSize()
            val info = state.info!!
            setHelpBoxInitPosition(state, info.xDisplay, info.yDisplay)
        }
    }

    /**
     * Draws one closing-animation frame using `INTERPOLATE_LINEAR`, decrements `timer` by 3
     * per frame (closing at 3x opening speed), and breaks `gProcScr_HelpBox` once `timer < 0`.
     *
     * Ported from src/statscreen.c: HelpBox_WaitClose
     */
    public fun helpBoxWaitClose(proc: Proc) {
        val state = proc.state as HelpBoxState
        updateHelpBoxDisplay(state, Interpolate.LINEAR)
        state.timer -= CLOSE_ANIM_STEP
        if (state.timer < 0) engine.breakProc(proc)
    }

    /**
     * Clears the box text strips and jumps the active `gProcScr_HelpBox` proc (if any) to label
     * 99 ([LABEL_CLOSE]) to begin shrinking closed.
     *
     * Ported from src/statscreen.c: CloseHelpBox
     */
    public fun closeHelpBox() {
        val proc = engine.find(script) ?: return
        clearHelpBoxText()
        engine.goto(proc, LABEL_CLOSE)
    }

    /**
     * Clears the box text strips and immediately terminates the active `gProcScr_HelpBox` proc
     * (if any) without a closing animation.
     *
     * Transcribed from src/statscreen.c: EndHelpBox (not verified: uncalled in IS-cap1 and PC-11)
     */
    public fun endHelpBox() {
        val proc = engine.find(script) ?: return
        clearHelpBoxText()
        engine.end(proc)
    }

    /**
     * `gProcScr_HelpBoxTextScroll`: streams the help message characters into `gHelpBoxSt.text`
     * at the configured text speed.
     *
     * Transcribed from src/helpbox.c: gProcScr_HelpBoxTextScroll (not verified: the procs watch
     * cannot tag a script; the proc's step, string offset and strip counts match the capture)
     */
    public val textScrollScript: ProcScript = ProcScript(
        "gProcScr_HelpBoxTextScroll",
        listOf(repeat(ProcFunc { helpBoxTextScrollOnLoop(it) }), end()),
        newState = { HelpBoxScrollState() },
    )

    /**
     * `ProcScr_HelpBoxIntro`: waits 6 frames for the box frame to expand, draws any item/save
     * header labels and stats, then launches `gProcScr_HelpBoxTextScroll`.
     *
     * Transcribed from src/helpbox.c: ProcScr_HelpBoxIntro (not verified: the procs watch cannot
     * tag a script; the script position matches the capture every frame)
     */
    public val introScript: ProcScript = ProcScript(
        "ProcScr_HelpBoxIntro",
        listOf(
            sleep(INTRO_DELAY_FRAMES),
            repeat(ProcFunc { helpBoxSetupstringLines(it) }),
            repeat(ProcFunc { helpBoxDrawstring(it) }),
            call(ProcFunc { helpBoxIntroDrawTexts(it) }),
            end(),
        ),
        newState = { HelpBoxIntroState() },
    )

    /**
     * Advances the text-scroll timer by one frame and, when `step <= 0`, draws up to
     * `charsPerStep` glyphs into `texts[pretextLines]`. `CHFE_L_NL` advances to the next strip,
     * `CHFE_L_PAUSE8` is skipped, and `CHFE_L_X` ends the scroll proc.
     *
     * Ported from src/helpbox.c: HelpBoxTextScroll_OnLoop
     * (verified for `textSpeed = 2` in `TitleHelpBoxTextDifferentialTest` and for `textSpeed = 1`
     * with `pretextLines = 0`, `CHFE_L_NL` strip advance, and `pretextLines = 2` weapon boxes in
     * `HelpBoxTextProgressionDifferentialTest` over `IS-cap1`)
     */
    public fun helpBoxTextScrollOnLoop(proc: Proc) {
        val state = proc.state as HelpBoxScrollState
        state.step--
        if (state.step > 0) return
        state.step = state.speed
        text.setTextFont(state.font)
        for (i in 0 until state.charsPerStep) {
            val ch = state.string[state.offset].toInt() and BYTE_MASK
            if (ch == CHFE_L_X) {
                engine.breakProc(proc)
                break
            }
            when (ch) {
                CHFE_L_NL -> {
                    state.offset++
                    state.pretextLines++
                }
                CHFE_L_PAUSE8 -> state.offset++
                else -> state.offset =
                    text.drawCharacter(state.texts[state.pretextLines], state.string, state.offset)
            }
        }
        text.setTextFont(null)
    }

    /**
     * Draws header label strings for weapon (`HB_EXTINFO_WEAPON`), staff (`HB_EXTINFO_STAFF`),
     * or save-slot (`HB_EXTINFO_SAVEINFO`) boxes under system glyphs and records how many top
     * strips (`pretextLines`) those headers occupy.
     *
     * Ported from src/helpbox.c: HelpBoxSetupstringLines
     * (verified for `HB_EXTINFO_NONE` in `TitleHelpBoxTextDifferentialTest`,
     * `HB_EXTINFO_SAVEINFO` in `TitleMenuNavigationDifferentialTest`, `HB_EXTINFO_WEAPON` via
     * [HelpBoxExtInfo.wireExtInfo] in `HelpBoxWeaponFieldsDifferentialTest`, and `pretextLines = 0`
     * / `pretextLines = 2` weapon boxes plus multi-node retargets in
     * `HelpBoxTextProgressionDifferentialTest` over `IS-cap1`; `HB_EXTINFO_STAFF` remains
     * unverified)
     */
    public fun helpBoxSetupstringLines(proc: Proc) {
        val state = proc.state as HelpBoxIntroState
        text.setTextFont(font)
        text.setTextFontGlyphs(TextSystem.GLYPHS_SYSTEM)
        val kind = hooks.itemInfoKind(state.item)
        when (kind) {
            HB_EXTINFO_NONE -> state.pretextLines = 0
            HB_EXTINFO_WEAPON -> {
                hooks.drawExtInfoLabels(kind, state.item)
                state.pretextLines = WEAPON_PRETEXT_LINES
            }
            HB_EXTINFO_STAFF, HB_EXTINFO_SAVEINFO -> {
                hooks.drawExtInfoLabels(kind, state.item)
                state.pretextLines = STAFF_OR_SAVE_PRETEXT_LINES
            }
        }
        text.setTextFont(null)
        engine.breakProc(proc)
    }

    /**
     * Draws numeric/rank stat values on the header strips for `HB_EXTINFO_WEAPON` and
     * `HB_EXTINFO_SAVEINFO` boxes.
     *
     * Ported from src/helpbox.c: HelpBoxDrawstring
     * (verified for `HB_EXTINFO_NONE` in `TitleHelpBoxTextDifferentialTest`,
     * `HB_EXTINFO_SAVEINFO` in `TitleMenuNavigationDifferentialTest`, `HB_EXTINFO_WEAPON` via
     * [HelpBoxExtInfo.wireExtInfo] in `HelpBoxWeaponFieldsDifferentialTest`, and `pretextLines = 0`
     * / `pretextLines = 2` weapon boxes plus multi-node retargets in
     * `HelpBoxTextProgressionDifferentialTest` over `IS-cap1`)
     */
    public fun helpBoxDrawstring(proc: Proc) {
        val state = proc.state as HelpBoxIntroState
        text.setTextFont(font)
        val kind = hooks.itemInfoKind(state.item)
        if (kind == HB_EXTINFO_WEAPON || kind == HB_EXTINFO_SAVEINFO) {
            hooks.drawExtInfoStats(kind, state.item)
        }
        text.setTextFont(null)
        engine.breakProc(proc)
    }

    /**
     * Draws the two save-slot info header labels (`0x147` and `0x148`) onto `texts[0]` under
     * system glyphs (`DrawHelpBoxSaveMenuLabels` in `src/helpbox.c`).
     *
     * Ported from src/helpbox.c: DrawHelpBoxSaveMenuLabels
     */
    public fun drawHelpBoxSaveMenuLabels() {
        text.textInsertDrawString(
            texts[0], 0, TEXT_COLOR_SAVE_LABEL, messages.getStringFromIndex(MSG_SAVE_BASE),
        )
        text.textInsertDrawString(
            texts[0], SAVE_LV_LABEL_X, TEXT_COLOR_SAVE_LABEL,
            messages.getStringFromIndex(MSG_SAVE_LV),
        )
    }

    /**
     * Draws the save slot's world-map node name (from [getWmNodeName], or `0x538` dashes when
     * null) and leader level (from [getLeaderLevel], or `0x535` dashes when negative) onto
     * `texts[0]`.
     *
     * Partially ported from src/helpbox.c: DrawHelpBoxSaveMenuStats. Verified (`PC-11l`,
     * `ram_trace_title_slot_nav` `f1095..1128` and `f1170..1207`): non-null node name (`nodeId =
     * 23`) and non-negative leader level (`level = 20`) rendered into `gHelpBoxSt.text[0]` OBJ
     * VRAM. Unverified: null node name (`0x538`) and negative level (`0x535`) fallback branches.
     */
    public fun drawHelpBoxSaveMenuStats(
        getWmNodeName: () -> ByteArray?,
        getLeaderLevel: () -> Int,
    ) {
        val nodeName = getWmNodeName() ?: messages.getStringFromIndex(MSG_SAVE_NO_NODE)
        text.textInsertDrawString(texts[0], SAVE_NODE_X, TEXT_COLOR_SAVE_STAT, nodeName)
        val level = getLeaderLevel()
        if (level >= 0) {
            text.setCursor(texts[0], SAVE_LEVEL_X)
            text.setColor(texts[0], TEXT_COLOR_SAVE_STAT)
            text.drawNumber(texts[0], level)
        } else {
            text.textInsertDrawString(
                texts[0], SAVE_NO_LEVEL_X, TEXT_COLOR_SAVE_STAT,
                messages.getStringFromIndex(MSG_SAVE_NO_LEVEL),
            )
        }
    }

    /**
     * Sets the three text strips to `TEXT_COLOR_4DEF` under talk glyphs, cancels any active
     * `gProcScr_HelpBoxTextScroll`, and starts a new scroll proc configured from
     * `gPlaySt.config.textSpeed` (0: 1 char / 2 frames, 1: 1 char / frame, 2: 2 chars / frame,
     * 3: whole text immediately).
     *
     * Ported from src/helpbox.c: HelpBoxIntroDrawTexts
     * (verified for `textSpeed = 2` in `TitleHelpBoxTextDifferentialTest` and for `textSpeed = 1`
     * / 1 char per frame across `pretextLines = 0` and `pretextLines = 2` weapon boxes in
     * `HelpBoxTextProgressionDifferentialTest` over `IS-cap1`; `textSpeed = 0` and
     * `textSpeed = 3` remain unverified)
     */
    public fun helpBoxIntroDrawTexts(proc: Proc) {
        val introState = proc.state as HelpBoxIntroState
        text.setTextFont(font)
        text.setTextFontGlyphs(TextSystem.GLYPHS_TALK)
        for (strip in texts) text.setColor(strip, TEXT_COLOR_BOX_DEFAULT)
        text.setTextFont(null)
        engine.endEach(textScrollScript)
        val scroll = engine.start(textScrollScript, PROC_TREE_3)
        val scrollState = scroll.state as HelpBoxScrollState
        scrollState.font = font
        scrollState.texts = texts
        scrollState.pretextLines = introState.pretextLines
        scrollState.string =
            hooks.stringInsertSpecialPrefix(messages.getStringFromIndex(introState.msg))
        scrollState.offset = 0
        scrollState.charsPerStep = 1
        scrollState.step = 0
        val speed = textSpeed()
        when (speed) {
            TEXT_SPEED_DEFAULT -> scrollState.speed = 2
            TEXT_SPEED_SLOW -> scrollState.speed = speed
            TEXT_SPEED_FAST -> {
                scrollState.speed = 1
                scrollState.charsPerStep = speed
            }
            TEXT_SPEED_INSTANT -> {
                scrollState.speed = 0
                scrollState.charsPerStep = INSTANT_CHAR_BUDGET
            }
        }
    }

    /**
     * Starts `ProcScr_HelpBoxIntro` on `PROC_TREE_3` for [item] and message [msgId].
     *
     * Ported from src/helpbox.c: StartHelpBoxTextInit
     * (verified in `TitleHelpBoxTextDifferentialTest` and across `pretextLines = 0`,
     * `pretextLines = 2` weapon boxes, and multi-node retargets in
     * `HelpBoxTextProgressionDifferentialTest` over `IS-cap1`)
     */
    public fun startHelpBoxTextInit(item: Int, msgId: Int) {
        val proc = engine.start(introScript, PROC_TREE_3)
        val state = proc.state as HelpBoxIntroState
        state.item = item
        state.msg = msgId
    }

    /**
     * Fills the three sprite text strips with their background color (`SpriteText_DrawBackground`)
     * and ends any active `gProcScr_HelpBoxTextScroll` and `ProcScr_HelpBoxIntro` procs.
     *
     * Ported from src/helpbox.c: ClearHelpBoxText
     * (verified on box close in `TitleHelpBoxTextDifferentialTest` and across multi-node retarget
     * clearing, `pretextLines = 0` / `pretextLines = 2` weapon boxes, and box close in
     * `HelpBoxTextProgressionDifferentialTest` over `IS-cap1`)
     */
    public fun clearHelpBoxText() {
        text.setTextFont(font)
        for (strip in texts) text.spriteTextDrawBackground(strip)
        engine.endEach(textScrollScript)
        engine.endEach(introScript)
        text.setTextFont(null)
    }

    /**
     * Measures message [msgId] in pixels (`widestLine to lineCount * 16`) under `TEXT_GLYPHS_TALK`
     * and restores `TEXT_GLYPHS_SYSTEM` afterward.
     *
     * Ported from src/fontgrp.c: GetStringTextBox
     * (verified through the box size of every step of `TitleHelpBoxDifferentialTest`; this
     * message measures the same under the system glyphs, so the glyph set is not checked)
     */
    public fun getStringTextBox(msgId: Int): Pair<Int, Int> {
        text.setTextFontGlyphs(TextSystem.GLYPHS_TALK)
        val str = hooks.stringInsertSpecialPrefix(messages.getStringFromIndex(msgId))
        var width = 0
        var height = 0
        var cursor = 0
        // Stop at CHFE_L_X (0) or CHFE_L_NL (1), matching GetStringLineEnd in src/fontgrp.c.
        while ((str[cursor].toInt() and BYTE_MASK) > CHFE_L_NL) {
            val lineWidth = text.getStringTextLen(str, cursor)
            if (width <= lineWidth) width = lineWidth
            height += LINE_HEIGHT_PX
            while ((str[cursor].toInt() and BYTE_MASK) > CHFE_L_NL) cursor++
            if (str[cursor].toInt() == CHFE_L_X) break
            cursor++
        }
        text.setTextFontGlyphs(TextSystem.GLYPHS_SYSTEM)
        return width to height
    }

    /**
     * Interpolates the box rectangle (`xBox`, `yBox`, `wBox`, `hBox`) between `*Init` and `*Final`
     * using [method] and submits the frame OAM via [displayHelpBoxObj].
     *
     * Ported from src/statscreen.c: UpdateHelpBoxDisplay
     * (verified across opening `RCUBIC`, multi-size retargeted opening, and closing `LINEAR`
     * interpolation in `IS-cap1` and `PC-11`).
     */
    public fun updateHelpBoxDisplay(state: HelpBoxState, method: Int) {
        state.xBox = Interpolate.interpolate(
            method, state.xBoxInit, state.xBoxFinal, state.timer, state.timerMax,
        )
        state.yBox = Interpolate.interpolate(
            method, state.yBoxInit, state.yBoxFinal, state.timer, state.timerMax,
        )
        state.wBox = Interpolate.interpolate(
            method, state.wBoxInit, state.wBoxFinal, state.timer, state.timerMax,
        )
        state.hBox = Interpolate.interpolate(
            method, state.hBoxInit, state.hBoxFinal, state.timer, state.timerMax,
        )
        displayHelpBoxObj(state.xBox, state.yBox, state.wBox, state.hBox, state.noHelpSprite)
    }

    /**
     * Sets the opening/closing initial box coordinates from `([x], [y])` plus the tile-scaled
     * `sHbOrigin` offset ([originX], [originY]).
     *
     * Partially ported from src/statscreen.c: SetHelpBoxInitPosition
     * (`sHbOrigin = (0, 0)` verified across `IS-cap1`, `PC-11`, and `IS-help-cap` Context B1;
     * `sHbOrigin = (20, 0)` verified in `IS-help-cap` Context B2; `sHbOrigin.y != 0` remains
     * unverified).
     */
    public fun setHelpBoxInitPosition(state: HelpBoxState, x: Int, y: Int) {
        state.xBoxInit = x + originX * TILE_SIZE_PX
        state.yBoxInit = y + originY * TILE_SIZE_PX
    }

    /**
     * Rounds [width] up to a 16-pixel multiple (`0xF0 and (width + 15)`) and applies minimum width
     * and extra header height for weapon, staff, or save-info boxes.
     *
     * Partially ported from src/statscreen.c: ApplyHelpBoxContentSize
     * (plain text `HB_EXTINFO_NONE`, `HB_EXTINFO_SAVEINFO`, and `HB_EXTINFO_WEAPON` min-width
     * `0x90` / `<= 8` px description `+0x10` header height verified across `IS-cap1` and `PC-11`;
     * weapon `> 8` px description `+0x20` height, weapon width `>= 0x90`, and `HB_EXTINFO_STAFF`
     * remain unverified).
     */
    public fun applyHelpBoxContentSize(state: HelpBoxState, width: Int, height: Int) {
        var boxWidth = WIDTH_ALIGN_MASK and (width + WIDTH_ALIGN_ROUND)
        var boxHeight = height
        when (hooks.itemInfoKind(state.item)) {
            HB_EXTINFO_WEAPON -> {
                if (boxWidth < WEAPON_MIN_WIDTH) boxWidth = WEAPON_MIN_WIDTH
                // Weapons with description text wider than 8 px get two extra header rows (+0x20).
                boxHeight += if (hooks.stringTextLen(state.msgId) > WEAPON_DESC_LEN_THRESHOLD) {
                    EXTINFO_TWO_LINES_HEIGHT
                } else {
                    EXTINFO_ONE_LINE_HEIGHT
                }
            }
            HB_EXTINFO_STAFF -> {
                if (boxWidth < STAFF_MIN_WIDTH) boxWidth = STAFF_MIN_WIDTH
                boxHeight += EXTINFO_ONE_LINE_HEIGHT
            }
            HB_EXTINFO_SAVEINFO -> {
                boxWidth = SAVE_INFO_WIDTH
                boxHeight += EXTINFO_ONE_LINE_HEIGHT
            }
        }
        state.wBoxFinal = boxWidth
        state.hBoxFinal = boxHeight
    }

    /**
     * Computes `xBoxFinal` / `yBoxFinal` from anchor `([anchorX], [anchorY])` plus `sHbOrigin`
     * ([originX], [originY]), clamping horizontally within `0..DISPLAY_WIDTH`, flipping above the
     * anchor if placing below overflows `DISPLAY_HEIGHT`, and adding the 8 px frame border inset.
     *
     * Partially ported from src/statscreen.c: ApplyHelpBoxPosition
     * (left clamp, right clamp, and Y-above flip with `sHbOrigin = (0, 0)` verified across
     * `IS-cap1` and `IS-help-cap` Context B1; non-zero `sHbOrigin = (20, 0)` right clamp verified
     * in `IS-help-cap` Context B2; `sHbOrigin.y != 0` remains unverified).
     */
    public fun applyHelpBoxPosition(state: HelpBoxState, anchorX: Int, anchorY: Int) {
        val outerWidth = state.wBoxFinal + FRAME_BORDER_TOTAL_PX
        val outerHeight = state.hBoxFinal + FRAME_BORDER_TOTAL_PX
        val originAdjustedX = anchorX + originX * TILE_SIZE_PX
        val originAdjustedY = anchorY + originY * TILE_SIZE_PX
        state.xBoxFinal = originAdjustedX - FRAME_BORDER_TOTAL_PX - outerWidth / POSITION_X_DIVISOR
        if (state.xBoxFinal < 0) state.xBoxFinal = 0
        if (state.xBoxFinal + outerWidth > DISPLAY_WIDTH) {
            state.xBoxFinal = DISPLAY_WIDTH - outerWidth
        }
        state.yBoxFinal = originAdjustedY + FRAME_BORDER_TOTAL_PX
        if (state.yBoxFinal + outerHeight > DISPLAY_HEIGHT) {
            state.yBoxFinal = originAdjustedY - outerHeight
        }
        state.xBoxFinal += FRAME_BORDER_PX
        state.yBoxFinal += FRAME_BORDER_PX
    }

    /**
     * Emits OAM sprites on layer 0 (`PutSprite(0, ...)`) for a help box interior of size
     * `[width] x [height]` (clamped to `32..192 x 16..48`) at `([x], [y])`: 32x16/16x16 interior
     * tiles, top and bottom edges, left and right sides, four corners, and the `"HELP"` tab
     * sprite at `(x, y - 0xB)` unless [noHelpSprite] is true.
     *
     * Ported from src/helpbox.c: DisplayHelpBoxObj
     * (verified for `noHelpSprite = true` in `PC-11e` `TitleHelpBoxDifferentialTest`, and in
     * `IS-2e` `HelpBoxGraphicsDifferentialTest` against `ram_trace_prologue_statscreen` across
     * multi-size interpolation, narrow column, partial-width edges/corners, and `"HELP"` header
     * tab sprite with `noHelpSprite = false`)
     */
    public fun displayHelpBoxObj(x: Int, y: Int, width: Int, height: Int, noHelpSprite: Boolean) {
        // `flag` and `anotherFlag` in the decomp: choose narrow 16 px right column and 8 px fill.
        val hasNarrowRightCol = (width + NARROW_COL_ROUND) and NARROW_COL_BIT
        val hasPartialTileWidth = width and PARTIAL_TILE_MASK
        val clampedWidth = width.coerceIn(MIN_BOX_WIDTH, MAX_BOX_WIDTH)
        val clampedHeight = height.coerceIn(MIN_BOX_HEIGHT, MAX_BOX_HEIGHT)
        val colCount = (clampedWidth + OBJ_COL_WIDTH - 1) / OBJ_COL_WIDTH
        val rowCount = (clampedHeight + OBJ_ROW_HEIGHT - 1) / OBJ_ROW_HEIGHT
        val tileBase = oam2Base

        var useNarrowCol = hasNarrowRightCol
        for (ix in colCount - 1 downTo 0) {
            for (iy in rowCount downTo 0) {
                val offsetY = minOf((iy + 1) * OBJ_ROW_HEIGHT, clampedHeight) - OBJ_ROW_HEIGHT
                var offsetX = (ix + 1) * OBJ_COL_WIDTH
                val tileRef = tileBase + ix * COL_TILE_STRIDE + iy * ROW_TILE_STRIDE
                if (useNarrowCol != 0) {
                    offsetX -= OBJ_COL_WIDTH
                    layers.put(HELP_BOX_LAYER, x + offsetX, y + offsetY, gObject16x16, tileRef)
                } else {
                    if (offsetX > clampedWidth) offsetX = clampedWidth
                    offsetX -= OBJ_COL_WIDTH
                    layers.put(HELP_BOX_LAYER, x + offsetX, y + offsetY, gObject32x16, tileRef)
                }
            }
            useNarrowCol = 0
        }

        useNarrowCol = hasNarrowRightCol
        for (ix in colCount - 1 downTo 0) {
            var offsetX = (ix + 1) * OBJ_COL_WIDTH
            if (useNarrowCol != 0) {
                offsetX -= OBJ_COL_WIDTH
                layers.put(
                    HELP_BOX_LAYER, x + offsetX, y - FRAME_BORDER_PX,
                    gObject16x8, tileBase + TILE_TOP_EDGE,
                )
                layers.put(
                    HELP_BOX_LAYER, x + offsetX, y + clampedHeight,
                    gObject16x8, tileBase + TILE_BOTTOM_EDGE,
                )
                useNarrowCol = 0
            } else {
                if (offsetX > clampedWidth) offsetX = clampedWidth
                offsetX -= OBJ_COL_WIDTH
                layers.put(
                    HELP_BOX_LAYER, x + offsetX, y - FRAME_BORDER_PX,
                    gObject32x8, tileBase + TILE_TOP_EDGE,
                )
                layers.put(
                    HELP_BOX_LAYER, x + offsetX, y + clampedHeight,
                    gObject32x8, tileBase + TILE_BOTTOM_EDGE,
                )
            }
        }

        for (iy in rowCount downTo 0) {
            val offsetY = minOf((iy + 1) * OBJ_ROW_HEIGHT, clampedHeight) - OBJ_ROW_HEIGHT
            layers.put(
                HELP_BOX_LAYER, x - FRAME_BORDER_PX, y + offsetY,
                gObject8x16, tileBase + TILE_LEFT_EDGE,
            )
            layers.put(
                HELP_BOX_LAYER, x + clampedWidth, y + offsetY,
                gObject8x16, tileBase + TILE_RIGHT_EDGE,
            )
            if (hasPartialTileWidth != 0) {
                layers.put(
                    HELP_BOX_LAYER, x + clampedWidth - FRAME_BORDER_PX, y + offsetY,
                    gObject8x16, tileBase + TILE_RIGHT_FILL,
                )
            }
        }

        layers.put(
            HELP_BOX_LAYER, x - FRAME_BORDER_PX, y - FRAME_BORDER_PX,
            gObject8x8, tileBase + TILE_CORNER_TL,
        )
        layers.put(
            HELP_BOX_LAYER, x + clampedWidth, y - FRAME_BORDER_PX,
            gObject8x8, tileBase + TILE_CORNER_TR,
        )
        layers.put(
            HELP_BOX_LAYER, x - FRAME_BORDER_PX, y + clampedHeight,
            gObject8x8, tileBase + TILE_CORNER_BL,
        )
        layers.put(
            HELP_BOX_LAYER, x + clampedWidth, y + clampedHeight,
            gObject8x8, tileBase + TILE_CORNER_BR,
        )
        if (hasPartialTileWidth != 0) {
            layers.put(
                HELP_BOX_LAYER, x + clampedWidth - FRAME_BORDER_PX, y - FRAME_BORDER_PX,
                gObject8x8, tileBase + TILE_TOP_EDGE,
            )
            layers.put(
                HELP_BOX_LAYER, x + clampedWidth - FRAME_BORDER_PX, y + clampedHeight,
                gObject8x8, tileBase + TILE_BOTTOM_EDGE,
            )
        }
        if (!noHelpSprite) {
            // Masks oam2Base with OAM2_CHR_MASK (palette bank 0) for the "HELP" header tab sprite.
            layers.put(
                HELP_BOX_LAYER, x, y - HELP_LABEL_Y_OFFSET,
                gObject32x16, (OAM2_CHR_MASK and tileBase) + TILE_HELP_LABEL,
            )
        }
    }

    /** Addresses, VRAM layout, and drawing constants of [HelpBox]. */
    public companion object {
        /** ROM address of `gObject_8x8` (`include/ctc.h`). */
        public const val G_OBJECT_8X8: Int = 0x08590F44
        /** ROM address of `gObject_16x16` (`include/ctc.h`). */
        public const val G_OBJECT_16X16: Int = 0x08590F4C
        /** ROM address of `gObject_32x16` (`include/ctc.h`). */
        public const val G_OBJECT_32X16: Int = 0x08590F8C
        /** ROM address of `gObject_16x8` (`include/ctc.h`). */
        public const val G_OBJECT_16X8: Int = 0x08590F7C
        /** ROM address of `gObject_32x8` (`include/ctc.h`). */
        public const val G_OBJECT_32X8: Int = 0x08590F9C

        /** ROM address of `gObject_8x16` (`include/ctc.h`). */
        public const val G_OBJECT_8X16: Int = 0x08590F64

        /** ROM address of `Pal_HelpBox` (`include/variables.h`). */
        public const val PAL_HELP_BOX: Int = 0x0859EF40

        /**
         * `OBJCHR_SAVEMENU_SLOTSEL_HELPBOX` (`include/savemenu.h`): OBJ tile index reserved for
         * the save menu's help box.
         */
        public const val OBJCHR_SAVEMENU_SLOTSEL_HELPBOX: Int = 0x200
        /**
         * `OBJPAL_SAVEMENU_SLOTSEL_HELPBOX` (`include/savemenu.h`): OBJ palette bank reserved for
         * the save menu's help box.
         */
        public const val OBJPAL_SAVEMENU_SLOTSEL_HELPBOX: Int = 9

        /** `OBJ_VRAM0` (`include/gba/defines.h`): start of GBA OBJ VRAM. */
        public const val OBJ_VRAM0: Int = 0x06010000
        /** `TILE_SIZE_4BPP` / `CHR_SIZE` (`include/hardware.h`): byte size of one 4bpp tile. */
        public const val TILE_SIZE_4BPP: Int = 32

        /** `item` sentinel `(u16)-2` selecting save-slot info (`GetHelpBoxItemInfoKind`). */
        public const val SAVE_INFO_ITEM: Int = 0xFFFE

        /** `HB_EXTINFO_NONE` (`include/statscreen.h`): plain help box with no header lines. */
        public const val HB_EXTINFO_NONE: Int = 0

        /** `HB_EXTINFO_WEAPON` (`include/statscreen.h`): weapon labels and stats header. */
        public const val HB_EXTINFO_WEAPON: Int = 1

        /** `HB_EXTINFO_STAFF` (`include/statscreen.h`): staff rank and range header. */
        public const val HB_EXTINFO_STAFF: Int = 2

        /** `HB_EXTINFO_SAVEINFO` (`include/statscreen.h`): save-slot header info box kind. */
        public const val HB_EXTINFO_SAVEINFO: Int = 3

        private const val LABEL_CLOSE = 99
        private const val CHFE_L_X = 0x00
        private const val CHFE_L_NL = 0x01
        private const val CHFE_L_PAUSE8 = 0x04
        private const val BYTE_MASK = 0xFF
        private const val U16_MASK = 0xFFFF

        private val DEFAULT_ITEM_INFO_KIND: (Int) -> Int = {
            if (it == SAVE_INFO_ITEM) HB_EXTINFO_SAVEINFO else HB_EXTINFO_NONE
        }
        private val DEFAULT_GET_ITEM_DESC_ID: (Int) -> Int = { 0 }
        private val DEFAULT_STRING_TEXT_LEN: (Int) -> Int = { 0 }

        /** `TEXT_COLOR_4DEF` (`include/fontgrp.h`): default dark-on-cream help box text color. */
        private const val TEXT_COLOR_BOX_DEFAULT = 6
        private const val TEXT_COLOR_SAVE_STAT = 7
        private const val TEXT_COLOR_SAVE_LABEL = 8
        private const val MSG_SAVE_BASE = 0x147
        private const val MSG_SAVE_LV = 0x148
        private const val MSG_SAVE_NO_LEVEL = 0x535
        private const val MSG_SAVE_NO_NODE = 0x538
        private const val SAVE_NODE_X = 26
        private const val SAVE_LV_LABEL_X = 90
        private const val SAVE_NO_LEVEL_X = 108
        private const val SAVE_LEVEL_X = 116
        private const val PROC_TREE_3 = 3
        private const val HELP_BOX_LAYER = 0
        private const val SONG_70 = 0x70
        private const val SONG_71 = 0x71

        private const val VRAM_BASE = 0x06000000
        private const val DEFAULT_VRAM = 0x06013000
        private const val DEFAULT_PAL_ID = 5
        private const val PAL_BANK_MASK = 0xF
        private const val OBJ_PAL_OFFSET = 0x10
        private const val COLORS_PER_PALETTE = 16
        private const val OAM2_VRAM_LSHIFT = 17
        private const val OAM2_VRAM_RSHIFT = 22
        private const val OAM2_PAL_STRIDE = 0x1000
        private const val OAM2_CHR_MASK = 0x3FF

        private const val DISPLAY_WIDTH = 240
        private const val DISPLAY_HEIGHT = 160
        private const val OPEN_ANIM_FRAMES = 12
        private const val CLOSE_ANIM_STEP = 3
        private const val INTRO_DELAY_FRAMES = 6

        private const val TEXT_SPEED_DEFAULT = 0
        private const val TEXT_SPEED_SLOW = 1
        private const val TEXT_SPEED_FAST = 2
        private const val TEXT_SPEED_INSTANT = 3
        private const val INSTANT_CHAR_BUDGET = 0x7F

        private const val WEAPON_PRETEXT_LINES = 2
        private const val STAFF_OR_SAVE_PRETEXT_LINES = 1
        private const val LINE_HEIGHT_PX = 0x10
        private const val TILE_SIZE_PX = 8
        private const val FRAME_BORDER_PX = 8
        private const val FRAME_BORDER_TOTAL_PX = 0x10
        private const val POSITION_X_DIVISOR = 6
        private const val WIDTH_ALIGN_MASK = 0xF0
        private const val WIDTH_ALIGN_ROUND = 15
        private const val WEAPON_MIN_WIDTH = 0x90
        private const val STAFF_MIN_WIDTH = 0x60
        private const val SAVE_INFO_WIDTH = 0x80
        private const val WEAPON_DESC_LEN_THRESHOLD = 8
        private const val EXTINFO_ONE_LINE_HEIGHT = 0x10
        private const val EXTINFO_TWO_LINES_HEIGHT = 0x20

        private const val NARROW_COL_ROUND = 7
        private const val NARROW_COL_BIT = 0x10
        private const val PARTIAL_TILE_MASK = 0xF
        private const val MIN_BOX_WIDTH = 0x20
        private const val MAX_BOX_WIDTH = 0xC0
        private const val MIN_BOX_HEIGHT = 0x10
        private const val MAX_BOX_HEIGHT = 0x30
        private const val OBJ_COL_WIDTH = 0x20
        private const val OBJ_ROW_HEIGHT = 0x10
        private const val COL_TILE_STRIDE = 4
        private const val ROW_TILE_STRIDE = 0x40
        private const val HELP_LABEL_Y_OFFSET = 0xB

        /** Tile offsets in the decompressed `gGfx_HelpTextBox*` sheet relative to [oam2Base]. */
        private const val TILE_RIGHT_FILL = 0x1A
        private const val TILE_TOP_EDGE = 0x1B
        private const val TILE_RIGHT_EDGE = 0x1F
        private const val TILE_BOTTOM_EDGE = 0x3B
        private const val TILE_CORNER_TL = 0x5B
        private const val TILE_CORNER_TR = 0x5C
        private const val TILE_CORNER_BL = 0x5D
        private const val TILE_CORNER_BR = 0x5E
        private const val TILE_LEFT_EDGE = 0x5F
        private const val TILE_HELP_LABEL = 0x7B

        /** `gGfx_HelpTextBox..5`, decompressed to `vram + 0x360, 0x760, 0xB60, 0xF60, 0x1360`. */
        private val GFX_BLOCKS = intArrayOf(
            0x08A0285C, 0x08A02884, 0x08A028AC, 0x08A02914, 0x08A02980,
        )
        private val GFX_OFFSETS = intArrayOf(0x360, 0x760, 0xB60, 0xF60, 0x1360)
    }
}

private const val INIT_BOX_WIDTH = 32
private const val INIT_BOX_HEIGHT = 16

/**
 * Sets the initial box size of a help box proc to 32 by 16 pixels.
 *
 * Transcribed from src/helpbox.c: ResetHelpBoxInitSize (not verified: the shared help box
 * differential tests compare the box size only through the drawn tiles)
 */
internal fun HelpBoxState.resetHelpBoxInitSize() {
    wBoxInit = INIT_BOX_WIDTH
    hBoxInit = INIT_BOX_HEIGHT
}
