package dev.legato.core

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageTest {
    private val directory: File = Files.createTempDirectory("legato-history").toFile()

    @After fun cleanUp() {
        directory.deleteRecursively()
    }

    @Test fun historyKeepsAudioUntilPruned() {
        val store = HistoryStore(directory)
        val first = store.begin(floatArrayOf(0f, 0.1f), "test", "pending")
        val second = store.begin(floatArrayOf(0f, 0.2f), "test", "pending", app = "com.whatsapp")
        store.update(second.id) { it.copy(status = HistoryEntry.Status.OK, text = "oi", error = null) }

        val reopened = HistoryStore(directory)
        assertEquals(listOf(second.id, first.id), reopened.entries.map { it.id })
        assertEquals("oi", reopened.entries[0].text)
        assertEquals("com.whatsapp", reopened.entries[0].app)
        assertEquals(HistoryEntry.Status.FAILED, reopened.entries[1].status)
        assertEquals("pending", reopened.entries[1].error)
        assertTrue(reopened.hasAudio(first.id))
        assertEquals(0.1f, reopened.loadAudio(first.id)!![1], 0.001f)
        assertEquals(2.0 / SAMPLE_RATE, reopened.entries[1].duration, 1e-9)

        reopened.prune(1)
        assertEquals(1, reopened.entries.size)
        assertFalse(reopened.hasAudio(first.id))
        assertNull(reopened.loadAudio(first.id))
        assertTrue(reopened.hasAudio(second.id))
        assertEquals(reopened.entries, reopened.flow.value)
    }

    @Test fun historyRecordsResultsAndRemovals() {
        val store = HistoryStore(directory)
        val a = store.begin(floatArrayOf(0f), "local", "pending")
        val b = store.begin(floatArrayOf(0f), "local", "pending")
        assertEquals("olá", store.complete(a.id, "olá", engine = "api")?.text)
        assertEquals("api", store.entry(a.id)?.engine)
        assertNull(store.entry(a.id)?.error)
        assertEquals("sem rede", store.fail(b.id, "sem rede")?.error)
        assertNull(store.complete("missing", "x"))
        // An update cannot detach an entry from its recording.
        val moved = store.update(a.id) { it.copy(id = "other", audioFile = "../x.wav") }
        assertEquals(a.id, moved?.id)
        assertEquals(a.audioFile, moved?.audioFile)

        store.remove(a.id)
        assertFalse(store.hasAudio(a.id))
        assertEquals(listOf(b.id), HistoryStore(directory).entries.map { it.id })
        store.removeAll()
        assertTrue(HistoryStore(directory).entries.isEmpty())
        assertFalse(store.hasAudio(b.id))
    }

    @Test fun historySurvivesABrokenIndex() {
        File(directory, "history.json").writeText("{not json")
        val store = HistoryStore(directory)
        assertTrue(store.entries.isEmpty())
        assertNotNull(store.begin(floatArrayOf(0f), "test", "pending"))
        assertEquals(1, HistoryStore(directory).entries.size)
    }

    @Test fun cleanupCanBeLimitedToSomeApps() {
        var settings = Settings(cleanupEnabled = true, cleanupModel = "llama")
        assertTrue(settings.cleansUp("com.google.android.keep"))
        settings = settings.copy(cleanupEverywhere = false, cleanupApps = listOf("com.termux"))
        assertTrue(settings.cleansUp("com.termux"))
        assertFalse(settings.cleansUp("com.google.android.keep"))
        assertFalse(settings.cleansUp(null))
        assertFalse(settings.copy(cleanupEnabled = false).cleansUp("com.termux"))
    }

    @Test fun anEmptyCleanupModelMeansTheDefault() {
        val settings = Settings(cleanupEnabled = true)
        assertTrue(settings.cleansUp("com.termux"))
        assertEquals(Settings.DEFAULT_CLEANUP_MODEL, settings.effectiveCleanupModel)
        assertEquals(Settings.DEFAULT_CLEANUP_MODEL, settings.copy(cleanupModel = "  ").effectiveCleanupModel)
        assertEquals("llama", settings.copy(cleanupModel = "llama").effectiveCleanupModel)
        // Derived, so it never lands in the settings file.
        assertFalse(SettingsCodec.encode(settings).contains("effectiveCleanupModel"))
    }

    @Test fun firstRunLanguageFollowsThePhone() {
        assertEquals("pt", Settings.languageFor(listOf("pt-BR")))
        assertEquals("pt", Settings.languageFor(listOf("en-US", "pt-PT")))
        assertEquals("en", Settings.languageFor(listOf("en-GB", "es-ES")))
        assertEquals("es", Settings.languageFor(listOf("de-DE", "es-MX", "en-US")))
        assertEquals("auto", Settings.languageFor(listOf("de-DE", "ja-JP")))
        assertEquals("auto", Settings.languageFor(emptyList()))
    }

    @Test fun settingsSurviveMissingKeys() {
        val old = """{"trigger":"rightOption","engine":"api","vocabulary":["Pensy"]}"""
        val settings = SettingsCodec.decode(old)
        assertEquals(EngineKind.API, settings.engine)
        assertEquals(listOf("Pensy"), settings.vocabulary)
        assertEquals(15, settings.unloadAfterMinutes)
        assertTrue(settings.bubbleEnabled)
        assertEquals("right", settings.bubbleSide)
        assertEquals(0.35f, settings.bubbleOffset, 0f)
    }

    @Test fun settingsKeepGoodFieldsNextToABadOne() {
        val text = """
            {"engine":"cloud","localModel":"parakeetV3","historyLimit":"many","vocabulary":["Pensy"],
             "replacements":[{"id":"1","from":"pr","to":"pull request"}],"language":null,"bubbleSide":"left",
             "cleanupApps":{"a":1},"haptics":false}
        """
        val settings = SettingsCodec.decode(text)
        assertEquals(EngineKind.LOCAL, settings.engine)
        assertEquals(LocalModel.PARAKEET_V3, settings.localModel)
        assertEquals(100, settings.historyLimit)
        assertEquals(listOf("Pensy"), settings.vocabulary)
        assertEquals(listOf(Replacement("1", "pr", "pull request")), settings.replacements)
        assertEquals("pt", settings.language)
        assertEquals("left", settings.bubbleSide)
        assertTrue(settings.cleanupApps.isEmpty())
        assertFalse(settings.haptics)
    }

    @Test fun settingsNeverThrowAndRoundTrip() {
        for (bad in listOf("", "null", "[]", "{", "42", "\"x\"")) assertEquals(Settings(), SettingsCodec.decode(bad))
        val settings = Settings(
            engine = EngineKind.API, language = "auto", vocabulary = listOf("Claude Code"),
            replacements = listOf(Replacement(from = "pr", to = "PR")), bubbleOffset = 0.8f,
            lastUpdateCheck = 1_765_000_000_000, onboarded = true)
        val text = SettingsCodec.encode(settings)
        assertEquals(settings, SettingsCodec.decode(text))
        assertTrue(text.contains("\"engine\": \"api\""))
        assertTrue(text.contains("\"localModel\": \"parakeetUltra\""))
        assertTrue(Settings().cleanupPrompt.startsWith("You clean up dictated text."))
    }
}
