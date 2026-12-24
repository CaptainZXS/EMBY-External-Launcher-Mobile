package com.mediaremote.app.remote.data

import com.mediaremote.app.remote.domain.RemoteProtocol
import com.mediaremote.app.remote.domain.RemoteServerEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

    override val isOpen: Boolean get() = connected && socket != null

    override suspend fun open(url: String, client: OkHttpClient): Boolean = mutex.withLock {
        closeInternal(1000, "replacing socket")
        val request = Request.Builder()
            .url(url)
            .header("Origin", RemoteProtocol.ORIGIN)
            .build()
        connected = false
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                if (socket === webSocket) connected = true
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                eventChannel.trySend(RemoteJson.parseServerEvent(text))
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                // Server rejects binary frames; ignore defensively.
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (socket === webSocket) connected = false
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (socket === webSocket) {
                    connected = false
                    socket = null
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: okhttp3.Response?) {
                if (socket === webSocket) {
                    connected = false
                    socket = null
                }
                if (t !is CancellationException) {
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
        val deadline = System.currentTimeMillis() + RemoteProtocol.WS_CONNECT_TIMEOUT_MS
        while (!connected && System.currentTimeMillis() < deadline) {
            delay(20)
        }
        if (!connected) {
            closeInternal(1000, "connect timeout")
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
