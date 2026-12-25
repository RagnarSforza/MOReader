package com.moreader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthorCanonicalizerTest {

    @Test
    fun `formats author names surname-first including patronymics particles suffixes and nicknames`() {
        assertEquals("Абрамов Анатолий Анатольевич", AuthorCanonicalizer.formatSurnameFirst("Анатолий Анатольевич Абрамов"))
        assertEquals("Курзанцев Александр Олегович", AuthorCanonicalizer.formatSurnameFirst("Александр Олегович Курзанцев"))
        assertEquals("Zelazny Roger", AuthorCanonicalizer.formatSurnameFirst("Roger Zelazny"))
        assertEquals("Zelazny Roger", AuthorCanonicalizer.formatSurnameFirst("Zelazny, Roger"))
        assertEquals("Le Guin Ursula", AuthorCanonicalizer.formatSurnameFirst("Ursula Le Guin"))
        assertEquals("Le Guin Ursula Kroeber", AuthorCanonicalizer.formatSurnameFirst("Ursula Kroeber Le Guin"))
        assertEquals("Miller Jr. Walter M.", AuthorCanonicalizer.formatSurnameFirst("Walter M. Miller Jr."))
        assertEquals("nobody103", AuthorCanonicalizer.formatSurnameFirst("nobody103"))
    }

    @Test
    fun `clusters full partial middle-name and typo author duplicates with surname-first display`() {
        val raw = listOf(
            "Roger Joseph Zelazny",
            "Roger Zelazny",
            "Zelazny, Roger",
            "Ursula Kroeber Le Giun",
            "Ursula Kroeber Le Guin",
            "Ursula Le Guin",
            "Peter Watts",
            "peter watts",
            "nobody103",
            "Александр Олегович Курзанцев",
            "Александр Курзанцев",
            "Евгений Понарошку",
            "Понарошку Евгений"
        )

        val clusters = AuthorCanonicalizer.clusterAuthors(raw)
        val displayNames = clusters.map { it.displayName }

        assertEquals(6, clusters.size)
        // Sorted by surname case-insensitively: Le Guin < nobody103 < Watts < Zelazny
        assertTrue(displayNames.indexOf("Le Guin Ursula") < displayNames.indexOf("nobody103"))
        assertTrue(displayNames.indexOf("nobody103") < displayNames.indexOf("Watts Peter"))
        assertTrue(displayNames.indexOf("Watts Peter") < displayNames.indexOf("Zelazny Roger"))

        val roger = clusters.first { it.displayName == "Zelazny Roger" }
        assertTrue(roger.matchesAny(listOf("Roger Joseph Zelazny")))
        assertTrue(roger.matchesAny(listOf("Zelazny, Roger")))

        val ursula = clusters.first { it.displayName == "Le Guin Ursula" }
        assertTrue(ursula.matchesAny(listOf("Ursula Kroeber Le Giun")))
        assertTrue(ursula.matchesAny(listOf("Ursula Kroeber Le Guin")))
        assertTrue(ursula.matchesAny(listOf("Ursula Le Guin")))

        val alex = clusters.first { it.displayName == "Курзанцев Александр" }
        assertTrue(alex.matchesAny(listOf("Александр Олегович Курзанцев")))
    }

    @Test
    fun `does not merge distinct authors sharing a surname or first name`() {
        assertFalse(AuthorCanonicalizer.areSameAuthor("Иван Петров", "Сергей Петров"))
        assertFalse(AuthorCanonicalizer.areSameAuthor("Иван Петров", "Иван Ветров"))
        assertFalse(AuthorCanonicalizer.areSameAuthor("John Smith", "Jane Smith"))
        assertFalse(AuthorCanonicalizer.areSameAuthor("Watts", "Peter Watts"))
        assertTrue(AuthorCanonicalizer.areSameAuthor("Сергей Лукьяненко", "Сергей Лукяненко"))
    }

    @Test
    fun `deduplicates series and genres case-insensitively with yo-ye normalization`() {
        val labels = AuthorCanonicalizer.deduplicateLabels(
            listOf("Фантастика", "фантастика", "Ёлки", "елки", "  Фантастика  ")
        )
        assertEquals(2, labels.size)
        assertTrue(labels.any { it.equals("Фантастика", ignoreCase = true) })
    }
}
