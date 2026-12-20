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

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.charlesatkinson.libremtd.database.FinalDeclarationState
import org.charlesatkinson.libremtd.database.SubmissionRepository
import org.charlesatkinson.libremtd.database.tables.Submissions
import org.charlesatkinson.libremtd.database.tables.Users
import org.charlesatkinson.libremtd.network.HmrcPostResult
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import kotlin.io.path.deleteIfExists

class CumulativeSubmissionTest {

    private lateinit var db: Database
    private lateinit var dbFile: Path

    private val body = """{"fromDate":"2026-04-06","toDate":"2026-07-05"}"""

    private data class Row(val status: String, val response: String, val requestBody: String?)

    @BeforeEach
    fun setUp() {
        dbFile = Files.createTempFile("libremtd-test-", ".sqlite")
        db = Database.connect("jdbc:sqlite:${dbFile}", driver = "org.sqlite.JDBC")
        transaction(db) {
            SchemaUtils.create(Users, Submissions)
            Users.insert {
                it[Users.id]           = 1
                it[Users.username]     = "user1"
                it[Users.passwordHash] = "hash"
                it[Users.createdAt]    = LocalDateTime.now()
            }
        }
    }

    @AfterEach
    fun tearDown() {
        transaction(db) {
            SchemaUtils.drop(Submissions, Users)
        }
        dbFile.deleteIfExists()
    }

    private fun rows(): List<Row> = transaction(db) {
        Submissions.selectAll().map {
            Row(it[Submissions.status], it[Submissions.hmrcResponse], it[Submissions.requestBody])
        }
    }

    private fun reply(status: Int, replyBody: String = ""): HmrcPostResult {
        val response = mockk<HttpResponse<String>>()
        every { response.statusCode() } returns status
        every { response.body() } returns replyBody
        return HmrcPostResult.Responded(response)
    }

    private fun submit(result: HmrcPostResult): CumulativeOutcome = runBlocking {
        recordAndSendCumulative(
            userId         = 1,
            taxYear        = "2026-27",
            submissionType = SubmissionRepository.CUMULATIVE_UK,
            requestBody    = body,
            workLabel      = "test",
            send           = { result },
        )
    }

    @Test
    fun `the pending row holds the body before anything is sent`() {
        var seenWhileSending: List<Row> = emptyList()

        runBlocking {
            recordAndSendCumulative(
                userId         = 1,
                taxYear        = "2026-27",
                submissionType = SubmissionRepository.CUMULATIVE_FOREIGN,
                requestBody    = body,
                workLabel      = "test",
                send           = { seenWhileSending = rows(); reply(204) },
            )
        }

        assertEquals(listOf(Row("pending", "pending", body)), seenWhileSending)
    }

    @Test
    fun `204 leaves an accepted row with the body`() {
        assertEquals(CumulativeOutcome.Accepted, submit(reply(204)))
        assertEquals(listOf(Row("accepted", "204", body)), rows())
    }

    @Test
    fun `a 4xx deletes the row`() {
        val outcome = submit(reply(403))

        assertTrue(outcome is CumulativeOutcome.Refused)
        assertEquals(403, (outcome as CumulativeOutcome.Refused).statusCode)
        assertTrue(rows().isEmpty())
    }

    @Test
    fun `a request which was never sent deletes the row`() {
        val outcome = submit(HmrcPostResult.NotSent("No token"))

        assertTrue(outcome is CumulativeOutcome.Refused)
        assertTrue(rows().isEmpty())
    }

    @Test
    fun `no reply leaves the row pending`() {
        val outcome = submit(HmrcPostResult.Unknown(java.io.IOException("test")))

        assertTrue(outcome is CumulativeOutcome.Unknown)
        assertEquals(listOf(Row("pending", "pending", body)), rows())
    }

    @Test
    fun `a 504 or an unexpected 200 leaves the row pending`() {
        assertTrue(submit(reply(504)) is CumulativeOutcome.Unknown)
        assertTrue(submit(reply(200)) is CumulativeOutcome.Unknown)

        assertEquals(listOf("pending", "pending"), rows().map { it.status })
    }

    @Test
    fun `nothing is sent if the marker cannot be written`() {
        var sent = false

        val outcome = runBlocking {
            recordAndSendCumulative(
                userId         = 1,
                taxYear        = "2026-27",
                submissionType = SubmissionRepository.CUMULATIVE_UK,
                requestBody    = body,
                workLabel      = "test",
                send           = { sent = true; reply(204) },
                writeMarker    = { throw IllegalStateException("test") },
            )
        }

        assertTrue(outcome is CumulativeOutcome.NotMarked)
        assertFalse(sent)
        assertTrue(rows().isEmpty())
    }

    @Test
    fun `if the accepted row cannot be updated it stays pending`() {
        val outcome = runBlocking {
            recordAndSendCumulative(
                userId         = 1,
                taxYear        = "2026-27",
                submissionType = SubmissionRepository.CUMULATIVE_UK,
                requestBody    = body,
                workLabel      = "test",
                send           = { reply(204) },
                confirmMarker  = { throw IllegalStateException("test") },
            )
        }

        assertTrue(outcome is CumulativeOutcome.AcceptedNotRecorded)
        assertEquals(listOf("pending"), rows().map { it.status })
    }

    @Test
    fun `a pending cumulative row does not affect the final declaration state`() {
        submit(HmrcPostResult.Unknown(java.io.IOException("test")))

        assertEquals(FinalDeclarationState.NotDeclared, SubmissionRepository.finalDeclarationState(1, "2026-27"))
    }

    @Test
    fun `a final declaration cannot be recorded as a cumulative submission`() {
        assertThrows(IllegalArgumentException::class.java) {
            SubmissionRepository.recordPendingCumulative(1, "2026-27", SubmissionRepository.FINAL_DECLARATION, body)
        }
    }
}
