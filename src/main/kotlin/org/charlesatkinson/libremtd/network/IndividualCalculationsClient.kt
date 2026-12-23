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

import kotlinx.coroutines.delay
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import mu.KotlinLogging
import org.charlesatkinson.libremtd.utils.ApiResult

private val logger = KotlinLogging.logger {}

/**
 * The version of HMRC's Individual Calculations API which every call in this
 * file asks for. It ends up in the Accept header. One constant, so that the
 * trigger, the retrieve and the final declaration can never be on different
 * versions.
 */
internal const val INDIVIDUAL_CALCULATIONS_VERSION = "9.0"

// ── Response models ───────────────────────────────────────────────────────────
//
// Maps the subset of fields returned by:
//   GET /individuals/calculations/{nino}/self-assessment/{taxYear}/{calculationId}
//
// Full schema: https://developer.service.hmrc.gov.uk/api-documentation/docs/api/
//              service/individual-calculations-api/9.0/oas/page
//
// Only the fields we display are mapped; ignoreUnknownKeys = true handles the rest.
//
// Notable v8 changes vs v5:
//   • Trigger URL gains a /trigger/{calculationType} suffix
//   • Trigger response is 202 Accepted (was 201 Created)
//   • class4Nics.totalClass4NicsCharged renamed to class4Nics.totalAmount
//   • metadata.calculationType is now "in-year" (hyphenated), not "inYear"
//
// v9 vs v8: compared HMRC's two OpenAPI specifications. The paths, the HTTP
// methods and every field mapped here are unchanged. v9 adds fields and
// endpoints which LibreMTD does not use.

@Serializable
data class CalculationResponse(
    val metadata:    CalculationMetadata,
    val inputs:      CalculationInputs? = null,
    val calculation: CalculationDetail? = null,
)

@Serializable
data class CalculationMetadata(
    val calculationId:   String,
    val taxYear:         String,
    val calculationType: String? = null,   // "in-year" | "intent-to-finalise" | …
)

@Serializable
data class CalculationInputs(
    val personalInformation: PersonalInformation? = null,
)

@Serializable
data class PersonalInformation(
    val taxRegime: String? = null,         // "UK" | "Scotland" | "Wales"
)

@Serializable
data class CalculationDetail(
    val allowancesAndDeductions: AllowancesAndDeductions? = null,
    val taxCalculation:          TaxCalculation?          = null,
)

@Serializable
data class AllowancesAndDeductions(
    val personalAllowance: Double? = null,
)

@Serializable
data class TaxCalculation(
    val incomeTax:                 IncomeTax? = null,
    val nics:                      Nics?      = null,
    val totalIncomeTaxNicsCharged: Double?    = null,
)

@Serializable
data class IncomeTax(
    val totalIncomeReceivedFromAllSources: Double? = null,
    val totalAllowancesAndDeductions:      Double? = null,
    val totalTaxableIncome:                Double? = null,
    val incomeTaxCharged:                  Double? = null,
)

@Serializable
data class Nics(
    @SerialName("class4Nics") val class4Nics: Class4Nics? = null,
)

@Serializable
data class Class4Nics(
    // Field was named totalClass4NicsCharged in v5; renamed to totalAmount in v8.
    val totalAmount: Double? = null,
)

// ── Parsed summary ────────────────────────────────────────────────────────────

data class TaxCalculationSummary(
    val calculationId:    String,
    val taxYear:          String,
    val calculationType:  String,
    val totalIncome:      Double,
    val totalDeductions:  Double,
    val taxableIncome:    Double,
    val personalAllowance:Double,
    val incomeTax:        Double,
    val class4Nics:       Double,
    val totalLiability:   Double,
)

/**
 * Turns HMRC's calculation into the summary LibreMTD shows.
 *
 * The four figures of incomeTax (total income received, total allowances and
 * deductions, total taxable income, income tax charged) are required by HMRC's
 * specification of the response. If any of them, or the blocks which contain
 * them, is missing, this is a failure, not zeros: HMRC may have changed the
 * structure of its response, or the calculation may be one which HMRC could not
 * complete. Showing £0.00 would look like a real result, and this summary is
 * what the user confirms before a final declaration, which cannot be undone.
 *
 * Everything else is genuinely optional (there are no Class 4 NICs without
 * self-employment profits, for example) and is taken as zero if absent.
 *
 * A top-level function, free of JSON, so that it can be unit tested.
 */
