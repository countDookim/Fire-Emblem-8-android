package fe8.testing

import fe8.data.loader.RomMapCursorArtLoader
import fe8.domain.map.MapCamera
import fe8.game.RomView
import fe8.ui.backend.SpriteCursorCanvas
import fe8.ui.map.FrameClock
import fe8.ui.map.MapCursorSprite
import gbafe.render.SpriteLayers

/** The live map cursor drawing into [sprites], with its pictures read from the whole [rom]. */
fun testMapCursor(
    rom: RomView,
    camera: MapCamera,
    sprites: SpriteLayers,
    clock: FrameClock = FrameClock { 0 },
): MapCursorSprite = MapCursorSprite(
    art = lazy { RomMapCursorArtLoader.load(rom.wholeRomBytes()) },
    camera = camera,
    clock = clock,
    canvas = SpriteCursorCanvas(sprites),
)
