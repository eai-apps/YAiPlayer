// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.util

/**
 * Owner 13.12 (п.202): regular expressions compiled once. A `Regex("…")` written inside a function compiles a
 * java.util.regex.Pattern on every call; channel-name parsing runs that per row during composition and the
 * box's main-thread watchdog caught `Pattern.compile` stalls of 750–870 ms while scrolling a 4000-channel list.
 */
object Regexes {
    /** Runs of whitespace. */
    val SPACES = Regex("""\s+""")
    /** Two or more whitespace characters. */
    val SPACES2 = Regex("""\s{2,}""")
    /** Anything that is not a letter or digit (word splitting). */
    val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
    /** Combining marks (after NFD). */
    val MARKS = Regex("\\p{M}+")
    /** Anything not a letter, digit or plus. */
    val NON_WORD_PLUS = Regex("[^\\p{L}\\p{N}+]")
    /** A bracketed tag like " [ua]". */
    val BRACKET_TAG = Regex("""\s*\[[^\]]*\]""")
}
