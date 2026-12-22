package com.mediaremote.app

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Storage Access Framework (SAF) local media indexer and Emby -> local file
 * matching pipeline.
 *
 * The app never assumes Emby server filesystem paths are accessible: local
 * media is only indexed from user-granted persisted SAF tree URIs (or
 * app-private media folders). Existing local files are referenced directly via
 * their document URI; media is never copied into application storage.
 */
class LocalMediaIndexer(private val context: Context, private val repository: LauncherRepository) {

    data class ScanResult(val accessible: Boolean, val fileCount: Int, val error: String)

    fun indexDirectory(treeUriString: String): ScanResult {
        val uri = try { Uri.parse(treeUriString) } catch (_: Exception) {
            return ScanResult(false, 0, "Invalid folder URI")
        }
        return try {
            val resolver = context.contentResolver
            val rootId = DocumentsContract.getTreeDocumentId(uri)
            val files = JSONArray()
            val seen = HashSet<String>()
            walkTree(uri, rootId, "", files, seen, 0)
            repository.replaceLocalFiles(treeUriString, files)
            repository.touchLocalDirectory(treeUriString, true, "", files.length())
            ScanResult(true, files.length(), "")
        } catch (e: SecurityException) {
            // Permission revoked/expired: keep previously indexed metadata intact.
            val message = "Folder permission is no longer granted. Select the folder again to restore access."
            repository.touchLocalDirectory(treeUriString, false, message, repository.getLocalDirectories().let { dirs ->
                findDirCount(dirs, treeUriString)
            })
            ScanResult(false, 0, message)
        } catch (e: Exception) {
            val message = e.message.orEmpty().ifBlank { "Could not read this folder." }
            repository.touchLocalDirectory(treeUriString, false, message, 0)
            ScanResult(false, 0, message)
        }
    }

    private fun findDirCount(dirs: JSONArray, treeUri: String): Int {
        for (i in 0 until dirs.length()) {
            val d = dirs.optJSONObject(i) ?: continue
            if (d.optString("treeUri") == treeUri) return d.optInt("indexedCount", 0)
        }
        return 0
    }

