package fe8.data

import gba.data.JsonReader
import gba.vfs.VirtualFileSystem

/**
 * Immutable, pre-decoded repository of game text messages loaded once from VFS JSON documents
 * (`text/<language>/messages.json`) or the ROM Huffman message table.
 *
 * Indexed lookups ([message], [messageOrNull]) are O(1) array reads with **0 B/frame** steady-state
 * allocations. Key lookups ([messageByKey]) resolve symbolic `MSG_XXX` IDs for mod authors and
 * tooling.
 *
 * Spec: `src/bmlib.c` (`GetStringFromIndex`), `src/scene.c` (`TalkInterpret`).
 */
public class TextRepo(
    /** Language tag for this repository (for example `"en"`). */
    public val language: String,
    messages: Array<String>,
    private val keyToIndex: Map<String, Int> = buildDefaultKeyMap(messages.size),
) {
    private val table: Array<String> = messages.copyOf()

    /** Number of message slots in this repository (valid IDs are `0 until count`). */
    public val count: Int get() = table.size

    /**
     * Returns the decoded tagged text for numeric message [id], or `""` if [id] is out of range.
     *
     * Plain unmasked IDs are used; callers must pass the real message index rather than a masked
     * legacy integer.
     */
    public fun message(id: Int): String =
        if (id in table.indices) table[id] else ""

    /** Returns the decoded tagged text for numeric message [id], or `null` if out of range. */
    public fun messageOrNull(id: Int): String? =
        if (id in table.indices) table[id] else null

    /** Returns true if numeric message [id] exists within this repository. */
    public fun hasMessage(id: Int): Boolean = id in table.indices

    /** Returns the decoded tagged text for symbolic [key] (for example `"MSG_002"`), or `null`. */
    public fun messageByKey(key: String): String? {
        val index = keyToIndex[key] ?: return null
        return messageOrNull(index)
    }

    /** Returns the numeric message index registered for symbolic [key], or `-1` if absent. */
    public fun indexOfKey(key: String): Int = keyToIndex[key] ?: -1

    /** Internal backing table used by same-module loaders when applying override layers. */
    internal val rawMessages: Array<String> get() = table

    /** Internal key map used by same-module loaders when applying override layers. */
    internal val rawKeyToIndex: Map<String, Int> get() = keyToIndex

    /** Loaders and path helpers for [TextRepo]. */
    public companion object {
        /** Default extracted language directory (`text/en/messages.json`). */
        public const val DEFAULT_LANGUAGE: String = "en"

        /** Returns the base message file path for [language]. */
        public fun messagesPath(language: String = DEFAULT_LANGUAGE): String =
            "text/$language/messages.json"

        /** Returns the partial override patch path for [language]. */
        public fun overridesPath(language: String = DEFAULT_LANGUAGE): String =
            "text/$language/overrides.json"

        /** Returns true if [vfs] provides a base `text/<language>/messages.json` document. */
        public fun hasBaseMessages(
            vfs: VirtualFileSystem,
            language: String = DEFAULT_LANGUAGE,
        ): Boolean = vfs.resolve(messagesPath(language)) != null

        /**
         * Loads a [TextRepo] from `text/<language>/messages.json` in [vfs] and merges any
         * bottom-to-top partial patch layers from `text/<language>/overrides.json`.
         *
         * In `overrides.json`, entries inside `"entries"` match existing rows by `"id"` (for
         * example `"MSG_002"`) or numeric `"index"`. New keys are appended after the base table.
         */
        public fun load(
            vfs: VirtualFileSystem,
            language: String = DEFAULT_LANGUAGE,
        ): TextRepo {
            val baseDoc = JsonReader.parse(vfs.readText(messagesPath(language))).asObject()
            val rawEntries = (baseDoc["entries"] as? List<*>)
                ?: throw IllegalArgumentException(
                    "${messagesPath(language)}: missing 'entries' array",
                )
            val messages = ArrayList<String>(rawEntries.size)
            val keyToIndex = LinkedHashMap<String, Int>(rawEntries.size * 2)
            for (i in rawEntries.indices) {
                val obj = rawEntries[i].asObject()
                val key = obj["id"] as? String ?: formatMessageKey(i)
                val text = obj["text"] as? String ?: ""
                keyToIndex[key] = i
                messages.add(text)
            }
            val base = TextRepo(language, messages.toTypedArray(), keyToIndex)
            return applyOverrides(base, vfs, language)
        }

        /**
         * Applies any partial patch layers from `text/<language>/overrides.json` in [vfs] on top
         * of [base], returning [base] unchanged when no override layers exist.
         */
        public fun applyOverrides(
            base: TextRepo,
            vfs: VirtualFileSystem,
            language: String = base.language,
        ): TextRepo {
            val path = VirtualFileSystem.normalize(overridesPath(language))
            val patchLayers = vfs.stack.filter { it.exists(path) }
            if (patchLayers.isEmpty()) return base

            val messages = base.rawMessages.toMutableList()
            val keyToIndex = LinkedHashMap(base.rawKeyToIndex)
            for (layer in patchLayers) {
                val doc = JsonReader.parse(layer.read(path).decodeToString()).asObject()
                val patches = doc["entries"] as? List<*> ?: continue
                for (raw in patches) {
                    val patch = raw.asObject()
                    val text = patch["text"] as? String ?: throw IllegalArgumentException(
                        "$path (${layer.origin}): entry missing string 'text'",
                    )
                    val key = patch["id"] as? String
                    val explicitIndex = (patch["index"] as? Number)?.toInt()
                    val targetIndex = when {
                        explicitIndex != null -> explicitIndex
                        key != null -> keyToIndex[key]
                        else -> throw IllegalArgumentException(
                            "$path (${layer.origin}): entry missing 'id' or 'index'",
                        )
                    }
                    if (targetIndex != null) {
                        require(targetIndex >= 0) {
                            "$path (${layer.origin}): negative message index $targetIndex"
                        }
                        while (messages.size <= targetIndex) messages.add("")
                        messages[targetIndex] = text
                        if (key != null) keyToIndex[key] = targetIndex
                    } else if (key != null) {
                        val nextIdx = messages.size
                        messages.add(text)
                        keyToIndex[key] = nextIdx
                    }
                }
            }
            return TextRepo(language, messages.toTypedArray(), keyToIndex)
        }

        /** Formats a vanilla numeric message ID using the `MSG_XXX` uppercase hex convention. */
        public fun formatMessageKey(index: Int): String =
            "MSG_${index.toUInt().toString(16).uppercase().padStart(3, '0')}"

        private fun buildDefaultKeyMap(size: Int): Map<String, Int> {
            val map = HashMap<String, Int>(size * 2)
            for (i in 0 until size) {
                map[formatMessageKey(i)] = i
            }
            return map
        }

        @Suppress("UNCHECKED_CAST")
        private fun Any?.asObject(): Map<String, Any?> =
            this as? Map<String, Any?> ?: throw IllegalArgumentException("Expected JSON object")
    }
}

