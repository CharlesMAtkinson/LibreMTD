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

package org.charlesatkinson.libremtd.database.components

import org.charlesatkinson.libremtd.database.SubmissionRepository
import org.charlesatkinson.libremtd.database.tables.Submissions
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction

/**
 * Helpers which put submission rows into a test database.
 *
 * The repositories call transaction { } without naming a database, so they
 * use Exposed's default database. A test class connects a new temp-file
 * database in setUp and never unregisters the old ones, so these helpers
 * check that the default is the test's own database before going through
 * the repository.
 */

/** Fails with a clear message unless [db] is the database which the repositories will use. */
internal fun requireDefaultDatabase(db: Database) {
    check(TransactionManager.defaultDatabase === db) {
        "The repositories would use a different database from the test's own. " +
                "Connect the test database with Database.connect in setUp, and do not " +
                "connect another before the test finishes."
    }
}

/**
 * Puts a row straight into the submissions table, whatever the repository
 * would allow. For tests which need a state that production never creates,
 * such as an accepted final declaration with the response "500". Returns the new row's id.
 */
internal fun insertSubmissionRow(
    db:          Database,
    userId:      Int,
    taxYear:     String,
    type:        String,
    response:    String,
    status:      String,
    requestBody: String? = null,
): Int = transaction(db) {
    Submissions.insert {
        it[Submissions.userId]         = userId
        it[Submissions.taxYear]        = taxYear
        it[Submissions.submissionType] = type
        it[Submissions.submittedAt]    = "2026-12-09T10:00:00Z"
        it[Submissions.hmrcResponse]   = response
        it[Submissions.status]         = status
        it[Submissions.requestBody]    = requestBody
    } get Submissions.id
}

/**
 * Declares [taxYear] as production does: writes the pending marker, then
 * confirms it. Returns the id of the final declaration row.
 */
internal fun declareFinal(db: Database, userId: Int, taxYear: String): Int {
    requireDefaultDatabase(db)
    val id = SubmissionRepository.recordPendingFinalDeclaration(userId, taxYear)
    SubmissionRepository.confirmPendingFinalDeclaration(id)
    return id
}
