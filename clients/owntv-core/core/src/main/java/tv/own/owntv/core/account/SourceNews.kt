// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.account

/** What is new in a source since the last look (SYNC_API §17). Plain Kotlin, tested on its own. */
internal object SourceNews {
    const val MAX = 50

    /** [addedAt]: the provider's own date, when it gives one. */
    class Item(val name: String, val addedAt: Long? = null)

    /** A dated item older than this before the last look is a page fetched late, not a new title. */
    private const val SLACK_MS = 3L * 24 * 3600_000L

    fun key(name: String): Int = name.trim().lowercase().hashCode()

    /** Nothing on the first look ([seen] empty): a source just added is not all «new». */
    fun fresh(items: List<Item>, seen: Set<Int>, lookedAt: Long): List<String> {
        if (seen.isEmpty()) return emptyList()
        return items.asSequence()
            .filter { key(it.name) !in seen && (it.addedAt == null || it.addedAt <= 0 || it.addedAt > lookedAt - SLACK_MS) }
            .map { it.name.trim().take(80) }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX)
            .toList()
    }
}
