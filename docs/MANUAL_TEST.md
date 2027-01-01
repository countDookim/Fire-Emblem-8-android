# Manual testing

## Get the APK

Install `fe8-debug.apk` from the
[latest release](https://github.com/countDookim/Fire-Emblem-8-android/releases/tag/latest). It is rebuilt
from every master push that changes code; the release title names the commit and run number. Every build
needs your ROM, imported on first start.

| | Build | Date | Report |
|---|---|---|---|
| Latest APK | latest (`16761a46`, run 1044) | 2027-01-01 | — |
| Last owner test | 0.1.1027 | 2026-12-31 | Confirmed fixed: `Options` exit corrupted-sprite flash (`BUG-dev4b`, issue #14). New reports: a crash (`BUG-dev14`, issue #12) and glitched battle animations (`BUG-dev13`, issue #13). |
| Last full pass | 0.1.622 (`22cfc9d`) | 2026-11-12 | HANDOFF "Device status" |

Items are removed from this page once the owner confirms them; the history is in git and in
[HANDOFF](../HANDOFF.md) "Device status".

## 1. Test now

Install the latest CI APK (newer than `0.1.1027`), then retest:

- **Crash fixes (`BUG-dev12`):**
  - In Player Phase, open the map menu and press `R`; a help box appears, and `B` closes it. Repeat on a unit's action menu. Before this fix both crashed the app.
  - Map menu `Unit`: move to the column headers and press `A` repeatedly on each column of every page; the list re-sorts both ways without crashing.
  - Play the Prologue opening in Easy mode, pressing `A` and `B` through the tutorial boxes.
  - If the app still crashes, note the difficulty, the battle animation option and, if possible, `adb logcat` output (`BUG-dev14`, issue #12).
- **Ch1 post-seize world map & resume (`BUG-dev10`, `BUG-dev11`):**
  - Seize on Chapter 1 and watch the post-battle world map scene play cleanly without getting stuck or skipping to the end (`BUG-dev10`).
  - Close the app and resume from the end of Chapter 1, verifying it loads cleanly without crashing (`BUG-dev11`).
- **Stat screen from a movement range (`MIG-2e`; run 1044 or newer):** In the Prologue, press
  confirm on an enemy so its range shows, then `R` on that enemy, then `B`. The same red and blue squares
  must be back with the enemy still drawn on its tile, and `B` must put them away. Then pick up Eirika,
  press `R` on her, `B`: her range and walking figure are back, and she can still move or be put down.
  Nothing else about selecting, moving or cancelling should differ from before.
- **Walking to the chosen tile (`MIG-2f`; the first run after 1044 or newer):** nothing should look or
  behave differently. Move units in the Prologue and Chapter 1: each walks the arrow's way and its menu
  opens on arrival; `B` on the menu puts it back. On the enemy turn units walk and act as before. In a
  fog chapter, if one is reached, a unit that walks into a hidden enemy still stops short with no menu.
- **Story fights on the battle screen (`BUG-dev13a`, `BUG-dev13c5`, issue #13; run 1037 or newer):** New Game, watch the opening without pressing Start. When Valter attacks Seth, the full battle screen opens, also with Options animation `OFF`: Seth dodges once, the second blow takes him from 30 to 13 HP, the screen closes onto the map and the scene continues with no unit missing or shown twice. Chapter 1's opening (Breguet's critical blow on the green knight) plays the same way. The scene must never hang. Pressing Start still skips it. Known limit: Valter's line during the duel does not show (`BUG-dev13c8`).
- **Animation settings (`BUG-dev13c5`; run 1037 or newer):** With Options animation `OFF`, your own attacks stay map battles, also right after a story fight. With `Solo`, a unit whose own animation setting is on opens the battle screen and another does not.
- **Full-screen battle screen (`BUG-dev13b`, issue #13):** With Options animation `ON`, attack in the Prologue. A battle screen shows: the darkened map behind, a ground platform under both fighters, each name and weapon box, HIT/DMG/CRT, HP bars and weapon icons; then the map returns with the new HP. No frame of garbled tiles should flash on the way in or out. With the background setting that shows terrain pictures, a picture replaces the map as the fight starts (it does not fade, `BUG-dev13c6c`); repeat that with an enemy standing on a house or village, whose picture must not be a river.
- **Fighters attack on the battle screen (`BUG-dev13c1`, issue #13):** With Options animation `ON`, attack an adjacent enemy in the Prologue and Chapter 1. The fighters swing and dodge, the struck one flashes, the screen shakes, its HP bar runs down, and the swing and hit sounds and battle music play; the counterattack follows. With headphones, each sound comes from the side of the screen its fighter is on. A General (Great Shield) or a Wyvern Knight (Pierce) whose skill triggers must finish the fight like any other. Kill an enemy: it blinks and fades out. Where you have a mage (from `Ch4` on), attack an enemy next to it: no spell is drawn, and the fight must still end. A hit with Nosferatu or a Runesword runs the struck bar down, then the attacker's up. Myrrh's dragonstone fight only shows the two fighters standing (`LG-dragons`). The screen must never hang; if it does, note the two units and weapons.
- **Hit pictures on the battle screen (`BUG-dev13c2a`, issue #13):** With Options animation `ON`, attack an adjacent enemy. Each blow that lands flashes the whole screen white for an instant and then shows the impact picture, and both HP bars pulse slowly all through the fight. A critical blow shows a large burst whose colours change. A missed blow shows the word MISS over the fighter who dodged, and a blow that takes no HP shows NO DAMAGE. No white screen or picture may stay up after the fight.
- **HP number, shaking panels and effective weapon (`BUG-dev13c2b`, issue #13):** With Options animation `ON`, attack an adjacent enemy. While a struck fighter's HP bar runs down, that side's HP number stands twice as tall, and it shrinks back shortly after the bar stops. On a hit the name boxes, HIT/DMG/CRT figures, HP numbers and bars shake together, with no number left behind its box. In Chapter 1, have Eirika attack the armoured boss with her Rapier: her weapon icon flashes white again and again; the enemy's icon does not. As the battle screen closes, her icon shows its normal colours.
- **Casting, status and skill pictures (`BUG-dev13c2c`, issue #13):** With Options animation `ON`, fight adjacent units. When a mage or sage attacks, a magic circle flares behind it before the HP drops. A poisoned fighter pulses purple (also from the blow that poisons it), a sleeping one blue, a silenced one white, a berserk one red until an attack starts. When Great Shield or Pierce triggers, both fighters stand still while a background plays with its own sound; after Great Shield its user pulses yellow until the next attack. No colour or picture may stay after the fight, and the fight must always end.
- **Entry, exit and experience bar (`BUG-dev13c3`, issue #13; run 1035 or newer):** With Options animation `ON`, attack an adjacent enemy in the Prologue. A bright box closes on the two units while the map darkens, they grow into the fighters over a turning platform, and the platform, HP bars and name boxes slide in. After the last blow an experience bar opens over the HP bars, counts up with its sound and closes; then everything slides out, the fighters shrink back and the box opens onto the map, where your unit stands until the action ends. No unit may vanish or appear twice, and no picture, colour or box may stay. Check a fight that kills the enemy, one that kills your unit, and one started by an enemy. Known limit: a ranged fight slides in and out but does not zoom (`BUG-dev13c7`).
- **Level-up on the battle screen (`BUG-dev13c6a`, issue #13; run 1038 or newer):** With Options animation `ON`, attack so that a unit passes 100 experience (defeating the Prologue's boss with Eirika does). After the experience bar closes, a fanfare plays, the map darkens, large `Level Up` letters and light effects appear over the fighter, and the panel slides in from the right with the unit's portrait from the bottom. The level rises by one, then each gained stat rises one at a time with a sound and a small arrow (max HP also lengthens the HP bar). The panel holds, slides away, and the screen closes onto the map. The panel's numbers before they rise must be the unit's own from its status screen before the fight (not lowered by carrying a rescued unit or raised by a weapon's bonus). Check the new stats on the unit's status screen. The portrait must not show twice, and no picture, colour or shifted screen may stay afterwards. Also level up once from a two-tile attack (Neimi or Vanessa in Chapter 2): this is untested against a capture. Known limit: no promotion panel.
- **Popups on the battle screen (`BUG-dev13c6b`, issue #13; needs a build newer than run 1038):** With Options animation `ON`, attack until a unit's weapon rank rises (the status screen shows its rank bar nearly full), and in another fight use a weapon down to its last use and hit with it. After the experience bar (and any level-up) a box appears over the fighters with a sound and quieter music: the weapon type's icon and the rank message, or the broken weapon's name and icon. It stays about two seconds, then disappears; the music returns to full volume and the screen closes. Popups are for player units alone; if neither happens, none appears. No box, icon or shifted picture may stay afterwards.
- **Ranged fights on the battle screen (`BUG-dev13c4`, issue #13; run 1036 or newer):** With Options animation `ON`, in Chapter 2 attack from two tiles away with Vanessa's javelin, then with Neimi's bow, and let an enemy with a ranged weapon hit back. The thrower or archer attacks, the arrow or weapon flies, the view pans to the struck side, the blow lands there with the platform shaking, and the view pans back when the other side's turn or the experience bar comes. A thrown hand axe returns to its owner before they move again. No fighter may stand still through its own attack, and no sprite may show scrambled for a frame. Known limits: spells still land without their own animation (the view pans), a ranged fight does not zoom in or out (`BUG-dev13c7`), and three-tile fights (ballista) are untested.
- **Unit menu in Chapters 2 to 4 (`BUG-dev17`; run 1036 or newer):** In Chapter 2, move any unit: the action menu opens instead of the app closing. Repeat on Chapters 3 and 4, including next to a village, a chest or a door. Opening chests and doors is still not wired.
- **BA-reel-w2 (Title-screen idle Class Reel — retest after `BUG-dev1c`):** Leave the title screen idle past its timeout and verify the showcase renders unit/terrain mini battle animations and class descriptions in addition to the clean intro/UI.
- **Remaining `M6-H` checks (later chapters):**
  - `Door` / `Chest` key opening (when reachable in later chapters).
  - **Honest remaining `M6-H` gaps (not yet wired to interactive UI):** `UnitActionMenu` commands `Item`, `Trade`, `Staff`, `Rescue`, `Drop`, `Take`, `Give`, `Talk`, `Steal`, `Armory`, and `Vendor` currently use safe refusal beeps (`MENU_ACT_SND6B`) in `PlayerPhaseWiring` until their interactive submenu/target-selector UIs are wired (`ItemUse`, `Rescue`, `Talk`, `Steal` execution hooks exist underneath but are not reachable from the unit menu yet); `Arena`, `Ride`, `Exit`, `Play`, `Dance`, `Summon`, `Yobima`, `Support`, `Supply`, `SecretShop`, `Pick`, and `ITEM_ELIXIR` also remain unported.

## 2. Open bugs

### Confirmed open on device (`2026-12-30`)

- **`BUG-dev11` (Ch1 end resume immediate crash — fixed in `99b8f107`, pending device retest):** Serialized `ActionData` and restored the active unit on suspend resume so resuming from the end of Ch1 no longer crashes immediately.
- **`BUG-dev10` (Ch1 post-seize world map scene stuck/skip — fixed in `c318bf27`, pending device retest):** Wired `WorldMapBaseEntry` (`src/worldmap_entry.c`) and `WorldMapPathEvents` (`Event90..Event9B`) into `WorldMapBoot` so Ch2's post-seize beginning scene reveals Ide and opens `WM_PATH_01` without stalling or prematurely skipping. Known limit: free-roam `WorldMap_Loop` movement/entry to Ch2 remains queued under `M6-I` (`PW-wm-build`).
- **Full-screen battle animation (issue #13, `BUG-dev13c6c`..`c8`):** adjacent and ranged fighters attack with hit, casting, status and skill pictures (`BUG-dev13c1`, `BUG-dev13c2a`..`c2c`, `BUG-dev13c4`, check them above), the screen opens and closes with the experience bar (`BUG-dev13c3`), a level-up plays (`BUG-dev13c6a`) and the weapon-rank and broken-weapon popups show (`BUG-dev13c6b`); the ranged zoom, the fade of the terrain picture, battle quotes, spells, dragons and arena are still missing.
- **`BUG-dev1c` (`BA-reel-w2` Class Reel showcase — fixed, pending device retest):** Wired `EkrUnitMainMini` (`banim_data` + `character_battle_animation_palette_table`, `chr=0x180`, `pal=2`), `EkrTerrainfx` close-distance OBJ platforms (`battle_terrain_table`, `chr=0x380/0x3C0`, `pal=10/11`), ROM `ClassReelEnt.script` parsing, and 2-line class description text (`StartTalkMsg(2, 15, descTextId)`) into `ClassReelPlayer` & `Fe8Boot`. Known limit: spell/magic FX sub-animations (`gClassReelSpellAnimFuncLut`) remain unported.

## 3. Known gaps (not bugs)

Retest these only when a change to them is announced.

- **Combat:**
  - Full-screen battle screen (`BA-w2`): the ranged zoom, battle quotes, battle spells, the promotion panel, dragons, arena, hensei, triangle attack and the animations-on map death fade are not done.
  - Map combat (`animations off`): no `NO DAMAGE` text (`EP-24b`), wall-break map anim (`EP-23c`), or weapon-broke / item-drop popups (`M6-H`). Crit damage, crit flash/shake (`EP-23b`), and misses work.
  - **D-24 (`MapAnimInfoBox` `TODO()` fixes, `4db61d20` / `0.1.892+`):** the 1-segment minimum HP bar (`curHp = 1` at `maxHp >= 45`) and `>= 100` HP overflow glyph fixes are verified in `MapAnimInfoBoxEdgeTest` (JVM) and not reachable on-device in vanilla Prologue or Chapter 1; reference-capture / device verification remains deferred to `LG-dragon-*`.
- **Commands and screens:**
  - Unported unit-menu commands (`Arena`, `Ride`, `Exit`, `Play`, `Dance`, `Summon`, `Yobima`, `Support`, `Supply`, `SecretShop`, `Pick`) and `ITEM_ELIXIR` action execution remain open.
  - Battle Preparations and Free-Roam WorldMap (`M6-I`) and late-game/extras screens (`M6-J`) remain unported.
- **Map events and rules:** no active obstacle traps (`EP-36`), dialogue during the enemy phase, or records (`M6-D2`, `M6-J`).
- **Opening and title:**
  - Class Reel spell/magic FX sub-animations (`gClassReelSpellAnimFuncLut`) remain unported.
  - The chapter intro's closing sound-effect fade and world-map node icons are missing.
  - Hard enemy autoleveling (`PORT-hard1`, `M6-P`) remains open.
- **Popups:** only the Rapier item popup is confirmed; the other branches are low priority (D09-3).

## 4. Confirmed earlier (report any regression)

- **App:** boot, ROM import, controls (touch and gamepad), GPU rendering, suspend and resume, Delete save.
- **Opening:**
  - The opening monologue and its Start skip; the world-map exposition and title card.
  - The castle scene with its audio (no stutter).
  - All cutscene skips fade to black.
  - Title idle does not hang.
- **Title menu (partial, PC-11b2, 0.1.938, issue #11):** Resume Chapter works; Normal New Game works on
  slots 1–3; Easy New Game starts (tutorial popups remain black, `PC-10y`).
- **Enemy range (PP-enemy, 0.1.938, issue #11):** selecting an enemy unit closes the info windows and
  highlights its movement and attack range squares.
- **Prologue turn 1 (0.1.852):**
  - Map windows, unit select and deselect, move range and path arrow, the unit menu, Wait.
  - Attack: weapon list, forecast, map battle with HP box, hits, misses and crits, kills, exp bar and
    the level-up panel.
  - End, the enemy phase (movement and attacks), the turn-2 banner, suspend and resume.
  - The step-by-step walkthrough is in git history (commit 948965e) if a regression needs it.
- **Prologue end to Chapter 1 (0.1.868 / PC-6 0.1.889):** the save menu after the ending, saving to slot 1, the
  Chapter 1 title card and opening event (green unit dies and fades out, Seth and Eirika stop in their
  correct positions), the first player phase.
- **Map:** the player phase banner, the hover cursor, the Rapier popup, exp and level-up sounds with no
  lingering beep.
- **Bug fixes (0.1.856):** after a kill the attacker stays on his tile (D-18); the HP box has its
  background when an enemy attacks (D-19); level-up numbers (D-21), the boss's name (D-22) and the menus after
  Eirika's death (D-20) have the normal colours.
- **App icon:** no home-screen shortcut, default launcher icon, Eirika's portrait in recents.
- **Game over (PC-8, 0.1.889 / 0.1.1003):** Eirika's death fades to the game-over screen and returns to the title/main menu on A (confirmed again on `0.1.1003`).
- **Title & save menus (0.1.1003, closes Issue #11 `D-25`..`D-27`, `PC-9`, `PC-11l`, `PC-11m`):** New Game across Easy, Normal, and Hard works; save-slot menu fades in cleanly; `R` save-info help box, `Copy`, `Erase`, and `Restart` confirm boxes all behave as expected.
- **Prologue to Ch1 gameplay flow (0.1.1003, `PC-10y` / `PC-10` / `PC-w` / `PC-easy-w`):** Easy tutorial popups render cleanly and Easy/Normal Prologue → Ch1 gameplay runs normally outside the battle-animation corruption/crash (`BUG-dev2`).
- **Info screens & Minimap (0.1.1004–0.1.1006, `IS-1`, `IS-2`, `IS-4`, `IS-6`, `IS-7`, `IS-8`, `IS-9`):** Stat Screen (`L`/`R` cycling, 3 pages, unit switching, `B` snap-back), `R` help boxes (Stat Screen, weapon list, Battle Forecast), map menu `Suspend`/resume, `ChapterStatus` (`IS-6`, confirmed working since `0.1.1003`), `Options` (text speed & window color persistence; exit flash `BUG-dev4b` fixed, #14), `Guide` (`IS-8`, all 4 detail lines fixed on `0.1.1006`), and `Minimap` (`START`) all work as expected.
- **Chapter 1 fixes confirmed (`0.1.1006`, resumed `0.1.1004` save):** Scripted Ch1 combat & Enemy Phase no longer crash (`BUG-dev2` crash / `BUG-dev7`), units remain selectable (`BUG-dev7`), Franz dying doesn't crash, Ch1 reinforcements work, and unit menu `Item`/`Trade`/`Rescue` no longer corrupt portraits (`BUG-dev3`).
- **Device fixes confirmed (`2026-12-30`):** Map menu `Unit` list (`IS-5` / `BUG-dev5`), Chapter 1 `Visit` (`BUG-dev8`), Chapter 1 `Seize` (`BUG-dev9`), and Class Reel glitched graphics (`BUG-dev1b`).
