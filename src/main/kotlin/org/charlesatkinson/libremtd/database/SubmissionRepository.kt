/*
 * Copyright (C) 2026 Charles Michael Atkinson
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */

package org.charlesatkinson.libremtd.database

import mu.KotlinLogging
import org.charlesatkinson.libremtd.database.tables.Submissions
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.time.Instant

private val logger = KotlinLogging.logger {}

/**
 * What the database says about the final declaration for one user and one
 * tax year.
 *
 *  - [NotDeclared]: nothing is recorded.
 *  - [Unconfirmed]: a final declaration was about to be sent, and LibreMTD
 *    never learned how it ended. HMRC may or may not have it. The year is
 *    not locked, but another declaration must not be sent until the
 *    question is settled (see FinalDeclarationSection).
 *  - [Declared]: HMRC accepted a final declaration, or HMRC itself says it
 *    has one. The year is locked.
 */
enum class FinalDeclarationState { NotDeclared, Unconfirmed, Declared }

/** What [SubmissionRepository.recordDeclarationFoundOnHmrc] did. */
enum class FoundOnHmrcRecording {
    /** The year was already recorded as declared, so nothing changed. */
    AlreadyRecorded,

    /** A leftover pending marker was confirmed: LibreMTD had sent it, and HMRC has it. */
    ConfirmedPending,

    /** LibreMTD had no record at all: the declaration was made some other way. */
    RecordedNew,
}

/** The two columns of a final declaration row which decide its [FinalDeclarationState]. */
internal data class FinalDeclarationRow(val status: String, val hmrcResponse: String)

/**
 * Decides the state of a year from its final declaration rows. Pure, so that
 * it can be unit tested without a database.
 *
 * A row counts as a declaration only if it is accepted AND its response is
 * one of [SubmissionRepository.DECLARED_RESPONSES]. The response condition
 * is deliberate: it was already part of the rule before the status column
 * existed (an accepted row with some other response, say "500", has never
 * locked a year).
 */
internal fun finalDeclarationStateOf(rows: List<FinalDeclarationRow>): FinalDeclarationState = when {
    rows.any {
        it.status == SubmissionRepository.STATUS_ACCEPTED &&
                it.hmrcResponse in SubmissionRepository.DECLARED_RESPONSES
    } -> FinalDeclarationState.Declared

    rows.any { it.status == SubmissionRepository.STATUS_PENDING } -> FinalDeclarationState.Unconfirmed

    else -> FinalDeclarationState.NotDeclared
}

object SubmissionRepository {

    /** The submission type of a final declaration. */
    const val FINAL_DECLARATION = "final_declaration"

    /** The submission type of a UK property cumulative submission. */
    const val CUMULATIVE_UK = "cumulative"

    /** The submission type of a foreign property cumulative submission. */
    const val CUMULATIVE_FOREIGN = "cumulative-foreign"

    /** A submission which was about to be sent, and whose outcome is not known. */
    const val STATUS_PENDING = "pending"

    /** A submission which is complete. */
    const val STATUS_ACCEPTED = "accepted"

    /** HMRC's own acceptance of a submission (HTTP 204 No Content). */
    const val RESPONSE_ACCEPTED = "204"

    /** Written when HMRC's final declaration obligations show a declaration which LibreMTD did not record itself. */
    const val RESPONSE_FOUND_ON_HMRC = "found-on-hmrc"

    /** Placeholder response of a pending row, replaced when the outcome is known. */
    const val RESPONSE_PENDING = "pending"

    /** The responses which, on an accepted final declaration row, mean the year is declared. */
    val DECLARED_RESPONSES: Set<String> = setOf(RESPONSE_ACCEPTED, RESPONSE_FOUND_ON_HMRC)

    /**
     * Records a completed submission in the database.
     *
     * @param userId         The local user ID.
     * @param taxYear        The tax year this submission relates to, format "YYYY-YY".
     * @param submissionType A short string describing the type, e.g. "cumulative" or "final_declaration".
     * @param hmrcResponse   The HTTP status code or body snippet returned by HMRC.
     */
    fun record(
        userId:         Int,
        taxYear:        String,
        submissionType: String,
        hmrcResponse:   String,
    ) {
        transaction {
            Submissions.insert {
                it[Submissions.userId]         = userId
                it[Submissions.taxYear]        = taxYear
                it[Submissions.submissionType] = submissionType
                it[Submissions.submittedAt]    = Instant.now().toString()
                it[Submissions.hmrcResponse]   = hmrcResponse
                it[Submissions.status]         = STATUS_ACCEPTED
            }
            logger.info { "Recorded submission: type=$submissionType userId=$userId taxYear=$taxYear" }
        }
    }