internal fun summaryFrom(
    parsed:        CalculationResponse,
    calculationId: String,
    requestedType: String,
): ApiResult<TaxCalculationSummary> {
    val calc      = parsed.calculation
    val tax       = calc?.taxCalculation
    val incomeTax = tax?.incomeTax

    val missing = buildList {
        if (calc == null) {
            add("calculation")
        } else if (tax == null) {
            add("calculation.taxCalculation")
        } else if (incomeTax == null) {
            add("calculation.taxCalculation.incomeTax")
        } else {
            if (incomeTax.totalIncomeReceivedFromAllSources == null) add("totalIncomeReceivedFromAllSources")
            if (incomeTax.totalAllowancesAndDeductions == null)      add("totalAllowancesAndDeductions")
            if (incomeTax.totalTaxableIncome == null)                add("totalTaxableIncome")
            if (incomeTax.incomeTaxCharged == null)                  add("incomeTaxCharged")
        }
    }

    if (missing.isNotEmpty()) {
        return ApiResult.Failure(
            "HMRC's calculation $calculationId does not contain the figures which LibreMTD needs, " +
                    "so LibreMTD will not show figures which might be wrong. " +
                    "Missing: ${missing.joinToString(", ")}.\n\n" +
                    "HMRC may have changed the form of its response, or may not have been able to " +
                    "complete the calculation. The details are in the log."
        )
    }

    // Everything needed is present, but the compiler cannot see that through
    // the list above, hence the defaults, which are never used.
    val totalIncome     = incomeTax?.totalIncomeReceivedFromAllSources ?: 0.0
    val totalDeductions = incomeTax?.totalAllowancesAndDeductions ?: 0.0
    val taxableIncome   = incomeTax?.totalTaxableIncome ?: 0.0
    val incomeTaxAmount = incomeTax?.incomeTaxCharged ?: 0.0

    val personalAllowance = calc?.allowancesAndDeductions?.personalAllowance ?: 0.0
    // v8: renamed from totalClass4NicsCharged to totalAmount
    val class4Nics        = tax?.nics?.class4Nics?.totalAmount ?: 0.0
    val totalLiability    = tax?.totalIncomeTaxNicsCharged ?: (incomeTaxAmount + class4Nics)

    return ApiResult.Success(
        TaxCalculationSummary(
            calculationId     = calculationId,
            taxYear           = parsed.metadata.taxYear,
            calculationType   = parsed.metadata.calculationType ?: requestedType,
            totalIncome       = totalIncome,
            totalDeductions   = totalDeductions,
            taxableIncome     = taxableIncome,
            personalAllowance = personalAllowance,
            incomeTax         = incomeTaxAmount,
            class4Nics        = class4Nics,
            totalLiability    = totalLiability,
        )
    )
}

/**
 * The path of Submit a Self Assessment Final Declaration:
 * POST /individuals/calculations/{nino}/self-assessment/{taxYear}/{calculationId}/final-declaration
 *
 * A top-level function so the path can be unit tested. (An earlier version of
 * this client used /crystallisation, which is not the right path.)
 */
internal fun finalDeclarationPath(nino: String, taxYear: String, calculationId: String): String =
    "/individuals/calculations/$nino/self-assessment/$taxYear/$calculationId/final-declaration"

/**
 * What HMRC's reply to the final declaration means: success for 204, and
 * otherwise a failure whose [ApiResult.Failure.outcomeUnknown] says whether
 * HMRC may nevertheless have processed the declaration.
 *
 * Every 5xx counts as unknown, not only 504: a server error does not say how
 * far HMRC got, and wrongly treating an accepted declaration as definitely
 * refused would leave the year unlocked. A 4xx is a definite refusal.
 *
 * A top-level function so it can be unit tested.
 */
