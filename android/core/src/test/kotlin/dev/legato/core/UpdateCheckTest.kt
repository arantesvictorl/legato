package dev.legato.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {
    private fun release(
        tag: String, assets: List<String> = listOf("Legato-$tag.apk"), draft: Boolean = false,
        prerelease: Boolean = false,
    ): String {
        val list = assets.joinToString(",") {
            """{"name":"$it","size":1234,"content_type":"application/octet-stream",
                "browser_download_url":"https://github.com/o/r/releases/download/$tag/$it"}"""
        }
        return """{"tag_name":"$tag","draft":$draft,"prerelease":$prerelease,"body":"notes for $tag",
            "html_url":"https://github.com/o/r/releases/tag/$tag","assets":[$list]}"""
    }

    private fun list(vararg releases: String) = releases.joinToString(",", "[", "]")

    @Test fun picksTheHighestVersionNotTheFirst() {
        val json = list(release("android-v0.9.0"), release("android-v0.10.1"), release("android-v0.10"))
        val found = UpdateCheck.newest(json)!!
        assertEquals(
            ReleaseInfo(
                tag = "android-v0.10.1", version = "0.10.1", apkName = "Legato-android-v0.10.1.apk",
                apkUrl = "https://github.com/o/r/releases/download/android-v0.10.1/Legato-android-v0.10.1.apk",
                apkSize = 1234, notes = "notes for android-v0.10.1",
                pageUrl = "https://github.com/o/r/releases/tag/android-v0.10.1"),
            found)
    }

    @Test fun ignoresMacReleasesDraftsAndPrereleases() {
        val json = list(
            release("v0.2.2", assets = listOf("Legato.dmg", "stray.apk")),
            release("android-v9.0.0", draft = true),
            release("android-v8.0.0", prerelease = true),
            release("android-v0.3.0-beta"),
            release("android-vnext"),
            release("android-v"),
            release("android-v0.1.0"),
        )
        assertEquals("0.1.0", UpdateCheck.newest(json)?.version)
        assertNull(UpdateCheck.newest(list(release("v0.2.2"), release("v1.0.0", assets = listOf("a.apk")))))
    }

    @Test fun needsAnApk() {
        val json = list(
            release("android-v2.0.0", assets = listOf("notes.txt", "Legato.apk.sha256")),
            release("android-v1.5.0", assets = emptyList()),
            release("android-v1.0.0", assets = listOf("mapping.txt", "Legato.APK")),
        )
        val found = UpdateCheck.newest(json)!!
        assertEquals("1.0.0", found.version)
        assertEquals("Legato.APK", found.apkName)
        val plain = """[{"tag_name":"android-v3.0.0","assets":[{"name":"a.apk","browser_download_url":"http://x/a.apk"}]}]"""
        assertNull(UpdateCheck.newest(plain))
    }

    @Test fun toleratesMissingFields() {
        val json = """[{"tag_name":"android-v1.2.3","body":null,
            "assets":[{"name":"a.apk","browser_download_url":"https://x/a.apk"}]}]"""
        assertEquals(ReleaseInfo("android-v1.2.3", "1.2.3", "a.apk", "https://x/a.apk", 0, "", ""), UpdateCheck.newest(json))
    }

    @Test fun neverThrowsOnMalformedJson() {
        val inputs = listOf(
            "", "{", "null", "42", "\"text\"", "[", "[1, \"a\", null, []]",
            """{"message":"API rate limit exceeded"}""",
            """[{"tag_name":5,"assets":"none"}]""",
            """[{"tag_name":"android-v1.0.0"}]""",
            """[{"tag_name":"android-v1.0.0","assets":[1,{"name":7},{"name":"a.apk"},{"name":"b.apk","browser_download_url":null}]}]""",
            """[{"tag_name":"android-v1.0.0","draft":"yes","assets":{}}]""",
        )
        for (input in inputs) {
            assertNull(input, UpdateCheck.newest(input))
            assertNull(input, UpdateCheck.update(input, "0.0.1"))
        }
    }

    @Test fun comparesVersionsNumerically() {
        assertTrue(UpdateCheck.isNewer("0.10.0", "0.9.9"))
        assertTrue(UpdateCheck.isNewer("1.0.1", "1.0"))
        assertTrue(UpdateCheck.isNewer("1.1", "1.0.5"))
        assertTrue(UpdateCheck.isNewer("0.2.0", "0.1.0-debug"))
        assertTrue(UpdateCheck.isNewer("v2.0", "1.9"))
        assertFalse(UpdateCheck.isNewer("1.0", "1.0.0"))
        assertFalse(UpdateCheck.isNewer("1.0.0", "1.0"))
        assertFalse(UpdateCheck.isNewer("1.2.0", "1.2.0-debug"))
        assertFalse(UpdateCheck.isNewer("0.9.9", "0.10.0"))
        assertFalse(UpdateCheck.isNewer("", "1.0"))
        assertFalse(UpdateCheck.isNewer("next", "1.0"))
        // An installed version nobody can read should not block updates.
        assertTrue(UpdateCheck.isNewer("0.1.0", "dev"))
    }

    @Test fun offersOnlyWhatIsNewerThanInstalled() {
        val json = list(release("android-v0.2.0"), release("v0.9.0"), release("android-v0.3.0"))
        assertEquals("0.3.0", UpdateCheck.update(json, "0.2.0")?.version)
        assertEquals("0.3.0", UpdateCheck.update(json, "0.2.5-debug")?.version)
        assertNull(UpdateCheck.update(json, "0.3.0"))
        assertNull(UpdateCheck.update(json, "0.3.0-debug"))
        assertNull(UpdateCheck.update(json, "1.0"))
    }
}
