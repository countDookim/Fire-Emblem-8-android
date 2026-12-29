# game

`fe8.game`, Android-free. `Fe8Game` owns the services (RNG seeded like the original boot, input, events, flags,
mechanics, offscreen frame) and runs the systems each tick. Boot (`Fe8Boot`: health & safety, logos, `opanim`,
`title`, `opinfo` Class Reel) runs with sound (`SoundWrapper`, `Fe8Sound`), reading ROM data through `RomView`
(whole ROM or extracted windows). Packages: `bm` (PlaySt/BmSt, chapter map, render, camera, units, MU, player/enemy/green
phases, battle logic & melee battle anims), `chapterstatus`, `config` (Options), `event` (event engine, script commands),
`flags`, `guide`, `mapanim`, `minimap`, `opanim` (opening, subtitle), `opinfo` (Class Reel), `save` (SRAM layout, `.sav`
import, suspend), `savemenu`, `scene` (talk, portraits), `shop`, `statscreen`, `text`, `title`, `ui` (popups, menus,
help boxes, item icons), `unitlist`, and `worldmap`. `GameControl` runs the full opening, title/save menus, Prologue
(Normal & Easy) into Chapter 1, info screens (`M6-F`), early-chapter commands (`M6-H`), and melee battle anims / Class
Reel (`M6-G`). Open work: [TASKS](../docs/TASKS.md).