    private fun walkTree(
        treeUri: Uri,
        parentDocumentId: String,
        relativePath: String,
        out: JSONArray,
        seen: MutableSet<String>,
        depth: Int
    ) {
        if (depth > MAX_DEPTH || out.length() >= MAX_FILES) return
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocumentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
            while (c.moveToNext() && out.length() < MAX_FILES) {
                val docId = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                val mime = c.getString(2) ?: ""
                val size = if (c.isNull(3)) 0L else c.getLong(3)
                val modified = if (c.isNull(4)) 0L else c.getLong(4)
                if (name.startsWith(".")) continue
                val rel = if (relativePath.isEmpty()) name else "$relativePath/$name"
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    walkTree(treeUri, docId, rel, out, seen, depth + 1)
                    continue
                }
                val mediaType = mediaTypeFor(name, mime) ?: continue
                val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId).toString()
                if (!seen.add(fileUri)) continue
                val meta = parseName(name)
                out.put(JSONObject()
                    .put("fileUri", fileUri)
                    .put("documentId", docId)
                    .put("displayName", name)
                    .put("relativePath", rel)
                    .put("mime", mime)
                    .put("size", size)
                    .put("lastModified", modified)
                    .put("mediaType", mediaType)
                    .put("titleGuess", meta.first)
                    .put("yearGuess", meta.second)
                    .put("seasonGuess", meta.third)
                    .put("episodeGuess", meta.fourth))
            }
        }
    }

    /**
     * Automatic detection of app-private/accessible media folders. Public
     * shared storage is intentionally not scanned directly; Android scoped
     * storage requires SAF grants for those directories.
     */
    fun indexAppAccessibleMediaFolders(): Int {
        var indexed = 0
        try {
            val roots = mutableListOf<File>()
            context.getExternalFilesDirs(null).filterNotNull().forEach { dir ->
                roots.add(File(dir, "Media"))
                roots.add(File(dir, "media"))
            }
            roots.add(File(context.filesDir, "media"))
            for (root in roots.distinctBy { it.absolutePath }) {
                if (!root.exists() || !root.isDirectory || !root.canRead()) continue
                val treeUri = "file://${root.absolutePath}"
                val files = JSONArray()
                root.walkTopDown().maxDepth(12).take(MAX_FILES).forEach { file ->
                    if (!file.isFile) return@forEach
                    val mediaType = mediaTypeFor(file.name, "") ?: return@forEach
                    val rel = file.relativeTo(root).path
                    val meta = parseName(file.name)
                    files.put(JSONObject()
                        .put("fileUri", "file://${file.absolutePath}")
                        .put("documentId", "")
                        .put("displayName", file.name)
                        .put("relativePath", rel)
                        .put("mime", "")
                        .put("size", file.length())
                        .put("lastModified", file.lastModified())
                        .put("mediaType", mediaType)
                        .put("titleGuess", meta.first)
                        .put("yearGuess", meta.second)
                        .put("seasonGuess", meta.third)
                        .put("episodeGuess", meta.fourth))
                }
                if (files.length() > 0) {
                    repository.addLocalDirectory(treeUri, root.name)
                    repository.replaceLocalFiles(treeUri, files)
                    repository.touchLocalDirectory(treeUri, true, "", files.length())
                    indexed += files.length()
                }
            }
        } catch (_: Exception) { }
        return indexed
    }

    fun rescanAll(accountKey: String): JSONObject {
        val dirs = repository.getLocalDirectories()
        var failed = 0
        for (i in 0 until dirs.length()) {
            val d = dirs.optJSONObject(i) ?: continue
            val uri = d.optString("treeUri")
            if (uri.startsWith("file://")) {
                // App-private directories are re-detected separately; keep existing index if missing.
                if (!File(uri.removePrefix("file://")).exists()) {
                    repository.touchLocalDirectory(uri, false, "Folder is no longer available", 0)
                    failed++
                }
                continue
            }
            val result = indexDirectory(uri)
            if (!result.accessible) failed++
        }
        indexAppAccessibleMediaFolders()
        val match = rebuildMappings(accountKey)
        val result = JSONObject()
            .put("directories", repository.getLocalDirectories())
            .put("failedDirectories", failed)
            .put("mapping", match)
            .put("offline", repository.getOfflineLibrary(accountKey))
        repository.setMeta("last_local_scan:$accountKey", System.currentTimeMillis().toString())
        return result
    }

    /**
     * Rebuilds local-file <-> Emby-item mappings for one account. Exact
     * filename/path matches are preferred; unambiguous normalized or
     * series/season/episode matches are strong; title+year matches are marked
     * unverified. Ambiguous candidates are left unmatched rather than guessed.
     */
    fun rebuildMappings(accountKey: String): JSONObject {
        val items = repository.getAllItemMetadata(accountKey)
        val localFiles = repository.getLocalFiles()
        val exact = HashMap<String, MutableList<JSONObject>>()
        val normalized = HashMap<String, MutableList<JSONObject>>()
        val episodeKey = HashMap<String, MutableList<JSONObject>>()
        val titleYearKey = HashMap<String, MutableList<JSONObject>>()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val itemId = item.optString("itemId")
            if (itemId.isBlank()) continue
            val filename = item.optString("originalFilename").trim()
            val path = item.optString("path").trim()
            if (filename.isNotBlank()) exact.getOrPut(filename.lowercase(Locale.US)) { mutableListOf() }.add(item)
            if (path.isNotBlank()) {
                val base = path.substringAfterLast('/').substringAfterLast('\\').lowercase(Locale.US)
                if (base.isNotBlank()) exact.getOrPut(base) { mutableListOf() }.add(item)
            }
            if (filename.isNotBlank()) normalized.getOrPut(normalize(filename)) { mutableListOf() }.add(item)
            val itemName = item.optString("name").trim()
            if (itemName.isNotBlank()) {
                normalized.getOrPut(normalize(itemName)) { mutableListOf() }.add(item)
            }
            val season = item.optInt("seasonNumber", 0)
            val episode = item.optInt("episodeNumber", 0)
            val series = item.optString("seriesName").trim().ifBlank {
                if (item.optString("type").equals("Episode", true)) itemName.substringBefore(" - ").trim() else ""
            }
            if (episode > 0 && series.isNotBlank()) {
                val key = normalize(series) + "|s" + season + "e" + episode
                episodeKey.getOrPut(key) { mutableListOf() }.add(item)
            }
            val year = item.optInt("year", 0)
            if (itemName.isNotBlank() && year > 0) {
                titleYearKey.getOrPut(normalize(itemName) + "|" + year) { mutableListOf() }.add(item)
            }
        }

        val mappings = JSONArray()
        val usedItems = HashSet<String>()
        var verifiedCount = 0
        var unverifiedCount = 0
        for (i in 0 until localFiles.length()) {
            val file = localFiles.optJSONObject(i) ?: continue
            val uri = file.optString("fileUri")
            val display = file.optString("displayName")
            val lower = display.lowercase(Locale.US)
            val norm = normalize(display)
            var chosen: JSONObject? = null
            var method = ""
            var verified = false
            var confidence = 0.0

            val exactList = exact[lower]
            if (exactList != null && exactList.size == 1) {
                chosen = exactList[0]; method = "filename_exact"; verified = true; confidence = 1.0
            }
            if (chosen == null) {
                val normList = normalized[norm]
                if (normList != null && normList.size == 1) {
                    chosen = normList[0]; method = "filename_normalized"; verified = true; confidence = 0.9
                }
            }
            if (chosen == null) {
                val parsed = parseName(display)
                val season = parsed.third
                val episode = parsed.fourth
                if (episode > 0) {
                    val seriesGuess = normalize(seriesGuessFromName(display))
                    if (seriesGuess.isNotBlank()) {
                        val key = "$seriesGuess|s$season" + "e$episode"
                        val epList = episodeKey[key]
                        if (epList != null && epList.size == 1) {
                            chosen = epList[0]; method = "series_season_episode"; verified = true; confidence = 0.95
                        }
                    }
                }
            }
            if (chosen == null) {
                val parsed = parseName(display)
                val year = parsed.second
                val titleGuess = parsed.first
                if (year > 0 && titleGuess.isNotBlank()) {
                    val list = titleYearKey[normalize(titleGuess) + "|" + year]
                    if (list != null && list.size == 1) {
                        chosen = list[0]; method = "title_year"; verified = false; confidence = 0.6
                    }
                }
            }
            val candidateId = chosen?.optString("itemId").orEmpty()
            if (chosen != null && candidateId.isNotBlank() && usedItems.add(candidateId)) {
                mappings.put(JSONObject()
                    .put("itemId", candidateId)
                    .put("localFileUri", uri)
                    .put("matchMethod", method)
                    .put("verified", verified)
                    .put("confidence", confidence))
                if (verified) verifiedCount++ else unverifiedCount++
            }
        }
        repository.replaceLocalMappings(accountKey, mappings)
        return JSONObject()
            .put("mappedCount", mappings.length())
            .put("verifiedCount", verifiedCount)
            .put("unverifiedCount", unverifiedCount)
            .put("unmatchedCount", maxOf(0, localFiles.length() - mappings.length()))
    }

    private fun seriesGuessFromName(fileName: String): String {
        val stem = fileName.substringBeforeLast('.')
        val m = EPISODE_PATTERNS.firstNotNullOfOrNull { it.find(stem) }
        if (m != null) {
            val before = stem.substring(0, m.range.first)
            val cleaned = before.replace(Regex("[._\\-]+"), " ")
                .replace(Regex("\\((19|20)\\d{2}\\)"), " ")
                .replace(Regex("\\b(19|20)\\d{2}\\b"), " ")
                .replace(Regex("\\s+"), " ").trim()
            if (cleaned.isNotEmpty()) return cleaned
        }
        return parseName(fileName).first
    }

    fun mediaTypeFor(name: String, mime: String): String? {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
        val lowerMime = mime.lowercase(Locale.US)
        if (lowerMime.startsWith("video/") || ext in VIDEO_EXTENSIONS) return "video"
        if (lowerMime.startsWith("audio/") || ext in AUDIO_EXTENSIONS) return "audio"
        return null
    }

    /** returns titleGuess, year, season, episode */
    fun parseName(fileName: String): Quad4 {
        val stem = fileName.substringBeforeLast('.', fileName)
        var season = 0
        var episode = 0
        var matchStart = -1
        var matchEnd = -1
        for (pattern in EPISODE_PATTERNS) {
            val m = pattern.find(stem) ?: continue
            val groups = m.groupValues
            if (pattern.pattern.contains("(?i)s")) {
                season = groups.getOrNull(1)?.toIntOrNull() ?: 0
                episode = groups.getOrNull(2)?.toIntOrNull() ?: 0
            } else {
                season = groups.getOrNull(1)?.toIntOrNull() ?: 0
                episode = groups.getOrNull(2)?.toIntOrNull() ?: 0
            }
            matchStart = m.range.first
            matchEnd = m.range.last + 1
            break
        }
        val yearMatch = YEAR_REGEX.find(stem)
        val year = yearMatch?.value?.toIntOrNull() ?: 0
        var titlePart = stem
        if (matchStart >= 0) {
            // For episodes use the series name as the title guess.
            titlePart = stem.substring(0, matchStart)
        }
        var cleaned = titlePart
            .replace(Regex("\\((19|20)\\d{2}\\)"), " ")
            .replace(Regex("\\b(19|20)\\d{2}\\b"), " ")
            .replace(Regex("\\[(?:1080p|720p|2160p|4k|bluray|web-?dl|webrip|x264|x265|hevc|h\\.?264|h\\.?265)[^\\]]*\\]", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("[._]+"), " ")
            .replace(Regex("\\s+-\\s+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim(' ', '-', '_', '.')
        if (cleaned.isBlank()) cleaned = stem
        return Quad4(cleaned, year, season, episode)
    }

    data class Quad4(val first: String, val second: Int, val third: Int, val fourth: Int)

    companion object {
        private const val TAG = "LocalMediaIndexer"
        private const val MAX_FILES = 4000
        private const val MAX_DEPTH = 14
        private const val MAX_INDEXED_PATH = 500

        private val VIDEO_EXTENSIONS = setOf(
            "mp4", "mkv", "avi", "mov", "m4v", "webm", "ts", "m2ts", "flv", "wmv", "mpg", "mpeg", "3gp", "ogv"
        )
        private val AUDIO_EXTENSIONS = setOf(
            "mp3", "flac", "aac", "m4a", "ogg", "opus", "wav", "wma", "alac", "ape"
        )
        private val EPISODE_PATTERNS = listOf(
            Regex("(?i)s(\\d{1,2})[ ._-]*e(\\d{1,3})"),
            Regex("(?i)(\\d{1,2})x(\\d{1,3})")
        )
        private val YEAR_REGEX = Regex("(?<!\\d)(19|20)\\d{2}(?!\\d)")

        fun normalize(value: String): String {
            var name = value.trim().lowercase(Locale.US)
            val dot = name.lastIndexOf('.')
            if (dot > 0 && name.length - dot <= 5) name = name.substring(0, dot)
            return name.replace(Regex("[^a-z0-9]+"), " ").trim()
        }
    }
}
