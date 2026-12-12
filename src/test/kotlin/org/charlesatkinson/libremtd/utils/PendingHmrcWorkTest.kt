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

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.concurrent.thread

class PendingHmrcWorkTest {

    // ── begin, end and snapshot ───────────────────────────────────────────────

    @Test
    fun `a new register is idle`() {
        val work = PendingHmrcWork()

        assertTrue(work.isIdle)
        assertTrue(work.snapshot().isEmpty)
    }

    @Test
    fun `begin makes it pending and end makes it idle again`() {
        val work = PendingHmrcWork()

        val id = work.begin("Final declaration")
        assertFalse(work.isIdle)

        work.end(id)
        assertTrue(work.isIdle)
    }

    @Test
    fun `the snapshot lists named entries oldest first and counts unnamed ones`() {
        val work = PendingHmrcWork()
        work.begin("first")
        work.begin(null)
        work.begin("second")
        work.begin()

        val snapshot = work.snapshot()

        assertEquals(listOf("first", "second"), snapshot.labels)
        assertEquals(2, snapshot.anonymousCount)
        assertFalse(snapshot.isEmpty)
    }

    @Test
    fun `ending an id which is unknown does nothing`() {
        val work = PendingHmrcWork()

        work.end(999)

        assertTrue(work.isIdle)
    }

    @Test
    fun `ending the same id twice does not release another entry`() {
        val work = PendingHmrcWork()
        val first  = work.begin("first")
        val second = work.begin("second")

        work.end(first)
        work.end(first)

        assertFalse(work.isIdle)
        assertEquals(listOf("second"), work.snapshot().labels)
        work.end(second)
        assertTrue(work.isIdle)
    }

    // ── track ─────────────────────────────────────────────────────────────────

    @Test
    fun `track registers while its block runs and returns the result`() = runBlocking {
        val work = PendingHmrcWork()

        val result = work.track("Final declaration") {
            assertEquals(listOf("Final declaration"), work.snapshot().labels)
            42
        }

        assertEquals(42, result)
        assertTrue(work.isIdle)
    }

    @Test
    fun `track with no label registers an unnamed entry`() = runBlocking {
        val work = PendingHmrcWork()

        work.track(null) {
            assertEquals(1, work.snapshot().anonymousCount)
            assertTrue(work.snapshot().labels.isEmpty())
        }

        assertTrue(work.isIdle)
    }

    @Test
    fun `track releases when its block throws`() {
        val work = PendingHmrcWork()

        assertThrows(IllegalStateException::class.java) {
            runBlocking { work.track<Unit>("x") { throw IllegalStateException("boom") } }
        }

        assertTrue(work.isIdle)
    }

    @Test
    fun `track releases when its coroutine is cancelled`() = runBlocking {
        val work    = PendingHmrcWork()
        val started = CompletableDeferred<Unit>()

        val job = launch {
            work.track("x") {
                started.complete(Unit)
                delay(Long.MAX_VALUE)
            }
        }
        started.await()
        assertFalse(work.isIdle)

        job.cancelAndJoin()

        assertTrue(work.isIdle)
    }

    @Test
    fun `nested tracks release independently`() = runBlocking {
        val work = PendingHmrcWork()

        work.track("outer") {
            work.track("inner") {
                assertEquals(listOf("outer", "inner"), work.snapshot().labels)
            }
            assertEquals(listOf("outer"), work.snapshot().labels)
        }

        assertTrue(work.isIdle)
    }

    // ── awaitIdle ─────────────────────────────────────────────────────────────

    @Test
    fun `awaitIdle returns true at once when idle`() {
        assertTrue(PendingHmrcWork().awaitIdle(0))
    }

    @Test
    fun `awaitIdle returns false when the time runs out`() {
        val work = PendingHmrcWork()
        work.begin("x")

        assertFalse(work.awaitIdle(50))
    }

    @Test
    fun `awaitIdle returns true when another thread releases the last entry in time`() {
        val work = PendingHmrcWork()
        val id = work.begin("x")

        val releaser = thread {
            Thread.sleep(100)
            work.end(id)
        }

        assertTrue(work.awaitIdle(5_000))
        releaser.join()
    }

    // ── whenIdle ──────────────────────────────────────────────────────────────

    @Test
    fun `whenIdle runs at once when idle`() {
        val work = PendingHmrcWork()
        var count = 0

        work.whenIdle { count++ }

        assertEquals(1, count)
    }

    @Test
    fun `whenIdle runs exactly once, when the last entry is released`() {
        val work = PendingHmrcWork()
        var count = 0
        val first  = work.begin("a")
        val second = work.begin("b")

        work.whenIdle { count++ }
        work.end(first)
        assertEquals(0, count)

        work.end(second)
        assertEquals(1, count)

        work.end(work.begin("c"))
        assertEquals(1, count, "the action must not run again")
    }

    @Test
    fun `a withdrawn whenIdle action does not run`() {
        val work = PendingHmrcWork()
        var count = 0
        val id = work.begin("a")

        val withdraw = work.whenIdle { count++ }
        withdraw()
        work.end(id)

        assertEquals(0, count)
    }

    @Test
    fun `an action which throws does not stop the others or escape`() {
        val work = PendingHmrcWork()
        var count = 0
        val id = work.begin("a")
        work.whenIdle { throw IllegalStateException("boom") }
        work.whenIdle { count++ }

        work.end(id)

        assertEquals(1, count)
        assertTrue(work.isIdle)
    }

    // ── Threads ───────────────────────────────────────────────────────────────

    @Test
    fun `many threads beginning and ending leave it idle`() {
        val work = PendingHmrcWork()
        val pool = Executors.newFixedThreadPool(8)
        try {
            val tasks = (1..8).map { Callable { repeat(500) { work.end(work.begin("t")) } } }
            pool.invokeAll(tasks).forEach { it.get() }
        } finally {
            pool.shutdown()
        }

        assertTrue(work.isIdle)
        assertTrue(work.snapshot().isEmpty)
    }
}
