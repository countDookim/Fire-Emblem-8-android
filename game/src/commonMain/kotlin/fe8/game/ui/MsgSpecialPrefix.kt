package fe8.game.ui

import fe8.game.RomView
import fe8.game.bm.ItemInfo
import fe8.game.bm.PlaySt
import fe8.game.bm.UnitLoader
import gbafe.text.MsgStrings

/**
 * Expands `0x80` special prefix control codes (`StringInsertSpecialPrefixByCtrl` in `src/msg.c`)
 * before box or help text is measured and drawn: character names from `gPlaySt.unk1C[0..3]`
 * (`0x80 0x12..0x15`), tactician name (`0x80 0x20`), and action item name (`0x80 0x22`), while
 * passing control bytes `< 0x20`, normal bytes, and all other `0x80 xx` codes through unchanged.
 *
 * @param rom ROM view holding `gCharacterData` and `gItemData`
 * @param messages message table used to decode character and item name text IDs
 * @param playSt `gPlaySt`, supplying `unk1C0..unk1F` and `playerName`
 * @param actionItem `gActionData.item` (`u16` packed item ID)
 */
public class MsgSpecialPrefix(
    private val rom: RomView,
    private val messages: MsgStrings,
    private val playSt: PlaySt,
    private val actionItem: () -> Int = { 0 },
) {
    private val itemInfo: ItemInfo by lazy { ItemInfo(rom) }
    private val buffer2: ByteArray = ByteArray(MsgStrings.BUFFER_SIZE)
    private val buffer3: ByteArray = ByteArray(MsgStrings.BUFFER_SIZE)

    /**
     * Copies 0-terminated [message] into working storage (preserving it when [message] aliases
     * [MsgStrings.buffer]), expands `0x80` special-prefix codes (`0x12..0x15`, `0x20`, `0x22`), and
     * returns a fresh 0-terminated `ByteArray`.
     *
     * Partially ported from src/msg.c: StringInsertSpecialPrefixByCtrl (pass-through, `< 0x20`,
     * and `0x80 0x21` are verified against `ram_trace_boxdialogue_scroll` and
     * `ram_trace_boxdialogue_yesno`; `0x80 0x12..0x15`, `0x80 0x20`, and `0x80 0x22` substitution
     * arms are transcribed and unverified until `D09-3cap`)
     */
    public fun stringInsertSpecialPrefixByCtrl(message: ByteArray): ByteArray {
        val len = copyZeroTerminated(buffer2, 0, message)
        buffer2[len] = 0
        var src = 0
        var dst = 0
        while (buffer2[src].toInt() != 0) {
            val ch = buffer2[src].toInt() and BYTE_MASK
            if (ch < CTRL_LIMIT) {
                buffer3[dst++] = buffer2[src++]
            } else if (ch != EXT_CTRL_PREFIX) {
                buffer3[dst++] = buffer2[src++]
            } else {
                src++
                when (val ext = buffer2[src].toInt() and BYTE_MASK) {
                    EXT_CHAR_0, EXT_CHAR_1, EXT_CHAR_2, EXT_CHAR_3 -> {
                        val charId = unk1CAt(ext - EXT_CHAR_0)
                        val charAddr = UnitLoader.characterDataAt(charId)
                        val nameTextId = if (charAddr != 0) rom.u16(charAddr) else 0
                        dst = copyZeroTerminated(buffer3, dst, messages.getStringFromIndex(nameTextId))
                        src++
                    }
                    EXT_TACT -> {
                        dst = copyZeroTerminated(buffer3, dst, playSt.playerName)
                        src++
                    }
                    EXT_ITEM -> {
                        val itemName = itemInfo.getItemName(actionItem(), messages, playSt.playerName)
                        dst = copyZeroTerminated(buffer3, dst, itemName)
                        src++
                    }
                    0 -> {
                        buffer3[dst++] = EXT_CTRL_PREFIX.toByte()
                    }
                    else -> {
                        buffer3[dst++] = EXT_CTRL_PREFIX.toByte()
                        buffer3[dst++] = buffer2[src++]
                    }
                }
            }
        }
        buffer3[dst] = 0
        return buffer3.copyOf(dst + 1)
    }

    private fun unk1CAt(index: Int): Int = when (index) {
        0 -> playSt.unk1C0
        1 -> playSt.unk1C1
        2 -> playSt.unk1E
        3 -> playSt.unk1F
        else -> 0
    }

    private fun copyZeroTerminated(dstBuf: ByteArray, dstStart: Int, srcBuf: ByteArray): Int {
        var s = 0
        var d = dstStart
        while (srcBuf[s].toInt() != 0) {
            dstBuf[d++] = srcBuf[s++]
        }
        return d
    }

    private companion object {
        const val BYTE_MASK = 0xFF
        const val CTRL_LIMIT = 0x20
        const val EXT_CTRL_PREFIX = 0x80
        const val EXT_CHAR_0 = 0x12
        const val EXT_CHAR_1 = 0x13
        const val EXT_CHAR_2 = 0x14
        const val EXT_CHAR_3 = 0x15
        const val EXT_TACT = 0x20
        const val EXT_ITEM = 0x22
    }
}
