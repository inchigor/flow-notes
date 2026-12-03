package com.flownotes.android.sync

import android.os.SystemClock
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

internal enum class SyncTrigger { DIRTY, OPEN, RETRY, PERIODIC, MANUAL }

internal class SyncSchedule(private val clock: () -> Long = SystemClock::elapsedRealtime) {
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var dirty: Long? = null
    private var opened: Long? = null
    private var retry: Long? = null
    private var failures = 0

    @Synchronized
    fun changed() {
        dirty = clock() + DEBOUNCE_MS
        wake.trySend(Unit)
    }

    @Synchronized
    fun opened() {
        if (opened == null) opened = clock()
        wake.trySend(Unit)
    }

    @Synchronized
    fun reset() {
        dirty = null
        opened = null
        retry = null
        failures = 0
        wake.trySend(Unit)
    }

    @Synchronized
    fun backedOff() = retry?.let { it > clock() } ?: false

    @Synchronized
    fun retryDue() = retry?.let { it <= clock() } ?: false

    @Synchronized
    fun finished(retryable: Boolean, more: Boolean = false) {
        val now = clock()
        if (retryable) {
            retry = now + minOf(300_000L, 15_000L shl minOf(failures, 5))
            failures = minOf(failures + 1, 5)
        } else {
            retry = null
            failures = 0
            if (more && dirty == null) dirty = now + DEBOUNCE_MS
        }
        wake.trySend(Unit)
    }

    @Synchronized
    internal fun nextDelay(): Long? {
        val next = listOfNotNull(dirty, opened, retry).minOrNull() ?: return null
        return (maxOf(next, retry ?: next) - clock()).coerceAtLeast(0)
    }

    @Synchronized
    internal fun take(): SyncTrigger? {
        val now = clock()
        if (retry?.let { it > now } == true) return null
        val dueOpen = opened?.let { it <= now } == true
        val dueDirty = dirty?.let { it <= now } == true
        if (dueOpen) opened = null
        if (dueDirty) dirty = null
        return when {
            retry != null -> SyncTrigger.RETRY
            dueOpen -> SyncTrigger.OPEN
            dueDirty -> SyncTrigger.DIRTY
            else -> null
        }
    }

    suspend fun nextTrigger(): SyncTrigger {
        while (true) {
            take()?.let { return it }
            val delay = nextDelay()
            if (delay == null) wake.receive()
            else if (delay > 0) withTimeoutOrNull(delay) { wake.receive() }
        }
    }

    private companion object {
        const val DEBOUNCE_MS = 4_000L
    }
}