internal fun finalDeclarationResultFor(statusCode: Int, body: String): ApiResult<Unit> {
    if (statusCode == 204) return ApiResult.Success(Unit)

    val unknown = statusCode in 500..599
    val message = buildString {
        append("HMRC returned HTTP $statusCode submitting final declaration")
        val trimmed = body.trim()
        if (trimmed.isNotEmpty()) append(":\n$trimmed")
        if (unknown) append("\n\nLibreMTD cannot tell whether HMRC processed the declaration.")
    }
    return ApiResult.Failure(message, outcomeUnknown = unknown)
}

// ── Client ────────────────────────────────────────────────────────────────────

class IndividualCalculationsClient(private val apiClient: HmrcApiClient) {

    /**
     * Triggers a new tax calculation for [nino] / [taxYear] (e.g. "2025-26"),
     * waits briefly, then retrieves and parses the full result.
     *
     * Step 1 – POST /individuals/calculations/{nino}/self-assessment/{taxYear}
     *                /trigger/{calculationType}
     *   → 202 Accepted  { "calculationId": "…" }
     * Step 2 – (wait 5 s per HMRC guidance)
     * Step 3 – GET /individuals/calculations/{nino}/self-assessment/{taxYear}/{calculationId}
     *   → 200 OK  full calculation breakdown
     *
     * API version: [INDIVIDUAL_CALCULATIONS_VERSION] (9.0)
     * Docs: https://developer.service.hmrc.gov.uk/api-documentation/docs/api/
     *       service/individual-calculations-api/9.0
     *
     * [calculationType] values accepted for 2025-26: "in-year" | "intent-to-finalise"
     * Additional value for 2026-27 onwards:           "intent-to-amend"
     */
    suspend fun triggerAndFetch(
        nino: String,
        taxYear: String,           // e.g. "2025-26"
        context: ClientContext,
        testScenario: String? = null,
        calculationType: String = "in-year",
    ): ApiResult<TaxCalculationSummary> {

        val extraHeaders = if (testScenario != null)
            mapOf("Gov-Test-Scenario" to testScenario)
        else
            emptyMap()

        // ── Step 1: trigger calculation ───────────────────────────────────────
        //
        // URL: POST …/{taxYear}/trigger/{calculationType}
        // Success response: 202 Accepted (v5 was 201 Created)

        val triggerPath =
            "/individuals/calculations/$nino/self-assessment/$taxYear/trigger/$calculationType"

        logger.info { "Triggering $calculationType calculation: POST $triggerPath" }

        val triggerResponse = apiClient.post(
            path = triggerPath,
            body = "{}",
            context = context,
            version = INDIVIDUAL_CALCULATIONS_VERSION,
            extraHeaders = extraHeaders,
        )

        if (triggerResponse == null) {
            val msg = "Network error triggering calculation — check internet connection."
            logger.error { msg }
            return ApiResult.Failure(msg)
        }

        if (triggerResponse.statusCode() != 202) {
            val msg = buildString {
                append("HMRC returned HTTP ${triggerResponse.statusCode()} triggering calculation")
                val body = triggerResponse.body().trim()
                if (body.isNotEmpty()) append(":\n$body")
            }
            logger.error { "Trigger calculation failed: ${triggerResponse.statusCode()} — ${triggerResponse.body()}" }
            return ApiResult.Failure(msg)
        }

        val calculationId = try {
            // Body: { "calculationId": "f2fb30e5-4ab6-4a29-b3c1-c00000000001" }
            json.decodeFromString<CalculationIdResponse>(triggerResponse.body()).calculationId
        } catch (e: Exception) {
            val msg = "Failed to parse calculationId from trigger response: ${e.message}"
            logger.error(e) { msg }
            return ApiResult.Failure(msg, e)
        }

        logger.info { "Calculation triggered: id=$calculationId taxYear=$taxYear type=$calculationType" }

        // ── Step 2: wait for HMRC to compute the result ───────────────────────
        //
        // HMRC's service guide: "wait at least 5 seconds before attempting to
        // retrieve the calculation" to avoid a 404.

        logger.info { "Waiting 5 s before retrieving calculation $calculationId…" }
        delay(5_000L)

        // ── Step 3: retrieve calculation ──────────────────────────────────────

        val fetchPath =
            "/individuals/calculations/$nino/self-assessment/$taxYear/$calculationId"

        val fetchResponse = apiClient.get(
            path = fetchPath,
            context = context,
            version = INDIVIDUAL_CALCULATIONS_VERSION,
            extraHeaders = extraHeaders,
        )

        if (fetchResponse == null) {
            val msg = "Network error retrieving calculation result."
            logger.error { msg }
            return ApiResult.Failure(msg)
        }

        if (fetchResponse.statusCode() != 200) {
            val msg = buildString {
                append("HMRC returned HTTP ${fetchResponse.statusCode()} retrieving calculation")
                val body = fetchResponse.body().trim()
                if (body.isNotEmpty()) append(":\n$body")
            }
            logger.error { "Fetch calculation failed: ${fetchResponse.statusCode()} — ${fetchResponse.body()}" }
            return ApiResult.Failure(msg)
        }

        logger.info { "Calculation response received for id=$calculationId" }

        return try {
            val parsed = json.decodeFromString<CalculationResponse>(fetchResponse.body())
            val result = summaryFrom(parsed, calculationId, calculationType)
            if (result is ApiResult.Failure) logger.error { result.message }
            result
        } catch (e: Exception) {
            val msg = "Failed to parse calculation response: ${e.message}"
            logger.error(e) { msg }
            ApiResult.Failure(msg, e)
        }
    }

