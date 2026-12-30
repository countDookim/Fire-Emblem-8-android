package fe8.testing

import fe8.game.RomView
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Per-JVM-fork cache for the immutable `baserom.gba` bytes and [RomView].
 *
 * Keyed by canonical path, mtime, and file length so tests never re-read the 16 MB ROM hundreds
 * of times per fork while remaining safe if the file changes.
 */
internal object TestRom {
    private data class Key(val path: String, val mtime: Long, val length: Long)

    private val bytesCache = ConcurrentHashMap<Key, ByteArray>()
    private val viewCache = ConcurrentHashMap<Key, RomView>()

    fun bytes(file: File): ByteArray {
        val key = Key(file.canonicalPath, file.lastModified(), file.length())
        return bytesCache.computeIfAbsent(key) { file.readBytes() }
    }

    fun view(file: File): RomView {
        val key = Key(file.canonicalPath, file.lastModified(), file.length())
        return viewCache.computeIfAbsent(key) { RomView.ofRom(bytes(file)) }
    }
}
