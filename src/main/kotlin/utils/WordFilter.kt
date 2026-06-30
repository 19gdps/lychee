package dev.xyze.lychee.utils

private fun readWordFilter(): List<String> = object {}.javaClass
    .getResourceAsStream("/blocked-terms.txt")?.bufferedReader()?.use { reader ->
        reader.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
    } ?: emptyList()

object WordFilter {
    private val wordList by lazy { readWordFilter() }

    fun clean(s: String) = s.filter { it.code in 32..126 || it.code == 8226 }

    fun filter(s: String): String {
        var cleaned = clean(s)

        wordList.forEach { blocked ->
            cleaned = cleaned.replace(blocked, "*".repeat(blocked.length))
        }

        return cleaned
    }

    fun filterAndCheck(s: String): String? {
        val cleaned = clean(s)

        return cleaned.takeUnless {
            wordList.any {
                cleaned.contains(it)
            }
        }
    }
}