    // ── Cumulative submissions ────────────────────────────────────────────────
    //
    // A "pending" row holding the request body is written BEFORE a cumulative
    // submission is sent, so there is a record of what was sent even if
    // LibreMTD stops part way. A pending cumulative row locks and blocks
    // nothing: it means "sent, or about to be sent; outcome unknown".

    /**
     * Writes the marker for a cumulative submission which is about to be
     * sent, and returns its id. [requestBody] must be exactly what will be
     * sent. The submission must not be sent if this throws.
     */
    fun recordPendingCumulative(
        userId:         Int,
        taxYear:        String,
        submissionType: String,
        requestBody:    String,
    ): Int {
        require(submissionType == CUMULATIVE_UK || submissionType == CUMULATIVE_FOREIGN) {
            "Not a cumulative submission type: $submissionType"
        }
        return insertPending(userId, taxYear, submissionType, requestBody)
    }

    /** Turns the pending cumulative marker [submissionId] into an accepted submission. */
    fun confirmPendingCumulative(submissionId: Int) {
        confirmPending(submissionId, RESPONSE_ACCEPTED, "cumulative submission")
    }

    /** Deletes the pending cumulative marker [submissionId], for a submission which HMRC cannot have. */
    fun deletePendingCumulative(submissionId: Int): Boolean =
        deletePending(submissionId, "cumulative submission")

    // ── The final declaration marker ──────────────────────────────────────────
    //
    // A final declaration cannot be undone, and LibreMTD locks a year only when
    // it has recorded that HMRC accepted one. If the application stops after the
    // declaration is sent and before that record is made, the year would not be
    // locked. So a "pending" row is written BEFORE the declaration is sent, and
    // later confirmed, deleted or resolved by asking HMRC.

    /**
     * Writes the marker which says a final declaration is about to be sent,
     * and returns its id. Must be called before the declaration is sent, and
     * the declaration must not be sent if this throws.
     */
    fun recordPendingFinalDeclaration(userId: Int, taxYear: String): Int =
        insertPending(userId, taxYear, FINAL_DECLARATION, requestBody = null)

    /**
     * Turns the pending marker [submissionId] into an accepted final
     * declaration, with [hmrcResponse] (normally [RESPONSE_ACCEPTED]). This
     * is what locks the year. Throws if there is no pending row with that id,
     * so a caller never believes it has recorded something it has not.
     */
    fun confirmPendingFinalDeclaration(submissionId: Int, hmrcResponse: String = RESPONSE_ACCEPTED) {
        confirmPending(submissionId, hmrcResponse, "final declaration")
    }

    /**
     * Deletes the pending marker [submissionId], for a declaration which HMRC
     * definitely refused. Deletes only a row which is still pending, so an
     * accepted declaration can never be removed by this. Returns true if a
     * row was deleted.
     */
    fun deletePendingFinalDeclaration(submissionId: Int): Boolean =
        deletePending(submissionId, "final declaration")

    /**
     * Deletes every pending marker for [userId] and [taxYear], because HMRC
     * says it has no final declaration for that year. Accepted rows are never
     * touched. Returns the number of rows deleted.
     */
    fun clearPendingFinalDeclarations(userId: Int, taxYear: String): Int {
        return transaction {
            val deleted = Submissions.deleteWhere {
                (Submissions.userId eq userId) and
                        (Submissions.taxYear eq taxYear) and
                        (Submissions.submissionType eq FINAL_DECLARATION) and
                        (Submissions.status eq STATUS_PENDING)
            }
            if (deleted > 0) {
                logger.info { "Cleared $deleted pending final declaration(s): userId=$userId taxYear=$taxYear" }
            }
            deleted
        }
    }

