package com.abdullah.snapgrab.core

/**
 * Decides which playlist entries are worth queueing, with the same notion of "the same
 * video" as the single-video warning ([DownloadKey]).
 *
 * A batch cannot stop and ask per video the way the single-video picker does, so a
 * repeat is skipped and the user is told how many and why. Three kinds of repeat:
 * already saved, already queued/downloading/paused (resuming that row is the way to
 * finish it, not a second copy), and the same video twice in the selection itself.
 */
object PlaylistDedup {

    enum class SkipReason { ALREADY_SAVED, IN_PROGRESS, REPEATED }

    data class Result(
        val toQueue: List<PlaylistEntry>,
        val skipped: Map<SkipReason, Int>,
    ) {
        val skippedCount: Int get() = skipped.values.sum()
    }

    fun partition(
        entries: List<PlaylistEntry>,
        savedKeys: Set<String>,
        inProgressKeys: Set<String>,
    ): Result {
        val toQueue = mutableListOf<PlaylistEntry>()
        val skipped = mutableMapOf<SkipReason, Int>()
        val seen = mutableSetOf<String>()

        for (entry in entries) {
            val key = DownloadKey.normalize(entry.url)
            // A link that reduces to nothing cannot be compared, so it is never called a
            // duplicate of anything.
            if (key.isBlank()) {
                toQueue += entry
                continue
            }
            val reason = when {
                key in savedKeys -> SkipReason.ALREADY_SAVED
                key in inProgressKeys -> SkipReason.IN_PROGRESS
                !seen.add(key) -> SkipReason.REPEATED
                else -> null
            }
            if (reason == null) {
                toQueue += entry
            } else {
                // Recorded as seen either way, so a second copy of a saved video is
                // counted once as "already saved", not again as "repeated".
                seen += key
                skipped[reason] = (skipped[reason] ?: 0) + 1
            }
        }
        return Result(toQueue, skipped)
    }
}
