package com.moreader.plugin.tutorial

import com.moreader.core.PluginContext
import com.moreader.core.TutorialDestination
import com.moreader.core.TutorialPlugin
import com.moreader.core.TutorialStep
import com.moreader.core.TutorialStepId

class DefaultTutorialPlugin : TutorialPlugin {
    override val id: String = PLUGIN_ID
    override val name: String = "Interactive Tutorial"
    override val version: String = "1.0.0"

    override val steps: List<TutorialStep> = listOf(
        TutorialStep(
            id = TutorialStepId.CONNECT_FOLDERS,
            destination = TutorialDestination.SETTINGS_LIBRARY,
            targetId = TARGET_SCAN_DIRS,
            titleKey = "tutorial_step_folders_title",
            descriptionKey = "tutorial_step_folders_desc",
            requiresAction = true
        ),
        TutorialStep(
            id = TutorialStepId.BOOK_MANAGEMENT,
            destination = TutorialDestination.BOOKSHELF,
            targetId = TARGET_FIRST_BOOK,
            titleKey = "tutorial_step_book_title",
            descriptionKey = "tutorial_step_book_desc",
            requiresSampleBook = true,
            requiresAction = true
        ),
        TutorialStep(
            id = TutorialStepId.MENU_CONTROLS,
            destination = TutorialDestination.BOOKSHELF,
            targetId = TARGET_TOPBAR_MENU,
            titleKey = "tutorial_step_menu_title",
            descriptionKey = "tutorial_step_menu_desc",
            requiresAction = true
        ),
        TutorialStep(
            id = TutorialStepId.THEMES_OVERVIEW,
            destination = TutorialDestination.SETTINGS_PLUGINS,
            targetId = TARGET_PLUGINS_THEMES,
            titleKey = "tutorial_step_themes_title",
            descriptionKey = "tutorial_step_themes_desc"
        ),
        TutorialStep(
            id = TutorialStepId.APPEARANCE_TOGGLES,
            destination = TutorialDestination.SETTINGS_APPEARANCE,
            targetId = TARGET_APPEARANCE_TOGGLES,
            titleKey = "tutorial_step_appearance_title",
            descriptionKey = "tutorial_step_appearance_desc"
        ),
        TutorialStep(
            id = TutorialStepId.LIBRARY_TOGGLES,
            destination = TutorialDestination.SETTINGS_LIBRARY,
            targetId = TARGET_LIBRARY_TOGGLES,
            titleKey = "tutorial_step_library_title",
            descriptionKey = "tutorial_step_library_desc"
        ),
        TutorialStep(
            id = TutorialStepId.OPDS_CATALOG,
            destination = TutorialDestination.OPDS_CATALOGS,
            targetId = TARGET_OPDS_ACTIONS,
            titleKey = "tutorial_step_opds_title",
            descriptionKey = "tutorial_step_opds_desc",
            requiresAction = true
        ),
        TutorialStep(
            id = TutorialStepId.TUTORIAL_RESTART,
            destination = TutorialDestination.SETTINGS_PLUGINS,
            targetId = TARGET_TUTORIAL_RESTART,
            titleKey = "tutorial_step_restart_title",
            descriptionKey = "tutorial_step_restart_desc"
        ),
        TutorialStep(
            id = TutorialStepId.GOODBYE,
            destination = TutorialDestination.BOOKSHELF,
            targetId = null,
            titleKey = "tutorial_step_goodbye_title",
            descriptionKey = "tutorial_step_goodbye_desc"
        )
    )

    override fun onLoad(context: PluginContext) {
        context.registerTutorialPlugin(this)
    }

    override fun buildSampleBookFb2(languageTag: String): Pair<String, ByteArray> {
        val lang = languageTag.lowercase().substringBefore('-').substringBefore('_')
        val xml = when (lang) {
            "ru" -> buildRuSampleFb2()
            "uk" -> buildUkSampleFb2()
            else -> buildEnSampleFb2()
        }
        return SAMPLE_BOOK_FILE_NAME to xml.toByteArray(Charsets.UTF_8)
    }

    private fun buildRuSampleFb2(): String = """
        <?xml version="1.0" encoding="utf-8"?>
        <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0">
          <description>
            <title-info>
              <genre>computers</genre>
              <author><first-name>MOReader</first-name><last-name>Гид</last-name></author>
              <book-title>Знакомство с MOReader</book-title>
              <annotation><p>Короткая тестовая книга на пару страниц, созданная туториалом. Здесь можно проверить чтение, подробную карточку книги, закладки, перевод и отзывы. После завершения туториала она исчезнет сама.</p></annotation>
              <date value="2026">2026</date>
              <lang>ru</lang>
              <sequence name="Быстрый старт" number="1"/>
            </title-info>
          </description>
          <body>
            <section>
              <title><p>Страница 1. Чтение и жесты</p></title>
              <p>Добро пожаловать в MOReader — модульную читалку с открытым исходным кодом. Эта короткая книга создана на время туториала, чтобы вы могли спокойно попробовать все основные жесты прямо сейчас.</p>
              <p>Листайте страницы свайпом влево или вправо, либо коротким тапом по правому и левому краю экрана. Если включить соответствующую опцию во «Внешнем виде», листать можно и кнопками громкости телефона.</p>
              <p>Проведите пальцем вверх или вниз вдоль левого края экрана, чтобы плавно настроить яркость. Ниже 1% аппаратной яркости автоматически включается ночное CSS-затемнение ещё на 99% — для комфортного чтения в полной темноте.</p>
              <p>Тапните по центру нижней части экрана, чтобы открыть панель чтения: там есть быстрая перемотка по книге, переключение светлой/тёмной темы и список закладок.</p>
            </section>
            <section>
              <title><p>Страница 2. Текст, закладки и отзывы</p></title>
              <p>Удерживайте палец на любом слове, чтобы выделить фрагмент текста и потянуть маркеры выделения. В появившемся меню можно добавить закладку, перевести выделенный текст или скопировать его в буфер обмена.</p>
              <p>Вернувшись в библиотеку, сделайте длинный тап по карточке любой книги — откроется меню действий: «Читать», «Подробное инфо», «Оставить отзыв», «Поделиться» и «Удалить».</p>
              <p>Отзывы можно оставлять на книгу, на автора или сразу на всю серию с оценкой по 5-балльной шкале — они автоматически будут подтягиваться и в библиотеке, и в OPDS-каталогах.</p>
            </section>
          </body>
        </FictionBook>
    """.trimIndent()

