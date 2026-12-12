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

package org.charlesatkinson.libremtd.database

import org.charlesatkinson.libremtd.database.tables.Submissions
import org.charlesatkinson.libremtd.database.tables.Users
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
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import kotlin.io.path.deleteIfExists

class SubmissionRepositoryTest {

    private lateinit var db: Database
    private lateinit var dbFile: Path

    private data class Row(
        val id:       Int,
        val userId:   Int,
        val taxYear:  String,
        val type:     String,
        val response: String,
        val status:   String,
    )

    @BeforeEach
    fun setUp() {
        // Real temp-file SQLite, not in-memory — see SettingsRepositoryTest
        // for why: Exposed opens a fresh JDBC connection per transaction{}
        // block, and an in-memory SQLite database is wiped as soon as its
        // one open connection closes, so schema created in one transaction
        // would vanish before the next.
        dbFile = Files.createTempFile("libremtd-test-", ".sqlite")
        db = Database.connect("jdbc:sqlite:${dbFile}", driver = "org.sqlite.JDBC")
        transaction(db) {
            SchemaUtils.create(Users, Submissions)
        }
    }

    @AfterEach
    fun tearDown() {
        transaction(db) {
            SchemaUtils.drop(Submissions, Users)
        }
        dbFile.deleteIfExists()
    }

    private fun insertUser(id: Int) {
        transaction(db) {
            Users.insert {
                it[Users.id]           = id
                it[Users.username]     = "user$id"
                it[Users.passwordHash] = "hash"
                it[Users.createdAt]    = LocalDateTime.now()
            }
        }
    }

    /** Puts a row straight into the table, whatever the repository would allow. */
    private fun insertRow(userId: Int, taxYear: String, type: String, response: String, status: String) {
        transaction(db) {
            Submissions.insert {
                it[Submissions.userId]         = userId
                it[Submissions.taxYear]        = taxYear
                it[Submissions.submissionType] = type
                it[Submissions.submittedAt]    = "2026-12-09T10:00:00Z"
                it[Submissions.hmrcResponse]   = response
                it[Submissions.status]         = status
            }
        }
    }

    private fun rows(): List<Row> = transaction(db) {
        Submissions.selectAll().orderBy(Submissions.id).map {
            Row(
                id       = it[Submissions.id],
                userId   = it[Submissions.userId],
                taxYear  = it[Submissions.taxYear],
                type     = it[Submissions.submissionType],
                response = it[Submissions.hmrcResponse],
                status   = it[Submissions.status],
            )
        }
    }

    // ── isFinalDeclared, as it was before the status column ───────────────────

    @Test
    fun `isFinalDeclared is false when no submission exists`() {
        insertUser(1)
        assertFalse(SubmissionRepository.isFinalDeclared(userId = 1, taxYear = "2026-27"))
    }

    @Test
    fun `isFinalDeclared is true after a successful final declaration is recorded`() {
        insertUser(1)
        SubmissionRepository.record(
            userId         = 1,
            taxYear        = "2026-27",
            submissionType = "final_declaration",
            hmrcResponse   = "204",
        )
        assertTrue(SubmissionRepository.isFinalDeclared(userId = 1, taxYear = "2026-27"))
    }

    @Test
    fun `isFinalDeclared is false for a different tax year`() {
        insertUser(1)
        SubmissionRepository.record(
            userId         = 1,
            taxYear        = "2025-26",
            submissionType = "final_declaration",
            hmrcResponse   = "204",
        )
        assertFalse(SubmissionRepository.isFinalDeclared(userId = 1, taxYear = "2026-27"))
    }

    @Test
    fun `isFinalDeclared is false for a different user`() {
        insertUser(1)
        insertUser(2)
        SubmissionRepository.record(
            userId         = 1,
            taxYear        = "2026-27",
            submissionType = "final_declaration",
            hmrcResponse   = "204",
        )
        assertFalse(SubmissionRepository.isFinalDeclared(userId = 2, taxYear = "2026-27"))
    }

    @Test
    fun `isFinalDeclared is false when submission type is not final_declaration`() {
        insertUser(1)
        SubmissionRepository.record(
            userId         = 1,
            taxYear        = "2026-27",
            submissionType = "cumulative",
            hmrcResponse   = "204",
        )
        assertFalse(SubmissionRepository.isFinalDeclared(userId = 1, taxYear = "2026-27"))
    }

    @Test
    fun `isFinalDeclared is false when hmrcResponse is not 204`() {
        insertUser(1)
        SubmissionRepository.record(
            userId         = 1,
            taxYear        = "2026-27",
            submissionType = "final_declaration",
            hmrcResponse   = "500",
        )
        assertFalse(SubmissionRepository.isFinalDeclared(userId = 1, taxYear = "2026-27"))
    }

    // ── finalDeclarationStateOf: the pure decision ────────────────────────────

    @Test
    fun `state of no rows is NotDeclared`() {
        assertEquals(FinalDeclarationState.NotDeclared, finalDeclarationStateOf(emptyList()))
    }

