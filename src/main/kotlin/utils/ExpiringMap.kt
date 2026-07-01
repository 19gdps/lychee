package dev.xyze.lychee.utils

import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

class ExpiringMap<K : Any, V>(
    private val expiration: Duration,
) {
    private data class Entry<V>(
        val data: V,
        val expiresAt: Instant
    ) {
        fun expired() = Clock.System.now() > expiresAt
    }

    private val data: ConcurrentHashMap<K, Entry<V>> = ConcurrentHashMap()
    private var lastClean = Clock.System.now()

    private fun cleanup() {
        data.entries.removeIf { (_, v) -> v.expired() }
        lastClean = Clock.System.now()
    }

    private fun automatedCleanup() {
        val cleanupCheck = Clock.System.now() - expiration
        if (lastClean < cleanupCheck) {
            this.cleanup()
        }
    }

    fun put(key: K, value: V) {
        val expirationTime = Clock.System.now() + expiration
        data[key] = Entry(value, expirationTime)

        this.automatedCleanup()
    }

    fun get(key: K): V? {
        val entry = data[key] ?: return null

        return if (entry.expired()) {
            data.remove(key)
            null
        } else {
            entry.data
        }
    }

    fun remove(key: K) {
        data.remove(key)
        this.automatedCleanup()
    }
}