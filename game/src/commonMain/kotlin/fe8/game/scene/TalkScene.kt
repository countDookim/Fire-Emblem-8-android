package fe8.game.scene

import fe8.game.RomView
import fe8.game.bm.BattleDeamonFlag
import fe8.game.bm.PlaySt
import fe8.game.text.Fe8Text
import fe8.game.ui.UiHand
import gbafe.core.rng.LcgRng
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.mark
import gbafe.proc.ProcScripts.repeat
import gbafe.proc.ProcScripts.sleep
import gbafe.proc.TemporaryLock
import gbafe.render.BgHardware
import gbafe.render.PaletteFade
import gbafe.render.SpriteLayers
import gbafe.render.SpriteObject
import gbafe.text.MsgStrings
import gbafe.text.Text
import gbafe.text.TextHost
import gbafe.text.TextSystem

/** Functional interface providing an unboxed integer value without heap allocation. */
public fun interface IntSupplier {
    /** Returns an integer. */
    public operator fun invoke(): Int
}

/** Functional interface mapping two unboxed integers to an unboxed integer. */
public fun interface IntBinaryOperator {
    /** Returns the result for [a] and [b]. */
    public operator fun invoke(a: Int, b: Int): Int
}

/** Functional interface mapping an unboxed integer to an unboxed integer. */
public fun interface IntUnaryOperator {
    /** Returns the result for [value]. */
    public operator fun invoke(value: Int): Int
}

/** Functional interface consuming an unboxed integer value without heap allocation. */
public fun interface IntConsumer {
    /** Consumes an integer [value]. */
    public operator fun invoke(value: Int)
}

/**
 * Per-proc state of `gProcScr_TalkChoice` (`struct TalkChoiceProc` in `include/scene.h`:
 * `selectedChoice` +0x2A, `xDisp` +0x2C, `yDisp` +0x2E, `choices` +0x34).
 */
public class TalkChoiceState {
    /** `selectedChoice` (+0x2A): active selection (`1` = first option, `2` = second option). */
    public var selectedChoice: Int = 0

    /** `xDisp` (+0x2C): horizontal pixel origin of choice 1 on screen. */
    public var xDisp: Int = 0

    /** `yDisp` (+0x2E): vertical pixel origin of the choice line on screen. */
    public var yDisp: Int = 0

    /** Whether `gBuySellTalkChoice` (`true`) or `gYesNoTalkChoice` (`false`) is active. */
    public var buySell: Boolean = false
}

/**
 * The talk window of a running game: [Talk], [TalkBubble] and [TalkFace] on the game's own
 * [BgHardware] (BG0 text tilemap, BG1 bubble tilemap, VRAM, palette, LCD registers), proc engine,
 * key status, sprite layers and message table. It is the production counterpart of the test rig
 * the talk ports were verified with; it implements the host interfaces they need.
 *
 * Message strings: [stringFromIndex] decodes a message into the shared [MsgStrings] buffer,
 * which is seen at the fake GBA address [MSG_ADDR]; every other address reads the ROM.
 *
 * Stand-ins until M6-E (no behaviour is invented; each is a no-op or the smallest working
 * substitute):
 *  - `[G]` numbers (`NumberToStringAscii`) and the tactician name are not ported and fail;
 *  - the portrait of the active unit (`GetUnitPortraitId`) and the portrait swap
 *    (`sub_80066E0`) are not ported and fail;
 *  - the face eye states (`sub_80064D4`) are ignored, and the battle animation system
 *    (`gBattleDeamonActive`, until M6-G) is never set.
 */