    @Test
    fun `state of an accepted 204 row is Declared`() {
        val rows = listOf(FinalDeclarationRow("accepted", "204"))
        assertEquals(FinalDeclarationState.Declared, finalDeclarationStateOf(rows))
    }

    @Test
    fun `state of an accepted found-on-hmrc row is Declared`() {
        val rows = listOf(FinalDeclarationRow("accepted", "found-on-hmrc"))
        assertEquals(FinalDeclarationState.Declared, finalDeclarationStateOf(rows))
    }

    @Test
    fun `state of an accepted row with any other response is NotDeclared`() {
        val rows = listOf(FinalDeclarationRow("accepted", "500"))
        assertEquals(FinalDeclarationState.NotDeclared, finalDeclarationStateOf(rows))
    }

    @Test
    fun `state of a pending row is Unconfirmed`() {
        val rows = listOf(FinalDeclarationRow("pending", "pending"))
        assertEquals(FinalDeclarationState.Unconfirmed, finalDeclarationStateOf(rows))
    }

    @Test
    fun `Declared wins over Unconfirmed`() {
        val rows = listOf(
            FinalDeclarationRow("pending", "pending"),
            FinalDeclarationRow("accepted", "204"),
        )
        assertEquals(FinalDeclarationState.Declared, finalDeclarationStateOf(rows))
    }

    @Test
    fun `an accepted row which does not count does not hide a pending one`() {
        val rows = listOf(
            FinalDeclarationRow("accepted", "500"),
            FinalDeclarationRow("pending", "pending"),
        )
        assertEquals(FinalDeclarationState.Unconfirmed, finalDeclarationStateOf(rows))
    }

    // ── record ────────────────────────────────────────────────────────────────

    @Test
    fun `record stores an accepted row`() {
        insertUser(1)
        SubmissionRepository.record(1, "2026-27", "cumulative", "204")

        val row = rows().single()
        assertEquals("accepted", row.status)
        assertEquals("cumulative", row.type)
        assertEquals("204", row.response)
    }

    @Test
    fun `a cumulative submission never affects the final declaration state`() {
        insertUser(1)
        SubmissionRepository.record(1, "2026-27", "cumulative", "204")
        SubmissionRepository.record(1, "2026-27", "cumulative-foreign", "204")

        assertEquals(FinalDeclarationState.NotDeclared, SubmissionRepository.finalDeclarationState(1, "2026-27"))
    }

    // ── The pending marker ────────────────────────────────────────────────────

    @Test
    fun `a pending marker makes the year Unconfirmed but not locked`() {
        insertUser(1)

        val id = SubmissionRepository.recordPendingFinalDeclaration(1, "2026-27")

        assertEquals(FinalDeclarationState.Unconfirmed, SubmissionRepository.finalDeclarationState(1, "2026-27"))
        assertFalse(SubmissionRepository.isFinalDeclared(1, "2026-27"))
        val row = rows().single()
        assertEquals(id, row.id)
        assertEquals("final_declaration", row.type)
        assertEquals("pending", row.status)
        assertEquals("pending", row.response)
    }

    @Test
    fun `confirming a pending marker locks the year`() {
        insertUser(1)
        val id = SubmissionRepository.recordPendingFinalDeclaration(1, "2026-27")

        SubmissionRepository.confirmPendingFinalDeclaration(id)

        assertTrue(SubmissionRepository.isFinalDeclared(1, "2026-27"))
        val row = rows().single()
        assertEquals("accepted", row.status)
        assertEquals("204", row.response)
    }

    @Test
    fun `confirming can give the response to store`() {
        insertUser(1)
        val id = SubmissionRepository.recordPendingFinalDeclaration(1, "2026-27")

        SubmissionRepository.confirmPendingFinalDeclaration(id, "found-on-hmrc")

        assertEquals("found-on-hmrc", rows().single().response)
        assertTrue(SubmissionRepository.isFinalDeclared(1, "2026-27"))
    }

    @Test
    fun `confirming an id which does not exist throws`() {
        insertUser(1)
        assertThrows(IllegalStateException::class.java) {
            SubmissionRepository.confirmPendingFinalDeclaration(999)
        }
    }

    @Test
    fun `confirming a row which is already accepted throws and changes nothing`() {
        insertUser(1)
        insertRow(1, "2026-27", "final_declaration", "204", "accepted")
        val id = rows().single().id

        assertThrows(IllegalStateException::class.java) {
            SubmissionRepository.confirmPendingFinalDeclaration(id, "found-on-hmrc")
        }

        assertEquals("204", rows().single().response)
    }

    @Test
    fun `deleting a pending marker removes it`() {
        insertUser(1)
        val id = SubmissionRepository.recordPendingFinalDeclaration(1, "2026-27")

        assertTrue(SubmissionRepository.deletePendingFinalDeclaration(id))

        assertTrue(rows().isEmpty())
        assertEquals(FinalDeclarationState.NotDeclared, SubmissionRepository.finalDeclarationState(1, "2026-27"))
    }