    /**
     * Submits the Self Assessment Final Declaration.
     *
     * Must be called after [triggerAndFetch] with calculationType =
     * "intent-to-finalise", using the calculationId which that call returned.
     * (This is a different id from the one of a BSAS: see BsasClient.triggerBsas.)
     *
     * POST /individuals/calculations/{nino}/self-assessment/{taxYear}/{calculationId}/final-declaration
     *
     * → 204 No Content on success (no response body)
     *
     * The result separates what the caller must treat differently:
     *
     *  - Success: HMRC accepted the declaration.
     *  - Failure with outcomeUnknown = false: HMRC cannot have the declaration.
     *    Either it was never sent, or HMRC refused it (a 4xx).
     *  - Failure with outcomeUnknown = true: HMRC may have the declaration. It
     *    was sent and no reply came, or HMRC answered with a 5xx.
     *
     * This method does not record the submission in the database: the caller
     * does that after a success.
     *
     * API version: [INDIVIDUAL_CALCULATIONS_VERSION] (9.0)
     */
    suspend fun submitFinalDeclaration(
        nino: String,
        taxYear: String,
        calculationId: String,
        context: ClientContext,
        testScenario: String? = null,
    ): ApiResult<Unit> {

        val extraHeaders = if (testScenario != null)
            mapOf("Gov-Test-Scenario" to testScenario)
        else
            emptyMap()

        val path = finalDeclarationPath(nino, taxYear, calculationId)

        logger.info { "Submitting final declaration: POST $path" }

        val outcome = apiClient.postForOutcome(
            path = path,
            body = "{}",
            context = context,
            version = INDIVIDUAL_CALCULATIONS_VERSION,
            extraHeaders = extraHeaders,
        )

        return when (outcome) {
            is HmrcPostResult.NotSent -> {
                val msg = "LibreMTD could not send the final declaration, so nothing has reached HMRC: ${outcome.reason}"
                logger.error { msg }
                ApiResult.Failure(msg, outcome.cause)
            }

            is HmrcPostResult.Unknown -> {
                val msg = "LibreMTD sent the final declaration but received no reply from HMRC " +
                        "(${outcome.cause.message}), so it cannot tell whether HMRC received it."
                logger.error { msg }
                ApiResult.Failure(msg, outcome.cause, outcomeUnknown = true)
            }

            is HmrcPostResult.Responded -> {
                val result = finalDeclarationResultFor(outcome.response.statusCode(), outcome.response.body())
                when (result) {
                    is ApiResult.Success ->
                        logger.info { "Final declaration accepted for taxYear=$taxYear calculationId=$calculationId" }
                    is ApiResult.Failure ->
                        logger.error { result.message }
                }
                result
            }
        }
    }
}

// ── Internal model for trigger response ───────────────────────────────────────

@Serializable
private data class CalculationIdResponse(val calculationId: String)
