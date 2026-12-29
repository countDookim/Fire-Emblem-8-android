package fe8.game.prep

/**
 * Single command entry in `ProcPrepMenu`, mirroring `struct ProcPrepMenuItem`
 * (`src/prep_menuproc.c`).
 */
public class PrepMenuItem(
    /** Stable command ID (`PREP_MAINMENU_*`). */
    public var index: Int = 0,
    /** Action executed on `A` press (`cmd->effect`). */
    public var effect: (() -> Unit)? = null,
    /** Text color index (`cmd->color`). */
    public var color: Int = 0,
    /** Label message ID (`cmd->msg`). */
    public var msg: Int = 0,
    /** R-button help box message ID (`cmd->msg_rtext`). */
    public var msgRText: Int = 0,
)

/**
 * Host callbacks used by [PrepMenuProc] to stay decoupled from raw hardware/sound/UI globals.
 */
public interface PrepMenuHooks {
    /** Resets the UI hand cursor proc (`ResetSysHandCursor`). */
    public fun resetSysHandCursor() {}
    /** Displays the text shadow under the UI hand cursor (`DisplaySysHandCursorTextShadow`). */
    public fun displaySysHandCursorTextShadow(tileOffset: Int, pal: Int) {}
    /** Positions and draws the UI hand cursor (`ShowSysHandCursor`). */
    public fun showSysHandCursor(x: Int, y: Int, len: Int, shadowOam: Int) {}
    /** Opens an R-button help box (`StartHelpBox`). */
    public fun startHelpBox(x: Int, y: Int, msgId: Int) {}
    /** Closes the active help box (`CloseHelpBox`). */
    public fun closeHelpBox() {}
    /** Plays a sound effect by song ID (`PlaySoundEffect`). */
    public fun playSoundEffect(songId: Int) {}
    /** Draws the menu frame box (`DrawUiFrame2`). */
    public fun drawUiFrame2(x: Int, y: Int, width: Int, height: Int, style: Int) {}
    /** Draws a menu item text label (`PutDrawText`). */
    public fun putMenuItemText(x: Int, y: Int, color: Int, msgId: Int) {}
    /** Schedules BG tilemap sync bits (`BG_EnableSyncByMask`). */
    public fun enableBgSync(mask: Int) {}
}

/**
 * Generic Preparations menu proc logic mirroring `src/prep_menuproc.c`.
 */
