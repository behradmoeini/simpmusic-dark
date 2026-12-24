package com.maxrave.simpmusic.library.link

/** How a followed playlist is kept equal to its original without undoing what its owner did here. Pure. */
internal object FollowRules {
    /**
     * The original's songs after a new reading. A reading that stopped half way, or came back empty, never
     * takes songs away: what it did not get to is kept, after what it did.
     */
    fun merge(
        known: List<SourceSong>,
        read: List<SourceSong>,
        complete: Boolean,
    ): List<SourceSong> {
        if (complete && read.isNotEmpty()) return read
        val seen = read.mapTo(HashSet()) { it.key }
        return read + known.filter { it.key !in seen }
    }

    /** Songs of the original taken out here by hand: put in last time, gone now. One that is back is forgiven. */
    fun removedByHand(
        removed: Set<String>,
        written: List<String>,
        current: List<String>,
    ): Set<String> {
        val here = current.toHashSet()
        return (removed + written).filterTo(LinkedHashSet()) { it !in here }
    }

    /**
     * What the playlist should hold: the original's songs in its order, without those taken out by hand;
     * after them the songs that were added here by hand, in the order they are in.
     */
    fun order(
        original: List<String>,
        removed: Set<String>,
        written: List<String>,
        current: List<String>,
    ): List<String> {
        val ours = written.toHashSet()
        return (original.filter { it !in removed } + current.filter { it !in ours }).distinct()
    }
}
