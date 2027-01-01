package fe8.ui.backend

import fe8.data.CursorPicture
import fe8.ui.map.CursorCanvas
import fe8.ui.map.CursorTint
import gbafe.render.SpriteLayers
import gbafe.render.SpriteObject

/**
 * [CursorCanvas] on the sprite layers of the battle map. Each picture is turned into a sprite
 * once, when it is prepared or first drawn, so drawing it allocates nothing afterwards.
 *
 * Spec: `src/bm.c` (`PutMapCursor`).
 */
public class SpriteCursorCanvas(private val sprites: SpriteLayers) : CursorCanvas {
    private val objects = HashMap<CursorPicture, SpriteObject>()

    override fun draw(picture: CursorPicture, screenX: Int, screenY: Int, tint: CursorTint) {
        val sprite = spriteOf(picture)
        val tile = when (tint) {
            CursorTint.NORMAL -> NORMAL_TILE
            CursorTint.TARGET -> TARGET_TILE
        }
        sprites.put(LAYER, screenX, screenY, sprite, tile)
    }

    override fun prepare(picture: CursorPicture) {
        spriteOf(picture)
    }

    private fun spriteOf(picture: CursorPicture): SpriteObject =
        objects[picture] ?: encode(picture).also { objects[picture] = it }

    private fun encode(picture: CursorPicture): SpriteObject {
        val data = ShortArray(1 + 3 * picture.corners.size)
        data[0] = picture.corners.size.toShort()
        picture.corners.forEachIndexed { index, corner ->
            var second = corner.x and 0x1FF
            if (corner.flipX) second = second or FLIP_X
            if (corner.flipY) second = second or FLIP_Y
            data[1 + 3 * index] = (corner.y and 0xFF).toShort()
            data[2 + 3 * index] = second.toShort()
        }
        return SpriteObject(0, data)
    }

    private companion object {
        const val LAYER = 4
        const val NORMAL_TILE = 2
        const val TARGET_TILE = 0x24
        const val FLIP_X = 1 shl 12
        const val FLIP_Y = 1 shl 13
    }
}
