package fe8.testing

import fe8.game.bm.EkrBattleQuote
import gba.core.VerifiesPort
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `BA-p10a` (`EkrBattleQuote`) against `ram_trace_prologue_battle_gfx`
 * (`f14470..f14645`, `BA-cap1` scripted Seth vs Valter pre-battle quote).
 */
class EkrBattleQuoteDifferentialTest {
    private val batDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_prologue_battle_gfx",
    )

    private fun hasProc(procs: ByteBuffer, frame: Int, addr: Int): Boolean {
        val base = (frame - 1) * 0x1B00
        for (i in 0 until 64) {
            if (procs.getInt(base + i * 0x6C) == addr) return true
        }
        return false
    }

    @Test
    @VerifiesPort(
        "ekrBattle_HandlePreEventMaybe",
        "ekrBattleWaitPreEvent",
        "ekrBattle_8050134",
        "CheckEkrWindowAppearUnexist",
        "CheckEkrNamewinAppearUnexist",
    )
    fun matchesBattleGfxPreBattleQuoteWindowTimeline() {
        val procs = ByteBuffer.wrap(Files.readAllBytes(batDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val winAddr = 0x085B9D0C
        val nameAddr = 0x085B9D24
        val evtAddr = 0x08591AF8

        var curFrame = 14470
        val events = mutableListOf<String>()
        val quote = EkrBattleQuote(
            object : EkrBattleQuote.Env {
                override val initialHitSide: Int = 1
                override fun pid(side: Int): Int = if (side == 0) 0x41 else 0x02
                override val bg0QuakeX: Int = 0
                override val bg0QuakeY: Int = 0
                override val windowAppearExist: Boolean
                    get() = hasProc(procs, curFrame, winAddr)
                override val namewinAppearExist: Boolean
                    get() = hasProc(procs, curFrame, nameAddr)
                override val battleEventEngineExists: Boolean
                    get() = hasProc(procs, curFrame, evtAddr)
                override fun enableEkrGauge() { events += "enableGauge:$curFrame" }
                override fun disableEkrGauge() { events += "disableGauge:$curFrame" }
                override fun asyncEkrDispUp() { events += "asyncDisp:$curFrame" }
                override fun unAsyncEkrDispUp() { events += "unAsyncDisp:$curFrame" }
                override fun clearBg0Tilemap() { events += "clearBg0:$curFrame" }
                override fun setBgPosition(bg: Int, x: Int, y: Int) {}
                override fun enableBg0Sync() {}
                override fun setGauge4C50() { events += "set4C50:$curFrame" }
                override fun clrGauge4C50() { events += "clr4C50:$curFrame" }
                override fun callBattleQuoteEventsIfAny(pidA: Int, pidB: Int) {
                    events += "quote:$pidA,$pidB@$curFrame"
                }
                override fun prepareScreenFx() { events += "prepFx:$curFrame" }
                override fun newEkrWindowAppear(type: Int, duration: Int) {
                    events += "newWin:$type,$duration@$curFrame"
                }
                override fun newEkrNamewinAppear(type: Int, duration: Int, delay: Int) {
                    events += "newName:$type,$duration,$delay@$curFrame"
                }
            },
        ).apply {
            isQuote = true
        }

        // Slide-out still active at f14470: CheckEkrWindowAppearUnexist == false.
        assertFalse(quote.checkEkrWindowAppearUnexist())
        assertFalse(quote.checkEkrNamewinAppearUnexist())
        quote.handlePreEventMaybe()
        assertEquals(EkrBattleQuote.State.HANDLE_PRE_EVENT, quote.state)

        // Slide-out ends at f14479 (BattleEvt begins): fires quote event & enters WAIT_PRE_EVENT.
        curFrame = 14479
        assertTrue(quote.checkEkrWindowAppearUnexist())
        quote.handlePreEventMaybe()
        assertEquals(EkrBattleQuote.State.WAIT_PRE_EVENT, quote.state)
        assertFalse(quote.isQuote)
        assertTrue("quote:2,65@14479" in events)

        // During dialogue (f14550): waits for ProcScr_BattleEventEngine.
        curFrame = 14550
        quote.waitPreEvent()
        assertEquals(EkrBattleQuote.State.WAIT_PRE_EVENT, quote.state)

        // Dialogue ends (f14631): restores HUD and spawns window + namewin appear.
        curFrame = 14631
        assertTrue(quote.checkEkrNamewinAppearUnexist())
        quote.waitPreEvent()
        assertEquals(EkrBattleQuote.State.WAIT_WINDOW_RESTORE, quote.state)
        assertTrue("prepFx:14631" in events)
        assertTrue("newWin:0,7@14631" in events)
        assertTrue("newName:0,7,0@14631" in events)

        // Slide-in active at f14635: stays in WAIT_WINDOW_RESTORE.
        curFrame = 14635
        quote.waitWindowRestore()
        assertEquals(EkrBattleQuote.State.WAIT_WINDOW_RESTORE, quote.state)

        // Slide-in complete at f14642: transitions to PREPARE_DRAGON_INTRO.
        curFrame = 14642
        quote.waitWindowRestore()
        assertEquals(EkrBattleQuote.State.PREPARE_DRAGON_INTRO, quote.state)
        assertEquals(0, quote.timer)
    }
}
