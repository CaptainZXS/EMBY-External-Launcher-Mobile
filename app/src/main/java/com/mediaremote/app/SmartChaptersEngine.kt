package com.mediaremote.app

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.net.URI
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Observable status of the single background Smart Chapters analyzer. */
data class SmartAnalysisUiState(
    val itemId: String = "",
    val status: String = "",
    val processedMs: Long = 0L,
    val durationMs: Long = 0L
) {
    val isRunning: Boolean get() = status == "RUNNING"
}

/**
 * Process-scoped Smart Chapters manager.
 *
 * Generates application-owned chapters from audio via [AudioPcmDecoder] and
 * [SmartChaptersRules], stores them in [LauncherRepository] under the account
 * key, caches results by analysis version + settings hash, checkpoints progress
 * for interruption/resume, and preserves user-edited/manual chapters.
 *
 * Only one analysis runs at a time on [Dispatchers.IO]; playback and UI are
 * never blocked. No extracted audio is written to disk or uploaded.
 */
class SmartChaptersEngine(
    private val context: Context,
    private val repository: LauncherRepository,
    private val embyRepository: EmbyRepository,
    private val preferences: AppPreferences,
    private val deviceId: String,
    private val scope: CoroutineScope
) {
    val settings: StateFlow<SmartChaptersSettings> = preferences.smartChapters

    private val mutex = Mutex()
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val partialWindows = ConcurrentHashMap<String, MutableList<AudioWindow>>()
    private val _analysisState = MutableStateFlow(SmartAnalysisUiState())
    val analysisState: StateFlow<SmartAnalysisUiState> = _analysisState.asStateFlow()

    fun chapters(accountKey: String, itemId: String): List<SmartChapter> =
        repository.getSmartChapters(accountKey, itemId)

    fun cancelItem(accountKey: String, itemId: String) {
        activeJobs.remove("$accountKey|$itemId")?.cancel()
    }

    fun ensureAnalyzed(
        session: EmbySession,
        itemId: String,
        localUri: String? = null,
        force: Boolean = false
    ) {
        if (!settings.value.enabled) return
        val accountKey = repository.accountKey(session.serverId, session.userId)
        val key = "$accountKey|$itemId"
        if (!force && (activeJobs[key]?.isActive == true)) return
        if (!force) {
            val existing = repository.getSmartAnalysis(accountKey, itemId)
            if (existing?.status == "COMPLETE" &&
                !SmartChaptersRules.shouldRegenerate(
                    existing.analysisVersion,
                    existing.settingsHash,
                    settings.value
                )
            ) return
            // Do not repeatedly retry an analysis that already failed with the
            // same settings; only explicit regeneration or a settings change retries.
            if (existing?.status == "FAILED" &&
                existing.settingsHash == SmartChaptersSettings.settingsHash(settings.value)
            ) return
        }
        activeJobs[key]?.cancel()
        val job = scope.launch {
            mutex.withLock {
                runAnalysis(accountKey, session, itemId, localUri, force)
            }
        }
        activeJobs[key] = job
        job.invokeOnCompletion { activeJobs.remove(key, job) }
    }

    fun regenerate(session: EmbySession, itemId: String, localUri: String? = null) {
        val accountKey = repository.accountKey(session.serverId, session.userId)
        repository.setSmartAnalysis(accountKey, itemId, "PENDING", processedMs = 0L)
        partialWindows.remove("$accountKey|$itemId")
        ensureAnalyzed(session, itemId, localUri, force = true)
    }

    fun clearCache(): Int {
        activeJobs.values.forEach { it.cancel() }
        activeJobs.clear()
        partialWindows.clear()
        _analysisState.value = SmartAnalysisUiState()
        return repository.clearSmartChaptersCache()
    }

    fun addManualChapter(accountKey: String, itemId: String, title: String, startMs: Long): SmartChapter? {
        val cleanTitle = title.trim().ifBlank {
            "Chapter ${GeneralPlayerGestureRules.formatTime(startMs)}"
        }
        val chapter = SmartChapter(
            chapterId = "manual-${UUID.randomUUID()}",
            accountKey = accountKey,
            itemId = itemId,
            startMs = startMs.coerceAtLeast(0L),
            endMs = null,
            title = cleanTitle,
            category = SmartChapterCategory.LOUD_PEAK.key,
            confidence = 1f,
            source = "manual",
            userEdited = true,
            analysisVersion = SmartChaptersSettings.ANALYSIS_VERSION
        )
        return if (repository.upsertSmartChapter(chapter)) chapter else null
    }

    fun updateChapter(chapter: SmartChapter): Boolean =
        repository.upsertSmartChapter(chapter.copy(userEdited = true, updatedAt = System.currentTimeMillis()))

    fun deleteChapter(accountKey: String, itemId: String, chapterId: String): Boolean =
        repository.deleteSmartChapter(accountKey, itemId, chapterId)

    private suspend fun runAnalysis(
        accountKey: String,
        session: EmbySession,
        itemId: String,
        localUri: String?,
        force: Boolean
    ) {
        val cfg = settings.value
        val hash = SmartChaptersSettings.settingsHash(cfg)
        val key = "$accountKey|$itemId"
        val existing = repository.getSmartAnalysis(accountKey, itemId)
        val resumable = !force && existing != null &&
            existing.status in setOf("RUNNING", "CANCELLED", "PENDING") &&
            existing.settingsHash == hash &&
            existing.analysisVersion == SmartChaptersSettings.ANALYSIS_VERSION &&
            existing.processedMs > 0L
        val startMs = if (resumable && existing != null) existing.processedMs else 0L
        if (!resumable) partialWindows.remove(key)

        repository.setSmartAnalysis(
            accountKey, itemId, "RUNNING", settingsHash = hash,
            analysisVersion = SmartChaptersSettings.ANALYSIS_VERSION,
            processedMs = startMs
        )
        _analysisState.value = SmartAnalysisUiState(itemId, "RUNNING", startMs, existing?.durationMs ?: 0L)

        try {
            val candidates = audioSourceCandidates(session, itemId, localUri, accountKey)
            val accumulated = partialWindows.getOrPut(key) { mutableListOf() }
            var decoded: AudioPcmDecoder.DecodeResult? = null
            var lastError: Exception? = null
            val activeJob = currentCoroutineContext()[kotlinx.coroutines.Job]
            for (candidate in candidates) {
                try {
                    decoded = AudioPcmDecoder.decode(
                        context = context,
                        source = candidate,
                        startMs = startMs,
                        onProgress = { processed ->
                            repository.setSmartAnalysis(
                                accountKey, itemId, "RUNNING", hash,
                                SmartChaptersSettings.ANALYSIS_VERSION,
                                processedMs = processed, durationMs = processed
                            )
                            _analysisState.value = SmartAnalysisUiState(itemId, "RUNNING", processed, processed)
                        },
                        isCancelled = { activeJob?.isActive?.not() ?: false }
                    )
                    break
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                }
            }
            val result = decoded ?: throw lastError
                ?: UnsupportedAudioException("No accessible audio source for this item.")
            accumulated.addAll(result.windows)
            if (result.cancelled) {
                repository.setSmartAnalysis(
                    accountKey, itemId, "CANCELLED", hash,
                    SmartChaptersSettings.ANALYSIS_VERSION,
                    processedMs = result.processedMs, durationMs = result.durationMs
                )
                _analysisState.value = SmartAnalysisUiState(itemId, "CANCELLED", result.processedMs, result.durationMs)
                return
            }
            val events = SmartChaptersRules.detectEvents(accumulated, cfg.sensitivity)
            val drafts = SmartChaptersRules.buildChapters(
                events = events,
                minSpacingMs = SmartChaptersSettings.normalizeSpacing(cfg.minSpacingSeconds) * 1_000L,
                durationMs = if (result.durationMs > 0L) result.durationMs else (result.processedMs + 1_000L),
                itemId = itemId
            ).map { it.copy(accountKey = accountKey) }
            repository.saveSmartChapters(accountKey, itemId, drafts)
            repository.setSmartAnalysis(
                accountKey, itemId, "COMPLETE", hash,
                SmartChaptersSettings.ANALYSIS_VERSION,
                processedMs = result.processedMs, durationMs = result.durationMs
            )
            partialWindows.remove(key)
            _analysisState.value = SmartAnalysisUiState(itemId, "COMPLETE", result.processedMs, result.durationMs)
        } catch (e: kotlinx.coroutines.CancellationException) {
            repository.setSmartAnalysis(
                accountKey, itemId, "CANCELLED", hash,
                SmartChaptersSettings.ANALYSIS_VERSION,
                processedMs = 0L
            )
            partialWindows.remove(key)
            _analysisState.value = SmartAnalysisUiState(itemId, "CANCELLED")
        } catch (t: Throwable) {
            // Never let audio-decoder/media errors crash the playback process.
            val message = t.message?.take(160).orEmpty()
            repository.setSmartAnalysis(
                accountKey, itemId, "FAILED", hash,
                SmartChaptersSettings.ANALYSIS_VERSION,
                processedMs = 0L,
                error = message
            )
            partialWindows.remove(key)
            _analysisState.value = SmartAnalysisUiState(itemId, "FAILED")
        }
    }

    /** Ordered candidates: local file first, then audio-only Emby stream, then range-read media stream. */
    private suspend fun audioSourceCandidates(
        session: EmbySession,
        itemId: String,
        localUri: String?,
        accountKey: String
    ): List<SmartAudioSource> {
        val out = mutableListOf<SmartAudioSource>()
        if (!localUri.isNullOrBlank() && isLocalUriAccessible(localUri)) {
            out.add(SmartAudioSource.LocalUri(Uri.parse(localUri)))
        }
        val mapped = repository.findLocalFileForItem(accountKey, itemId)
        if (!mapped.isNullOrBlank() && isLocalUriAccessible(mapped)) {
            out.add(SmartAudioSource.LocalUri(Uri.parse(mapped)))
        }
        val headers = linkedMapOf(
            "X-Emby-Token" to session.accessToken,
            "X-Emby-Client" to EmbyHttpClient.CLIENT_NAME,
            "X-Emby-Client-Version" to EmbyHttpClient.VERSION,
            "X-Emby-Device-Name" to AppContainer.deviceDisplayName(),
            "X-Emby-Device-Id" to deviceId
        )
        val audioOnly = trustedAbsoluteUrl(
            session.serverUrl,
            "/Audio/${encode(itemId)}/universal?UserId=${encode(session.userId)}&DeviceId=${encode(deviceId)}"
        )
        if (audioOnly != null) {
            out.add(SmartAudioSource.Http(PlaybackResolver.stripTokenQueryParams(audioOnly), headers))
        }
        try {
            val info = embyRepository.getPlaybackInfo(
                itemId,
                PlaybackResolver.buildPlaybackInfoBody(
                    userId = session.userId,
                    maxStreamingBitrate = 192_000,
                    preferTranscode = false
                )
            )
            val mediaSource = (info as? ApiResult.Success)?.value?.mediaSources?.firstOrNull()
            val raw = mediaSource?.directStreamUrl?.ifBlank { mediaSource.transcodingUrl }.orEmpty()
            val absolute = trustedAbsoluteUrl(session.serverUrl, raw)
            if (absolute != null) {
                out.add(SmartAudioSource.Http(PlaybackResolver.stripTokenQueryParams(absolute), headers))
            }
        } catch (_: Exception) {
            // Offline or server unreachable: local candidates are still usable.
        }
        return out
    }

    private fun isLocalUriAccessible(uriText: String): Boolean = try {
        val uri = Uri.parse(uriText)
        when (uri.scheme) {
            "file" -> {
                val path = uri.path ?: ""
                path.isNotBlank() && java.io.File(path).let { it.exists() && it.canRead() }
            }
            "content" -> context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
            else -> false
        }
    } catch (_: Exception) { false }

    /** Rejects absolute URLs outside the authenticated Emby server origin (no token exfiltration). */
    private fun trustedAbsoluteUrl(serverUrl: String, raw: String): String? {
        if (raw.isBlank()) return null
        val absolute = if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) raw
        else serverUrl.trimEnd('/') + "/" + raw.trimStart('/')
        return try {
            val configured = URI(serverUrl)
            val candidate = URI(absolute)
            val sameOrigin = candidate.scheme.equals(configured.scheme, true) &&
                candidate.host.equals(configured.host, true) &&
                candidate.port == configured.port &&
                candidate.userInfo == null
            if (sameOrigin) absolute else null
        } catch (_: Exception) { null }
    }

    private fun encode(value: String): String = java.net.URLEncoder.encode(value, "UTF-8")

    /** Formats a chapter label for manual creation from the current playback time. */
    fun defaultManualTitle(positionMs: Long): String =
        "Chapter ${GeneralPlayerGestureRules.formatTime(positionMs)}"
}
