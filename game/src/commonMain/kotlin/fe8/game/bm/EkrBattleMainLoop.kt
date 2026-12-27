package fe8.game.bm

/**
 * Full-screen melee battle animation entry, main-loop swap, per-frame execution order, and
 * ending handoff (`src/banim-ekrbattlestarting.c`, `src/banim-ekrbattle.c`).
 */
public class EkrBattleMainLoop(
    private val env: Env,
) {
    /** External proc, anim, sprite, lock, and audio hooks for [EkrBattleMainLoop]. */
    public interface Env {
        /** `GetBattleAnimArenaFlag() == true`. */
        public val isArenaBattle: Boolean

        /** `CheckBanimHensei() == true`. */
        public val isHensei: Boolean

        /** `gEkrDebugModeMaybe`. */
        public val debugMode: Int

        /** `GetGameLock()`. */
        public val gameLock: Int

        /** `GetBanimInitPosReal()`. */
        public fun banimInitPosReal(): Int

        /** `BeginAnimsOnBattle_Arena()`. */
        public fun beginAnimsOnBattleArena() {}

        /** `BeginAnimsOnBattle_Hensei()`. */
        public fun beginAnimsOnBattleHensei() {}

        /** `ExecBattleAnimArenaExit()`. */
        public fun execBattleAnimArenaExit() {}

        /** `ExecEkrHenseiEnd()`. */
        public fun execEkrHenseiEnd() {}

        /** `NewEkrBattleDeamon()` / `Proc_Start(gProc_ekrBattleDeamon, PROC_TREE_3)`. */
        public fun startBattleDeamonProc()

        /** `Proc_End(gpProcEkrBattleDeamon)`. */
        public fun endBattleDeamonProc()

        /** `NewEkrBattleStarting()`. */
        public fun startEkrBattleStarting()

        /** `NewEkrbattleending()`. */
        public fun startEkrBattleEnding()

        /** `Proc_Start(gProc_ekrBattle, PROC_TREE_3)`. */
        public fun startEkrBattleProc()

        /** `Proc_End(gpProcEkrBattle)`. */
        public fun endEkrBattleProc()

        /** `EndEkrGauge()`. */
        public fun endEkrGauge() {}

        /** `AnimClearAll()`. */
        public fun animClearAll()

        /** `SetMainUpdateRoutine(routine)`. */
        public fun setMainUpdateRoutine(routine: MainUpdate)

        /** `SetPrimaryHBlankHandler(NULL)`. */
        public fun clearPrimaryHBlankHandler()

        /** `EkrEfxStatusClear()`. */
        public fun clearEkrEfxStatus()

        /** `EkrPlayMainBGM()`. */
        public fun playMainBgm()

        /** `LockGame()`. */
        public fun lockGame()

        /** `UnlockGame()`. */
        public fun unlockGame()

        /** `UpdateKeyStatus(gKeyStatusPtr)`. */
        public fun updateKeyStatus()

        /** `ClearSprites()`. */
        public fun clearSprites()

        /** `UnregisterEfxSoundSeExist()`. */
        public fun unregisterEfxSoundSeExist()

        /** `Proc_Run(gProcTreeRootArray[tree])`. */
        public fun runProcTree(tree: Int)

        /** `PushSpriteLayerObjects(layer)`. */
        public fun pushSpriteLayerObjects(layer: Int)

        /** `AnimUpdateAll()`. */
        public fun animUpdateAll()

        /** `BattleAIS_ExecCommands()`. */
        public fun execBattleAisCommands()

        /** `gBmSt.main_loop_ended = true; gBmSt.prevVCount = REG_VCOUNT; VBlankIntrWait()`. */
        public fun waitVBlank()
    }

    /** Active main-loop callback registered via `SetMainUpdateRoutine`. */
    public enum class MainUpdate {
        /** `MainUpdate_8055C68` (entry zoom & ending transition). */
        ENTRY_OR_ENDING,

        /** `InBattleMainRoutine` (active battle loop). */
        IN_BATTLE,
    }

    /** `gEkrInitPosReal`. */
    public var initPosReal: Int = 0
        private set

    /** `gBanimDoneFlag[2]`. */
    public val banimDoneFlag: IntArray = IntArray(2)

    /** `gEkrBattleEndFlag`. */
    public var battleEndFlag: Int = 0

    /** `gEkrDebugTimer`. */
    public var debugTimer: Int = 0

    /** `gEkrDebugUnk1`. */
    public var debugUnk1: Int = 0

    /** `gEkrDebugUnk2`. */
    public var debugUnk2: Int = 0

    /** `gCtrlC01Blocking`. */
    public var ctrlC01Blocking: Int = 0

    /** `gBattleDeamonActive`. */
    public var battleDeamonActive: Boolean = false
        private set

    /** `gAnims[0..3]` cleared on entry. */
    public val animSlotsCleared: BooleanArray = BooleanArray(4)

    /**
     * Starts the battle daemon, clears anims, sets `gEkrInitPosReal`, launches
     * `ProcScr_ekrBattleStarting`, and installs `MainUpdate_8055C68`.
     *
     * Partially ported from src/banim-ekrbattlestarting.c: BeginAnimsOnBattleAnimations
     * (unexercised: arena and hensei branches)
     */
    public fun beginAnimsOnBattleAnimations() {
        if (env.isArenaBattle) {
            env.beginAnimsOnBattleArena()
            return
        }
        if (env.isHensei) {
            env.beginAnimsOnBattleHensei()
            return
        }
        battleDeamonActive = true
        env.startBattleDeamonProc()
        env.lockGame()
        env.animClearAll()
        initPosReal = env.banimInitPosReal()
        env.startEkrBattleStarting()
        for (i in 0 until 4) animSlotsCleared[i] = true
        env.setMainUpdateRoutine(MainUpdate.ENTRY_OR_ENDING)
        env.clearPrimaryHBlankHandler()
    }

    /**
     * Ends `gpProcEkrBattleDeamon`.
     *
     * Ported from src/banim-ekrbattle.c: EndEkrBattleDeamon
     */
    public fun endEkrBattleDeamon() {
        env.endBattleDeamonProc()
    }

    /**
     * Clears `gBattleDeamonActive` and unlocks the game loop.
     *
     * Ported from src/banim-ekrbattle.c: ekrBattleDeamon_Destructor
     */
    public fun ekrBattleDeamonDestructor() {
        battleDeamonActive = false
        env.unlockGame()
    }

    /**
     * Starts `gProc_ekrBattle`, installs `InBattleMainRoutine`, clears battle flags, and starts
     * the main battle BGM.
     *
     * Partially ported from src/banim-ekrbattle.c: NewEkrBattle (unexercised: debugMode != 0)
     */
    public fun newEkrBattle() {
        env.animClearAll()
        env.startEkrBattleProc()
        env.setMainUpdateRoutine(MainUpdate.IN_BATTLE)
        env.clearEkrEfxStatus()
        battleEndFlag = 0
        debugTimer = 0
        debugUnk1 = 0
        debugUnk2 = 0
        ctrlC01Blocking = 0
        if (env.debugMode == 0) env.playMainBgm()
    }

    /**
     * Per-frame battle loop callback (`InBattleMainRoutine`).
     *
     * Partially ported from src/banim-ekrbattle.c: InBattleMainRoutine (unexercised:
     * debugUnk1/debugUnk2 pause and debugMode != 0 arms)
     */
    public fun inBattleMainRoutine() {
        env.updateKeyStatus()
        if (debugUnk1 == 0 || debugUnk2 == 1) {
            mainUpdateEkrBattle()
        }
        when (battleEndFlag) {
            1 -> if (env.debugMode == 0) {
                env.endEkrBattleProc()
                ekrMainEndExec()
            }
            2 -> if (env.debugMode == 0) {
                env.endEkrBattleProc()
                ekrMainEndExec()
            } else {
                env.endEkrBattleProc()
                env.endEkrGauge()
            }
        }
        env.waitVBlank()
    }

    /**
     * Executes one frame of the active battle proc trees, anims, and AIS commands.
     *
     * Ported from src/banim-ekrbattle.c: MainUpdateEkrBattle
     */
    public fun mainUpdateEkrBattle() {
        env.clearSprites()
        env.unregisterEfxSoundSeExist()
        if (env.gameLock == 0) env.runProcTree(2)
        env.runProcTree(3)
        env.runProcTree(5)
        env.pushSpriteLayerObjects(0)
        env.runProcTree(1)
        env.animUpdateAll()
        env.execBattleAisCommands()
        env.runProcTree(4)
        debugUnk2 = 0
        if (banimDoneFlag[0] + banimDoneFlag[1] != 2) debugTimer += 1
        env.pushSpriteLayerObjects(0x0D)
    }

    /**
     * Launches `ProcScr_ekrBattleEnding` and switches back to `MainUpdate_8055C68`.
     *
     * Partially ported from src/banim-ekrbattlestarting.c: EkrMainEndExec (unexercised: arena
     * and hensei arms)
     */
    public fun ekrMainEndExec() {
        if (env.isArenaBattle) {
            env.execBattleAnimArenaExit()
            return
        }
        if (env.isHensei) {
            env.execEkrHenseiEnd()
            return
        }
        env.startEkrBattleEnding()
        env.setMainUpdateRoutine(MainUpdate.ENTRY_OR_ENDING)
    }

    /**
     * Per-frame transition callback (`MainUpdate_8055C68`) used during battle entry and ending.
     *
     * Ported from src/banim-ekrbattlestarting.c: MainUpdate_8055C68
     */
    public fun mainUpdate8055C68() {
        env.updateKeyStatus()
        env.clearSprites()
        env.runProcTree(1)
        if (env.gameLock == 0) env.runProcTree(2)
        env.runProcTree(3)
        env.runProcTree(5)
        env.pushSpriteLayerObjects(0)
        env.runProcTree(4)
        env.animUpdateAll()
        env.execBattleAisCommands()
        env.pushSpriteLayerObjects(0x0D)
        env.waitVBlank()
    }
}
