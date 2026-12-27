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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import mu.KotlinLogging
import org.charlesatkinson.libremtd.utils.ApiResult
import org.charlesatkinson.libremtd.utils.Config
import java.math.BigDecimal

private val logger = KotlinLogging.logger {}

// ── Retrieve a Self Assessment Tax Liability Summary ──────────────────────────
//
//   GET /individuals/calculations/{nino}/self-assessment/{taxYear}/{calculationId}/tax-liability-summary
//
// HMRC's equivalent of the SA302. Only for tax years 2026-27 onwards, and only
// for calculations of type intent-to-finalise, declare-finalisation,
// intent-to-amend and confirm-amendment. HMRC's specification marks it
// "[test only]": before the first production release, check on HMRC's
// developer hub that it is available in production.
//
// The response is large, and differs a little between tax years, so it is kept
// as a JSON tree and not mapped to data classes. What is shown, and under which
// label, is decided in ui/components/LiabilitySummaryRows.kt.

/** The first tax year, by the year it starts in, for which HMRC provides the summary. */
internal const val LIABILITY_SUMMARY_FIRST_START_YEAR = 2026

/**
 * Whether HMRC provides a tax liability summary for [taxYear] (for example
 * "2026-27"). False for earlier years, and for anything which is not a tax
 * year. Decided by the year, and not by trying the call, so that the earlier
 * years behave exactly as they did before this summary existed.
 */
internal fun liabilitySummaryAvailableFor(taxYear: String): Boolean {
    val startYear = taxYear.take(4).toIntOrNull() ?: return false
    return startYear >= LIABILITY_SUMMARY_FIRST_START_YEAR
}

/** The path of Retrieve a Self Assessment Tax Liability Summary. */
internal fun taxLiabilitySummaryPath(nino: String, taxYear: String, calculationId: String): String =
    "/individuals/calculations/$nino/self-assessment/$taxYear/$calculationId/tax-liability-summary"

// ── Reading a JSON tree ───────────────────────────────────────────────────────

/** The element at [path] (keys separated by dots) below [root], or null if any step is missing. */
internal fun jsonAt(root: JsonElement?, path: String): JsonElement? {
    var current: JsonElement? = root
    for (key in path.split('.')) {
        if (key.isEmpty()) continue
        current = (current as? JsonObject)?.get(key) ?: return null
    }
    return current
}

/** The text of a JSON string, number or boolean. Null for anything else, including JSON null. */
internal fun JsonElement?.textOrNull(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    return if (primitive is JsonNull) null else primitive.content
}

/** The value of a JSON number. Null for anything else, including a number written as a string. */
internal fun JsonElement?.numberOrNull(): BigDecimal? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    return primitive.content.toBigDecimalOrNull()
}

// ── The parsed summary ────────────────────────────────────────────────────────

/** One of HMRC's messages about the calculation, for example about the basic rate limit. */
data class HmrcInfoMessage(val id: String, val text: String)

/**
 * HMRC's tax liability summary, after the checks of [liabilitySummaryFrom].
 * [taxCalculation] is HMRC's own block of figures, unchanged.
 */
data class TaxLiabilitySummary(
    val calculationId:        String,
    val taxYear:              String,
    val calculationType:      String,
    val calculationReason:    String?,
    val calculationTimestamp: String?,
    val taxRegime:            String?,
    val taxCalculation:       JsonObject,
    val messages:             List<HmrcInfoMessage>,
)

/**
 * The figures which HMRC's specification requires of every summary, each as a
 * path below taxCalculation. If any is missing, HMRC has changed the form of
 * its response, or could not complete the calculation.
 */
private val REQUIRED_FIGURES = listOf(
    "incomeReceived.totalIncomeReceived",
    "allowancesAndDeductions.totalAllowancesAndDeductions",
    "totalTaxableIncomeDue",
    "incomeTax.totalChargedTaxableIncome",
    "incomeTax.incomeTaxDueAfterAllowancesAndReliefs",
)

