package fe8.testing

/**
 * M5 runs (new game, prologue, the save-based map runs) that the m4a tests do not cover yet: their
 * sequencer state diverges from our model from `ram_trace_newgame` f975 (channel 12), an open
 * lead, not a regression. `ram_trace_soft_reset` is excluded for another reason: its soft reset
 * clears RAM at f1002, so the sound state does not carry over between its dumps.
 *
 * `ram_trace_item_popup` shares the exact same Prologue input timeline as `ram_trace_prologue`
 * up to frame 18750 (with identical inputs and pre-popup RAM), so it inherits the same known
 * sequencer divergence at f975. `ram_trace_fade_start` has the same input prefix and byte-identical
 * EWRAM/IWRAM at f960, f990, f1230 and f1260, checked by
 * `ArchivedPaletteFadeProcDifferentialTest`; it therefore shares the same known divergence.
 * `ram_trace_subtitle_boundary` has the same input prefix and equal full RAM at f960, f990,
 * f1230, f2340 and f2370, checked by `OpSubtitleBoundaryDifferentialTest`.
 * The subtitle skip runs and their control share the original input prefix and RAM around f975;
 * `OpSubtitleSkipDifferentialTest` checks the input change and RAM before each skip.
 * The player-phase runs (`ram_trace_prologue_select_move`, `_cancel_end`, `_attack`,
 * `_status_ui`, `_attack_noanim`, `_kill`, `_enemy_phase`, `_clear`, `_levelup`) resume the
 * same `prologue.sav` as `ram_trace_prologue_resume`; `ram_trace_newgame_intro` has the NEWGAME
 * input prefix of `ram_trace_newgame_bm` up to f9321, and `ram_trace_prologue_cutscene_skip` the
 * NEWGAME prefix of `ram_trace_prologue` up to f10004. The battle-item and AI danger call
 * captures share the Prologue clear timeline and resume save. All inherit the known divergence.
 */