public class TalkScene(
    private val rom: RomView,
    private val romBytes: ByteArray,
    private val hw: BgHardware,
    private val procs: ProcEngine,
    private val sprites: SpriteLayers,
    private val keys: KeyStatus,
    private val clockFrames: IntSupplier,
    /** Shared decoded message buffers used by dialogue and opening popups. */
    public val messages: MsgStrings,
    private val playSound: IntConsumer,
    private val textSpeed: IntSupplier,
    private val setDialogueSkipEvBit: () -> Unit,
    /** The game's single `gLCGRNValue` (shared with the other LCG users). */
    public val lcg: LcgRng,
    /** `gBattleDeamonActive`: nothing sets it until the battle animations are ported (M6-G). */
    private val battleDeamon: BattleDeamonFlag = BattleDeamonFlag(),
    /** Resolves `GetUnitPortraitId(gActiveUnit)` for `[LoadActive]` (`0xFFFF`) dialogue commands. */
    private val activeUnitPortrait: () -> Int = {
        throw NotImplementedError("not ported: GetUnitPortraitId(gActiveUnit)")
    },
) : TextHost, TalkHost, TalkBubbleHost, TalkFaceHost {
    /** The text system of the talk font (`sTalkFont`'s glyph tables). */
    public val text: TextSystem = TextSystem(romBytes, this, Fe8Text.CONFIG)

    /** The talk window. */
    public val talk: Talk = Talk(text, procs, this)

    /** The bubble and shift procs. */
    public val bubble: TalkBubble = TalkBubble(text, procs, talk, this, this)

    /** The faces. */
    public val face: TalkFace = TalkFace(procs, talk, this, this)

    private val paletteFade = PaletteFade(hw, procs)

    /**
     * The dialogue skip and fast-forward listener (`gProcScr_TalkSkipListener`) wired to this
     * scene's keys, faces, event-skip callback and tilemaps.
     */
    public val skipListener: TalkSkipListener = TalkSkipListener(
        procs,
        talk,
        bubble.shiftClearScript,
        bubble.shiftClearAllScript,
        object : TalkSkipListenerHost {
            override fun newKeys(): Int = keys.newKeys

            override fun setDialogueSkipEvBit() = this@TalkScene.setDialogueSkipEvBit()

            override fun setTalkFaceNoMouthMove(faceSlot: Int) =
                face.setTalkFaceNoMouthMove(faceSlot)

            override fun clearTalkBgTilemaps() {
                hw.fill(hw.mapBuffer(0), 0)
                hw.fill(hw.mapBuffer(1), 0)
                hw.enableBgSyncByMask(3)
            }
        },
    )
    private val temporaryLock = TemporaryLock(procs)

    private val uiHand: UiHand by lazy { UiHand(rom, sprites) }
    private val talkChoiceIdleFn: ProcFunc = ProcFunc { talkChoiceOnIdle(it) }
    private val newTalkChoiceState: () -> TalkChoiceState = { TalkChoiceState() }

    /**
     * Optional `onSwitchIn` callback for choice 1 of `gBuySellTalkChoice` (`TalkChoice_OnBuy`).
     * Unset (`null`) until `bmshop` is wired.
     */
    public var onBuyChoice: (() -> Unit)? = null

    /**
     * Optional `onSwitchIn` callback for choice 2 of `gBuySellTalkChoice` (`TalkChoice_OnSell`).
     * Unset (`null`) until `bmshop` is wired.
     */
    public var onSellChoice: (() -> Unit)? = null

    /**
     * `gProcScr_TalkChoice` (`0x085914B0` in `src/scene.c`): waits 8 frames, then polls input
     * every frame via [talkChoiceOnIdle] until A or B breaks the proc.
     */
    public val talkChoiceScript: ProcScript = ProcScript(
        "gProcScr_TalkChoice",
        listOf(
            sleep(CHOICE_WAIT_FRAMES),
            repeat(talkChoiceIdleFn),
            end(),
        ),
        newState = newTalkChoiceState,
    )

    private val arrowLut: Array<SpriteObject> by lazy {
        Array(ARROW_LUT_SIZE) { rom.objN(rom.u32(ARROW_LUT + 4 * it)) }
    }

    /**
     * `GetStringFromIndex` reduced to what `StartTalkExt` needs: makes message [msg] current in
     * the shared buffer and returns its GBA address ([MSG_ADDR]).
     */
    public fun stringFromIndex(msg: Int): Int {
        messages.getStringFromIndex(msg)
        return MSG_ADDR
    }

    // --- TextHost

    /** The text language: `LANG_ENGLISH` (1), as the US ROM always runs. */
    override fun language(): Int = 1

    /**
     * Loads the system text palette (`Pal_Text`), or the talk palette (`Pal_Text + 0x10` colours,
     * so 0x20 bytes on) when [talk], into BG palette bank [palid], with colour 0 transparent.
     */
    override fun applyTextPalette(talk: Boolean, palid: Int) {
        applyPalette(PAL_TEXT + if (talk) 0x20 else 0, palid)
        hw.palette[palid * 16] = 0
    }

    /** Reads the little-endian 32-bit word at VRAM address [addr] (`0x06000000..`). */
    override fun readVram32(addr: Int): Int {
        val offset = addr - VRAM_BASE
        val vramBytes = hw.vram
        return (vramBytes[offset].toInt() and 0xFF) or
            ((vramBytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((vramBytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((vramBytes[offset + 3].toInt() and 0xFF) shl 24)
    }

    /** Writes the 32-bit [value] little-endian at VRAM address [addr]. */
    override fun writeVram32(addr: Int, value: Int) {
        val offset = addr - VRAM_BASE
        for (k in 0..3) hw.vram[offset + k] = (value shr (8 * k)).toByte()
    }

    /** Zeroes [byteCount] bytes of VRAM from address [dest]. */
    override fun clearVram(dest: Int, byteCount: Int) {
        hw.vram.fill(0, dest - VRAM_BASE, dest - VRAM_BASE + byteCount)
    }

    // --- TalkHost

    override fun backgroundTileDataOffset(bg: Int): Int = hw.tileDataOffset(bg)

    override fun decompressToVram(src: Int, dest: Int) {
        rom.decompressInto(src, hw.vram, dest - VRAM_BASE)
    }

    override fun applyPalette(src: Int, palId: Int) {
        rom.pal(src, 16).copyInto(hw.palette, palId * 16)
        hw.enablePaletteSync()
    }

    /**
     * Transcribed from src/bm.c: LoadObjUIGfx (not verified: no trace dump holds the OBJ UI tiles
     * of a talk).
     */
    override fun loadObjUiGfx() {
        val buf = ByteArray(MISC_UI_ROWS * MISC_UI_WIDTH_TILES * CHR_SIZE)
        rom.decompressInto(GFX_MISC_UI, buf, 0)
        val line = MISC_UI_WIDTH_TILES * CHR_SIZE
        for (row in 0 until MISC_UI_ROWS) {
            buf.copyInto(hw.vram, OBJ_VRAM + row * CHR_SIZE * 0x20, row * line, (row + 1) * line)
        }
        applyPalette(PAL_MISC_UI, 0x10)
        applyPalette(PAL_MISC_UI + 0x20, 0x11)
    }

    override fun setBgPosition(bg: Int, x: Int, y: Int) {
        hw.lcd.setBgPosition(bg, x, y)
    }

    override fun startTalkSkipListener() {
        skipListener.start()
    }

    override fun bg0Tilemap(): ShortArray = hw.mapBuffer(0)

    override fun stringArray(addr: Int): ByteArray =
        if (addr - MSG_ADDR in 0 until messages.buffer.size) messages.buffer else romBytes

    override fun stringOffset(addr: Int): Int =
        if (addr - MSG_ADDR in 0 until messages.buffer.size) addr - MSG_ADDR else addr - ROM_BASE

    /**
     * The pixel width the bubble needs for the text at [str]: the widest line, at least 24. The
     * walk stops at the end of the message (`0x00`, or `[CloseSpeechSlow]` `0x15`); at
     * `[ClearFace]` (`0x11`) of the speaking face; at a print-speed code (`0x12..0x14`) when no
     * bubble is open ([isBubbleOpen] false); and at a printable character once the active face is
     * not the speaker's while a bubble is open (a new speaker needs a new bubble). `[A]` counts 12
     * pixels, a `[TAB]` 6, and each of `[Yes]`, `[No]`, `[BuySell]` and `[ShopContinue]` 0x80
     * pixels, the width reserved for the choice.
     *
     * Transcribed from src/scene.c: GetStrTalkLen (not verified: in production; the same code
     * drives the traced talk through the test rig). Without the nested-string codes (`[G]`,
     * `[Tact]`, `0x80 0x06`), which [stringArray] cannot resolve; they fail. For an `0x80 xx` code
     * the C does not list, the C leaves its cursor on `xx` and reads it as a character; this
     * port skips it.
     */
    override fun getStrTalkLen(str: Int, isBubbleOpen: Boolean): Int {
        val talkState = talk.state
        val messageBytes = stringArray(str)
        var cursor = stringOffset(str)
        var bubbleOpen = isBubbleOpen
        val initialSpeaker = talkState.speakingFaceSlot
        var activeFace = talkState.activeFaceSlot
        var currentLineWidth = 0
        var maxLineWidth = 24
        var currentSpeaker = initialSpeaker
        val charWidth = IntArray(1)
        while (true) {
            val charByte = messageBytes[cursor].toInt() and 0xFF
            when (charByte) {
                0x00, 0x15 -> return maxOf(maxLineWidth, currentLineWidth)
                0x01, 0x02 -> {
                    maxLineWidth = maxOf(maxLineWidth, currentLineWidth)
                    currentLineWidth = 0
                    cursor++
                }
                0x04, 0x05, 0x06, 0x07, 0x16, 0x17, 0x1C, 0x1D -> cursor++
                0x03 -> {
                    currentLineWidth += 12
                    cursor++
                }
                in 0x08..0x0F -> {
                    activeFace = charByte - 8
                    cursor++
                }
                0x10 -> {
                    while (true) {
                        val subCode = messageBytes[cursor].toInt() and 0xFF
                        if (subCode in 0x08..0x0F) {
                            activeFace = subCode - 8
                            cursor++
                        } else if (subCode == 0x10) {
                            cursor += 3
                        } else {
                            break
                        }
                    }
                }
                0x11 -> {
                    if (activeFace == currentSpeaker) {
                        return maxOf(maxLineWidth, currentLineWidth)
                    }
                    cursor++
                }
                0x12, 0x13, 0x14 -> {
                    if (!bubbleOpen) return maxOf(maxLineWidth, currentLineWidth)
                    cursor++
                }
                0x18, 0x19, 0x1A, 0x1B -> {
                    currentLineWidth += 0x80
                    cursor++
                }
                0x80 -> {
                    cursor++
                    val subCode = messageBytes[cursor].toInt() and 0xFF
                    if (subCode in 0x0A..0x11) {
                        activeFace = subCode - 0x0A
                        cursor++
                    } else if (subCode == 0x05 || subCode == 0x06 || subCode == 0x20) {
                        throw NotImplementedError("not ported: nested string in GetStrTalkLen")
                    } else {
                        cursor++
                    }
                }
                else -> {
                    if (charByte == 0x81 && (messageBytes[cursor + 1].toInt() and 0xFF) == 0x40) {
                        cursor += 2
                        currentLineWidth += 6
                    } else {
                        if (activeFace != currentSpeaker && activeFace != 0xFF) {
                            if (!bubbleOpen) {
                                bubbleOpen = true
                                currentSpeaker = activeFace
                            } else {
                                return maxOf(maxLineWidth, currentLineWidth)
                            }
                        }
                        cursor = text.getCharTextLen(messageBytes, cursor, charWidth)
                        currentLineWidth += charWidth[0]
                    }
                }
            }
        }
    }

    override fun clearTalkBubble() {
        bubble.clearTalkBubble()
    }

    /**
     * Resets the dialogue screen: speech bubble, text lines, face procs, face slots and face
     * references.
     *
     * Ported from src/eventscr2.c: ResetDialogueScreen
     */
    public fun resetDialogueScreen() {
        clearTalkBubble()
        procs.endEach(face.faceScript)
        face.resetFaces()
        talk.clearTalkFaceRefs()
    }

    override fun startTalkOpen(faceSlot: Int, parent: Proc) {
        bubble.startTalkOpen(faceSlot, parent)
    }

    override fun setTalkFaceLayer(faceSlot: Int, flag: Int) {
        face.setTalkFaceLayer(faceSlot, flag)
    }

    override fun startTalkShiftClear(parent: Proc) {
        bubble.startTalkShiftClear(parent)
    }

    /**
     * Schedules background sync for mask [bg] unless `TALK_FLAG_SPRITE` is active.
     *
     * Partially ported from src/scene.c: TalkBgSync (verified: `ram_trace_prologue_suspend`
     * `f1414` and `f1679` — `TalkBgSync(1)` sets `sModifiedBGs` bit 0 when `TALK_FLAG_SPRITE`
     * is clear; not verified: `TALK_FLAG_SPRITE != 0` skipping sync stays unexercised because
     * `TalkState.config` stays 0 in the trace).
     */
    override fun talkBgSync(bg: Int) {
        if (talk.checkTalkFlag(TalkFlags.SPRITE) == 0) hw.enableBgSyncByMask(bg)
    }

    override fun setTalkFaceMouthMove(faceSlot: Int) {
        face.setTalkFaceMouthMove(faceSlot)
    }

    override fun isTalkFaceMoving(): Boolean = face.isTalkFaceMoving()

    override fun setTalkFaceNoMouthMove(faceSlot: Int) {
        face.setTalkFaceNoMouthMove(faceSlot)
    }

    override fun talkLoadFace(proc: Proc) {
        face.talkLoadFace(proc)
    }

    /**
     * Fades the face palette to black over 12 frames and ends the face 8 frames later
     * (`EndFaceIn8Frames`), so the removal can end the fade before the palette reaches black. The
     * palette bank is `0x16 + slot`, i.e. `gDefaultFaceConfig` (bank 6 + slot, plus 0x10 for
     * OBJ); a different face layout from `SetupFaceGfxData` is not followed.
     *
     * Ported from src/face.c: StartFaceFadeOut.
     */
    override fun startFaceFadeOut(face: Int) {
        val slot = face - TalkFace.FACE_HANDLE
        val target = this.face.gFaces[slot] ?: return
        paletteFade.startPalFadeToBlack(0x16 + slot, 12, target)
        this.face.endFaceIn8Frames(target)
    }

    /** `StartTemporaryLock(proc, frames)` (`src/bmlib.c`): blocks [proc] for [frames] frames. */
    override fun startTemporaryLock(proc: Proc, frames: Int) {
        temporaryLock.start(proc, frames)
    }

    override fun moveTalkFace(from: Int, to: Int) {
        face.moveTalkFace(from, to)
    }

    override fun setFaceBlinkControl(face: Int, mode: Int) {
        this.face.faceOf(face)?.let { this.face.setFaceBlinkControl(it, mode) }
    }

    /** Stand-in (M6-E): `sub_80064D4`, the face eye state, is not ported; the call is ignored. */
    override fun setFaceEyes(face: Int, mode: Int) {}

    /**
     * Draws the two choice labels (`gYesNoTalkChoice` at `0x08591490` or `gBuySellTalkChoice` at
     * `0x085914A0`) onto [text] and tilemap [tm] at [offset], requests a BG0 sync via
     * [talkBgSync], starts [talkChoiceScript] (`gProcScr_TalkChoice`) blocking [parent], computes
     * `(xDisp, yDisp)` relative to BG0 scroll, and invokes the default choice's `onSwitchIn` hook
     * if set.
     *
     * Partially ported from src/scene.c: StartTalkChoice (verified: `ram_trace_prologue_suspend`
     * `f1414` and `f1679` — `gYesNoTalkChoice` (`0x0843`, `0x0844`), `sTalkText[1].x`
     * `0 -> 67`, `gBG0TilemapBuffer` row 6..7, `TalkBgSync(1)`, `gProcScr_TalkChoice` blocking
     * `gProcScr_Talk` with `selectedChoice = 1`, `xDisp = 48`, `yDisp = 48`; not verified:
     * `buySell = true` (`gBuySellTalkChoice`), `defaultChoice != 1`, non-zero BG0 scroll, and
     * `onSwitchIn != null` remain unexercised in the trace).
     */
    override fun startTalkChoice(
        buySell: Boolean,
        text: Text,
        tm: ShortArray,
        offset: Int,
        defaultChoice: Int,
        color: Int,
        parent: Proc,
    ) {
        val tableAddr = if (buySell) G_BUY_SELL_TALK_CHOICE else G_YES_NO_TALK_CHOICE
        val x = this.text.getCursor(text) + CHOICE_TEXT_OFFSET_X
        this.text.textInsertDrawString(
            text,
            x,
            color,
            messages.getStringFromIndex(rom.u16(tableAddr)),
        )
        this.text.textInsertDrawString(
            text,
            x + CHOICE_STEP_X,
            color,
            messages.getStringFromIndex(rom.u16(tableAddr + CHOICE_ENTRY_SIZE)),
        )
        this.text.putText(text, tm, offset)
        talkBgSync(1)

        val proc = procs.startBlocking(talkChoiceScript, parent) ?: return
        val state = proc.state as TalkChoiceState
        state.selectedChoice = defaultChoice
        state.xDisp = ((offset and 0x1F) * 8 - hw.lcd.bgHofs[0]) + x
        state.yDisp = (offset / 0x20) * 8 - hw.lcd.bgVofs[0]
        state.buySell = buySell
        invokeSwitchIn(buySell, defaultChoice)
    }

    /**
     * Per-frame handler of `gProcScr_TalkChoice`: cancels on B (`0`, SFX `0x6B`), confirms on A
     * (`selectedChoice`, SFX `0x6A`), switches selection on LEFT/RIGHT (SFX `0x67`, invoking
     * `onSwitchIn` if set), and draws the pointing hand via [UiHand.displayUiHand] with zero
     * per-frame allocations.
     *
     * Partially ported from src/scene.c: TalkChoice_OnIdle (verified: `ram_trace_prologue_suspend`
     * `f1422..1465` cancel and `f1687..1730` confirm — `DPAD_RIGHT`, `DPAD_LEFT`, `B_BUTTON`,
     * `A_BUTTON`, `sTalkChoiceResult`, choice SFX, and `UiHand` OAM coordinates; not verified:
     * `onSwitchIn != null` stays unexercised on `gYesNoTalkChoice`).
     */
    public fun talkChoiceOnIdle(proc: Proc) {
        val state = proc.state as TalkChoiceState
        val keys = newKeys()
        if (keys and KEY_B != 0) {
            playSoundEffect(SONG_SE_SYS_WINDOW_CANSEL1)
            talk.setTalkChoiceResult(0)
            procs.breakProc(proc)
            return
        } else if (keys and KEY_A != 0) {
            playSoundEffect(SONG_SE_SYS_WINDOW_SELECT1)
            talk.setTalkChoiceResult(state.selectedChoice)
            procs.breakProc(proc)
            return
        }

        if (keys and KEY_DPAD_LEFT != 0 && state.selectedChoice == 2) {
            playSoundEffect(SONG_SE_SYS_CURSOR_LR1)
            state.selectedChoice = 1
            invokeSwitchIn(state.buySell, 1)
        }

        if (keys and KEY_DPAD_RIGHT != 0 && state.selectedChoice == 1) {
            playSoundEffect(SONG_SE_SYS_CURSOR_LR1)
            state.selectedChoice = 2
            invokeSwitchIn(state.buySell, 2)
        }

        uiHand.displayUiHand(
            state.xDisp + (state.selectedChoice - 1) * CHOICE_STEP_X - HAND_OFFSET_X,
            state.yDisp,
            gameClock(),
        )
    }

    private fun invokeSwitchIn(buySell: Boolean, choice: Int) {
        if (!buySell) return
        when (choice) {
            1 -> onBuyChoice?.invoke()
            2 -> onSellChoice?.invoke()
        }
    }

    override fun startTalkShiftClearAll(parent: Proc) {
        bubble.startTalkShiftClearAll(parent)
    }

    override fun setPaletteColor(bank: Int, index: Int, color: Int) {
        hw.palette[bank * 16 + index] = color.toShort()
        hw.enablePaletteSync()
    }

    override fun talkFlushAllLine() {
        bubble.talkFlushAllLine()
    }

    override fun endTalkSkipListener() {
        skipListener.end()
    }

    override fun endTalkShiftClearAll() {
        bubble.endTalkShiftClearAll()
    }

    override fun numberToStringAscii(number: Int, buf: ByteArray) {
        throw NotImplementedError("not ported: NumberToStringAscii")
    }

    override fun tacticianName(): Int {
        throw NotImplementedError("not ported: GetTacticianName")
    }

    /** `GetTextDisplaySpeed`: the frames per character of `gPlaySt.config.textSpeed`. */
    override fun textDisplaySpeed(): Int = PlaySt.textDisplaySpeed(textSpeed())

    override fun gameClock(): Int = clockFrames()

    override fun newKeys(): Int = keys.newKeys

    override fun playSoundEffect(song: Int) {
        playSound(song)
    }

    override fun putSprite(layer: Int, x: Int, y: Int, lutIndex: Int, oam2: Int) {
        sprites.put(layer, x, y, arrowLut[lutIndex], oam2)
    }

    // --- TalkBubbleHost

    override fun bg1Tilemap(): ShortArray = hw.mapBuffer(1)

    override fun isBattleDeamonActive(): Boolean = battleDeamon.isBattleDeamonActive()

    /**
     * Transcribed from src/scene.c: TalkToggleInvertedPalette (not verified: no @VerifiesPort test
     * names it).
     */
    override fun toggleInvertedPalette(flag: Int) {
        if (flag != 0) {
            applyPalette(PAL_TALK_BUBBLE_INVERTED, 3)
            applyPalette(PAL_TEXT_INVERTED, 2)
        } else {
            applyPalette(Talk.PAL_TALK_BUBBLE, 3)
            applyPalette(PAL_TEXT, 2)
        }
    }

    /**
     * Transcribed from src/scene.c: InitTalkTextWin (not verified: no @VerifiesPort test names it).
     */
    override fun initTalkTextWin(x: Int, y: Int, width: Int, height: Int) {
        val lcd = hw.lcd
        lcd.setWinEnable(1, 0, 0)
        lcd.setWin0Box((x + 1) * 8, (y + 1) * 8, (x + width - 1) * 8, (y + height - 1) * 8)
        lcd.setWin0Layers(1, 1, 1, 1, 1)
        lcd.setWOutLayers(0, 1, 1, 1, 1)
    }

    /** The window-off end of `ClearTalkBubble`. */
    override fun disableTalkWindows() {
        hw.lcd.setWinEnable(0, 0, 0)
    }

    /**
     * Transcribed from src/scene.c: TalkOpen_InitBlend, without TALK_FLAG_8 (not verified: no
     * @VerifiesPort test names it).
     */
    override fun initTalkBlend() {
        val lcd = hw.lcd
        lcd.setBlendTargetA(0, 1, 0, 0, 0)
        lcd.setBlendTargetB(0, 0, 1, 1, 1)
        lcd.setBlendBackdropB(1)
        lcd.setWincntBit(WIN0_ENABLE_BLEND, true)
        lcd.setWincntBit(WOUT_ENABLE_BLEND, true)
        setBlendAlpha(0, 16)
    }

    override fun setBlendAlpha(a: Int, b: Int) {
        hw.lcd.setBlendConfig(1, a, b, 0)
    }

    override fun spriteTextClear(text: Text) {
        this.text.spriteTextClear(text)
    }

    // --- TalkFaceHost

    /** The sprite compositions of the faces, in the order of [FACE_SPRITE_ADDRESSES]. */
    private val faceSprites: Array<SpriteObject> by lazy {
        Array(FACE_SPRITE_ADDRESSES.size) { rom.objN(FACE_SPRITE_ADDRESSES[it]) }
    }

    override fun faceSprite(address: Int): SpriteObject =
        faceSprites[FACE_SPRITE_ADDRESSES.indexOf(address)]

    override fun putFaceSprite(
        layer: Int,
        xOam1: Int,
        yOam0: Int,
        sprite: SpriteObject,
        oam2: Int,
    ) {
        sprites.putExt(layer, xOam1, yOam0, sprite, oam2)
    }


    override fun portraitImage(fid: Int): Int = rom.u32(PortraitData.of(fid))

    override fun portraitPalette(fid: Int): Int = rom.u32(PortraitData.of(fid) + 8)

    override fun portraitByte(fid: Int, offset: Int): Int =
        rom.u8(PortraitData.of(fid) + offset)

    // `Register2dChrMove` queues a copy that the GBA does at VBlank. The portrait mouth frames
    // live in ROM; the source and destination of each queued row are kept until `flushTileMoves`,
    // in registration order.
    private val mouthMoveSources = IntArray(32)
    private val mouthMoveDestinations = IntArray(32)
    private val mouthMoveSizes = IntArray(32)
    private var mouthMoveCount = 0

    override fun portraitMouthImage(fid: Int): Int = rom.u32(PortraitData.of(fid) + 0x0C)

    override fun registerDataMove(src: Int, dst: Int, size: Int) {
        check(mouthMoveCount < mouthMoveSources.size) { "mouth tile transfer queue overflow" }
        mouthMoveSources[mouthMoveCount] = src
        mouthMoveDestinations[mouthMoveCount] = dst - VRAM_BASE
        mouthMoveSizes[mouthMoveCount] = size
        mouthMoveCount++
    }

    /** Applies the queued mouth tile rows (what `Register2dChrMove` does at VBlank), in order. */
    public fun flushTileMoves() {
        for (i in 0 until mouthMoveCount) {
            val src = mouthMoveSources[i]
            val dst = mouthMoveDestinations[i]
            for (byte in 0 until mouthMoveSizes[i]) {
                hw.vram[dst + byte] = rom.u8(src + byte).toByte()
            }
        }
        mouthMoveCount = 0
    }

    override fun advanceLcg(): Int = lcg.advance()

    override fun activeUnitPortraitId(): Int = activeUnitPortrait()

    /**
     * Blacks out the face's palette bank (`0x16 + slot`, see [startFaceFadeOut]) and fades the
     * portrait palette in over 12 frames.
     *
     * Ported from src/face.c: StartFaceFadeIn.
     */
    override fun startFaceFadeIn(face: Proc) {
        val state = face.state as FaceState
        val bank = 0x16 + state.faceSlot
        hw.palette.fill(0, bank * 16, bank * 16 + 16)
        paletteFade.start(rom.pal(portraitPalette(state.faceId), 16), bank, 12, face)
    }

    override fun changeFacePortrait(face: Proc, faceId: Int) {
        throw NotImplementedError("not ported: sub_80066E0")
    }

    /** Addresses and constants of the talk scene. */
    public companion object {
        /**
     * The GBA address the shared message buffer is seen at (`sMsgString.buffer1`, in EWRAM):
     * the address string cursors into the current message hold.
     */
        public const val MSG_ADDR: Int = 0x0202A6AC

        /**
         * ROM addresses of the face compositions in `FaceRefreshSprite`'s order
         * (`gSprite_Face64x96`, its flipped copy, `96x96`, `96x96_Flipped`, `80x72`,
         * `80x72_Flipped`, `96x72`, `96x72_Flipped`), then `gObject_16x16` and `gObject_32x16`.
         */
        private val FACE_SPRITE_ADDRESSES = intArrayOf(
            0x0859100C, 0x08591026, 0x08591040, 0x08591066,
            0x0859108C, 0x085910BE, 0x085910F0, 0x08591122, 0x08590F4C, 0x08590F8C,
        )

        /** Start of the cartridge ROM in the GBA address space. */
        private const val ROM_BASE = 0x08000000

        /** Start of VRAM in the GBA address space. */
        private const val VRAM_BASE = 0x06000000

        /** Offset of the OBJ tile data in VRAM (`0x06010000`). */
        private const val OBJ_VRAM = 0x10000

        /** Bytes of one 8x8 4bpp tile. */
        private const val CHR_SIZE = 0x20

        /** `PROC_TREE_3`: the proc tree the talk's helper procs run on. */
        private const val TREE_3 = 3

        /** `gPressKeyArrowSpriteLut`: 16 pointers to the press-key arrow compositions. */
        private const val ARROW_LUT = 0x08591430

        /** Entries of `gPressKeyArrowSpriteLut`. */
        private const val ARROW_LUT_SIZE = 16

        /** `Pal_Text`: the system text palette (the talk palette follows at +0x20). */
        private const val PAL_TEXT = 0x0859EF00

        /** `Pal_Text_Inverted`: the text palette of `[ToggleColorInvert]`. */
        private const val PAL_TEXT_INVERTED = 0x0859EFE0

        /** `Pal_TalkBubble_Inverted`: the bubble palette of `[ToggleColorInvert]`. */
        private const val PAL_TALK_BUBBLE_INVERTED = 0x0859F000

        /** `gGfx_MiscUiGraphics`: LZ77 OBJ UI tiles (`LoadObjUIGfx`). */
        private const val GFX_MISC_UI = 0x0859E8E0

        /** `gPal_MiscUiGraphics`: two palettes, OBJ banks 0 and 1. */
        private const val PAL_MISC_UI = 0x0859ED70

        /** Tile rows of `gGfx_MiscUiGraphics` (`Copy2dChr` height 4). */
        private const val MISC_UI_ROWS = 4

        /** Tiles per row of `gGfx_MiscUiGraphics` (`Copy2dChr` width 0x12). */
        private const val MISC_UI_WIDTH_TILES = 0x12

        /** Bit of `WININ` (window 0 byte): colour special effect (blend) enable in window 0. */
        private const val WIN0_ENABLE_BLEND = 5

        /** Bit of `WINOUT` (outside windows): colour special effect enable. */
        private const val WOUT_ENABLE_BLEND = 21

        /** `gYesNoTalkChoice` (`0x08591490`): two 8-byte `ChoiceEntryInfo` entries. */
        private const val G_YES_NO_TALK_CHOICE = 0x08591490

        /** `gBuySellTalkChoice` (`0x085914A0`): two 8-byte `ChoiceEntryInfo` entries. */
        private const val G_BUY_SELL_TALK_CHOICE = 0x085914A0

        /** `sizeof(struct ChoiceEntryInfo)` in ROM (`u16 msgid` + pad + `onSwitchIn` ptr). */
        private const val CHOICE_ENTRY_SIZE = 8

        /** `PROC_SLEEP(8)` frames before `TalkChoice_OnIdle` begins polling input. */
        private const val CHOICE_WAIT_FRAMES = 8

        /** Pen offset added after `Text_GetCursor(text)` for choice 1, and stride to choice 2. */
        private const val CHOICE_TEXT_OFFSET_X = 16
        private const val CHOICE_STEP_X = 40
        private const val HAND_OFFSET_X = 4

        /** GBA key bitmasks (`include/hardware.h`). */
        private const val KEY_A = 0x0001
        private const val KEY_B = 0x0002
        private const val KEY_DPAD_RIGHT = 0x0010
        private const val KEY_DPAD_LEFT = 0x0020

        /** Choice SFX IDs (`include/constants/songs.h`). */
        private const val SONG_SE_SYS_CURSOR_LR1 = 0x67
        private const val SONG_SE_SYS_WINDOW_SELECT1 = 0x6A
        private const val SONG_SE_SYS_WINDOW_CANSEL1 = 0x6B
    }
}
