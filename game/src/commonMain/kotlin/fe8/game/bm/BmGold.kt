package fe8.game.bm

/**
 * Party gold helpers (`src/bmgold.c`): [getPartyGoldAmount].
 */
public object BmGold {
    /**
     * Returns the party's current gold (`0` during `CHAPTER_L_5X`, `gPlaySt.chapterIndex == 5`,
     * otherwise `gPlaySt.partyGoldAmount`).
     *
     * Partially ported from src/bmgold.c: GetPartyGoldAmount (verified: Prologue non-chapter-5
     * arm returning `playSt.partyGoldAmount`; unverified: chapter-5 zero arm)
     */
    public fun getPartyGoldAmount(playSt: PlaySt): Int =
        if (playSt.chapterIndex.toByte().toInt() == CHAPTER_NO_GOLD) 0 else playSt.partyGoldAmount

    /** `CHAPTER_L_5X` (`0x05`, where `GetPartyGoldAmount` returns 0). */
    private const val CHAPTER_NO_GOLD: Int = 5
}
