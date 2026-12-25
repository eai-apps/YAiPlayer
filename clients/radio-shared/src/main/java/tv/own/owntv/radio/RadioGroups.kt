// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.radio

/**
 * Order in the radio (owner 25.12, п.308): the genres in seven groups, a genre's stations gathered by country, a
 * country's by kind of music. Radio Browser's own tags are free text, so a station's genre is guessed from them.
 */
object RadioGroups {
    enum class Group(val genres: List<String>) {
        HITS(listOf("popular", "pop", "hiphop", "rnb", "kpop")),
        ERAS(listOf("70s", "80s", "90s", "2000s", "disco", "funk", "oldies")),
        ELECTRONIC(listOf("dance", "house", "techno", "trance", "dnb", "electronic", "synthwave")),
        ROCK(listOf("rock", "metal", "indie", "blues")),
        CALM(listOf("chillout", "lofi", "ambient", "jazz", "classical", "soundtracks")),
        WORLD(listOf("chanson", "latino", "reggae", "folk", "country")),
        TALK(listOf("news", "sport", "comedy", "kids", "christmas")),
    }

    /** Words of a tag → our genre; the narrow kinds come first, «pop» and the plain hits last. */
    private val WORDS: List<Pair<String, List<String>>> = listOf(
        "news" to listOf("news", "talk", "information", "nachrichten", "новост", "разговор", "politic", "public radio", "speech"),
        "sport" to listOf("sport", "football", "спорт"),
        "kids" to listOf("children", "kids", "kinder", "дет"),
        "comedy" to listOf("comedy", "humor", "юмор"),
        "christmas" to listOf("christmas", "xmas", "weihnacht", "новогод"),
        "classical" to listOf("classical", "klassik", "classique", "opera", "orchestra", "классическ"),
        "jazz" to listOf("jazz", "swing", "bossa", "джаз"),
        "blues" to listOf("blues", "блюз"),
        "metal" to listOf("metal", "hard rock", "hardrock", "метал"),
        "chanson" to listOf("chanson", "шансон"),
        "kpop" to listOf("k-pop", "kpop", "j-pop", "jpop", "anime"),
        "reggae" to listOf("reggae", "dancehall", "dub", "ska"),
        "latino" to listOf("latin", "salsa", "bachata", "reggaeton", "cumbia"),
        "country" to listOf("country", "americana"),
        "folk" to listOf("folk", "volksmusik", "schlager", "traditional", "народн"),
        "lofi" to listOf("lofi", "lo-fi"),
        "ambient" to listOf("ambient", "sleep", "meditation", "relax"),
        "chillout" to listOf("chill", "lounge", "easy listening", "downtempo"),
        "soundtracks" to listOf("soundtrack", "film music", "game"),
        "synthwave" to listOf("synthwave", "retrowave", "vaporwave"),
        "dnb" to listOf("drum and bass", "drum & bass", "dnb", "jungle"),
        "techno" to listOf("techno", "minimal"),
        "trance" to listOf("trance"),
        "house" to listOf("house"),
        "hiphop" to listOf("hip hop", "hip-hop", "hiphop", "rap", "рэп"),
        "rnb" to listOf("rnb", "r&b", "soul"),
        "funk" to listOf("funk"),
        "disco" to listOf("disco", "диско"),
        "dance" to listOf("dance", "club", "edm", "танцев"),
        "electronic" to listOf("electro", "электрон"),
        "indie" to listOf("indie", "alternative"),
        "rock" to listOf("rock", "punk", "рок"),
        "70s" to listOf("70s", "70er", "70-"),
        "80s" to listOf("80s", "80er", "80-"),
        "90s" to listOf("90s", "90er", "90-"),
        "2000s" to listOf("2000s", "00s", "2000er"),
        "oldies" to listOf("oldies", "retro", "ретро"),
        "pop" to listOf("pop", "top 40", "top40", "hits", "charts", "эстрада", "поп"),
    )

    /** Our genre of a station, by its first tag that says one; null when none does. */
    fun genreOf(s: RadioStation): String? = s.tags.firstNotNullOfOrNull { raw ->
        val tag = raw.lowercase()
        WORDS.firstOrNull { (_, words) -> words.any { hit(tag, it) } }?.first
    }

    /** Short words must stand on their own: «rap» is not in «trap» … nor «dub» in «dubai». */
    private fun hit(tag: String, word: String): Boolean {
        if (word.length > 4) return word in tag
        var from = tag.indexOf(word)
        while (from >= 0) {
            val end = from + word.length
            val left = from == 0 || !tag[from - 1].isLetterOrDigit()
            val right = end == tag.length || !tag[end].isLetterOrDigit() || !word.last().isLetterOrDigit()
            if (left && (right || word in OPEN)) return true
            from = tag.indexOf(word, from + 1)
        }
        return false
    }

    private val OPEN = setOf("дет", "поп", "рок", "folk", "rock", "news")

    fun groupOf(s: RadioStation): Group? = genreOf(s)?.let { g -> Group.entries.first { g in it.genres } }

    /** Stations of one country; [code] null = the countries with too few stations for a title of their own. */
    data class Country(val code: String?, val stations: List<RadioStation>)

    /** [mine] first, then the countries with more stations; the order inside a country stays (most listened first). */
    fun byCountry(stations: List<RadioStation>, mine: String, least: Int = 3): List<Country> {
        val (big, small) = stations.groupBy { it.countryCode }.entries
            .partition { (code, list) -> code != null && (list.size >= least || code == mine) }
        val titled = big.sortedWith(compareByDescending<Map.Entry<String?, List<RadioStation>>> { it.key == mine }.thenByDescending { it.value.size })
            .map { Country(it.key, it.value) }
        val keep = small.flatMapTo(HashSet()) { e -> e.value.map { it.id } }
        val rest = stations.filter { it.id in keep }
        return if (rest.isEmpty()) titled else titled + Country(null, rest)
    }

    /** A country's stations by kind of music, in the order of the groups; null = no genre in the tags. */
    fun byGenre(stations: List<RadioStation>): List<Pair<Group?, List<RadioStation>>> {
        val parts = stations.groupBy(::groupOf)
        return Group.entries.mapNotNull { g -> parts[g]?.let { g to it } } + listOfNotNull(parts[null]?.let { null to it })
    }
}
