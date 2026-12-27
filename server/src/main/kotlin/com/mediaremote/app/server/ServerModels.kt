package com.mediaremote.app.server

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import java.io.File

/** Shared wire models. Field names match server/API_CONTRACT.md and the Windows implementation. */
object ServerJson {
    val gson: Gson = GsonBuilder().serializeNulls().disableHtmlEscaping().create()

    fun <T> toJson(value: T): String = gson.toJson(value)
    inline fun <reified T> fromJson(json: String): T? = try {
        gson.fromJson(json, T::class.java)
    } catch (_: Exception) {
        null
    }
    fun <T> fromJson(json: String, type: Class<T>): T? = try {
        gson.fromJson(json, type)
    } catch (_: Exception) {
        null
    }
}

class ServerException(val status: Int, val code: String, message: String) : Exception(message)

data class ServerInfoDto(
    val serverId: String = "",
    val serverName: String = "",
    val apiVersion: String = "1.0",
    val version: String = "1.0.0",
    val platform: String = "android",
    val initialized: Boolean = false,
    val localNetworkOnly: Boolean = true,
    val port: Int = 8098,
    var lanAddresses: List<String> = emptyList()
)

data class UserDto(
    val id: String = "",
    val username: String = "",
    val isAdmin: Boolean = true,
    val createdAt: String = ""
)

data class AuthResponseDto(
    val token: String = "",
    val user: UserDto = UserDto(),
    val server: ServerInfoDto = ServerInfoDto()
)

data class InitializeRequest(
    val serverName: String = "",
    val username: String = "",
    val password: String = "",
    val confirmPassword: String = "",
    val port: Int? = null
)

data class LoginRequest(val username: String = "", val password: String = "")
data class EmbyLoginRequest(val Username: String = "", val Pw: String = "")

data class RegisteredFolderDto(
    val id: String = "",
    val name: String = "",
    val reference: String = "",
    val kind: String = "saf",
    val permissionGranted: Boolean = true,
    var available: Boolean = true,
    val addedAt: String = "",
    var lastCheckedAt: String? = null
)

data class FolderRequest(val name: String = "", val reference: String = "", val kind: String = "saf")

data class LibraryDto(
    val id: String = "",
    val name: String = "",
    val type: String = "movies",
    val folderIds: List<String> = emptyList(),
    val createdAt: String = "",
    val metadataEnabled: Boolean = true,
    val scanEnabled: Boolean = true,
    val artworkEnabled: Boolean = true,
    val artworkStorage: String = "server"
)

data class LibraryRequest(
    val name: String = "",
    val type: String = "movies",
    val folderIds: List<String> = emptyList(),
    val metadataEnabled: Boolean = true,
    val scanEnabled: Boolean = true,
    val artworkEnabled: Boolean = true,
    val artworkStorage: String = "server"
)

data class ScanIdsDto(val scanIds: List<String> = emptyList())
data class ArtworkJobListDto(val jobs: List<ArtworkJobDto> = emptyList())
data class ArtworkSummaryDto(val total: Int = 0, val landscape: Int = 0, val portrait: Int = 0)

data class TrackDto(
    val codec: String? = null,
    val language: String? = null,
    val channels: Int? = null,
    val title: String? = null
)

data class MediaItemDto(
    var id: String = "",
    var libraryId: String = "",
    var folderId: String = "",
    var title: String = "",
    var originalFileName: String = "",
    var filePath: String = "",
    var fileReference: String = "",
    var fileSize: Long = 0L,
    var mediaType: String = "video",
    var container: String? = null,
    var durationSeconds: Double? = null,
    var width: Int? = null,
    var height: Int? = null,
    var frameRate: Double? = null,
    var videoCodec: String? = null,
    var audioCodec: String? = null,
    var bitrate: Long? = null,
    var audioTracks: List<TrackDto>? = null,
    var subtitleTracks: List<TrackDto>? = null,
    var dateModified: String? = null,
    var seriesName: String? = null,
    var seasonNumber: Int? = null,
    var episodeNumber: Int? = null,
    var artist: String? = null,
    var album: String? = null,
    var trackNumber: Int? = null,
    var artworkLandscape: Boolean = false,
    var artworkPortrait: Boolean = false,
    var artworkSourcePositionSeconds: Double? = null,
    var metadataProvider: String = "none",
    var metadataUpdatedAt: String? = null,
    var scanSignature: String = "",
    var unavailable: Boolean = false
)

data class ItemsResponseDto(val items: List<MediaItemDto> = emptyList(), val totalCount: Int = 0)
data class FoldersResponseDto(val folders: List<RegisteredFolderDto> = emptyList())
data class LibrariesResponseDto(val libraries: List<LibraryDto> = emptyList())
data class ScansResponseDto(val scans: List<ScanProgressDto> = emptyList())
data class ScanListDto(val scans: List<ScanProgressDto> = emptyList())
data class LibraryListDto(val libraries: List<LibraryDto> = emptyList())
data class ScanIdDto(val scanId: String = "")
data class ArtworkJobIdDto(val jobId: String = "")
data class ErrorDto(val code: String = "INTERNAL_ERROR", val message: String = "")

data class UserItemDataDto(
    val itemId: String = "",
    var played: Boolean = false,
    var favorite: Boolean = false,
    var positionSeconds: Double = 0.0,
    var updatedAt: String = ""
)

data class ScanProgressDto(
    val scanId: String = "",
    val libraryId: String = "",
    var status: String = "queued",
    var currentLibrary: String = "",
    var filesDiscovered: Int = 0,
    var filesProcessed: Int = 0,
    var filesRemaining: Int = 0,
    var newItems: Int = 0,
    var metadataTotal: Int = 0,
    var metadataProcessed: Int = 0,
    var errors: Int = 0,
    val errorDetails: MutableList<String> = mutableListOf(),
    var completed: Boolean = false,
    val startedAt: String = "",
    var finishedAt: String? = null
)

data class ArtworkJobDto(
    val jobId: String = "",
    val scope: String = "item",
    val targetId: String = "",
    var status: String = "queued",
    var total: Int = 0,
    var processed: Int = 0,
    var succeeded: Int = 0,
    var failed: Int = 0,
    val errors: MutableList<String> = mutableListOf(),
    var completed: Boolean = false
)

data class ArtworkRecordDto(
    val id: String = "",
    val itemId: String = "",
    val variant: String = "landscape",
    val filePath: String = "",
    val width: Int? = null,
    val height: Int? = null,
    val bytes: Long? = null,
    val sourcePositionSeconds: Double? = null,
    val generatedAt: String = ""
)

data class ArtworkRequest(val variant: String? = null)

fun writeJson(file: File, value: Any) {
    file.parentFile?.mkdirs()
    val tmp = File(file.path + ".tmp")
    tmp.writeText(ServerJson.toJson(value), Charsets.UTF_8)
    if (!tmp.renameTo(file)) {
        file.writeText(tmp.readText(Charsets.UTF_8), Charsets.UTF_8)
        tmp.delete()
    }
}
