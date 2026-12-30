package io.github.kdroidfilter.seforimapp.core.acronyms

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.kdroidfilter.seforimlibrary.core.text.HebrewTextUtils
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.databasesDir
import io.github.vinceglb.filekit.path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File

/** An acronym as found, without the letters joined before it (ושו״ע → שו״ע), and its meanings, the likeliest first. */
data class AcronymMeanings(
    val acronym: String,
    val meanings: List<String>,
)

/** A list of ראשי תיבות: each one's meanings, by its letters. */
class AcronymDictionary(
    entries: Map<String, List<String>>,
) {
    private val byLetters: Map<String, List<String>> =
        buildMap<String, List<String>> {
            entries.forEach { (acronym, meanings) ->
                merge(letters(acronym), meanings) { a, b -> (a + b).distinct() }
            }
        }

    /** What [text] stands for, when it is one acronym (it has a gershayim before its last letter) known to the list. */
    fun lookup(text: String): AcronymMeanings? {
        val word = acronymIn(text) ?: return null
        // ושו״ע, שברמב״ם: up to two joined letters, kept only when the word as it is isn't in the list
        for (joined in 0..MAX_JOINED) {
            if (!word.take(joined).all { it in JOINED_LETTERS }) break
            val rest = word.drop(joined)
            val letters = letters(rest)
            if (letters.length < 2 || !GERSHAYIM.containsMatchIn(rest)) break
            byLetters[letters]?.takeIf { it.isNotEmpty() }?.let { return AcronymMeanings(rest.replace('"', '״'), it) }
        }
        return null
    }

    companion object {
        private const val MAX_JOINED = 2
        private const val JOINED_LETTERS = "ובכלמהשד"
        private val GERSHAYIM = Regex("""[א-ת]"[א-ת]$""")
        private val NOT_LETTER = Regex("[^א-ת]")

        private fun letters(word: String) = HebrewTextUtils.removeAllDiacritics(word).replace(NOT_LETTER, "")

        /** The one acronym [text] is, its punctuation around and nikud left out, its gershayim written ". */
        fun acronymIn(text: String): String? =
            HebrewTextUtils
                .removeAllDiacritics(text)
                .replace("''", "\"")
                .replace("׳׳", "\"")
                .replace(Regex("[״“”„]"), "\"")
                .trim { it !in 'א'..'ת' }
                .takeIf { word -> GERSHAYIM.containsMatchIn(word) && word.none(Char::isWhitespace) }
    }
}

/**
 * The user's list of ראשי תיבות: `acronyms.json` beside the library's databases, {"ע\"ש": ["עיין שם", …]}. Without that
 * file nothing is offered. Read once, when a first acronym is selected.
 */
object Acronyms {
    /** A Compose state: a menu already open shows the meanings as soon as the list is read. */
    var dictionary by mutableStateOf<AcronymDictionary?>(null)
        private set
    private var tried = false
    private val reading = Mutex()

    suspend fun load(): Unit =
        reading.withLock {
            if (tried) return
            tried = true
            dictionary = withContext(Dispatchers.IO) { read(File(FileKit.databasesDir.path, FILE_NAME)) }
        }

    internal fun read(file: File): AcronymDictionary? =
        runCatching {
            file.takeIf { it.isFile }?.let {
                val entries = MapSerializer(String.serializer(), ListSerializer(String.serializer()))
                AcronymDictionary(Json.decodeFromString(entries, it.readText()))
            }
        }.getOrNull()

    private const val FILE_NAME = "acronyms.json"
}