    private fun buildUkSampleFb2(): String = """
        <?xml version="1.0" encoding="utf-8"?>
        <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0">
          <description>
            <title-info>
              <genre>computers</genre>
              <author><first-name>MOReader</first-name><last-name>Гід</last-name></author>
              <book-title>Знайомство з MOReader</book-title>
              <annotation><p>Коротка тестова книга на кілька сторінок, створена туторіалом. Тут можна перевірити читання, детальну картку книги, закладки, переклад та відгуки. Після завершення туторіалу вона видалиться автоматично.</p></annotation>
              <date value="2026">2026</date>
              <lang>uk</lang>
              <sequence name="Швидкий старт" number="1"/>
            </title-info>
          </description>
          <body>
            <section>
              <title><p>Сторінка 1. Читання та жести</p></title>
              <p>Ласкаво просимо до MOReader — модульної читалки з відкритим кодом. Цю коротку книгу створено на час туторіалу, щоб ви могли одразу спробувати всі основні жести.</p>
              <p>Гортайте сторінки свайпом ліворуч або праворуч, або тапом по краях екрана. У налаштуваннях «Зовнішній вигляд» також можна увімкнути гортання кнопками гучності.</p>
              <p>Проведіть пальцем уздовж лівого краю екрана для регулювання яскравості. Нижче 1% апаратної яскравості вмикається нічне CSS-затемнення ще на 99%.</p>
              <p>Натисніть у центрі нижньої частини екрана, щоб відкрити оверлей читання зі швидкою перемоткою, перемикачем теми та закладками.</p>
            </section>
            <section>
              <title><p>Сторінка 2. Текст, закладки та відгуки</p></title>
              <p>Затисніть будь-яке слово, щоб виділити текст. У контекстному меню доступні закладки, переклад та копіювання.</p>
              <p>У бібліотеці довгий тап по картці книги відкриває меню дій: «Читати», «Деталі», «Залишити відгук», «Поділитися» та «Видалити».</p>
            </section>
          </body>
        </FictionBook>
    """.trimIndent()

    private fun buildEnSampleFb2(): String = """
        <?xml version="1.0" encoding="utf-8"?>
        <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0">
          <description>
            <title-info>
              <genre>computers</genre>
              <author><first-name>MOReader</first-name><last-name>Guide</last-name></author>
              <book-title>Getting Started with MOReader</book-title>
              <annotation><p>A short sample book created by the interactive tutorial. Try opening it, checking book details, highlighting text, or leaving a review. It will be cleaned up automatically when the tutorial finishes.</p></annotation>
              <date value="2026">2026</date>
              <lang>en</lang>
              <sequence name="Quick Start" number="1"/>
            </title-info>
          </description>
          <body>
            <section>
              <title><p>Page 1. Reading &amp; Gestures</p></title>
              <p>Welcome to MOReader — a modular open-source e-book reader. This short guide book is generated during the tutorial so you can test reading controls right away.</p>
              <p>Turn pages by swiping horizontally or tapping the left and right edges of the screen. You can also enable volume-key page turning in Appearance settings.</p>
              <p>Drag up or down along the left edge to adjust screen brightness. Below 1% hardware brightness, an extra 99% CSS night-dimming range kicks in for reading in total darkness.</p>
              <p>Tap the bottom center of the page to reveal the reader overlay with a quick-seek progress slider, dark/light theme toggle, and bookmarks list.</p>
            </section>
            <section>
              <title><p>Page 2. Highlights, Bookmarks &amp; Reviews</p></title>
              <p>Long-press any word to select text and drag the handles. From the selection toolbar you can add a bookmark, translate the passage, or copy it to the clipboard.</p>
              <p>Back on your bookshelf, long-press any book card to access Read, Book details, Leave a review, Share, and Delete. Reviews can target a single book, an author, or an entire series and automatically surface in OPDS catalogs too.</p>
            </section>
          </body>
        </FictionBook>
    """.trimIndent()

    companion object {
        const val PLUGIN_ID = "plugin.tutorial.default"
        const val SAMPLE_BOOK_FILE_NAME = "moreader_tutorial_sample.fb2"

        const val TARGET_SCAN_DIRS = "tutorial_scan_dirs"
        const val TARGET_FIRST_BOOK = "tutorial_first_book"
        const val TARGET_TOPBAR_MENU = "tutorial_topbar_menu"
        const val TARGET_PLUGINS_THEMES = "tutorial_plugins_themes"
        const val TARGET_APPEARANCE_TOGGLES = "tutorial_appearance_toggles"
        const val TARGET_LIBRARY_TOGGLES = "tutorial_library_toggles"
        const val TARGET_OPDS_ACTIONS = "tutorial_opds_actions"
        const val TARGET_TUTORIAL_RESTART = "tutorial_restart_button"
        const val TARGET_SETTINGS_BACKUP = "tutorial_settings_backup"
    }
}
