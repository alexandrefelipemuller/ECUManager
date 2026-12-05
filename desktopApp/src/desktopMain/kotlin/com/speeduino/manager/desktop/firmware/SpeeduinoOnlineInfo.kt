package com.speeduino.manager.desktop.firmware

import org.json.JSONArray
import org.json.JSONObject

/** Entrada do índice github.com/speeduino/Tunes (index.json). */
internal data class SpeeduinoBaseTune(
    val displayName: String,
    val provider: String,
    val make: String,
    /** "Stock" ou "Modified". */
    val type: String,
    val filename: String,
    val description: String,
    val board: String,
)

internal data class FirmwareReleaseNotes(val title: String, val body: String)

/** Release de um fork no GitHub: [assets] = nome → URL de download. */
internal data class GitHubFirmwareRelease(
    val tag: String,
    val prerelease: Boolean,
    val notes: FirmwareReleaseNotes,
    val assets: Map<String, String>,
)

internal object SpeeduinoOnlineInfoParser {

    /** O index.json vem como array ou como objeto {id: tune}; aceita os dois e ignora entradas sem make/filename. */
    fun parseBaseTunes(json: String): List<SpeeduinoBaseTune> {
        val trimmed = json.trim()
        val objects: List<JSONObject> = if (trimmed.startsWith("[")) {
            val array = JSONArray(trimmed)
            (0 until array.length()).mapNotNull { array.optJSONObject(it) }
        } else {
            val root = JSONObject(trimmed)
            root.keySet().sorted().mapNotNull { root.optJSONObject(it) }
        }
        return objects.mapNotNull { o ->
            val make = o.optString("make").trim()
            val filename = o.optString("filename").trim()
            if (make.isEmpty() || filename.isEmpty()) return@mapNotNull null
            SpeeduinoBaseTune(
                displayName = o.optString("displayName").trim().ifEmpty { filename.removeSuffix(".msq") },
                provider = o.optString("provider").trim(),
                make = make,
                type = o.optString("type").trim(),
                filename = filename,
                description = o.optString("description").trim(),
                board = o.optString("board").trim(),
            )
        }.sortedWith(compareBy({ it.make.lowercase() }, { it.displayName.lowercase() }))
    }

    /** Resposta de api.github.com/repos/<o>/<r>/releases (mais recente primeiro); rascunhos são ignorados. */
    fun parseGitHubReleases(json: String): List<GitHubFirmwareRelease> {
        val array = JSONArray(json)
        return (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            val tag = o.optString("tag_name").trim()
            if (tag.isEmpty() || o.optBoolean("draft")) return@mapNotNull null
            val assetsJson = o.optJSONArray("assets") ?: JSONArray()
            val assets = (0 until assetsJson.length()).mapNotNull { j -> assetsJson.optJSONObject(j) }
                .mapNotNull { a ->
                    val name = a.optString("name").trim()
                    val url = a.optString("browser_download_url").trim()
                    if (name.isEmpty() || !url.startsWith("https://")) null else name to url
                }.toMap()
            GitHubFirmwareRelease(
                tag = tag,
                prerelease = o.optBoolean("prerelease"),
                notes = parseReleaseNotes(o.toString()),
                assets = assets,
            )
        }
    }

    /** Resposta de api.github.com/.../releases/tags/<v>. O corpo é markdown; vira texto legível. */
    fun parseReleaseNotes(json: String): FirmwareReleaseNotes {
        val o = JSONObject(json)
        return FirmwareReleaseNotes(
            title = o.optString("name").trim().ifEmpty { o.optString("tag_name") },
            body = markdownToPlainText(o.optString("body")),
        )
    }

    /** Remove a marcação mais comum (títulos, ênfase, links) sem tentar renderizar markdown. */
    internal fun markdownToPlainText(markdown: String): String =
        markdown.replace("\r\n", "\n")
            .lines()
            .joinToString("\n") { line ->
                line.replace(Regex("^#{1,6}\\s*"), "")
                    .replace(Regex("^\\s*[*-]\\s+"), "• ")
                    .replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
                    .replace(Regex("\\*\\*|__|`"), "")
            }
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()

    /** "speeduino 202501.4" → "202501.4"; null se a assinatura não for de Speeduino. */
    fun versionFromSignature(signature: String?): String? {
        val s = signature?.trim().orEmpty()
        if (!s.startsWith("speeduino", ignoreCase = true)) return null
        return s.substringAfter(' ', "").trim().substringBefore(' ').takeIf { it.isNotEmpty() }
    }
}
