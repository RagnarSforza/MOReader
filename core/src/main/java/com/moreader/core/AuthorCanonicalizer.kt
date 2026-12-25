package com.moreader.core

import kotlin.math.abs
import kotlin.math.min

data class AuthorCluster(
    val displayName: String,
    val rawVariants: Set<String>
) {
    fun matchesAny(bookAuthors: List<String>): Boolean =
        bookAuthors.any { raw ->
            val trimmed = raw.trim()
            trimmed in rawVariants || AuthorCanonicalizer.areSameAuthor(displayName, trimmed)
        }
}

/**
 * Дедупликация и канонизация имён авторов:
 * - регистр, пробелы, пунктуация, ё/е;
 * - перестановка слов («Имя Фамилия» <-> «Фамилия Имя»);
 * - отчество / middle name («Roger Joseph Zelazny» <-> «Roger Zelazny», «Ursula Kroeber Le Guin» <-> «Ursula Le Guin»);
 * - опечатки / перестановки букв (Дамерау-Левенштейн == 1, например «Le Giun» <-> «Le Guin»).
 */
object AuthorCanonicalizer {

    fun normalizeText(raw: String): String =
        raw.lowercase()
            .replace('ё', 'е')
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()

    fun significantTokens(raw: String): Set<String> {
        val all = normalizeText(raw).split(' ').filter { it.isNotEmpty() }
        val multi = all.filter { it.length >= 2 }.toSet()
        return multi.ifEmpty { all.toSet() }
    }

    fun areSameAuthor(first: String, second: String): Boolean {
        val normA = normalizeText(first)
        val normB = normalizeText(second)
        if (normA.isEmpty() || normB.isEmpty()) return false
        if (normA == normB) return true

        val tokensA = significantTokens(first)
        val tokensB = significantTokens(second)
        if (tokensA.isEmpty() || tokensB.isEmpty()) return false
        if (tokensA == tokensB) return true

        val smaller = if (tokensA.size <= tokensB.size) tokensA else tokensB
        val larger = if (tokensA.size <= tokensB.size) tokensB else tokensA

        // Одиночный токен (например, только фамилия или ник) не сливается с составным именем другого автора,
        // чтобы не смешать однофамильцев
        if (smaller.size < 2) {
            val a = smaller.first()
            val b = if (larger.size == 1) larger.first() else return false
            return isSafeTypoMatch(a, b, matchedExactCount = 0)
        }

        // Подмножество токенов (отчество / middle name): все токены короткого имени входят в длинное
        if (smaller.all { it in larger }) return true

        // Нечёткое совпадение с не более чем 1 опечаткой (Дамерау-Левенштейн == 1)
        val exactMatches = smaller.filter { it in larger }.toSet()
        val unmatchedSmall = smaller - exactMatches
        val unmatchedLarge = larger - exactMatches

        // Должен остаться ровно 1 несовпавший токен в коротком имени,
        // и хотя бы 1 значимый токен (>= 3 символов) должен совпасть точно
        if (unmatchedSmall.size != 1) return false
        if (exactMatches.none { it.length >= 3 }) return false

        val typoToken = unmatchedSmall.first()
        return unmatchedLarge.any { candidate ->
            isSafeTypoMatch(typoToken, candidate, matchedExactCount = exactMatches.size)
        }
    }

    /**
     * Группирует сырые строки авторов (с учётом повторений для оценки частоты)
     * в транзитивные кластеры и возвращает отсортированный список без дублей.
     */
    fun clusterAuthors(rawAuthors: Iterable<String>): List<AuthorCluster> {
        val counts = linkedMapOf<String, Int>()
        for (raw in rawAuthors) {
            val cleaned = raw.trim().replace(Regex("\\s+"), " ")
            if (cleaned.isNotEmpty()) {
                counts[cleaned] = (counts[cleaned] ?: 0) + 1
            }
        }
        val unique = counts.keys.toList()
        if (unique.isEmpty()) return emptyList()

        val parent = IntArray(unique.size) { it }
        fun find(x: Int): Int {
            var cur = x
            while (parent[cur] != cur) {
                parent[cur] = parent[parent[cur]]
                cur = parent[cur]
            }
            return cur
        }
        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[rb] = ra
        }

        for (i in unique.indices) {
            for (j in i + 1 until unique.size) {
                if (find(i) != find(j) && areSameAuthor(unique[i], unique[j])) {
                    union(i, j)
                }
            }
        }

        val groups = linkedMapOf<Int, MutableList<String>>()
        for (i in unique.indices) {
            groups.getOrPut(find(i)) { mutableListOf() }.add(unique[i])
        }

