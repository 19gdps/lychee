package dev.xyze.lychee.utils

private fun readWordFilter(): List<String> = object {}.javaClass
    .getResourceAsStream("/blocked-terms.txt")?.bufferedReader()?.use { reader ->
        reader.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
    } ?: emptyList()

object WordFilter {
    private val wordList = readWordFilter()

    fun filter(s: String): String {
        var cleaned = s.filter { it.code in 32..126 || it.code == 8226 }

        wordList.forEach { blocked ->
            cleaned = cleaned.replace(blocked, "*".repeat(blocked.length))
        }

        return cleaned
    }

    fun filterAndCheck(s: String): String? {
        val cleaned = s.filter { it.code in 32..126 || it.code == 8226 }

        return cleaned.takeUnless {
            wordList.any {
                cleaned.contains(it)
            }
        }
    }
}
