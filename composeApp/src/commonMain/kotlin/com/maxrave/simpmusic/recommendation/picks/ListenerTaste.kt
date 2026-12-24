package com.maxrave.simpmusic.recommendation.picks

import com.maxrave.simpmusic.podcast.SpokenLanguage
import com.maxrave.simpmusic.recommendation.SimilarMix
import com.maxrave.simpmusic.recommendation.engine.Clusters
import com.maxrave.simpmusic.recommendation.engine.Scenes
import com.maxrave.simpmusic.recommendation.engine.TasteGroup
import com.maxrave.simpmusic.recommendation.engine.Walk

/** An artist the listener likes, with one of their songs to find the right person by (names are shared). */
data class LikedArtist(
    val key: String,
    val name: String,
    /** How much, 0..1. */
    val weight: Double,
    val song: String? = null,
    val songSeconds: Int? = null,
    val deezerId: Long? = null,
)

/** What is known of a listener, in the shape a whole playlist is judged by. */
class ListenerTaste(
    /** Best liked first. */
    val liked: List<LikedArtist>,
    /** The listener's artists by what they have in common, the heaviest group first. */
    val groups: List<TasteGroup>,
    /** How near every artist on the map is, 0..1: the listener's own are nearest, artists nobody of theirs leads to are absent. */
    private val nearness: Map<String, Double>,
    private val refused: Set<String>,
    /** [SimilarMix.trackKey] of the songs played before, and of those hidden. */
    private val playedKeys: Set<String>,
    /** The share of the listener's own songs in each language, by the words of their titles. */
    val languages: Map<SpokenLanguage, Double>,
    private val canonical: (String) -> String = { it },
) {
    private val likedByKey = liked.associateBy { it.key }
    private val groupOf = groups.flatMapIndexed { index, group -> group.artists.map { it to index } }.toMap()

    /** One name in two alphabets has one skeleton: "شادمهر عقیلی" is "Shadmehr Aghili". Short ones say too little. */
    private val likedBySkeleton = liked.associateBy { SimilarMix.skeleton(it.name) }.filterKeys { it.length >= MIN_SKELETON }

    val isEmpty: Boolean get() = liked.isEmpty()

    fun likedArtist(name: String): LikedArtist? = likedByKey[canonical(SimilarMix.key(name))] ?: likedBySkeleton[SimilarMix.skeleton(name).takeIf { it.length >= MIN_SKELETON }]

    fun isRefused(name: String): Boolean = canonical(SimilarMix.key(name)) in refused

    /** 0 for an artist the map does not lead to. */
    fun nearness(name: String): Double = likedArtist(name)?.let { nearness[it.key] ?: OWN_ARTIST } ?: nearness[canonical(SimilarMix.key(name))] ?: 0.0

    fun groupOf(artist: LikedArtist): Int? = groupOf[artist.key]

    fun hasPlayed(
        artist: String,
        title: String,
    ): Boolean = SimilarMix.trackKey(artist, title) in playedKeys

    companion object {
        /**
         * From the artists the listener likes ([liked], best first) and the map of who is played with whom.
         * An artist outside every scene the listener listens to is far even when a link leads there: a
         * Persian listener's map reaches a few Turkish and Arab stars, and playlists full of them.
         */
        fun of(
            liked: List<LikedArtist>,
            adjacency: Map<String, List<Pair<String, Double>>>,
            refused: Set<String>,
            playedKeys: Set<String>,
            titles: List<String>,
            canonical: (String) -> String = { it },
        ): ListenerTaste {
            val weights = liked.map { it.key to it.weight }
            val scores = Walk.score(adjacency, weights.toMap(), refused.associateWith { 1.0 })
            val scenes = Scenes.of(adjacency)
            val inScenes = HashMap<String?, Double>()
            weights.forEach { (key, weight) -> scenes[key]?.let { inScenes[it] = (inScenes[it] ?: 0.0) + weight } }
            val all = inScenes.values.sum()
            val own = inScenes.filterValues { it >= all * HOME_SCENE }.keys
            val home = own + neighbours(scenes, adjacency, own)

            val nearness = HashMap<String, Double>()
            val mine = weights.mapTo(HashSet()) { it.first }
            val others = scores.entries.filter { it.value > 0 && it.key !in mine && it.key !in refused }.sortedByDescending { it.value }.take(REACH)
            others.forEachIndexed { rank, (key, _) ->
                val near = NEAREST - (NEAREST - FARTHEST) * rank / REACH
                nearness[key] = if (home.isEmpty() || scenes[key] in home) near else near * OTHER_SCENE
            }
            val most = weights.maxOfOrNull { it.second }?.takeIf { it > 0 } ?: 1.0
            weights.forEach { (key, weight) -> nearness[key] = OWN_ARTIST + (1 - OWN_ARTIST) * (weight / most) }

            val spoken = titles.mapNotNull { SpokenLanguage.of(it) }
            return ListenerTaste(
                liked = liked,
                groups = Clusters.groups(weights, adjacency),
                nearness = nearness,
                refused = refused,
                playedKeys = playedKeys,
                languages = spoken.groupingBy { it }.eachCount().mapValues { it.value.toDouble() / spoken.size },
                canonical = canonical,
            )
        }

        /**
         * The scenes that are really part of the listener's own: a good share of their links lead there. Indie
         * rock falls into a dozen of them; Turkish pop, linked to Persian by a few stars, stays apart.
         */
        private fun neighbours(
            scenes: Map<String, String>,
            adjacency: Map<String, List<Pair<String, Double>>>,
            own: Set<String?>,
        ): Set<String> {
            val total = HashMap<String, Double>()
            val toOwn = HashMap<String, Double>()

            fun count(
                scene: String,
                other: String,
                strength: Double,
            ) {
                total[scene] = (total[scene] ?: 0.0) + strength
                if (other in own) toOwn[scene] = (toOwn[scene] ?: 0.0) + strength
            }
            for ((from, links) in adjacency) {
                val a = scenes[from] ?: continue
                for ((to, strength) in links) {
                    val b = scenes[to] ?: continue
                    count(a, b, strength)
                    if (a != b) count(b, a, strength)
                }
            }
            return total.keys.filterTo(HashSet()) { it !in own && (toOwn[it] ?: 0.0) >= total.getValue(it) * CLOSE_SCENE }
        }

        private const val MIN_SKELETON = 5
        private const val CLOSE_SCENE = 0.12
        private const val HOME_SCENE = 0.08
        private const val REACH = 900
        private const val OWN_ARTIST = 0.8
        private const val NEAREST = 0.75
        private const val FARTHEST = 0.25
        private const val OTHER_SCENE = 0.2
    }
}