public class PrepMenuProc(
    private val hooks: PrepMenuHooks = DefaultHooks,
) {
    /** Menu command slots (`proc->cmds[8]`). */
    public val cmds: Array<PrepMenuItem?> = arrayOfNulls(MAX_CMDS)

    /** Currently highlighted command slot index (`proc->cur_index`). */
    public var curIndex: Int = 0

    /** Number of registered menu items (`proc->max_index`). */
    public var maxIndex: Int = 0

    /** Tile X origin of the menu frame (`proc->xPos`). */
    public var xPos: Int = 0

    /** Tile Y origin of the menu frame (`proc->yPos`). */
    public var yPos: Int = 0

    /** Whether the R-button help box is currently open (`proc->do_help`). */
    public var doHelp: Boolean = false

    /** Whether the menu proc is currently active. */
    public var isActive: Boolean = false

    /** Whether the proc jumped to label 0 (paused/closing) via `Proc_Goto(proc, 0)`. */
    public var paused: Boolean = false

    /** Optional `B` button callback (`proc->on_PressB`). */
    public var onPressB: (() -> Boolean)? = null

    /** Optional `START` button callback (`proc->on_PressStart`). */
    public var onPressStart: (() -> Boolean)? = null

    /** Optional end callback (`proc->on_End`). */
    public var onEnd: (() -> Unit)? = null

    /** Last computed hand cursor X coordinate in pixels. */
    public var handX: Int = 0

    /** Last computed hand cursor Y coordinate in pixels. */
    public var handY: Int = 0

    /**
     * Ported from `src/prep_menuproc.c: StartPrepScreenMenu`.
     *
     * Ends any existing menu instance and starts a fresh one via [prepMenuOnInit].
     */
    public fun startPrepScreenMenu() {
        if (isActive) {
            prepMenuOnEnd()
        }
        isActive = true
        paused = false
        prepMenuOnInit()
    }

    /**
     * Ported from `src/prep_menuproc.c: PrepMenu_OnInit`.
     *
     * Clears all command slots, resets indices and callbacks, and initializes the UI hand cursor.
     */
    public fun prepMenuOnInit() {
        for (i in 0 until MAX_CMDS) {
            cmds[i] = null
        }
        curIndex = 0
        maxIndex = 0
        hooks.resetSysHandCursor()
        hooks.displaySysHandCursorTextShadow(HAND_SHADOW_TILE, 1)
        onPressB = null
        onPressStart = null
        onEnd = null
        doHelp = false
    }

    /**
     * Partially ported from `src/prep_menuproc.c: SetPrepScreenMenuItem`
     * (unexercised: update-existing-index branch).
     *
     * Updates an existing item matching [index], or appends a new item if none matches.
     */
    public fun setPrepScreenMenuItem(
        index: Int,
        effect: (() -> Unit)?,
        color: Int,
        msg: Int,
        msgRText: Int,
    ) {
        if (!isActive) return
        for (i in 0 until MAX_CMDS) {
            val existing = cmds[i] ?: continue
            if (existing.index == index) {
                existing.effect = effect
                existing.color = color
                existing.msg = msg
                existing.msgRText = msgRText
                return
            }
        }
        val slot = maxIndex
        if (slot >= MAX_CMDS) return
        cmds[slot] = PrepMenuItem(index, effect, color, msg, msgRText)
        maxIndex++
    }

    /**
     * Ported from `src/prep_menuproc.c: SetPrepScreenMenuSelectedItem`.
     *
     * Moves [curIndex] to the slot whose item [PrepMenuItem.index] equals [index].
     */
    public fun setPrepScreenMenuSelectedItem(index: Int) {
        if (!isActive) return
        var cur = 0
        for (i in 0 until MAX_CMDS) {
            val item = cmds[i] ?: continue
            if (item.index == index) {
                curIndex = cur
                return
            }
            cur++
        }
    }

    /**
     * Transcribed from `src/prep_menuproc.c: DrawPrepScreenMenuFrameAt`
     * (not verified: only called by `PrepMapMenu` in `src/prep_sallycursor.c`,
     * not in `ram_trace_prep_main_menu`).
     *
     * Stores `(x, y)`, draws the UI frame, writes item labels when `maxIndex > 1`, and enables
     * BG0/BG1 sync.
     */
    public fun drawPrepScreenMenuFrameAt(x: Int, y: Int) {
        if (!isActive) return
        xPos = x
        yPos = y
        hooks.drawUiFrame2(x, y, FRAME_WIDTH, maxIndex * 2 + 2, 0)
        if (maxIndex > 1) {
            for (i in 0 until maxIndex) {
                val cmd = cmds[i] ?: continue
                hooks.putMenuItemText(x + 2, y + 2 * i + 1, cmd.color and 1, cmd.msg)
            }
        }
        hooks.enableBgSync(BG0_SYNC_BIT or BG1_SYNC_BIT)
    }

    /**
     * Ported from `src/prep_menuproc.c: SetPrepScreenMenuPosition`.
     *
     * Updates `(x, y)`, redraws item labels when `maxIndex > 1`, and enables BG0 sync.
     */
    public fun setPrepScreenMenuPosition(x: Int, y: Int) {
        if (!isActive) return
        xPos = x
        yPos = y
        if (maxIndex > 1) {
            for (i in 0 until maxIndex) {
                val cmd = cmds[i] ?: continue
                hooks.putMenuItemText(x + 2, y + 2 * i + 1, cmd.color and 1, cmd.msg)
            }
        }
        hooks.enableBgSync(BG0_SYNC_BIT)
    }

    /**
     * Partially ported from `src/prep_menuproc.c: PrepMenu_CtrlLoop`
     * (unexercised: `R_BUTTON`/`do_help`, `B_BUTTON`, `DPAD_UP`, and disabled/error SFX arms).
     *
     * Processes one frame of help-box, `A`/`B`/`START`, and `DPAD_UP`/`DPAD_DOWN` input.
     */
    public fun prepMenuCtrlLoop(newKeys: Int, repeatedKeys: Int) {
        val prevIndex = curIndex
        val hx = (xPos + 1) * 8 + 4
        val hy = (yPos + 1) * 8 + curIndex * 16
        handX = hx
        handY = hy
        hooks.showSysHandCursor(hx, hy, 6, HAND_OAM_BASE)

        val cmd = cmds[curIndex] ?: return

        if (doHelp) {
            if (((R_BUTTON or B_BUTTON) and newKeys) != 0) {
                hooks.closeHelpBox()
                doHelp = false
                return
            }
        } else {
            if ((R_BUTTON and newKeys) != 0) {
                if (cmd.msgRText != 0) {
                    hooks.startHelpBox(hx, hy, cmd.msgRText)
                    doHelp = true
                }
                return
            }

            if ((A_BUTTON and newKeys) != 0) {
                val effect = cmd.effect
                if ((cmd.color and 1) != 0 || effect == null) {
                    hooks.playSoundEffect(SONG_ERROR)
                } else {
                    paused = true
                    effect()
                    hooks.playSoundEffect(SONG_SELECT)
                }
                return
            }

            if ((B_BUTTON and newKeys) != 0) {
                val callback = onPressB
                if (callback != null) {
                    if (callback()) {
                        paused = true
                        hooks.playSoundEffect(SONG_CANCEL)
                    } else {
                        hooks.playSoundEffect(SONG_ERROR)
                    }
                }
                return
            }

            if ((START_BUTTON and newKeys) != 0) {
                val callback = onPressStart
                if (callback != null) {
                    if (callback()) {
                        hooks.playSoundEffect(SONG_SELECT)
                        paused = true
                    } else {
                        hooks.playSoundEffect(SONG_ERROR)
                    }
                }
                return
            }
        }

        if ((DPAD_UP and repeatedKeys) != 0) {
            if (curIndex > 0) {
                curIndex -= 1
            } else if ((DPAD_UP and newKeys) != 0) {
                curIndex = maxIndex - 1
            }
        }

        if ((DPAD_DOWN and repeatedKeys) != 0) {
            if (curIndex < maxIndex - 1) {
                curIndex += 1
            } else if ((DPAD_DOWN and newKeys) != 0) {
                curIndex = 0
            }
        }

        if (prevIndex != curIndex) {
            hooks.playSoundEffect(SONG_CURSOR_UD)
            if (doHelp) {
                val nextCmd = cmds[curIndex]
                if (nextCmd != null) {
                    hooks.startHelpBox(
                        (xPos + 1) * 8 + 4,
                        (yPos + 1) * 8 + curIndex * 16,
                        nextCmd.msgRText,
                    )
                }
            }
        }
    }

    /**
     * Ported from `src/prep_menuproc.c: PrepMenu_OnEnd`.
     *
     * Marks the menu inactive and invokes [onEnd] if registered.
     */
    public fun prepMenuOnEnd() {
        isActive = false
        onEnd?.invoke()
    }

    private object DefaultHooks : PrepMenuHooks

    /** Menu layout, button-mask, BG-sync, and SFX constants. */
    public companion object {
        /** Maximum number of items in `ProcPrepMenu.cmds`. */
        public const val MAX_CMDS: Int = 8

        /** Menu frame width in tiles (`DrawUiFrame2`). */
        public const val FRAME_WIDTH: Int = 10

        /** `BG0_SYNC_BIT`. */
        public const val BG0_SYNC_BIT: Int = 1

        /** `BG1_SYNC_BIT`. */
        public const val BG1_SYNC_BIT: Int = 2

        /** `A_BUTTON` mask. */
        public const val A_BUTTON: Int = 0x0001

        /** `B_BUTTON` mask. */
        public const val B_BUTTON: Int = 0x0002

        /** `START_BUTTON` mask. */
        public const val START_BUTTON: Int = 0x0008

        /** `DPAD_UP` mask. */
        public const val DPAD_UP: Int = 0x0040

        /** `DPAD_DOWN` mask. */
        public const val DPAD_DOWN: Int = 0x0080

        /** `R_BUTTON` mask. */
        public const val R_BUTTON: Int = 0x0100

        /** `SONG_SE_SYS_CURSOR_UD1`. */
        public const val SONG_CURSOR_UD: Int = 0x66

        /** `SONG_SE_SYS_WINDOW_SELECT1`. */
        public const val SONG_SELECT: Int = 0x6A

        /** `SONG_SE_SYS_WINDOW_CANSEL1`. */
        public const val SONG_CANCEL: Int = 0x6B

        /** `SONG_6C` (refusal/error beep). */
        public const val SONG_ERROR: Int = 0x6C

        private const val HAND_OAM_BASE: Int = 0x400
        private const val HAND_SHADOW_TILE: Int = 0x600
    }
}
