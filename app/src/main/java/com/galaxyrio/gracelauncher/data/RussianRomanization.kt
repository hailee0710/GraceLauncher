package com.galaxyrio.gracelauncher.data

private const val russianAlphabet = "абвгдеёжзийклмнопрстуфхцчшщъыьэюя"
private val russianLatin = listOf(
    "a", "b", "v", "g", "d", "e", "yo", "zh", "z", "i", "y", "k", "l", "m", "n", "o",
    "p", "r", "s", "t", "u", "f", "kh", "ts", "ch", "sh", "shch", "", "y", "", "e", "yu", "ya",
)
// Android 9's regex engine rejects script properties such as \p{IsCyrillic}; list the
// Cyrillic blocks explicitly so Romanization also works there. Combining marks stay.
private val cyrillicRuns = Regex("[\\u0400-\\u052F\\u2DE0-\\u2DFF\\uA640-\\uA69F\\u1C80-\\u1C8F\\p{M}]+")

/**
 * Readable Russian romanization, including on Android 9, before ICU loses distinctions such as
 * я/а and ч/ц. Latin text is untouched. Runs containing other Cyrillic alphabets fall back to ICU;
 * shared letters alone cannot identify a language unambiguously.
 */
internal fun romanizeRussianLabel(label: String): String = cyrillicRuns.replace(label) { match ->
    val indices = match.value.map { russianAlphabet.indexOf(it.lowercaseChar()) }
    if (indices.any { it < 0 }) match.value else indices.joinToString("") { russianLatin[it] }
}
