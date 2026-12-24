package com.mediaremote.app.remote.domain

/**
 * Deterministic token buckets mirroring the desktop receiver's limits
 * (general 45 / 30 per s, mouse 240 / 180 per s). Injectable clock keeps
 * behavior testable without sleeps.
 */
class TokenBucket(
    val capacity: Int,
    val refillPerSecond: Int,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private var tokens: Double = capacity.toDouble()
    private var lastRefillMs: Long = clock()

    @Synchronized
    fun tryConsume(cost: Int = 1): Boolean {
        val now = clock()
        val elapsed = (now - lastRefillMs).coerceAtLeast(0L)
        tokens = (tokens + elapsed * refillPerSecond / 1000.0).coerceAtMost(capacity.toDouble())
        lastRefillMs = now
        if (tokens < cost) return false
        tokens -= cost
        return true
    }

    @Synchronized
    fun reset() {
        tokens = capacity.toDouble()
        lastRefillMs = clock()
    }
}

class RemoteRateLimiter(
    private val clock: () -> Long = System::currentTimeMillis
) {
    val general = TokenBucket(
        RemoteProtocol.GENERAL_BUCKET_CAPACITY,
        RemoteProtocol.GENERAL_REFILL_PER_SECOND,
        clock
    )
    val mouse = TokenBucket(
        RemoteProtocol.MOUSE_BUCKET_CAPACITY,
        RemoteProtocol.MOUSE_REFILL_PER_SECOND,
        clock
    )

    fun tryConsumeGeneral(): Boolean = general.tryConsume()
    fun tryConsumeMouse(): Boolean = mouse.tryConsume()
    fun reset() {
        general.reset()
        mouse.reset()
    }
}
