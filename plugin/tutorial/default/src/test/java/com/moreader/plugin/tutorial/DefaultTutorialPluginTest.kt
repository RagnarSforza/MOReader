package com.moreader.plugin.tutorial

import com.moreader.core.PluginHost
import com.moreader.core.TutorialStepId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultTutorialPluginTest {

    @Test
    fun `registers in PluginHost and cleans up on unload`() {
        val host = PluginHost()
        val plugin = DefaultTutorialPlugin()
        host.loadPlugin(plugin)

        assertEquals(plugin, host.getActiveTutorialPlugin())
        assertEquals(listOf(plugin), host.getTutorialPlugins())

        host.unloadPlugin(plugin.id)
        assertNull(host.getActiveTutorialPlugin())
    }

    @Test
    fun `exposes all 9 tutorial steps in exact order`() {
        val plugin = DefaultTutorialPlugin()
        assertEquals(
            listOf(
                TutorialStepId.CONNECT_FOLDERS,
                TutorialStepId.BOOK_MANAGEMENT,
                TutorialStepId.MENU_CONTROLS,
                TutorialStepId.THEMES_OVERVIEW,
                TutorialStepId.APPEARANCE_TOGGLES,
                TutorialStepId.LIBRARY_TOGGLES,
                TutorialStepId.OPDS_CATALOG,
                TutorialStepId.TUTORIAL_RESTART,
                TutorialStepId.GOODBYE
            ),
            plugin.steps.map { it.id }
        )
        assertTrue(plugin.steps.first { it.id == TutorialStepId.BOOK_MANAGEMENT }.requiresSampleBook)
        assertEquals(
            setOf(
                TutorialStepId.CONNECT_FOLDERS,
                TutorialStepId.BOOK_MANAGEMENT,
                TutorialStepId.MENU_CONTROLS,
                TutorialStepId.OPDS_CATALOG
            ),
            plugin.steps.filter { it.requiresAction }.map { it.id }.toSet()
        )
    }

    @Test
    fun `dismissal persists via plugin settings map`() {
        val plugin = DefaultTutorialPlugin()
        assertTrue(plugin.shouldShowOnStartup(emptyMap()))
        val updated = plugin.markDismissed(emptyMap())
        assertFalse(plugin.shouldShowOnStartup(updated))
    }

    @Test
    fun `generates localized valid FB2 sample books for en, ru, uk`() {
        val plugin = DefaultTutorialPlugin()

        val (enName, enBytes) = plugin.buildSampleBookFb2("en-US")
        assertEquals(DefaultTutorialPlugin.SAMPLE_BOOK_FILE_NAME, enName)
        val enXml = enBytes.toString(Charsets.UTF_8)
        assertTrue(enXml.contains("<FictionBook"))
        assertTrue(enXml.contains("Getting Started with MOReader"))

        val (_, ruBytes) = plugin.buildSampleBookFb2("ru")
        assertTrue(ruBytes.toString(Charsets.UTF_8).contains("Знакомство с MOReader"))

        val (_, ukBytes) = plugin.buildSampleBookFb2("uk-UA")
        assertTrue(ukBytes.toString(Charsets.UTF_8).contains("Знайомство з MOReader"))
    }
}
