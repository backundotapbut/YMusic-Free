package com.ymusicfree.data

import com.ymusicfree.data.model.Track

/**
 * Разбор и проверка поискового запроса по метаданным трека.
 *
 * Правила:
 *  - по умолчанию весь запрос — пересечение (И): все слова ищутся вместе, а разделителями
 *    служат пробел, запятая, дефис, тире и любые другие знаки препинания;
 *  - если в запросе встречается знак объединения (ИЛИ, по умолчанию «/»), запрос делится
 *    на альтернативы: «a / b» найдёт трек, где есть «a» или «b»;
 *  - знаки объединения/пересечения задаются слитно, например «/,|»; буквы, цифры и
 *    пробелы игнорируются и знаками быть не могут;
 *  - регистр, «ё/е» и любые знаки препинания (дефис, тире, кавычки, скобки, точки)
 *    не важны, поэтому работают шаблоны «автор - трек», «трек - автор» и без знаков;
 *  - в метаданные входят название, исполнители и альбомы как в подменённом виде,
 *    так и в исходном (до подмены) — трек находится и по оригиналу, и по подмене.
 */
object SearchMatcher {
    const val DEFAULT_UNION_SEPARATORS = "/"
    const val DEFAULT_INTERSECTION_SEPARATORS = ""

    /** Значимая часть запроса: один вариант (ИЛИ) — набор слов, которые должны найтись все. */
    data class Alternative(val tokens: List<String>, val compact: String)

    /** Разобранный запрос. Пустой список альтернатив — запрос без значимых слов. */
    data class ParsedQuery(val alternatives: List<Alternative>) {
        val isEmpty: Boolean get() = alternatives.isEmpty()

        fun matches(normalizedHaystack: String, compactHaystack: String): Boolean {
            for (alternative in alternatives) {
                if (alternative.tokens.all { normalizedHaystack.contains(it) }) return true
                // Слитное написание без пробелов/знаков: «linkinpark» ↔ «Linkin Park».
                if (alternative.compact.isNotEmpty() && compactHaystack.contains(alternative.compact)) {
                    return true
                }
            }
            return false
        }
    }

    /**
     * Знаки-разделители из строки настроек. Разрешены только знаки препинания/символы,
     * записанные слитно: буквы, цифры и пробелы отбрасываются.
     */
    fun separatorChars(spec: String): Set<Char> =
        sanitizeSeparators(spec).toSet()

    /** Оставляет в строке настроек только допустимые знаки-разделители, без повторов. */
    fun sanitizeSeparators(spec: String): String {
        val out = StringBuilder()
        for (ch in spec) {
            if (ch.isWhitespace() || ch.isLetterOrDigit()) continue
            if (out.indexOf(ch.toString()) >= 0) continue
            out.append(ch)
        }
        return out.toString()
    }

    /** Сырые альтернативы запроса (до нормализации) — нужны для запросов к API. */
    fun rawAlternatives(query: String, unionSeparators: Set<Char>): List<String> {
        if (query.isBlank()) return emptyList()
        if (unionSeparators.isEmpty()) return listOf(query.trim()).filter { it.isNotBlank() }
        return splitBy(query, unionSeparators).map { it.trim() }.filter { it.isNotBlank() }
    }

    /**
     * Разбирает запрос. [intersectionSpec] оставлен для совместимости с настройками:
     * любые знаки препинания и так разделяют слова на условия И (пересечение),
     * поэтому дополнительные знаки пересечения ничего не меняют.
     */
    @Suppress("UNUSED_PARAMETER")
    fun parse(query: String, unionSpec: String, intersectionSpec: String): ParsedQuery {
        val union = separatorChars(unionSpec)
        val raw = rawAlternatives(query, union)
        if (raw.isEmpty()) return ParsedQuery(emptyList())
        val alternatives = raw.mapNotNull { part ->
            val normalized = normalize(part)
            if (normalized.isEmpty()) return@mapNotNull null
            val tokens = normalized.split(' ').filter { it.isNotEmpty() }.distinct()
            if (tokens.isEmpty()) null else Alternative(tokens, tokens.joinToString(""))
        }
        return ParsedQuery(alternatives)
    }

    /** Приводит текст к нижнему регистру, заменяет «ё» на «е» и любые знаки — на пробелы. */
    fun normalize(text: String): String {
        val out = StringBuilder(text.length)
        var needSpace = false
        for (raw in text) {
            val ch = if (raw == 'ё' || raw == 'Ё') 'е' else raw
            if (ch.isLetterOrDigit()) {
                if (needSpace && out.isNotEmpty()) out.append(' ')
                out.append(ch.lowercaseChar())
                needSpace = false
            } else {
                needSpace = true
            }
        }
        return out.toString()
    }

    /** Единый текст метаданных трека: подменённые и исходные название/исполнители/альбомы. */
    fun haystack(track: Track): String = buildString {
        append(track.title)
        track.sourceTitle?.takeIf { it.isNotBlank() }?.let { append(' ').append(it) }
        track.artists.forEach { append(' ').append(it.name) }
        track.sourceArtistNames?.takeIf { it.isNotBlank() }?.let { append(' ').append(it) }
        track.albums.forEach { append(' ').append(it.title) }
        track.sourceAlbumTitles?.takeIf { it.isNotBlank() }?.let { append(' ').append(it) }
    }

    fun normalizedHaystack(track: Track): String = normalize(haystack(track))

    fun matches(query: ParsedQuery, track: Track): Boolean {
        if (query.isEmpty) return false
        val normalized = normalizedHaystack(track)
        return query.matches(normalized, normalized.replace(" ", ""))
    }

    private fun splitBy(text: String, separators: Set<Char>): List<String> {
        val result = ArrayList<String>()
        val current = StringBuilder()
        for (ch in text) {
            if (ch in separators) {
                if (current.isNotEmpty()) {
                    result += current.toString()
                    current.setLength(0)
                }
            } else {
                current.append(ch)
            }
        }
        if (current.isNotEmpty()) result += current.toString()
        return result
    }
}