    @Test
    fun `deleting never removes an accepted declaration`() {
        insertUser(1)
        insertRow(1, "2026-27", "final_declaration", "204", "accepted")
        val id = rows().single().id

        assertFalse(SubmissionRepository.deletePendingFinalDeclaration(id))

        assertEquals(1, rows().size)
        assertTrue(SubmissionRepository.isFinalDeclared(1, "2026-27"))
    }

    @Test
    fun `deleting an id which does not exist returns false`() {
        insertUser(1)
        assertFalse(SubmissionRepository.deletePendingFinalDeclaration(999))
    }

    @Test
    fun `clearing removes only pending final declarations of that user and year`() {
        insertUser(1)
        insertUser(2)
        insertRow(1, "2026-27", "final_declaration", "pending", "pending")   // cleared
        insertRow(1, "2025-26", "final_declaration", "pending", "pending")   // another year
        insertRow(2, "2026-27", "final_declaration", "pending", "pending")   // another user
        insertRow(1, "2026-27", "cumulative",        "204",     "accepted")  // another type

        val cleared = SubmissionRepository.clearPendingFinalDeclarations(1, "2026-27")

        assertEquals(1, cleared)
        assertEquals(3, rows().size)
        assertEquals(FinalDeclarationState.NotDeclared, SubmissionRepository.finalDeclarationState(1, "2026-27"))
        assertEquals(FinalDeclarationState.Unconfirmed, SubmissionRepository.finalDeclarationState(1, "2025-26"))
        assertEquals(FinalDeclarationState.Unconfirmed, SubmissionRepository.finalDeclarationState(2, "2026-27"))
    }

    @Test
    fun `clearing leaves an accepted declaration of the same year alone`() {
        insertUser(1)
        insertRow(1, "2026-27", "final_declaration", "204",     "accepted")
        insertRow(1, "2026-27", "final_declaration", "pending", "pending")

        val cleared = SubmissionRepository.clearPendingFinalDeclarations(1, "2026-27")

        assertEquals(1, cleared)
        assertTrue(SubmissionRepository.isFinalDeclared(1, "2026-27"))
        assertEquals(1, rows().size)
    }

    @Test
    fun `clearing when nothing is pending returns zero`() {
        insertUser(1)
        assertEquals(0, SubmissionRepository.clearPendingFinalDeclarations(1, "2026-27"))
    }

    // ── Declarations found on HMRC ────────────────────────────────────────────

    @Test
    fun `a declaration found on HMRC which LibreMTD never knew about is recorded`() {
        insertUser(1)

        val result = SubmissionRepository.recordDeclarationFoundOnHmrc(1, "2026-27")

        assertEquals(FoundOnHmrcRecording.RecordedNew, result)
        val row = rows().single()
        assertEquals("final_declaration", row.type)
        assertEquals("found-on-hmrc", row.response)
        assertEquals("accepted", row.status)
        assertTrue(SubmissionRepository.isFinalDeclared(1, "2026-27"))
    }

    @Test
    fun `a declaration found on HMRC confirms a pending marker instead of adding a row`() {
        insertUser(1)
        SubmissionRepository.recordPendingFinalDeclaration(1, "2026-27")

        val result = SubmissionRepository.recordDeclarationFoundOnHmrc(1, "2026-27")

        assertEquals(FoundOnHmrcRecording.ConfirmedPending, result)
        val row = rows().single()
        assertEquals("found-on-hmrc", row.response)
        assertEquals("accepted", row.status)
        assertTrue(SubmissionRepository.isFinalDeclared(1, "2026-27"))
    }

    @Test
    fun `recording a declaration found on HMRC twice changes nothing the second time`() {
        insertUser(1)

        SubmissionRepository.recordDeclarationFoundOnHmrc(1, "2026-27")
        val second = SubmissionRepository.recordDeclarationFoundOnHmrc(1, "2026-27")

        assertEquals(FoundOnHmrcRecording.AlreadyRecorded, second)
        assertEquals(1, rows().size)
    }

    @Test
    fun `a declaration which LibreMTD itself recorded is not recorded again`() {
        insertUser(1)
        SubmissionRepository.record(1, "2026-27", "final_declaration", "204")

        val result = SubmissionRepository.recordDeclarationFoundOnHmrc(1, "2026-27")

        assertEquals(FoundOnHmrcRecording.AlreadyRecorded, result)
        assertEquals(1, rows().size)
        assertEquals("204", rows().single().response)
    }

    @Test
    fun `recording a declaration found on HMRC affects only that user and year`() {
        insertUser(1)
        insertUser(2)
        SubmissionRepository.recordPendingFinalDeclaration(2, "2026-27")

        SubmissionRepository.recordDeclarationFoundOnHmrc(1, "2026-27")

        assertTrue(SubmissionRepository.isFinalDeclared(1, "2026-27"))
        assertFalse(SubmissionRepository.isFinalDeclared(1, "2027-28"))
        assertEquals(FinalDeclarationState.Unconfirmed, SubmissionRepository.finalDeclarationState(2, "2026-27"))
    }
}