        return groups.values.map { members ->
            val rawCanonical = pickCanonicalDisplayName(members, counts)
            val display = formatSurnameFirst(rawCanonical)
            AuthorCluster(displayName = display, rawVariants = members.toSet())
        }.sortedWith(
            compareBy<AuthorCluster> { normalizeText(it.displayName) }
                .thenBy { it.displayName.lowercase() }
        )
    }

    private val surnameParticles = setOf(
        "le", "la", "de", "del", "della", "di", "da", "du", "des",
        "van", "von", "der", "den", "ter", "ten", "st", "st.", "al", "el", "ben", "ibn"
    )
    private val nameSuffixes = setOf("jr", "jr.", "sr", "sr.", "ii", "iii", "iv")

    /**
     * Форматирует имя автора так, чтобы фамилия стояла первой:
     * - «Анатолий Анатольевич Абрамов» -> «Абрамов Анатолий Анатольевич»
     * - «Roger Zelazny» -> «Zelazny Roger»
     * - «Ursula Le Guin» -> «Le Guin Ursula»
     * - «Zelazny, Roger» -> «Zelazny Roger»
     * - «nobody103» -> «nobody103»
     */
    fun formatSurnameFirst(raw: String): String {
        val cleaned = raw.trim().replace(Regex("\\s+"), " ")
        if (cleaned.isEmpty()) return ""

        // Если уже в формате «Фамилия, Имя [Отчество]» — фамилия уже впереди
        val commaIndex = cleaned.indexOf(',')
        if (commaIndex > 0) {
            val surname = cleaned.substring(0, commaIndex).trim()
            val given = cleaned.substring(commaIndex + 1).trim().trimStart(',').trim()
            if (surname.isNotEmpty() && given.isNotEmpty()) {
                return "$surname $given"
            }
        }

        val parts = cleaned.split(' ').filter { it.isNotEmpty() }
        if (parts.size <= 1) return cleaned

        var surnameStart = parts.lastIndex
        // Учитываем суффиксы (Jr., Sr., II, III): «Walter M. Miller Jr.» -> фамилия «Miller Jr.»
        if (parts.size >= 3 && parts.last().lowercase() in nameSuffixes) {
            surnameStart = parts.lastIndex - 1
        }
        // Учитываем фамильные частицы: «Ursula Le Guin» -> фамилия «Le Guin»
        while (surnameStart >= 2 && parts[surnameStart - 1].lowercase() in surnameParticles) {
            surnameStart--
        }

        val surname = parts.subList(surnameStart, parts.size).joinToString(" ")
        val given = parts.subList(0, surnameStart).joinToString(" ")
        return if (given.isEmpty()) surname else "$surname $given"
    }

    fun formatAuthorsSurnameFirst(authors: List<String>): String =
        authors.mapNotNull { formatSurnameFirst(it).ifBlank { null } }.joinToString(", ")

    /**
     * Дедупликация меток (серии, жанры) без учёта регистра, лишних пробелов и ё/е
     * с регистронезависимой сортировкой.
     */
    fun deduplicateLabels(rawLabels: Iterable<String>): List<String> {
        val grouped = linkedMapOf<String, MutableMap<String, Int>>()
        for (raw in rawLabels) {
            val cleaned = raw.trim().replace(Regex("\\s+"), " ")
            if (cleaned.isEmpty()) continue
            val key = normalizeText(cleaned)
            val bucket = grouped.getOrPut(key) { linkedMapOf() }
            bucket[cleaned] = (bucket[cleaned] ?: 0) + 1
        }
        return grouped.values.map { bucket ->
            bucket.entries.sortedWith(
                compareByDescending<Map.Entry<String, Int>> { it.value }
                    .thenByDescending { it.key.firstOrNull()?.isUpperCase() == true }
                    .thenBy { it.key.lowercase() }
            ).first().key
        }.sortedWith(compareBy<String> { normalizeText(it) }.thenBy { it.lowercase() })
    }

    private fun pickCanonicalDisplayName(
        members: List<String>,
        counts: Map<String, Int>
    ): String {
        if (members.size == 1) return members.first()

        // Поддержка каждого токена среди всех вариантов кластера (опечатка имеет поддержку 1, правильный токен — выше)
        val tokenSupport = mutableMapOf<String, Int>()
        for (m in members) {
            val weight = counts[m] ?: 1
            for (tok in significantTokens(m)) {
                tokenSupport[tok] = (tokenSupport[tok] ?: 0) + weight
            }
        }

        return members.sortedWith(
            // 1. Сначала предпочитаем вариант без редкого «опечаточного» токена
            compareByDescending<String> { m ->
                val toks = significantTokens(m)
                if (toks.isEmpty()) 0 else toks.minOf { tokenSupport[it] ?: 0 }
            }
                // 2. Затем наиболее частый вариант в библиотеке
                .thenByDescending { counts[it] ?: 0 }
                // 3. Затем более лаконичный (без лишнего middle name / отчества)
                .thenBy { significantTokens(it).size }
                // 4. Затем нормальный регистр (начинается с заглавной)
                .thenByDescending { it.firstOrNull()?.isUpperCase() == true }
                // 5. Детерминированный тай-брейк
                .thenBy { it.length }
                .thenBy { it.lowercase() }
        ).first()
    }

    private fun isSafeTypoMatch(a: String, b: String, matchedExactCount: Int): Boolean {
        if (a == b) return true
        if (a.length < 4 || b.length < 4) return false
        if (abs(a.length - b.length) > 1) return false
        val dist = damerauLevenshtein(a, b)
        if (dist != 1) return false
        // Если кроме этого токена совпали >= 2 других (например Ursula + Kroeber + Le), DL=1 безопасен
        if (matchedExactCount >= 2) return true
        // Если совпал только 1 токен (Имя + Фамилия), требуем совпадение первой буквы
        // (чтобы «Иван Петров» и «Иван Ветров» не сливались, а «Le Giun»/«Le Guin» и «Лукьяненко»/«Лукяненко» сливались)
        return a.first() == b.first()
    }

    internal fun damerauLevenshtein(a: String, b: String): Int {
        val m = a.length
        val n = b.length
        if (m == 0) return n
        if (n == 0) return m

        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in 0..m) dp[i][0] = i
        for (j in 0..n) dp[0][j] = j

        for (i in 1..m) {
            for (j in 1..n) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var best = min(
                    min(dp[i - 1][j] + 1, dp[i][j - 1] + 1),
                    dp[i - 1][j - 1] + cost
                )
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    best = min(best, dp[i - 2][j - 2] + cost)
                }
                dp[i][j] = best
            }
        }
        return dp[m][n]
    }
}
