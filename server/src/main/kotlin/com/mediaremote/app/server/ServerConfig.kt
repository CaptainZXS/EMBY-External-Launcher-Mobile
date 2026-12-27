package com.mediaremote.app.server

import java.io.File

data class ServerConfig(
    var serverId: String = "",
    var serverName: String = "",
    var port: Int = 8098,
    var localNetworkOnly: Boolean = true,
    var apiVersion: String = "1.0",
    var version: String = "1.0.0",
    var platform: String = "android",
    var initialized: Boolean = false
) {
    fun toDto(): ServerInfoDto = ServerInfoDto(
        serverId = serverId,
        serverName = serverName,
        apiVersion = apiVersion,
        version = version,
        platform = platform,
        initialized = initialized,
        localNetworkOnly = localNetworkOnly,
        port = port
    )
}

object ServerConfigStore {
    fun load(file: File): ServerConfig {
        if (!file.exists()) return ServerConfig()
        return ServerJson.fromJson(file.readText(Charsets.UTF_8), ServerConfig::class.java) ?: ServerConfig()
    }

    fun save(file: File, config: ServerConfig) = writeJson(file, config)
}
