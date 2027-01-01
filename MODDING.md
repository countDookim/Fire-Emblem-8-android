# Modding guide

Vanilla stays faithful to the original. Player-loaded mods may replace data and executable logic,
including AI, camera, game rules and controls, without rebuilding the APK
([0016](docs/decisions/0016-faithful-vanilla-extensive-mods.md)). Original-only defaults do not limit mod
capabilities. *(planned)* means a target contract, not a working author API. The historical audit and current
scope/decisions are in [M7-modding](docs/plans/M7-modding.md); runtime, API and loader work remains planned.

## Mods
Planned packaging (D9 details open): a folder or `.zip` with `mod.json` plus files at **virtual paths**; a file at a base path overrides it, highest
layer wins ([0003](docs/decisions/0003-mod-vfs.md)).

```json
{ "id": "com.example.hardmode", "version": "1.0.0", "name": "Hard Mode",
  "dependencies": { "com.example.lib": ">=1.2.0" }, "loadOrder": 0, "formatVersion": 1 }
```

| Path | Content | Status |
|---|---|---|
| `data/` | JSON tables ([schemas](schemas/)); `*.merge.json` patches *(planned)* | extracted, not loaded yet |
| `maps/` | Tiled `.tmj` + tileset PNGs | extracted, not loaded yet |
| `scripts/` | `.fe8s` ([0001](docs/decisions/0001-script-format.md)) | prologue converted; compiled form and VM: [0001 amendment](docs/decisions/0001-script-format.md#amendment-m5-2026-11-04) |
| `gfx/` | PNG + JSON metadata | texture overrides resolved; not yet drawn (boot screens read ROM data) |
| `audio/` | MIDI + voicegroup JSON, WAV | *(planned; the game plays the ROM's m4a data)* |
| `text/<lang>/` | strings with tags (`{PLAYER}`, `{PAUSE 30}`) | `text/en/messages.json` extracted |

The extractor currently writes graphics to `fonts/`, `portraits/`, `mapsprites/`, `ui/` and audio to `songs/`,
`samples/`, `voicegroups/` (no `gfx/`/`audio/` prefix); mod paths will follow that layout once loaders land.
Boot screens and all sound run on raw ROM windows (`RomView.BOOT_WINDOWS`, `RomView.SOUND_WINDOWS`), so no
asset override reaches them yet.

**Texture packs** (`gba.vfs.TextureOverrides`, ADR 0008): `<asset>@<N>x.png` (N = 1..8) beside the original.
Indexed PNGs keep palette animation; true-colour ones may add `<asset>@<N>x.<paletteHash>.png` variants.

## Strategies
`game.mechanics` (`gbafe.core.mechanics.Mechanics`) supplies library groundwork, not a complete external
mod loader/API. Resolve strategies outside the frame loop; preserve vanilla allocation and RNG behavior.
The example below illustrates the Kotlin interface, not an already loadable mod package.

Planned replacement contracts include AI targeting, scoring, movement and entire decision routines;
combat formulas, skills, actions and turn rules. Expose semantic state views and typed decisions with
explicit legality/ownership. M7-26/29 define signatures and tests before implementation.

| Strategy | Vanilla |
|---|---|
| `battleRolls: BattleRolls` (`hit`, `crit`, `skill`) | hit = average of 2 RNs < rate; crit/skill = 1 RN |

```kotlin
object OneRnHit : BattleRolls by VanillaBattleRolls {
    override fun hit(rng: RngService, hitRate: Int) = rng.roll1(hitRate)
}
game.mechanics.battleRolls = OneRnHit
```

## Input
Vanilla retains original key timing and the on-screen GBA controls. The target mod API supports
semantic selection/movement/actions, mod-defined action types and entirely new schemes, including direct
touch. A custom scheme must not be limited to synthesizing a sequence of GBA buttons.
`ActionSource`, `GameAction` and `UiElements` are groundwork; production ports still read GBA key bits.
M7-28 designs context/legality checks, registration and dispatch, with UI/world coordinate transforms
from M7-27. Do not describe `UiElements` production coverage as complete before it is wired and tested.

## Map cursor
The battle map cursor's controls and movement rules are replaceable through `Fe8Boot.cursorScheme`.
`fe8.ui.map.CursorControls` turns a `fe8.ui.UiInput` into a `fe8.domain.map.PlayerIntent` (step by a tile,
or select a tile directly), and `fe8.domain.map.CursorPolicy` sets the glide speed and whether a movement
range holds a direction at its edge. There is no app touch input for tiles yet: the booted game leaves the
`UiInput` pointer fields empty, so a mod has to supply the tile.

`CursorControls.commands` names the other presses (`PlayerIntent.Command`: confirm, cancel, next unit,
inspect, overview), so a mod can move them to other buttons. `CursorScheme.selection`
(`fe8.domain.map.SelectionPolicy`) decides which units can be commanded, only looked at, inspected or
reached with the next-unit button, and which unit comes to life under a resting cursor
(`wakesUnderCursor`). `CursorScheme.animation` (`fe8.ui.map.CursorAnimation`) picks the cursor's picture
for each `CursorStyle` and frame, from the original art or a mod's own `CursorPicture`.

Whichever buttons send them, commands are ignored while the cursor is between tiles, and the tutorial's
forced confirm stays a confirm without asking the controls.

```kotlin
boot.cursorScheme.animation = CursorAnimation { art, style, frame ->
    // Never pulse.
    if (style == CursorStyle.OVER_UNIT) art.overUnit else art.pulse[0]
}
boot.cursorScheme.policy = object : CursorPolicy by VanillaCursorPolicy {
    override fun stopsAtRangeEdge(isNewPress: Boolean) = false
}
```

## Movement range
`CursorScheme.range` (`fe8.domain.map.MoveRangePolicy`) decides whether a unit's range also marks the tiles
it could strike (`showsAttackReach`), where its move may end (`canEndMoveOn`, asked about the tile under
the cursor) and whether a hidden trap on its way stops it (`springsTraps`, by default every unit but
thieves, flyers and assassins; asked for the computer's units too). `squareOf` picks the square drawn over
each tile, for the movement, attack and staff ranges: none, the walking square or the striking square, which
by default is the walking one where a tile is in both reaches. The flood that finds the reachable tiles and
the squares' pictures and colours are not replaceable yet.

```kotlin
boot.cursorScheme.range = object : MoveRangePolicy by VanillaMoveRangePolicy {
    // Show movement only.
    override fun showsAttackReach(unit: MapUnit, canAttack: Boolean) = false
}
```

## Camera
Vanilla retains original scrolling/framing and 240×160 presentation. Tracking on the battle map is
replaceable through `fe8.domain.map.CameraPolicy`: the scroll margins, centring, scripted shots and the
speed of scripted glides. There is no mod loader yet, so a policy is assigned in code
(`Fe8Boot.cameraPolicy`).

```kotlin
object CenteringPolicy : CameraPolicy {
    override fun leadingMargin(axis: MapAxis) = axis.viewPixels / 2 - TILE_PIXELS / 2
    override fun trailingMargin(axis: MapAxis) = axis.viewPixels / 2 + TILE_PIXELS / 2
}
boot.cameraPolicy = CenteringPolicy
```

Still planned: zoom and viewport dimensions. World, camera, viewport and UI coordinates need explicit
transforms so picking and new control schemes remain correct under custom views. Current rendering is
still fixed-size; M7-27 splits viewport rendering and input-coordinate work into separate verified tasks.

## Executable logic and author API (planned)
Load mod-authored AI/camera/control/rule code without recompiling the app. `.fe8s` remains the event-script
format; it is not assumed to provide a general strategy runtime. M7-25 evaluates runtime choices for D10;
M7-30 specifies API versions, dependencies, conflicts, registration, lifecycle/errors and state ownership.
No runtime/language or installable executable-mod format is promised by this guide yet.

Notifications observe changes; replacement contracts supply decisions and behavior. Both must be
documented with minimal original examples, semantic IDs and stable state views. Authors should not need
ROM addresses or proc internals. Audio replacement remains required scope (M7-31), even if delivered later.

## Verification (planned mod integration)
Run original captures with mods disabled. Test mod behavior separately, including re-running a clean
baseline with mods disabled to recover original results. Preserve vanilla frame/allocation budgets and
measure loaded mod cost. Removing a mod from an existing modded save needs a defined compatibility
policy; it is not the same test as restoring a clean vanilla baseline. Mod tests do not earn port credit.

## Feature flags
Non-original behaviour = a `FeatureFlag` (`gbafe.core.flags.FeatureFlags.register`), id `mod.<modid>.*`;
vanilla mode (default) forces all off.

## Events ([0004](docs/decisions/0004-event-bus.md))
```kotlin
game.events.onTickEnd.subscribe(TickListener { tick -> /* after every logic frame */ }, priority = 10)
```
Now: `core.onTickStart`, `core.onTickEnd` (`TickListener(tick: Long)`). Planned with their systems:
`map.onMapEnter`, `map.onStep`, `battle.onBattleStart`, `battle.onBattleEnd`, `item.onItemUsed`,
`unit.onLevelUp`, `chapter.onChapterStart`, `phase.onPhaseStart`. These names are proposals, not a stable
public API; M7-30 reviews the complete list, timing and ordering. Decision replacement is a separate contract.

## RNG
`RngService` is the only randomness source; vanilla `Fe8Rng` matches the original (verified vs mGBA). Mods may
replace `RngService.source` with any `RandomSource`.

## Flags, variables, saves
`FlagRegistry`/`VarRegistry`: vanilla entries named after decomp constants (`EVFLAG_...`; unnamed `EVFLAG_<n>`);
mods register their own by name and get handles ≥ `MOD_BASE`, never touching vanilla bytes. Event-script flag handlers route mod
handles to the registry (`EventEngineProc`, `ModFlagSaveTest`); no mod loader exists before M7. Library groundwork (`gbafe.save`): versioned container with a `core` SRAM section
and opaque `mod:<id>` sections that survive rewrites; register `MigrationRegistry` steps per `(sectionId,
fromVersion)`. Original `.sav` import: `Fe8SavImporter`. Production uses raw SRAM; the mod-aware storage
choice and missing-mod/migration behavior remain D8. The library API is not proof of production support.

## Data tables
Format `gbafe.<table>` v1. Ids = decomp constants minus prefix (`ITEM_SWORD_IRON` → `SWORD_IRON`; unnamed
`ITEM_XX`). Position = vanilla number, so append new entries.
- `items.json`: position = item number. `maxRange: 0` = Mag/2. `effectiveAgainst` = class numbers.
- `classes.json`: position + 1 = class number. Per-terrain tables (`moveCost.normal/rain/snow`,
  `terrainAvoid/Defense/Resistance`; 65 ids, `-1` = impassable) inlined; `battleAnims` match first-to-last
  by weapon type or item.
- `characters.json`: position + 1 = character number (256). `bases` add to class bases; `supports`: ≤ 7
  partners with starting exp and per-turn growth.
- `terrains.json`: `entries` per terrain id (65: `healAmount` % HP/turn, `healsStatus`); `tables` = other
  65-value tables from `src/data_terrains.c` by decomp symbol.

All formats: [schemas/](schemas/).
