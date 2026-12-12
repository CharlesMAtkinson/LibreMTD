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

package org.charlesatkinson.libremtd.network

import kotlinx.serialization.Serializable
import mu.KotlinLogging
import java.time.LocalDate
import java.time.format.DateTimeParseException

private val logger = KotlinLogging.logger {}

// ── API response model ────────────────────────────────────────────────────────
//
// GET /obligations/details/{nino}/crystallisation (Obligations (MTD) API 3.0)
// returns a flat list, unlike the income and expenditure endpoint, which
// groups obligations by business:
//
//   { "obligations": [ { "periodStartDate": "2018-04-06", "periodEndDate": "2019-04-05",
//                        "dueDate": "2020-01-31", "status": "fulfilled",
//                        "receivedDate": "2020-01-25" } ] }
//
// The obligation details have the same shape as the quarterly ones, so
// ObligationDetail (see ObligationsClient.kt) is reused. HMRC's documentation
// calls this endpoint "crystallisation" in the path only; the obligation is
// the final declaration.

@Serializable
data class FinalDeclarationObligationsResponse(
    val obligations: List<ObligationDetail> = emptyList(),
)

// ── What the check concluded ──────────────────────────────────────────────────

/**
 * What HMRC says about the final declaration for one tax year.
 *
 * [CouldNotTell] is deliberately a result of its own and not a kind of
 * [NotDeclared]. Whatever acts on a check must treat it as "do nothing":
 * it must never clear a marker which says a declaration may have been sent,
 * and must never lock a year, because LibreMTD does not know the answer.
 */
sealed class FinalDeclarationCheck {
    /** HMRC has received the final declaration. [receivedDate] is HMRC's date, if it gave one. */
    data class Declared(val receivedDate: String?) : FinalDeclarationCheck()

    /** HMRC has a final declaration obligation for the year, and it is still open. */
    data object NotDeclared : FinalDeclarationCheck()

    /**
     * No conclusion: a network error, an HTTP error (including 404), a
     * response which could not be read, or a response which says nothing
     * definite about the requested year. [reason] is for the user and the log.
     */
    data class CouldNotTell(val reason: String) : FinalDeclarationCheck()
}

/**
 * Works out what a list of final declaration obligations says about
 * [taxYear] ("2026-27").
 *
 * Only obligations whose own period start date falls in [taxYear] count,
 * never obligations merely because they were returned. HMRC's sandbox test
 * data does not necessarily respect the requested tax year (see
 * buildObligation for the same problem with quarterly obligations), and
 * reporting a different year's declaration as this year's would lock the
 * wrong year.
 *
 *  - any matching obligation fulfilled: [FinalDeclarationCheck.Declared]
 *  - matching obligations, all open: [FinalDeclarationCheck.NotDeclared]
 *  - no matching obligation, or a status other than open or fulfilled:
 *    [FinalDeclarationCheck.CouldNotTell]
 *
 * Internal and free of the network so that it can be unit tested with
 * canned obligations.
 */
internal fun decideFinalDeclaration(
    taxYear:     String,
    obligations: List<ObligationDetail>,
): FinalDeclarationCheck {
    val forYear = obligations.filter { detail ->
        try {
            deriveTaxYear(LocalDate.parse(detail.periodStartDate)) == taxYear
        } catch (_: DateTimeParseException) {
            false
        }
    }

    if (forYear.isEmpty()) {
        return FinalDeclarationCheck.CouldNotTell(
            if (obligations.isEmpty())
                "HMRC returned no final declaration obligations."
            else
                "HMRC returned no final declaration obligation for $taxYear."
        )
    }

    val fulfilled = forYear.firstOrNull { it.status.equals("fulfilled", ignoreCase = true) }
    if (fulfilled != null) return FinalDeclarationCheck.Declared(fulfilled.receivedDate)

    if (forYear.all { it.status.equals("open", ignoreCase = true) }) {
        return FinalDeclarationCheck.NotDeclared
    }

    val statuses = forYear.map { it.status }.distinct()
    return FinalDeclarationCheck.CouldNotTell(
        "HMRC gave a status for the $taxYear final declaration obligation which LibreMTD does not recognise: $statuses."
    )
}

/**
 * The path of Retrieve Income Tax (Self Assessment) Final Declaration
 * Obligations. A top-level function so that it can be unit tested.
 */
internal fun finalDeclarationObligationsPath(nino: String): String =
    "/obligations/details/$nino/crystallisation"

// ── Client ────────────────────────────────────────────────────────────────────

class FinalDeclarationObligationsClient(private val apiClient: HmrcApiClient) {

    /**
     * Asks HMRC whether the final declaration for [taxYear] has been made.
     *
     * GET /obligations/details/{nino}/crystallisation?taxYear={taxYear}
     * API version: 3.0. Needs the read:self-assessment scope.
     *
     * A GET changes nothing at HMRC, so this is not registered as pending
     * work. It never throws: every failure is a
     * [FinalDeclarationCheck.CouldNotTell].
     *
     * @param testScenario Gov-Test-Scenario for the sandbox: DEFAULT (one
     *                     open obligation), MULTIPLE, INSOLVENT_TRADER,
     *                     NOT_FOUND or DYNAMIC. Null for none.
     */
    suspend fun check(
        nino:         String,
        taxYear:      String,
        context:      ClientContext,
        testScenario: String? = null,
    ): FinalDeclarationCheck {
        val extraHeaders = if (testScenario != null)
            mapOf("Gov-Test-Scenario" to testScenario)
        else
            emptyMap()

        val response = apiClient.get(
            path         = finalDeclarationObligationsPath(nino),
            params       = mapOf("taxYear" to taxYear),
            context      = context,
            version      = "3.0",
            extraHeaders = extraHeaders,
        )

        if (response == null) {
            val reason = "Could not reach HMRC to check the final declaration for $taxYear."
            logger.warn { reason }
            return FinalDeclarationCheck.CouldNotTell(reason)
        }

        if (response.statusCode() != 200) {
            val reason = buildString {
                append("HMRC returned HTTP ${response.statusCode()} when asked about the final declaration for $taxYear")
                val body = response.body().trim()
                if (body.isNotEmpty()) append(":\n$body")
            }
            logger.warn { "Final declaration obligations check failed: ${response.statusCode()} – ${response.body()}" }
            return FinalDeclarationCheck.CouldNotTell(reason)
        }

        logger.info { "Final declaration obligations response for $taxYear: ${response.body()}" }

        val parsed = try {
            json.decodeFromString<FinalDeclarationObligationsResponse>(response.body())
        } catch (e: Exception) {
            val reason = "Could not read HMRC's final declaration obligations for $taxYear: ${e.message}"
            logger.error(e) { reason }
            return FinalDeclarationCheck.CouldNotTell(reason)
        }

        val outcome = decideFinalDeclaration(taxYear, parsed.obligations)
        logger.info { "Final declaration check for $taxYear: $outcome" }
        return outcome
    }
}