internal val M4A_UNCOVERED_RUNS: Set<String> = setOf(
    "sram_boot", "sram_preload", "ram_trace_newgame", "ram_trace_newgame_bm",
    "ram_trace_prologue", "ram_trace_first_phase", "ram_trace_ch2_scroll", "ram_trace_ch6_fog",
    "sram_chapter2_boot", "sram_chapter6_boot", "ram_trace_ch6_phase_start", "ram_trace_ch6_start",
    "ram_trace_ch6_cursor_edges", "ram_trace_prologue_talk", "ram_trace_prologue_battle",
    "ram_trace_prologue_resume", "ram_trace_prologue_battle_end", "ram_trace_soft_reset",
    "ram_trace_item_popup", "ram_trace_fade_start", "ram_trace_subtitle_boundary",
    "ram_trace_subtitle_skip_control", "ram_trace_subtitle_skip_1505",
    "ram_trace_subtitle_skip_2375", "ram_trace_subtitle_skip_4405",
    "ram_trace_prologue_select_move", "ram_trace_prologue_cancel_end", "ram_trace_prologue_attack",
    "ram_trace_newgame_intro", "ram_trace_prologue_cutscene_skip", "ram_trace_prologue_status_ui",
    "ram_trace_prologue_attack_noanim", "ram_trace_prologue_kill",
    "ram_trace_prologue_enemy_phase", "ram_trace_prologue_clear",
    "ram_trace_prologue_levelup", "ram_trace_battle_item_helpers", "ram_trace_ai_danger_calls",
    // Same resume/input prefix and RAM as the uncovered clear run; audio stays unverified.
    "ram_trace_prologue_end",
    // PC-cap2: same resume save and clear-run inputs up to f3700; diverges at f5456 (channel 4).
    "ram_trace_prologue_gameover",
    // PC-cap2b: identical PRO_GAMEOVER prefix to f6133 with GameOverScreenHBlank tracecall.
    "ram_trace_prologue_gameover_hblank",
    // PC-cap3 (Easy New Game): NEWGAME input prefix, diverges at f975 (channel 12) like ram_trace_newgame.
    "ram_trace_newgame_easy",
    // PP-enemy-cap: same prologue.sav resume prefix as ram_trace_prologue_resume; diverges like the resume run.
    "ram_trace_prologue_enemy_range",
    // PC-10cap7: identical inputs/sProcArray prefix to ram_trace_newgame_easy (diverges at f975, ch 12).
    "ram_trace_easy_cursor_flash",
    // PC-10cap4: identical NEWGAME_EASY input prefix f0..21460 to ram_trace_newgame_easy (diverges at f975, ch 12).
    "ram_trace_easy_ep1_ai",
    // PC-9cap: clean NEWGAME boot prefix (diverges at f975, channel 12 like ram_trace_newgame).
    "ram_trace_difficulty_nav",
    "ram_trace_difficulty_hard",
    // PC-9cap: prologue_end_slot1_only_suspend.sav main-menu New Game / overwrite capture (diverges like ram_trace_newgame).
    "ram_trace_difficulty_overwrite",
    // PC-cap2c: identical PRO_GAMEOVER prefix to f5760 without GO_A (diverges at f5456 like ram_trace_prologue_gameover).
    "ram_trace_prologue_gameover_timeout",
    // PC-10cap5: identical NEWGAME_EASY input prefix f0..26315 to ram_trace_newgame_easy (diverges at f975, ch 12).
    "ram_trace_easy_ep2_ai",
    // PC-10cap: identical NEWGAME_EASY input prefix f0..18229 to ram_trace_newgame_easy (diverges at f975, ch 12).
    "ram_trace_easy_forced_inputs",
    // PC-10cap2: identical NEWGAME_EASY input prefix f0..22529 to ram_trace_newgame_easy (diverges at f975, ch 12).
    "ram_trace_easy_attack_forecast_inputs",
    // PC-10cap3: identical NEWGAME_EASY input prefix f0..18535 to ram_trace_newgame_easy (diverges at f975, ch 12).
    "ram_trace_easy_wrong_unit_select",
    // PC-11cap2a: empty-SRAM & complete100.sav title menu captures sharing NEWGAME boot prefix (diverges at f975, ch 12).
    "ram_trace_title_empty_wrap",
    "ram_trace_title_slot_nav",
    // PC-11cap2b: complete100.sav & prologue_end_slot1_only_suspend.sav copy/erase captures sharing NEWGAME boot prefix (diverges at f975, ch 12).
    "ram_trace_title_copy_erase",
    "ram_trace_title_erase_suspend",
    // PC-11b2-cap: NEWGAME_EASY scroll prefix (diverges at f975, ch 12) & complete100.sav Lagdou Retreat yes/no prefix (diverges like NEWGAME).
    "ram_trace_boxdialogue_scroll",
    "ram_trace_boxdialogue_yesno",
    // IS-cap1: same prologue.sav resume prefix as ram_trace_prologue_resume; diverges like the resume run.
    "ram_trace_prologue_statscreen",
    // IS-help-cap: same prologue.sav resume prefix as ram_trace_prologue_resume; diverges like the resume run.
    "ram_trace_prologue_help_contexts",
    // IS-suspend-cap: same prologue.sav resume prefix as ram_trace_prologue_resume; diverges like the resume run.
    "ram_trace_prologue_suspend",
    // IS-unit-cap: same prologue.sav resume prefix as ram_trace_prologue_resume; diverges like the resume run.
    "ram_trace_prologue_unit_list",
    // IS-status-cap: same prologue.sav resume prefix as ram_trace_prologue_resume; diverges like the resume run.
    "ram_trace_prologue_status",
    // IS-options-cap: same prologue.sav resume prefix as ram_trace_prologue_resume; diverges like the resume run.
    "ram_trace_prologue_options",
    // IS-guide-cap: same prologue.sav resume prefix as ram_trace_prologue_resume; diverges like the resume run.
    "ram_trace_prologue_guide",
    // IS-mini-cap: prologue.sav resume prefix & chapter6.sav prefix; diverge like resume/ch6 runs.
    "ram_trace_prologue_minimap",
    "ram_trace_ch6_minimap",
    // EP-35cap: chapter1.sav Turn 3 Player Phase resume prefix; diverges like resume runs.
    "ram_trace_ch1_unit_menu_events",
    // D12-2cap: PRO_CANCEL_END prefix through f1550; diverges like prologue resume runs.
    "ram_trace_prologue_enemy_banner_hblank",
    // EP1b-heal-cap: chapter1.sav Turn 3->4 resume prefix; diverges like resume runs.
    "ram_trace_phase_terrain_heal",
    // EP11g-cap-cancel / EP11g-cap-start / EP-22cap: boot/resume/noanim prefixes.
    "ram_trace_bgm_proc_cancel",
    "ram_trace_bgm_start",
    "ram_trace_mapanim_infobox_scanline",
    // EP11g-cap-save / EP-21cap: chapter1.sav boot/resume prefixes.
    "ram_trace_soundroom_unlock_sram",
    "ram_trace_mapanim_infobox_edges",
    // EP12-score-cap: chapter6.sav Turn 1 Enemy/Green Phase prefix.
    "ram_trace_ai_multi_score",
    // EP-23cap-crit: prologue.sav clear prefix through f1815 covering crit flash & BG0 shaker.
    "ram_trace_mapanim_crit",
    // EP-23cap-spell / EP12-staff-cap: chapter1.sav & chapter6.sav prefixes.
    "ram_trace_mapanim_ranged_spell",
    "ram_trace_ai_staff",
    // EP-29cap: chapter2.sav Turn 1->2 prefix covering positive IsItemCoveringRange/IsItemEffectiveAgainst.
    "ram_trace_battle_item_helpers_positive",
    // EP1b-poison-cap / EP12-staff-pos / EP12-score-combat: chapter6.sav prefixes.
    "ram_trace_phase_poison_decay",
    "ram_trace_ai_staff_positive",
    "ram_trace_ai_score_combat_p1",
    "ram_trace_ai_score_combat_p2",
    // BA-cap1 / BA-cap3 / BA-death-cap: melee battle animation gfx/psg, procgate, and kill runs.
    "ram_trace_prologue_attack_gfx",
    "ram_trace_prologue_battle_gfx",
    "ram_trace_prologue_attack_procgate",
    "ram_trace_prologue_kill_anim",
    // BA-level-cap / BA-cap4: melee level-up (animations ON) and unique BG enemy-initiated melee.
    "ram_trace_prologue_levelup_anim",
    "ram_trace_banim_left_exp_and_bg",
    // C14-item-cap / C14-trade-cap / C14-visit-cap: chapter1.sav Turn 3 runs.
    "ram_trace_ch1_item_use",
    "ram_trace_ch1_trade",
    "ram_trace_ch1_visit",
    // C14-rescue-cap / C14-green-cap: chapter1.sav & chapter2.sav runs.
    "ram_trace_ch1_rescue_drop",
    "ram_trace_ch2_green_phase",
    // C14-seize-cap: chapter1.sav Turn 4 gate seize run.
    "ram_trace_ch1_seize",
    // C14-shop-cap: chapter2.sav Turn 1 Armory buy/exit run.
    "ram_trace_ch2_map_shop",
    // C14-transfer-cap / C14-recruit-cap / C14-heal-cap / C14-reinforce-cap: Ch1/Ch2 action runs.
    "ram_trace_ch1_take_give",
    "ram_trace_ch2_recruit",
    "ram_trace_ch2_heal_staff",
    "ram_trace_ch2_reinforce",
    // C14-scout3 / C14-scout4 / C14-shop-sell / C14-fog-p2: Ch3/Ch4 scouts, Armory sell+GoldBox, Ch6 fog bump.
    "ram_trace_ch3_scout",
    "ram_trace_ch4_scout",
    "ram_trace_ch2_map_shop_sell",
    "ram_trace_ch6_fog_vision_and_bump",
    // BA-p2e / M6-H supplemental captures (far attack, death drop, heal staff p2/p3, shop UI/buy/sell, ch8 key/steal).
    "ram_trace_banim_far_attack",
    "ram_trace_carrier_death_drop",
    "ram_trace_ch2_heal_staff_p2",
    "ram_trace_ch2_heal_staff_p3",
    "ram_trace_ch2_map_shop_buy_init",
    "ram_trace_ch2_map_shop_buy_ui",
    "ram_trace_ch2_map_shop_sell_ui",
    "ram_trace_ch2_map_shop_ui",
    "ram_trace_ch2_map_shop_ui2",
    "ram_trace_ch8_key",
    "ram_trace_ch8_steal",
    // PW-prep-menu-cap: chapter6.sav slot 1 Battle Preparations AtMenu run.
    "ram_trace_prep_main_menu",
    // PW-prep-deploy-cap: chapter6.sav slot 1 PrepUnitSelect & UnitListScreenPrepMenu run.
    "ram_trace_prep_unit_select",
    // PW-prep-items-cap: chapter6.sav slot 1 PrepItemScreen & PrepItemTrade run.
    "ram_trace_prep_items_trade",
    // PW-prep-supply-cap: chapter6.sav slot 1 PrepItemSupply & PrepItemListScreen run.
    "ram_trace_prep_supply_and_list",
    // PW-prep-map-cap: chapter6.sav slot 1 PrepMapMenu_OnViewMap & PrepMapMenu_OnFormation swap run.
    "ram_trace_prep_map_formation",
)
