package com.mediaremote.app.server



import java.net.InetAddress
import java.net.NetworkInterface
import java.security.MessageDigest
import java.security.SecureRandom

import java.util.UUID
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.experimental.and

/** PBKDF2-HMAC-SHA256 with per-user random salt (same format as Windows). */
object ServerCrypto {
    private const val ITERATIONS = 210_000
    private const val SALT_BYTES = 16
    private const val HASH_BYTES = 32

    fun hashPassword(password: String): String {
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val hash = pbkdf2(password, salt, ITERATIONS, HASH_BYTES)
        return "pbkdf2_sha256$$ITERATIONS$${b64(salt)}$${b64(hash)}"
    }

    fun verifyPassword(password: String, stored: String): Boolean {
        val parts = stored.split('$')
        if (parts.size != 4 || parts[0] != "pbkdf2_sha256") return false
        val iterations = parts[1].toIntOrNull() ?: return false
        if (iterations < 10_000 || iterations > 2_000_000) return false
        return try {
            val salt = ServerBase64.decode(parts[2])
            val expected = ServerBase64.decode(parts[3])
            val actual = pbkdf2(password, salt, iterations, expected.size)
            constantTimeEquals(expected, actual)
        } catch (_: Exception) {
            false
        }
    }

    private fun pbkdf2(password: String, salt: ByteArray, iterations: Int, length: Int): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, length * 8)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        var diff = 0
        for (i in a.indices) diff = diff or (a[i].toInt() xor b[i].toInt())
        return diff == 0
    }

    fun newToken(): String = b64Url(ByteArray(32).also { SecureRandom().nextBytes(it) })
    fun newId(): String = UUID.randomUUID().toString().replace("-", "")
    fun sha256Base64Url(value: String): String =
        b64Url(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)))

    private fun b64(bytes: ByteArray): String = ServerBase64.encode(bytes)
    private fun b64Url(bytes: ByteArray): String = b64(bytes).replace('+', '-').replace('/', '_').trimEnd('=')
}

/** LAN-only client filter; public-internet clients are refused by default. */
object NetworkGuard {
    fun isLocalNetwork(address: InetAddress): Boolean {
        if (address.isLoopbackAddress) return true
        val bytes = address.address
        if (bytes.size != 4) return (bytes[0].toInt() and 0xFF) == 0xfe || (bytes[0].toInt() and 0xFF) == 0xfd
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        return when (b0) {
            10, 127 -> true
            172 -> b1 in 16..31
            192 -> b1 == 168 || (b1 == 0 && b2 == 0)
            169 -> b1 == 254
            100 -> b1 in 64..127
            else -> false
        }
    }

    fun parseAddress(raw: String): InetAddress? = try {
        InetAddress.getByName(raw)
    } catch (_: Exception) {
        null
    }

    fun lanAddresses(port: Int): List<String> {
        val result = LinkedHashSet<String>()
        try {
            for (nic in NetworkInterface.getNetworkInterfaces()) {
                if (!nic.isUp) continue
                for (addr in nic.inetAddresses) {
                    if (addr is java.net.Inet6Address) continue
                    if (!isLocalNetwork(addr) || addr.isLoopbackAddress) continue
                    result.add("http://${addr.hostAddress}:$port")
                }
            }
        } catch (_: Exception) { }
        if (result.isEmpty()) result.add("http://127.0.0.1:$port")
        return result.toList()
    }
}

object MediaNames {
    val VIDEO_EXTENSIONS = setOf(
        "mp4", "m4v", "mkv", "avi", "mov", "webm", "ts", "m2ts", "mpg", "mpeg", "wmv", "flv", "3gp"
    )
    val AUDIO_EXTENSIONS = setOf(
        "mp3", "flac", "m4a", "aac", "ogg", "opus", "wma", "wav", "alac"
    )
    private val seasonEpisode = Regex("(.+?)[/\\\\]?[Ss]?(\\d{1,2})[ _.-]?[Ee](\\d{1,3})")
    private val seasonFolder = Regex("[Ss]eason[ _.-]?(\\d{1,2})")
    private val episodeNumber = Regex("[Ee](\\d{1,3})")

    fun isSupported(ext: String): Boolean =
        VIDEO_EXTENSIONS.contains(ext.lowercase()) || AUDIO_EXTENSIONS.contains(ext.lowercase())

    fun mediaTypeFor(ext: String): String =
        if (AUDIO_EXTENSIONS.contains(ext.lowercase())) "audio" else "video"

    fun titleFromFileName(name: String): String {
        val dot = name.lastIndexOf('.')
        val raw = if (dot > 0) name.substring(0, dot) else name
        return raw.replace('_', ' ').trim().ifEmpty { name }
    }

    fun applyHierarchy(
        item: MediaItemDto,
        relativePath: String,
        libraryType: String,
        tagTitle: String?,
        tagArtist: String?,
        tagAlbum: String?
    ) {
        val normalized = relativePath.replace('\\', '/')
        when (libraryType) {
            "tvshows" -> {
                val match = seasonEpisode.find(normalized)
                val season: Int?
                val episodeNo: Int?
                var series: String? = null
                if (match != null) {
                    season = match.groupValues[2].toIntOrNull()
                    episodeNo = match.groupValues[3].toIntOrNull()
                    val rawSeries = match.groupValues[1].trim(' ', '/', '-', '.')
                    if (rawSeries.isNotEmpty()) {
                        series = rawSeries.substringAfterLast('/').trim()
                    }
                } else {
                    season = seasonFolder.find(normalized)?.groupValues?.getOrNull(1)?.toIntOrNull()
                    episodeNo = episodeNumber.find(normalized.substringAfterLast('/'))
                        ?.groupValues?.getOrNull(1)?.toIntOrNull()
                }
                if (series.isNullOrBlank() && !tagTitle.isNullOrBlank()) series = tagTitle
                item.apply {
                    this.seasonNumber = season
                    this.episodeNumber = episodeNo
                    this.seriesName = series
                }
                if (!series.isNullOrBlank()) {
                    item.title = if (episodeNo != null)
                        "$series - S${String.format("%02d", season ?: 0)}E${String.format("%02d", episodeNo)}"
                    else series
                }
            }
            "music" -> {
                if (!tagArtist.isNullOrBlank()) item.artist = tagArtist
                if (!tagAlbum.isNullOrBlank()) item.album = tagAlbum
                if (!tagTitle.isNullOrBlank()) item.title = tagTitle
                val parts = normalized.split('/')
                if (item.artist == null && parts.size >= 2) item.artist = parts[parts.size - 2].trim()
                if (item.album == null && parts.size >= 3 && !parts[parts.size - 3].equals("Various Artists", true)) {
                    item.album = parts[parts.size - 2].trim()
                }
            }
        }
    }
}

object ServerTime {
    private val isoFormat = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply {
        timeZone = java.util.TimeZone.getTimeZone("UTC")
    }

    @Synchronized
    fun isoFromEpochMs(epochMs: Long): String = isoFormat.format(java.util.Date(epochMs))

    fun utcNow(): String = isoFromEpochMs(System.currentTimeMillis())
}