/**
 * Turns the body of HMRC's reply into a [TaxLiabilitySummary], or a failure.
 *
 * It is a failure, and not a partial summary, if:
 *
 *  - the body is not a JSON object, or has no metadata;
 *  - the metadata is not of the calculation (unless [matchCalculationId] is
 *    false), tax year and (if [expectedType] is not null) calculation type
 *    which were asked about. The user must not review one calculation and
 *    declare another;
 *  - taxCalculation, or any of the figures which HMRC requires of it, is
 *    missing.
 *
 * Everything else HMRC returns is optional, and is dealt with when the
 * summary is laid out.
 *
 * [matchCalculationId] is false only for HMRC's sandbox, whose default
 * scenario answers with the same canned example whatever calculationId is
 * asked about. The summary then carries HMRC's own id, which is the one
 * shown to the user.
 *
 * A top-level function so that it can be unit tested without HTTP.
 */
internal fun liabilitySummaryFrom(
    body:                  String,
    expectedCalculationId: String,
    expectedTaxYear:       String,
    expectedType:          String?,
    matchCalculationId:    Boolean = true,
): ApiResult<TaxLiabilitySummary> {
    val root = try {
        Json.parseToJsonElement(body) as? JsonObject
    } catch (e: Exception) {
        return ApiResult.Failure("HMRC's tax liability summary could not be read: ${e.message}", e)
    } ?: return ApiResult.Failure("HMRC's tax liability summary is not in the form which LibreMTD expects.")

    val metadata = root["metadata"] as? JsonObject
        ?: return ApiResult.Failure(
            "HMRC's tax liability summary has no metadata, so LibreMTD cannot tell which calculation it is for."
        )

    val calculationId = metadata["calculationId"].textOrNull()
    val taxYear       = metadata["taxYear"].textOrNull()
    val type          = metadata["calculationType"].textOrNull()

    val mismatches = buildList {
        if (matchCalculationId && calculationId != expectedCalculationId) {
            add("it is for calculation ${calculationId ?: "(none given)"}, not $expectedCalculationId")
        }
        if (taxYear != expectedTaxYear) {
            add("it is for tax year ${taxYear ?: "(none given)"}, not $expectedTaxYear")
        }
        if (expectedType != null && type != expectedType) {
            add("it is for a calculation of type ${type ?: "(none given)"}, not $expectedType")
        }
    }
    if (mismatches.isNotEmpty()) {
        return ApiResult.Failure(
            "HMRC's tax liability summary is not the one LibreMTD asked for: " +
                    mismatches.joinToString("; ") + "."
        )
    }

    val taxCalculation = root["taxCalculation"] as? JsonObject
        ?: return ApiResult.Failure(
            "HMRC's tax liability summary for calculation $expectedCalculationId does not contain " +
                    "the figures which LibreMTD needs, so LibreMTD will not show figures which might " +
                    "be wrong. Missing: taxCalculation.\n\n" +
                    "HMRC may have changed the form of its response, or may not have been able to " +
                    "complete the calculation. The details are in the log."
        )

    val missing = REQUIRED_FIGURES.filter { jsonAt(taxCalculation, it).numberOrNull() == null }
    if (missing.isNotEmpty()) {
        return ApiResult.Failure(
            "HMRC's tax liability summary for calculation $expectedCalculationId does not contain " +
                    "the figures which LibreMTD needs, so LibreMTD will not show figures which might " +
                    "be wrong. Missing: ${missing.joinToString(", ") { "taxCalculation.$it" }}.\n\n" +
                    "HMRC may have changed the form of its response, or may not have been able to " +
                    "complete the calculation. The details are in the log."
        )
    }

    val infoMessages = ((root["messages"] as? JsonObject)?.get("info") as? JsonArray)
        ?.mapNotNull { element ->
            val message = element as? JsonObject ?: return@mapNotNull null
            val text    = message["text"].textOrNull() ?: return@mapNotNull null
            HmrcInfoMessage(message["id"].textOrNull() ?: "", text)
        }
        ?: emptyList()

    return ApiResult.Success(
        TaxLiabilitySummary(
            calculationId        = calculationId ?: expectedCalculationId,
            taxYear              = expectedTaxYear,
            calculationType      = type ?: "",
            calculationReason    = metadata["calculationReason"].textOrNull(),
            calculationTimestamp = metadata["calculationTimestamp"].textOrNull(),
            taxRegime            = metadata["taxRegime"].textOrNull(),
            taxCalculation       = taxCalculation,
            messages             = infoMessages,
        )
    )
}

