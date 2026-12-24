package com.mediaremote.app.remote.data

import com.mediaremote.app.remote.domain.RemoteProtocol
import com.mediaremote.app.remote.domain.RemoteServerEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/** Transport abstraction so protocol logic can be tested over a real receiver. */
interface RemoteTransport {
    val events: Flow<RemoteServerEvent>
    val isOpen: Boolean
    suspend fun open(url: String, client: OkHttpClient): Boolean
    fun send(json: String): Boolean
    fun close(code: Int = 1000, reason: String = "client disconnect")
    fun lastOpenError(): String? = null
}

/**
 * Coroutine-based RFC 6455 WebSocket transport. All JSON decoding happens here;
 * handshake, auth, rate limiting and command state live in the controller.
 */
class RemoteWebSocketTransport : RemoteTransport {
    private val mutex = Mutex()
    // Buffered channel preserves the server's first "hello" even when it
    // arrives before the collector coroutine subscribes on the main dispatcher.
    private val eventChannel = Channel<RemoteServerEvent>(Channel.UNLIMITED)
    override val events: Flow<RemoteServerEvent> = eventChannel.receiveAsFlow()

    @Volatile
    private var socket: WebSocket? = null

    @Volatile
    private var connected = false

    @Volatile
    private var openFailure: String? = null

    @Volatile
    private var activeOpenId = 0

    override val isOpen: Boolean get() = connected && socket != null

    override fun lastOpenError(): String? = openFailure

    override suspend fun open(url: String, client: OkHttpClient): Boolean = mutex.withLock {
        closeInternal(1000, "replacing socket")
        openFailure = null
        val request = Request.Builder()
            .url(url)
            .header("Origin", RemoteProtocol.ORIGIN)
            .build()
        connected = false
        val openId = ++activeOpenId
        val opened = CompletableDeferred<Boolean>()
        val established = java.util.concurrent.atomic.AtomicBoolean(false)
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                if (openId != activeOpenId) return
                connected = true
                established.set(true)
                if (!opened.isCompleted) opened.complete(true)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (openId == activeOpenId) eventChannel.trySend(RemoteJson.parseServerEvent(text))
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                // Server rejects binary frames; ignore defensively.
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (openId == activeOpenId) connected = false
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                val current = openId == activeOpenId
                if (current) {
                    connected = false
                    socket = null
                }
                if (!opened.isCompleted) {
                    opened.complete(false)
                    return
                }
                if (current && established.get()) {
                    eventChannel.trySend(
                        RemoteServerEvent.Error(
                            com.mediaremote.app.remote.domain.RemoteError(
                                "NETWORK_ERROR",
                                if (reason.isNotBlank()) "Connection closed: $reason" else "Connection to the PC was closed."
                            )
                        )
                    )
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: okhttp3.Response?) {
                val current = openId == activeOpenId
                if (current) {
                    connected = false
                    socket = null
                }
                if (!opened.isCompleted) {
                    openFailure = t.message?.takeIf { it.isNotBlank() }
                        ?: response?.let { "HTTP ${it.code}" }
                        ?: "Connection failed"
                    opened.complete(false)
                    return
                }
                if (current && established.get() && t !is CancellationException) {
                    eventChannel.trySend(
                        RemoteServerEvent.Error(
                            com.mediaremote.app.remote.domain.RemoteError(
                                "NETWORK_ERROR", "Connection to the PC was interrupted."
                            )
                        )
                    )
                }
            }
        }
        val ws = client.newWebSocket(request, listener)
        socket = ws
        val ok = withTimeoutOrNull(RemoteProtocol.WS_CONNECT_TIMEOUT_MS) { opened.await() } ?: false
        if (!ok) {
            if (openFailure == null) openFailure = "Connection timed out"
            closeInternal(1000, if (openFailure == "Connection timed out") "connect timeout" else "connect failed")
            false
        } else true
    }

    override fun send(json: String): Boolean {
        val ws = socket ?: return false
        return try {
            connected && ws.send(json)
        } catch (_: Exception) {
            false
        }
    }

    override fun close(code: Int, reason: String) {
        closeInternal(code, reason)
    }

    private fun closeInternal(code: Int, reason: String) {
        activeOpenId++
        connected = false
        drainEvents()
        val ws = socket
        socket = null
        if (ws != null) {
            try { ws.close(code, reason) } catch (_: Exception) { }
            try { ws.cancel() } catch (_: Exception) { }
        }
    }

    private fun drainEvents() {
        while (eventChannel.tryReceive().isSuccess) { /* drop stale events from prior socket */ }
    }
}