    /**
     * Records that HMRC says the final declaration for [taxYear] has been
     * made, so that the year is locked. Done in one transaction and
     * idempotent: a second call changes nothing and returns
     * [FoundOnHmrcRecording.AlreadyRecorded], so a repeated check can never
     * double-record or tell the user twice.
     *
     * If a pending marker exists, it is confirmed. Otherwise LibreMTD never
     * knew about the declaration, and an accepted row is added.
     */
    fun recordDeclarationFoundOnHmrc(userId: Int, taxYear: String): FoundOnHmrcRecording {
        return transaction {
            if (finalDeclarationStateOf(finalDeclarationRows(userId, taxYear)) == FinalDeclarationState.Declared) {
                return@transaction FoundOnHmrcRecording.AlreadyRecorded
            }

            val confirmed = Submissions.update({
                (Submissions.userId eq userId) and
                        (Submissions.taxYear eq taxYear) and
                        (Submissions.submissionType eq FINAL_DECLARATION) and
                        (Submissions.status eq STATUS_PENDING)
            }) {
                it[Submissions.status]       = STATUS_ACCEPTED
                it[Submissions.hmrcResponse] = RESPONSE_FOUND_ON_HMRC
            }

            if (confirmed > 0) {
                logger.info { "Final declaration found on HMRC confirmed $confirmed pending row(s): userId=$userId taxYear=$taxYear" }
                FoundOnHmrcRecording.ConfirmedPending
            } else {
                Submissions.insert {
                    it[Submissions.userId]         = userId
                    it[Submissions.taxYear]        = taxYear
                    it[Submissions.submissionType] = FINAL_DECLARATION
                    it[Submissions.submittedAt]    = Instant.now().toString()
                    it[Submissions.hmrcResponse]   = RESPONSE_FOUND_ON_HMRC
                    it[Submissions.status]         = STATUS_ACCEPTED
                }
                logger.info { "Recorded a final declaration which HMRC has and LibreMTD did not: userId=$userId taxYear=$taxYear" }
                FoundOnHmrcRecording.RecordedNew
            }
        }
    }

    // ── Reading the state ─────────────────────────────────────────────────────

    /** The final declaration rows of one user and year. Call inside a transaction. */
    private fun finalDeclarationRows(userId: Int, taxYear: String): List<FinalDeclarationRow> =
        Submissions
            .selectAll()
            .where {
                (Submissions.userId eq userId) and
                        (Submissions.taxYear eq taxYear) and
                        (Submissions.submissionType eq FINAL_DECLARATION)
            }
            .map { FinalDeclarationRow(it[Submissions.status], it[Submissions.hmrcResponse]) }

    /** What the database says about the final declaration for [userId] and [taxYear]. */
    fun finalDeclarationState(userId: Int, taxYear: String): FinalDeclarationState =
        transaction { finalDeclarationStateOf(finalDeclarationRows(userId, taxYear)) }

    /**
     * True if the year is locked: HMRC accepted a final declaration, or HMRC
     * itself says it has one. Used to decide which tax years are still "open"
     * for a given property, and to lock the entry panes.
     *
     * A year with only a pending marker is NOT locked: its outcome is
     * unknown, and it usually settles within seconds. Use
     * [finalDeclarationState] to tell that case apart.
     *
     * Note: this knows what was recorded here, or found on HMRC by the
     * final declaration check. A declaration made through some other means
     * (e.g. HMRC's own online service) is not known until that check has run.
     */
    fun isFinalDeclared(userId: Int, taxYear: String): Boolean =
        finalDeclarationState(userId, taxYear) == FinalDeclarationState.Declared

    // ── Pending rows ──────────────────────────────────────────────────────────

    private fun insertPending(
        userId:         Int,
        taxYear:        String,
        submissionType: String,
        requestBody:    String?,
    ): Int = transaction {
        val id = Submissions.insert {
            it[Submissions.userId]         = userId
            it[Submissions.taxYear]        = taxYear
            it[Submissions.submissionType] = submissionType
            it[Submissions.submittedAt]    = Instant.now().toString()
            it[Submissions.hmrcResponse]   = RESPONSE_PENDING
            it[Submissions.status]         = STATUS_PENDING
            it[Submissions.requestBody]    = requestBody
        } get Submissions.id
        logger.info { "Recorded pending submission: id=$id type=$submissionType userId=$userId taxYear=$taxYear" }
        id
    }

    private fun confirmPending(submissionId: Int, hmrcResponse: String, what: String) {
        transaction {
            val updated = Submissions.update({
                (Submissions.id eq submissionId) and (Submissions.status eq STATUS_PENDING)
            }) {
                it[Submissions.status]       = STATUS_ACCEPTED
                it[Submissions.hmrcResponse] = hmrcResponse
            }
            check(updated == 1) { "There is no pending $what with id $submissionId to confirm" }
            logger.info { "Confirmed $what: id=$submissionId response=$hmrcResponse" }
        }
    }

    private fun deletePending(submissionId: Int, what: String): Boolean = transaction {
        val deleted = Submissions.deleteWhere {
            (Submissions.id eq submissionId) and (Submissions.status eq STATUS_PENDING)
        }
        if (deleted > 0) logger.info { "Deleted pending $what: id=$submissionId" }
        deleted > 0
    }
}