/**
 * What HMRC's reply means: a summary for status 200, and otherwise a failure
 * which includes HMRC's own explanation.
 *
 * A top-level function so that it can be unit tested without HTTP.
 */
internal fun liabilitySummaryResultFor(
    statusCode:            Int,
    body:                  String,
    expectedCalculationId: String,
    expectedTaxYear:       String,
    expectedType:          String?,
    matchCalculationId:    Boolean = true,
): ApiResult<TaxLiabilitySummary> {
    if (statusCode != 200) {
        val message = buildString {
            append("HMRC returned HTTP $statusCode retrieving the tax liability summary")
            val trimmed = body.trim()
            if (trimmed.isNotEmpty()) append(":\n$trimmed")
        }
        return ApiResult.Failure(message)
    }
    return liabilitySummaryFrom(body, expectedCalculationId, expectedTaxYear, expectedType, matchCalculationId)
}

// ── Client ────────────────────────────────────────────────────────────────────

class TaxLiabilitySummaryClient(private val apiClient: HmrcApiClient) {

    /**
     * Retrieves the tax liability summary of calculation [calculationId], which
     * must be one which HMRC has already calculated (so, for the final
     * declaration, the intent-to-finalise calculation LibreMTD has just
     * retrieved). There is no need to wait first.
     *
     * [expectedType] is the calculationType which the calculation must have, or
     * null if any will do. See [liabilitySummaryFrom] for what makes the
     * result a failure.
     *
     * [matchCalculationId] says whether the summary must be of [calculationId].
     * It is true in production. In the sandbox it is false, because the
     * sandbox answers with HMRC's canned example, which has a calculationId of
     * its own. Tests pass it explicitly.
     *
     * API version: [INDIVIDUAL_CALCULATIONS_VERSION]
     */
    suspend fun retrieve(
        nino:               String,
        taxYear:            String,
        calculationId:      String,
        expectedType:       String?,
        context:            ClientContext,
        testScenario:       String? = null,
        matchCalculationId: Boolean = !Config.hmrcSandbox,
    ): ApiResult<TaxLiabilitySummary> {

        val extraHeaders = if (testScenario != null)
            mapOf("Gov-Test-Scenario" to testScenario)
        else
            emptyMap()

        val path = taxLiabilitySummaryPath(nino, taxYear, calculationId)

        logger.info { "Retrieving tax liability summary: GET $path" }

        val response = apiClient.get(
            path         = path,
            context      = context,
            version      = INDIVIDUAL_CALCULATIONS_VERSION,
            extraHeaders = extraHeaders,
        )

        if (response == null) {
            val msg = "Network error retrieving the tax liability summary, or no valid HMRC token."
            logger.error { msg }
            return ApiResult.Failure(msg)
        }

        val result = liabilitySummaryResultFor(
            statusCode            = response.statusCode(),
            body                  = response.body(),
            expectedCalculationId = calculationId,
            expectedTaxYear       = taxYear,
            expectedType          = expectedType,
            matchCalculationId    = matchCalculationId,
        )

        when (result) {
            is ApiResult.Success -> {
                logger.info { "Tax liability summary received for calculationId=$calculationId taxYear=$taxYear" }
                if (result.data.calculationId != calculationId) {
                    logger.warn {
                        "Tax liability summary is of calculation ${result.data.calculationId}, not $calculationId " +
                                "(accepted because matchCalculationId is false)"
                    }
                }
            }
            is ApiResult.Failure ->
                logger.error { "Tax liability summary failed: ${result.message}" }
        }
        return result
    }
}
