package gba.testkit

import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

/**
 * A per-step trace of one watched memory range recorded by the mGBA harness (the harness is in the
 * ROM repo; its `--watch` option is not checked here): [length] bytes appended after every
 * emulated step from [firstStep] on. Record k is the state after step `firstStep + k`. Loaded by
 * `ReferenceData.Run.watch` from `watches.txt` and `<name>.watch.bin`.
 */
public class WatchTrace private constructor(
    /** Watch name (first column of `watches.txt`). */
    public val name: String,
    /** GBA bus address of the first watched byte (hex second column of `watches.txt`). */
    public val address: Int,
    /** Bytes per record (third column of `watches.txt`). */
    public val length: Int,
    /** Emulated step of the first record (fourth column of `watches.txt`). */
    public val firstStep: Int,
    /** Read-only backing bytes: either a wrapped array or a memory-mapped `.watch.bin` file. */
    private val buffer: ByteBuffer,
) {
    /**
     * Wraps an in-memory `.watch.bin` array.
     *
     * @param name watch name (`watches.txt` column 1)
     * @param address GBA bus address of the first watched byte
     * @param length bytes per record
     * @param firstStep emulated step of the first record
     * @param data the `.watch.bin` bytes: the records back to back, each [length] bytes
     */
    public constructor(
        name: String,
        address: Int,
        length: Int,
        firstStep: Int,
        data: ByteArray,
    ) : this(name, address, length, firstStep, ByteBuffer.wrap(data))

    /** Step of the last record. */
    public val lastStep: Int = firstStep + buffer.capacity() / length - 1

    /** Copy of the record after step [step] (`step` in `firstStep..lastStep`). */
    public fun step(step: Int): ByteArray {
        val offset = base(step)
        val out = ByteArray(length)
        buffer.get(offset, out, 0, length)
        return out
    }

    /** Unsigned byte at [offset] of the record after step [step]. */
    public fun u8(step: Int, offset: Int): Int = buffer.get(at(step, offset)).toInt() and 0xFF

    /** Little-endian unsigned 16-bit value at [offset] of the record after step [step]. */
    public fun u16(step: Int, offset: Int): Int = u8(step, offset) or (u8(step, offset + 1) shl 8)

    /** Little-endian 32-bit word at [offset] of the record after step [step]. */
    public fun u32(step: Int, offset: Int): Int = u16(step, offset) or (u16(step, offset + 2) shl 16)

    /** Offset in [buffer] where the record after step [step] begins; checks the step range. */
    private fun base(step: Int): Int {
        require(step in firstStep..lastStep) { "step $step outside $firstStep..$lastStep of watch $name" }
        return (step - firstStep) * length
    }

    /** Offset in [buffer] of byte [offset] of the record after step [step]; checks both ranges. */
    private fun at(step: Int, offset: Int): Int {
        require(offset in 0 until length) { "offset $offset outside watch $name length $length" }
        return base(step) + offset
    }

    internal companion object {
        /**
         * Memory-maps [file] read-only (0 heap bytes; OS file descriptor closes with the channel).
         */
        internal fun fromFile(
            name: String,
            address: Int,
            length: Int,
            firstStep: Int,
            file: File,
        ): WatchTrace {
            val mapped = FileChannel.open(file.toPath(), StandardOpenOption.READ).use { ch ->
                val size = ch.size()
                check(size <= Int.MAX_VALUE) { "watch $name exceeds 2 GiB ($size bytes)" }
                ch.map(FileChannel.MapMode.READ_ONLY, 0, size)
            }
            return WatchTrace(name, address, length, firstStep, mapped)
        }
    }
}
