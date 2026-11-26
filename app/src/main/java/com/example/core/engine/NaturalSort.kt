package com.example.core.engine

/**
 * Tri naturel alphanumérique fidèle à utils/natural_sort.py et grouping.py
 * Exemple : ["10.jpg", "2.jpg", "1.jpg"] -> ["1.jpg", "2.jpg", "10.jpg"]
 */
object NaturalSort {

    private val SPLIT_REGEX = Regex("(\\d+)")

    private sealed interface SortToken : Comparable<SortToken> {
        data class Num(val value: java.math.BigInteger, val rawLength: Int) : SortToken {
            override fun compareTo(other: SortToken): Int = when (other) {
                is Num -> {
                    val cmp = value.compareTo(other.value)
                    if (cmp != 0) cmp else rawLength.compareTo(other.rawLength)
                }
                is Text -> -1
            }
        }

        data class Text(val value: String) : SortToken {
            override fun compareTo(other: SortToken): Int = when (other) {
                is Text -> value.compareTo(other.value)
                is Num -> 1
            }
        }
    }

    private fun tokenize(input: String): List<SortToken> {
        val tokens = mutableListOf<SortToken>()
        var lastIndex = 0
        for (match in SPLIT_REGEX.findAll(input)) {
            if (match.range.first > lastIndex) {
                tokens.add(SortToken.Text(input.substring(lastIndex, match.range.first).lowercase()))
            }
            val numStr = match.value
            val bigInt = numStr.toBigIntegerOrNull() ?: java.math.BigInteger.ZERO
            tokens.add(SortToken.Num(bigInt, numStr.length))
            lastIndex = match.range.last + 1
        }
        if (lastIndex < input.length) {
            tokens.add(SortToken.Text(input.substring(lastIndex).lowercase()))
        }
        return tokens
    }

    fun compareStrings(a: String, b: String): Int {
        val ta = tokenize(a)
        val tb = tokenize(b)
        val minSize = minOf(ta.size, tb.size)
        for (i in 0 until minSize) {
            val cmp = ta[i].compareTo(tb[i])
            if (cmp != 0) return cmp
        }
        return ta.size.compareTo(tb.size)
    }

    fun <T> sortBy(items: List<T>, selector: (T) -> String): List<T> =
        items.sortedWith { a, b -> compareStrings(selector(a), selector(b)) }
}
