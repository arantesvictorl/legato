package dev.legato.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

data class ReleaseInfo(
    val tag: String,
    val version: String,
    val apkName: String,
    val apkUrl: String,
    val apkSize: Long,
    val notes: String,
    val pageUrl: String,
)

/** Reads GitHub's "list releases" answer. The repository also holds the Mac releases, tagged "v…". */
object UpdateCheck {
    const val TAG_PREFIX = "android-v"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val versionPattern = Regex("\\d+(\\.\\d+)*")
    private val leadingVersion = Regex("^[vV]?(\\d+(?:\\.\\d+)*)")

    /** The published Android release with the highest version, or null when there is none. */
    fun newest(releasesJson: String): ReleaseInfo? {
        val root = try {
            json.parseToJsonElement(releasesJson) as? JsonArray
        } catch (_: Exception) {
            null
        } ?: return null
        var best: ReleaseInfo? = null
        for (item in root) {
            val release = parse(item) ?: continue
            // The list comes by creation date, which is not the version order.
            val current = best
            if (current == null || compare(parts(release.version), parts(current.version)) > 0) best = release
        }
        return best
    }

    /** Numeric, part by part: "0.10" is newer than "0.9", and "1.2" equals "1.2.0" and "1.2-debug". */
    fun isNewer(candidate: String, installed: String): Boolean {
        val theirs = parts(candidate)
        if (theirs.isEmpty()) return false
        return compare(theirs, parts(installed)) > 0
    }

    /** The release to offer to someone running [installedVersion], or null when they are up to date. */
    fun update(releasesJson: String, installedVersion: String): ReleaseInfo? =
        newest(releasesJson)?.takeIf { isNewer(it.version, installedVersion) }

    private fun parse(item: JsonElement): ReleaseInfo? {
        val release = item as? JsonObject ?: return null
        if (release.boolean("draft") || release.boolean("prerelease")) return null
        val tag = release.string("tag_name") ?: return null
        if (!tag.startsWith(TAG_PREFIX)) return null
        val version = tag.removePrefix(TAG_PREFIX)
        if (!versionPattern.matches(version)) return null
        val assets = release["assets"] as? JsonArray ?: return null
        for (entry in assets) {
            val asset = entry as? JsonObject ?: continue
            val name = asset.string("name") ?: continue
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            val url = asset.string("browser_download_url") ?: continue
            // Only ever download over HTTPS: the file is about to be installed.
            if (!url.startsWith("https://")) continue
            return ReleaseInfo(
                tag = tag, version = version, apkName = name, apkUrl = url,
                apkSize = (asset["size"] as? JsonPrimitive)?.longOrNull ?: 0L,
                notes = release.string("body") ?: "",
                pageUrl = release.string("html_url") ?: "",
            )
        }
        return null
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotEmpty() }

    private fun JsonObject.boolean(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull ?: false

    /** The leading dotted number of a version, whatever follows it ("1.2.0-debug" is 1, 2, 0). */
    private fun parts(version: String): List<Long> {
        val match = leadingVersion.find(version.trim()) ?: return emptyList()
        // A part too long for a number is not a version anyone published; count it as huge.
        return match.groupValues[1].split(".").map { it.toLongOrNull() ?: Long.MAX_VALUE }
    }

    private fun compare(a: List<Long>, b: List<Long>): Int {
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0L }
            val y = b.getOrElse(i) { 0L }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }
}
