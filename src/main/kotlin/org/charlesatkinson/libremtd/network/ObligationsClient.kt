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

package org.charlesatkinson.libremtd.network

import kotlinx.serialization.Serializable
import mu.KotlinLogging
import org.charlesatkinson.libremtd.ui.components.Obligation
import org.charlesatkinson.libremtd.ui.components.ObligationStatus
import org.charlesatkinson.libremtd.utils.ApiResult
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

private val logger = KotlinLogging.logger {}

// ── API response model ────────────────────────────────────────────────────────

@Serializable
data class ObligationsResponse(
    val obligations: List<ObligationGroup>,
)

@Serializable
data class ObligationGroup(
    val typeOfBusiness:    String,
    val businessId:        String? = null,
    val obligationDetails: List<ObligationDetail>,
)

@Serializable
data class ObligationDetail(
    val status:          String,
    val periodStartDate: String,
    val periodEndDate:   String,
    val dueDate:         String,
    val receivedDate:    String? = null,  // only present on fulfilled obligations
)

// ── Helpers ───────────────────────────────────────────────────────────────────

/**
 * Derives the tax year string ("2025-26") that a date belongs to. The tax
 * year starts on 6 April.
 *
 * Pass a period's END date. A calendar update period can start on 1 April,
 * which is in the previous tax year, but every period ends in the tax year
 * it belongs to.
 *
 * internal (not private) so ObligationsClientTest can exercise it directly.
 */
internal fun deriveTaxYear(date: LocalDate): String {
    val m = date.monthValue
    val d = date.dayOfMonth
    val y = date.year
    val startYear = if (m > 4 || (m == 4 && d >= 6)) y else y - 1
    return "$startYear-${(startYear + 1).toString().takeLast(2)}"
}

/**
 * The label for a period, e.g. "2026-27: 6 Apr to 5 Jul". Month names are
 * always British English, whatever the user's locale, to match the rest of
 * LibreMTD's text.
 */
private fun periodLabel(taxYear: String, start: LocalDate, end: LocalDate): String {
    val dayMonth = DateTimeFormatter.ofPattern("d MMM", Locale.UK)
    return "$taxYear: ${start.format(dayMonth)} to ${end.format(dayMonth)}"
}

/**
 * Builds an [Obligation] from one HMRC [ObligationDetail].
 *
 * The tax year is derived from the obligation's OWN dates, never assumed
 * from the tax year the caller happened to request obligations for. HMRC's
 * sandbox test data does not necessarily respect the fromDate/toDate query
 * parameters, so it can return obligations dated in a completely different
 * tax year.
 *
 * internal (not private) so ObligationsClientTest can exercise it directly,
 * without needing to mock an HTTP response.
 */
internal fun buildObligation(detail: ObligationDetail): Obligation {
    val status = when (detail.status.lowercase()) {
        "fulfilled" -> ObligationStatus.Fulfilled
        "open"      -> ObligationStatus.Open
        else        -> ObligationStatus.Open
    }

    val (taxYear, label) = try {
        val start = LocalDate.parse(detail.periodStartDate)
        val end   = LocalDate.parse(detail.periodEndDate)
        val year  = deriveTaxYear(end)
        year to periodLabel(year, start, end)
    } catch (_: DateTimeParseException) {
        // Dates didn't parse: show them as HMRC sent them. taxYear is left
        // blank so a caller can tell that it is unknown.
        "" to "${detail.periodStartDate} to ${detail.periodEndDate}"
    }

    return Obligation(
        displayLabel = label,
        taxYear      = taxYear,
        start        = detail.periodStartDate,
        end          = detail.periodEndDate,
        due          = detail.dueDate,
        status       = status,
    )
}

// ── Client ────────────────────────────────────────────────────────────────────

class ObligationsClient(private val apiClient: HmrcApiClient) {

    /**
     * Fetches income and expenditure obligations for a UK property business.
     *
     * Returns [ApiResult.Success] with the list of obligations, or
     * [ApiResult.Failure] with a user-readable message describing what went wrong.
     *
     * @param nino     The user's National Insurance number
     * @param fromDate ISO date string e.g. "2026-04-06"
     * @param toDate   ISO date string e.g. "2027-04-05"
     * @param context  Current window dimensions, included in the Gov-Client-Window-Size
     *                 fraud prevention header required on every HMRC API call.
     *                 See: https://developer.service.hmrc.gov.uk/guides/fraud-prevention/
     * @param status   "open", "fulfilled", or null for both
     */
    suspend fun fetchObligations(
        nino:         String,
        fromDate:     String,
        toDate:       String,
        context:      ClientContext,
        status:       String? = null,
        testScenario: String? = null,
    ): ApiResult<List<Obligation>> {
        val params = buildMap<String, String> {
            put("typeOfBusiness", "uk-property")
            put("fromDate",       fromDate)
            put("toDate",         toDate)
            status?.let { put("status", it) }
        }

        val extraHeaders = if (testScenario != null)
            mapOf("Gov-Test-Scenario" to testScenario)
        else
            emptyMap()

        val response = apiClient.get(
            path         = "/obligations/details/$nino/income-and-expenditure",
            params       = params,
            context      = context,
            version      = "3.0",
            extraHeaders = extraHeaders,
        )

        if (response == null) {
            val msg = "Network error – could not reach HMRC. Check your internet connection."
            logger.error { msg }
            return ApiResult.Failure(msg)
        }

        if (response.statusCode() != 200) {
            val msg = buildString {
                append("HMRC returned HTTP ${response.statusCode()}")
                val body = response.body().trim()
                if (body.isNotEmpty()) append(":\n$body")
            }
            logger.error { "Obligations fetch failed: ${response.statusCode()} – ${response.body()}" }
            return ApiResult.Failure(msg)
        }

        logger.info { "Obligations response: ${response.body()}" }

        return try {
            val parsed = json.decodeFromString<ObligationsResponse>(response.body())
            val obligations = parsed.obligations
                .flatMap { it.obligationDetails }
                .map { detail -> buildObligation(detail) }
            ApiResult.Success(obligations)
        } catch (e: Exception) {
            val msg = "Failed to parse obligations response: ${e.message}"
            logger.error(e) { msg }
            ApiResult.Failure(msg, e)
        }
    }
}
