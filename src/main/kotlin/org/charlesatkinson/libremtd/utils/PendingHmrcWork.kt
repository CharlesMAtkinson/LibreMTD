/*
 *
 *  * Copyright (C) 2026 Charles Michael Atkinson
 *  *
 *  * This program is free software: you can redistribute it and/or modify
 *  * it under the terms of the GNU General Public License as published by
 *  * the Free Software Foundation, either version 3 of the License, or
 *  * (at your option) any later version.
 *  *
 *  * This program is distributed in the hope that it will be useful,
 *  * but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 *  * GNU General Public License for more details.
 *  *
 *  * You should have received a copy of the GNU General Public License
 *  * along with this program. If not, see <https://www.gnu.org/licenses/>.
 *
 */

package org.charlesatkinson.libremtd.utils

import mu.KotlinLogging
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

private val logger = KotlinLogging.logger {}

/**
 * A register of HMRC work which the user should not walk away from: a call
 * which changes something at HMRC, together with the local recording of its
 * result. It exists so that quitting or logging out can be held up while
 * HMRC may have accepted something which LibreMTD has not yet recorded.
 *
 * Work is registered with [track], which always releases it again, even if
 * the work fails or is cancelled. An entry has a label for the user ("Final
 * declaration for 2026-27") or none (the backstop in HmrcApiClient, which
 * does not know why a request is being made).
 *
 * A call site should start tracking just before the HMRC call and stop as
 * soon as the local recording has finished. It must not cover a prompt to
 * the user or a switch to the JavaFX thread: Application.stop() waits for
 * this register on the JavaFX thread, so a tracked block which itself waits
 * for that thread would make every shutdown wait out its full timeout.
 *
 * Thread safe. The process shares one instance, [shared]; tests make their
 * own with the constructor.
 */
class PendingHmrcWork {

    /**
     * What is pending at one moment. [labels] are the named entries, oldest
     * first; [anonymousCount] is the number of unnamed ones.
     */
    data class Snapshot(val labels: List<String>, val anonymousCount: Int) {
        val isEmpty: Boolean get() = labels.isEmpty() && anonymousCount == 0
    }

    private class Entry(val label: String?)

    private val lock        = ReentrantLock()
    private val becameIdle  = lock.newCondition()
    private val entries     = LinkedHashMap<Long, Entry>()
    private val idleActions = mutableListOf<() -> Unit>()
    private var nextId      = 1L

    /** True if nothing is pending. */
    val isIdle: Boolean get() = lock.withLock { entries.isEmpty() }

    /**
     * Registers a piece of work and returns its id, which must be given to
     * [end]. Prefer [track], which cannot forget to call [end].
     */
    fun begin(label: String? = null): Long = lock.withLock {
        val id = nextId++
        entries[id] = Entry(label)
        id
    }

    /**
     * Releases the work registered as [id]. Does nothing for an id which is
     * unknown or already released. If this leaves nothing pending, wakes
     * [awaitIdle] and runs the actions given to [whenIdle], on the calling
     * thread and outside the lock.
     */
    fun end(id: Long) {
        val due: List<() -> Unit> = lock.withLock {
            if (entries.remove(id) == null || entries.isNotEmpty()) {
                emptyList()
            } else {
                becameIdle.signalAll()
                val actions = idleActions.toList()
                idleActions.clear()
                actions
            }
        }

        due.forEach { action ->
            try {
                action()
            } catch (e: Exception) {
                logger.error(e) { "An action waiting for HMRC work to finish failed" }
            }
        }
    }

    /**
     * Registers [label] (or an unnamed entry if null) while [block] runs,
     * and releases it afterwards however [block] ends.
     */
    suspend fun <T> track(label: String?, block: suspend () -> T): T {
        val id = begin(label)
        try {
            return block()
        } finally {
            end(id)
        }
    }

    /** What is pending now. */
    fun snapshot(): Snapshot = lock.withLock {
        val named = entries.values.mapNotNull { it.label }
        Snapshot(labels = named, anonymousCount = entries.size - named.size)
    }

    /**
     * Blocks the calling thread until nothing is pending, or until
     * [timeoutMillis] has passed. Returns true if nothing is pending.
     * Throws InterruptedException if the thread is interrupted.
     */
    fun awaitIdle(timeoutMillis: Long): Boolean = lock.withLock {
        var remaining = TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (entries.isNotEmpty()) {
            if (remaining <= 0L) return@withLock false
            remaining = becameIdle.awaitNanos(remaining)
        }
        true
    }

    /**
     * Runs [action] once, as soon as nothing is pending: straight away, on
     * the calling thread, if that is already so, otherwise on whichever
     * thread releases the last piece of work. Returns a function which
     * withdraws the action if it has not run yet.
     */
    fun whenIdle(action: () -> Unit): () -> Unit {
        val runNow = lock.withLock {
            if (entries.isEmpty()) {
                true
            } else {
                idleActions.add(action)
                false
            }
        }

        if (runNow) {
            action()
            return {}
        }

        return { lock.withLock { idleActions.remove(action) } }
    }

    companion object {
        /** The register for the running application. */
        val shared = PendingHmrcWork()
    }
}
