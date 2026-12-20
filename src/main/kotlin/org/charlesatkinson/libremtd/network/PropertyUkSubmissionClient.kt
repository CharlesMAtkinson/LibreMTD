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
import kotlinx.serialization.encodeToString
import mu.KotlinLogging

private val logger = KotlinLogging.logger {}

@Serializable
data class UkPropertyCumulativeRequest(
    val fromDate:   String,
    val toDate:     String,
    val ukProperty: UkPropertyBody,
)

@Serializable
data class UkPropertyBody(
    val income:   UkPropertyIncomeBody?   = null,
    val expenses: UkPropertyExpensesBody? = null,
)

@Serializable
data class UkPropertyIncomeBody(
    val periodAmount:         Double? = null,
    val taxDeducted:          Double? = null,
    val premiumsOfLeaseGrant: Double? = null,
    val reversePremiums:      Double? = null,
    val otherIncome:          Double? = null,
)

@Serializable
data class UkPropertyExpensesBody(
    val premisesRunningCosts:                    Double? = null,
    val repairsAndMaintenance:                   Double? = null,
    val financialCosts:                          Double? = null,
    val professionalFees:                        Double? = null,
    val costOfServices:                          Double? = null,
    val other:                                   Double? = null,
    val residentialFinancialCost:                Double? = null,
    val travelCosts:                             Double? = null,
    val residentialFinancialCostsCarriedForward: Double? = null,
)

/** A cumulative submission which has been built but not yet sent. */
data class CumulativeRequest(
    val path: String,
    val body: String,
)

/** What to tell the user when HMRC refuses a cumulative submission with a 4xx. */
internal fun cumulativeRefusalMessage(statusCode: Int, body: String): String = when (statusCode) {
    400 -> {
        val message = try {
            json.decodeFromString<HmrcErrorBody>(body).message ?: body
        } catch (e: Exception) {
            body
        }
        "Invalid request: $message"
    }
    401  -> "Unauthorised – reconnect to HMRC"
    403  -> "Forbidden – check your credentials"
    404  -> "Not found – check the log for details"
    422  -> "Unprocessable: $body"
    else -> "HMRC refused the submission: $body"
}

class PropertyUkSubmissionClient(private val apiClient: HmrcApiClient) {

    /**
     * Builds a cumulative UK property period summary, without sending it, so
     * that the caller can record exactly what is about to be sent.
     */
    fun buildCumulative(
        nino:       String,
        businessId: String,
        taxYear:    String,
        fromDate:   String,
        toDate:     String,
        income:     UkPropertyIncomeBody?,
        expenses:   UkPropertyExpensesBody?,
    ): CumulativeRequest = CumulativeRequest(
        path = "/individuals/business/property/uk/$nino/$businessId/cumulative/$taxYear",
        body = json.encodeToString(
            UkPropertyCumulativeRequest(
                fromDate   = fromDate,
                toDate     = toDate,
                ukProperty = UkPropertyBody(
                    income   = income,
                    expenses = expenses,
                ),
            )
        ),
    )

    /** Sends [request] with PUT, which replaces any previous submission for the tax year. */
    suspend fun send(request: CumulativeRequest, context: ClientContext): HmrcPostResult {
        logger.info { "Submitting cumulative property update to ${request.path}" }
        logger.info { "Request body: ${request.body}" }
        return apiClient.putForOutcome(
            // For testing a refusal, use: path = request.path + "x",
            path    = request.path,
            body    = request.body,
            context = context,
            version = "6.0",
        )
    }
}
