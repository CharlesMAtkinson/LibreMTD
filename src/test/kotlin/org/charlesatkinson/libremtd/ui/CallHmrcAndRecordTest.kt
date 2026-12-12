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

package org.charlesatkinson.libremtd.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.charlesatkinson.libremtd.utils.ApiResult
import org.charlesatkinson.libremtd.utils.PendingHmrcWork
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

/**
 * Tests of the one place which makes an HMRC call that changes a foreign
 * property and records the result locally. Each test uses a registry of its
 * own, and none needs JavaFX or the network.
 */
class CallHmrcAndRecordTest {

    private val label = "Registering a foreign property with HMRC"

    @Test
    fun `a successful call is recorded and succeeds`() = runBlocking {
        val work = PendingHmrcWork()
        val recorded = mutableListOf<String>()

        val outcome = callHmrcAndRecord<String>(
            label  = label,
            call   = { ApiResult.Success("hmrc-property-id") },
            record = { recorded += it },
            work   = work,
        )

        assertEquals(CallOutcome.Succeeded, outcome)
        assertEquals(listOf("hmrc-property-id"), recorded)
        assertTrue(work.isIdle)
    }

    @Test
    fun `a refused call is rejected with HMRC's message and records nothing`() = runBlocking {
        val work = PendingHmrcWork()
        var recorded = false

        val outcome = callHmrcAndRecord<String>(
            label  = label,
            call   = { ApiResult.Failure("HMRC says no") },
            record = { recorded = true },
            work   = work,
        )

        assertEquals(CallOutcome.Rejected("HMRC says no"), outcome)
        assertFalse(recorded)
        assertTrue(work.isIdle)
    }

    @Test
    fun `a record which fails is reported as not recorded, with the reason`() = runBlocking {
        val work = PendingHmrcWork()

        val outcome = callHmrcAndRecord<String>(
            label  = label,
            call   = { ApiResult.Success("x") },
            record = { throw IllegalStateException("disk full") },
            work   = work,
        )

        assertEquals(CallOutcome.NotRecorded("disk full"), outcome)
        assertTrue(work.isIdle)
    }

    @Test
    fun `a record which fails without a message is reported with no reason`() = runBlocking {
        val outcome = callHmrcAndRecord<String>(
            label  = label,
            call   = { ApiResult.Success("x") },
            record = { throw IllegalStateException() },
            work   = PendingHmrcWork(),
        )

        assertEquals(CallOutcome.NotRecorded(null), outcome)
    }

    @Test
    fun `a call which throws is not caught, and the work is still released`() {
        val work = PendingHmrcWork()
        var recorded = false

        assertThrows(IOException::class.java) {
            runBlocking {
                callHmrcAndRecord<String>(
                    label  = label,
                    call   = { throw IOException("a fault in the client") },
                    record = { recorded = true },
                    work   = work,
                )
            }
        }

        assertFalse(recorded)
        assertTrue(work.isIdle)
    }

    @Test
    fun `the work is registered under its label while the call runs`() = runBlocking {
        val work = PendingHmrcWork()
        var duringCall: List<String>? = null

        callHmrcAndRecord<String>(
            label  = label,
            call   = { duringCall = work.snapshot().labels; ApiResult.Success("x") },
            record = {},
            work   = work,
        )

        assertEquals(listOf(label), duringCall)
    }

    @Test
    fun `the work is still registered while the record runs`() = runBlocking {
        val work = PendingHmrcWork()
        var duringRecord: List<String>? = null

        callHmrcAndRecord<String>(
            label  = label,
            call   = { ApiResult.Success("x") },
            record = { duringRecord = work.snapshot().labels },
            work   = work,
        )

        assertEquals(listOf(label), duringRecord)
        assertTrue(work.isIdle)
    }

    @Test
    fun `the work is still registered while a refused call returns`() = runBlocking {
        val work = PendingHmrcWork()
        var duringCall: Boolean? = null

        callHmrcAndRecord<String>(
            label  = label,
            call   = { duringCall = work.isIdle; ApiResult.Failure("no") },
            record = {},
            work   = work,
        )

        assertEquals(false, duringCall)
        assertTrue(work.isIdle)
    }

    @Test
    fun `the call and the record still finish when the caller is cancelled midway`() = runBlocking {
        val work     = PendingHmrcWork()
        val inCall   = CompletableDeferred<Unit>()
        val gate     = CompletableDeferred<Unit>()
        var recorded = false

        val job = launch {
            callHmrcAndRecord<String>(
                label  = label,
                call   = {
                    inCall.complete(Unit)
                    gate.await()
                    ApiResult.Success("x")
                },
                record = { recorded = true },
                work   = work,
            )
        }

        // HMRC has been called and has not yet answered when the caller is
        // cancelled, as when the application is shutting down.
        inCall.await()
        job.cancel()
        assertFalse(work.isIdle, "the work must stay registered while the call is in flight")

        gate.complete(Unit)
        job.join()

        assertTrue(recorded, "the record must still be made once HMRC has answered")
        assertTrue(work.isIdle)
    }
}
