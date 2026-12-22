package com.drdisagree.teledrive.core.library

import com.drdisagree.teledrive.core.library.LibretroCovers.Companion.titleWords
import java.util.zip.GZIPInputStream

/** Where a game was sold, as `sets.tsv.gz` marks it. */
enum class SetRegion(val mark: Char?) { ALL(null), USA('U'), EUROPE('E'), JAPAN('J') }

data class SetGame(val title: String, val regions: String)

/** The official games of one system and the date of the public list they come from. */
data class GameSet(val version: String, val games: List<SetGame>) {
    fun of(region: SetRegion): List<SetGame> =
        region.mark?.let { mark -> games.filter { mark in it.regions } } ?: games

    /** American releases when the system had them; otherwise everything. */
    val defaultRegion: SetRegion
        get() = if (games.count { 'U' in it.regions } * 10 >= games.size) SetRegion.USA else SetRegion.ALL
}

/**
 * The full set of each system (`tools/biblioteca/gerar_sets.py`: No-Intro and Redump lists from
 * libretro-database, CC-BY-SA-4.0), compared by title with what the library has. Only informs.
 */
object GameSets {
    private val table: Map<String, GameSet> by lazy {
        val stream = GameSets::class.java.getResourceAsStream("/library/sets.tsv.gz") ?: return@lazy emptyMap()
        val sets = HashMap<String, GameSet>()
        var games = ArrayList<SetGame>()
        GZIPInputStream(stream).bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (line in lines) {
                val (first, second) = line.split('\t', limit = 2).takeIf { it.size == 2 } ?: continue
                if (line.startsWith("#") && second.firstOrNull()?.isDigit() == true) {
                    games = ArrayList()
                    sets[first.drop(1)] = GameSet(second, games)
                } else {
                    games.add(SetGame(first, second))
                }
            }
        }
        sets
    }

    fun of(system: String): GameSet? = table[system.lowercase()]

    /** Not the released game: having one of these does not fill its place in the set. */
    private val NOT_OFFICIAL = Regex(
        "[(\\[](?:[^)\\]]*[\\s,])?(?:Proto|Beta|Demo|Sample|Pirate|Unl|Hack|PD|Homebrew|Aftermarket)\\b", RegexOption.IGNORE_CASE
    )
    private val TRANSLATION_SUFFIX = Regex("[_ ](?:PT-?)?BR$", RegexOption.IGNORE_CASE)

    /**
     * The games of [set] found among [paths] (relative to the system folder). Same title first; then
     * the same words in another order ("007 - GoldenEye"), then a title that only adds a subtitle.
     * The last two count only when there is a single candidate on each side.
     */
    fun owned(set: GameSet, paths: Collection<String>): Set<SetGame> {
        val names = paths.asSequence().flatMap { it.split('/') }.distinct()
            .filterNot(NOT_OFFICIAL::containsMatchIn)
            .map { TRANSLATION_SUFFIX.replace(LibraryScanner.stripExtension(it).substringBefore('[').trim(), "") }
            .map { titleWords(it) }.filter { it.isNotEmpty() }.distinctBy { it.joinToString("") }.toList()
        val wanted = set.games.map { game -> game to game.title.split(" ~ ").map(::titleWords) }

        val byKey = names.associateBy { it.joinToString("") }
        val found = LinkedHashSet<SetGame>()
        val used = HashSet<String>()
        for ((game, titles) in wanted) {
            val hits = titles.map { it.joinToString("") }.filter { it in byKey }
            if (hits.isNotEmpty()) { found += game; used += hits }
        }
        fun pair(same: (List<String>, List<String>) -> Boolean) {
            val games = wanted.filter { it.first !in found }
            val left = names.filter { it.joinToString("") !in used }
            val pairs = left.flatMap { name ->
                games.filter { (_, titles) -> titles.any { same(name, it) } }.map { name.joinToString("") to it.first }
            }
            val perName = pairs.groupingBy { it.first }.eachCount()
            val perGame = pairs.groupingBy { it.second }.eachCount()
            for ((name, game) in pairs) {
                if (perName[name] == 1 && perGame[game] == 1) { found += game; used += name }
            }
        }
        pair { a, b -> a.size == b.size && a.size > 1 && a.sorted() == b.sorted() }
        pair { a, b ->
            val (short, long) = if (a.size <= b.size) a to b else b to a
            // "Mega Man" never stands for "Mega Man 2"
            short.size >= 2 && long.size > short.size && long.subList(0, short.size) == short &&
                long[short.size].none(Char::isDigit)
        }
        return found
    }
}
