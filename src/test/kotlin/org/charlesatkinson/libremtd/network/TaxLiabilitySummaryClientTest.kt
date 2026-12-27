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

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.charlesatkinson.libremtd.utils.ApiResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.http.HttpResponse

class TaxLiabilitySummaryClientTest {

    private val context = ClientContext(800, 600)

    // ── The tax years ─────────────────────────────────────────────────────────

    @Test
    fun `the summary is available from 2026-27 onwards`() {
        assertTrue(liabilitySummaryAvailableFor("2026-27"))
        assertTrue(liabilitySummaryAvailableFor("2027-28"))
        assertTrue(liabilitySummaryAvailableFor("2035-36"))
    }

    @Test
    fun `the summary is not available before 2026-27`() {
        assertFalse(liabilitySummaryAvailableFor("2025-26"))
        assertFalse(liabilitySummaryAvailableFor("2024-25"))
    }

    @Test
    fun `something which is not a tax year has no summary`() {
        assertFalse(liabilitySummaryAvailableFor(""))
        assertFalse(liabilitySummaryAvailableFor("next year"))
    }

    @Test
    fun `the path ends in tax-liability-summary`() {
        assertEquals(
            "/individuals/calculations/AA111111A/self-assessment/2026-27/calc-1/tax-liability-summary",
            taxLiabilitySummaryPath("AA111111A", "2026-27", "calc-1"),
        )
    }

    // ── Reading the tree ──────────────────────────────────────────────────────

    private fun failure(result: ApiResult<*>): ApiResult.Failure {
        assertTrue(result is ApiResult.Failure, "expected a Failure but was $result")
        return result as ApiResult.Failure
    }

    private fun summaryOf(result: ApiResult<TaxLiabilitySummary>): TaxLiabilitySummary {
        assertTrue(result is ApiResult.Success, "expected a Success but was $result")
        return (result as ApiResult.Success).data
    }

    private fun fromSample(
        calculationId: String  = SAMPLE_LIABILITY_CALCULATION_ID,
        taxYear:       String  = "2026-27",
        type:          String? = "intent-to-finalise",
    ) = liabilitySummaryFrom(SAMPLE_LIABILITY_SUMMARY, calculationId, taxYear, type)

    @Test
    fun `HMRC's example response is accepted`() {
        val s = summaryOf(fromSample())

        assertEquals(SAMPLE_LIABILITY_CALCULATION_ID, s.calculationId)
        assertEquals("2026-27", s.taxYear)
        assertEquals("intent-to-finalise", s.calculationType)
        assertEquals("customer-request", s.calculationReason)
        assertEquals("2027-05-14T09:35:15.094Z", s.calculationTimestamp)
        assertEquals("uk", s.taxRegime)
        assertEquals(listOf("C22201"), s.messages.map { it.id })
        assertTrue(s.messages[0].text.contains("Gift Aid"), s.messages[0].text)
    }

    @Test
    fun `a calculation of any type is accepted when none is expected`() {
        summaryOf(fromSample(type = null))
    }

    @Test
    fun `the figures are kept as HMRC gave them`() {
        val s = summaryOf(fromSample())
        assertEquals("12500", jsonAt(s.taxCalculation, "totalTaxableIncomeDue").textOrNull())
        assertEquals("5000.99", jsonAt(s.taxCalculation, "incomeTax.incomeTaxLiability").textOrNull())
    }

    // ── What makes it a failure ───────────────────────────────────────────────

    @Test
    fun `a summary of another calculation is a failure`() {
        val result = failure(fromSample(calculationId = "another-calculation"))
        assertTrue(result.message.contains("not the one LibreMTD asked for"), result.message)
        assertTrue(result.message.contains(SAMPLE_LIABILITY_CALCULATION_ID), result.message)
        assertTrue(result.message.contains("another-calculation"), result.message)
        assertFalse(result.outcomeUnknown)
    }

    @Test
    fun `a summary of another tax year is a failure`() {
        val result = failure(fromSample(taxYear = "2027-28"))
        assertTrue(result.message.contains("tax year 2026-27, not 2027-28"), result.message)
    }

    @Test
    fun `a summary of another type of calculation is a failure`() {
        val result = failure(fromSample(type = "intent-to-amend"))
        assertTrue(result.message.contains("type intent-to-finalise, not intent-to-amend"), result.message)
    }

    @Test
    fun `every mismatch is reported`() {
        val result = failure(fromSample(calculationId = "x", taxYear = "2027-28", type = "in-year"))
        assertTrue(result.message.contains("calculation $SAMPLE_LIABILITY_CALCULATION_ID, not x"), result.message)
        assertTrue(result.message.contains("tax year 2026-27, not 2027-28"), result.message)
        assertTrue(result.message.contains("type intent-to-finalise, not in-year"), result.message)
    }

    @Test
    fun `a summary of another calculation is accepted when the calculation is not to be matched`() {
        val s = summaryOf(
            liabilitySummaryFrom(SAMPLE_LIABILITY_SUMMARY, "another-calculation", "2026-27", "intent-to-finalise", matchCalculationId = false)
        )
        assertEquals(SAMPLE_LIABILITY_CALCULATION_ID, s.calculationId)
    }

    @Test
    fun `the tax year and type are still matched when the calculation is not`() {
        val wrongYear = failure(
            liabilitySummaryFrom(SAMPLE_LIABILITY_SUMMARY, "another-calculation", "2027-28", "intent-to-finalise", matchCalculationId = false)
        )
        assertTrue(wrongYear.message.contains("tax year 2026-27, not 2027-28"), wrongYear.message)
        assertFalse(wrongYear.message.contains("it is for calculation"), wrongYear.message)

        val wrongType = failure(
            liabilitySummaryFrom(SAMPLE_LIABILITY_SUMMARY, "another-calculation", "2026-27", "in-year", matchCalculationId = false)
        )
        assertTrue(wrongType.message.contains("type intent-to-finalise, not in-year"), wrongType.message)
    }

    @Test
    fun `a body which is cut short is a failure`() {
        val result = failure(liabilitySummaryFrom("{\"metadata\": ", "calc-1", "2026-27", null))
        assertTrue(result.message.contains("could not be read"), result.message)
    }

    @Test
    fun `a body which is not JSON is a failure`() {
        // HMRC's JSON library takes an unquoted word as a value, so this is
        // refused as "not in the form expected" and not as "could not be read".
        // Either way it is a failure which names HMRC's summary.
        val result = failure(liabilitySummaryFrom("<html>", "calc-1", "2026-27", null))
        assertTrue(result.message.contains("HMRC's tax liability summary"), result.message)
    }

    @Test
    fun `a body which is not a JSON object is a failure`() {
        val result = failure(liabilitySummaryFrom("[1, 2]", "calc-1", "2026-27", null))
        assertTrue(result.message.contains("not in the form which LibreMTD expects"), result.message)
    }

    @Test
    fun `a body without metadata is a failure`() {
        val result = failure(liabilitySummaryFrom("""{"taxCalculation": {}}""", "calc-1", "2026-27", null))
        assertTrue(result.message.contains("no metadata"), result.message)
    }

    private fun body(taxCalculation: String?, calculationId: String = "calc-1"): String {
        val metadata = "{\"calculationId\": \"$calculationId\", \"taxYear\": \"2026-27\", " +
                "\"calculationType\": \"intent-to-finalise\"}"
        val tax = if (taxCalculation == null) "" else ", \"taxCalculation\": $taxCalculation"
        return "{\"metadata\": $metadata$tax}"
    }

    /** A taxCalculation with the five required figures, except [without], and with [extra] added. */
    private fun taxCalculation(without: String? = null, extra: String = ""): String {
        val topLevel = listOf(
            "incomeReceived.totalIncomeReceived"                   to "\"incomeReceived\": {\"totalIncomeReceived\": 50000}",
            "allowancesAndDeductions.totalAllowancesAndDeductions" to "\"allowancesAndDeductions\": {\"totalAllowancesAndDeductions\": 12570}",
            "totalTaxableIncomeDue"                                to "\"totalTaxableIncomeDue\": 37430",
        )
        val inIncomeTax = listOf(
            "incomeTax.totalChargedTaxableIncome"                  to "\"totalChargedTaxableIncome\": 37430",
            "incomeTax.incomeTaxDueAfterAllowancesAndReliefs"      to "\"incomeTaxDueAfterAllowancesAndReliefs\": 7486",
        )
        val incomeTax = "\"incomeTax\": {" +
                inIncomeTax.filter { it.first != without }.joinToString(", ") { it.second } + "}"
        val parts = topLevel.filter { it.first != without }.map { it.second } + incomeTax
        return "{" + parts.joinToString(", ") + extra + "}"
    }

    @Test
    fun `a body with only the required figures is accepted`() {
        summaryOf(liabilitySummaryFrom(body(taxCalculation()), "calc-1", "2026-27", "intent-to-finalise"))
    }

    @Test
    fun `a body without taxCalculation is a failure`() {
        val result = failure(liabilitySummaryFrom(body(null), "calc-1", "2026-27", null))
        assertTrue(result.message.contains("Missing: taxCalculation."), result.message)
    }

    @Test
    fun `each required figure is required`() {
        val required = listOf(
            "incomeReceived.totalIncomeReceived",
            "allowancesAndDeductions.totalAllowancesAndDeductions",
            "totalTaxableIncomeDue",
            "incomeTax.totalChargedTaxableIncome",
            "incomeTax.incomeTaxDueAfterAllowancesAndReliefs",
        )
        for (path in required) {
            val result = failure(liabilitySummaryFrom(body(taxCalculation(without = path)), "calc-1", "2026-27", null))
            assertTrue(result.message.contains("Missing: taxCalculation.$path."), "$path: ${result.message}")
        }
    }

    @Test
    fun `a required figure written as a string is missing`() {
        val bad = taxCalculation(without = "totalTaxableIncomeDue", extra = ", \"totalTaxableIncomeDue\": \"37430\"")
        val result = failure(liabilitySummaryFrom(body(bad), "calc-1", "2026-27", null))
        assertTrue(result.message.contains("taxCalculation.totalTaxableIncomeDue"), result.message)
    }

    @Test
    fun `a required figure of zero is a real figure`() {
        val zero = taxCalculation(without = "totalTaxableIncomeDue", extra = ", \"totalTaxableIncomeDue\": 0")
        summaryOf(liabilitySummaryFrom(body(zero), "calc-1", "2026-27", null))
    }

    @Test
    fun `messages without text are ignored and a missing id is allowed`() {
        val json = body(taxCalculation()).trimEnd().removeSuffix("}") +
                """, "messages": {"info": [{"id": "A1"}, {"text": "No id"}, {"id": "B2", "text": "Both"}, 7]}}"""
        val s = summaryOf(liabilitySummaryFrom(json, "calc-1", "2026-27", null))
        assertEquals(listOf("" to "No id", "B2" to "Both"), s.messages.map { it.id to it.text })
    }

    @Test
    fun `a summary without messages has none`() {
        val s = summaryOf(liabilitySummaryFrom(body(taxCalculation()), "calc-1", "2026-27", null))
        assertTrue(s.messages.isEmpty())
    }

    // ── What HMRC's status means ──────────────────────────────────────────────

    @Test
    fun `status 200 gives the summary`() {
        summaryOf(liabilitySummaryResultFor(200, SAMPLE_LIABILITY_SUMMARY, SAMPLE_LIABILITY_CALCULATION_ID, "2026-27", null))
    }

    @Test
    fun `any other status is a failure with HMRC's explanation`() {
        for (status in listOf(400, 403, 404, 500, 503)) {
            val result = failure(
                liabilitySummaryResultFor(status, """  {"code":"MATCHING_RESOURCE_NOT_FOUND"}  """, "calc-1", "2026-27", null)
            )
            assertEquals(
                "HMRC returned HTTP $status retrieving the tax liability summary:\n" +
                        """{"code":"MATCHING_RESOURCE_NOT_FOUND"}""",
                result.message,
            )
        }
    }

    @Test
    fun `an empty body adds nothing to the message`() {
        val result = failure(liabilitySummaryResultFor(404, "  ", "calc-1", "2026-27", null))
        assertEquals("HMRC returned HTTP 404 retrieving the tax liability summary", result.message)
    }

    // ── retrieve, with a mocked HmrcApiClient ─────────────────────────────────

    private fun clientReturning(response: HttpResponse<String>?): HmrcApiClient {
        val client = mockk<HmrcApiClient>()
        coEvery { client.get(any(), any(), any(), any(), any()) } returns response
        return client
    }

    private fun responseOf(status: Int, body: String = ""): HttpResponse<String> {
        val response = mockk<HttpResponse<String>>()
        every { response.statusCode() } returns status
        every { response.body() } returns body
        return response
    }

    private fun retrieve(
        client:        HmrcApiClient,
        scenario:      String? = null,
        calculationId: String  = SAMPLE_LIABILITY_CALCULATION_ID,
        match:         Boolean = true,
    ) =
        runBlocking {
            TaxLiabilitySummaryClient(client).retrieve(
                nino               = "AA111111A",
                taxYear            = "2026-27",
                calculationId      = calculationId,
                expectedType       = "intent-to-finalise",
                context            = context,
                testScenario       = scenario,
                matchCalculationId = match,
            )
        }

    @Test
    fun `no response is a failure`() {
        val result = failure(retrieve(clientReturning(null)))
        assertTrue(result.message.contains("Network error"), result.message)
    }

    @Test
    fun `a good reply gives the summary`() {
        val s = summaryOf(retrieve(clientReturning(responseOf(200, SAMPLE_LIABILITY_SUMMARY))))
        assertEquals(SAMPLE_LIABILITY_CALCULATION_ID, s.calculationId)
    }

    @Test
    fun `a 404 reply is a failure`() {
        val result = failure(retrieve(clientReturning(responseOf(404, "gone"))))
        assertTrue(result.message.contains("HTTP 404"), result.message)
        assertTrue(result.message.contains("gone"), result.message)
    }

    @Test
    fun `a reply for another calculation is a failure`() {
        val result = failure(retrieve(clientReturning(responseOf(200, SAMPLE_LIABILITY_SUMMARY)), calculationId = "other"))
        assertTrue(result.message.contains("not the one LibreMTD asked for"), result.message)
    }

    @Test
    fun `a reply for another calculation is accepted when the calculation is not to be matched`() {
        val s = summaryOf(
            retrieve(clientReturning(responseOf(200, SAMPLE_LIABILITY_SUMMARY)), calculationId = "other", match = false)
        )
        assertEquals(SAMPLE_LIABILITY_CALCULATION_ID, s.calculationId)
    }

    @Test
    fun `the summary is requested from the right path with version 9_0`() {
        val client = clientReturning(responseOf(200, SAMPLE_LIABILITY_SUMMARY))

        retrieve(client)

        coVerify {
            client.get(
                path         = "/individuals/calculations/AA111111A/self-assessment/2026-27/$SAMPLE_LIABILITY_CALCULATION_ID/tax-liability-summary",
                params       = any(),
                context      = any(),
                version      = "9.0",
                extraHeaders = emptyMap(),
            )
        }
    }

    @Test
    fun `the sandbox scenario is sent as a header`() {
        val client = clientReturning(responseOf(200, SAMPLE_LIABILITY_SUMMARY))

        retrieve(client, scenario = "NOT_FOUND")

        coVerify {
            client.get(
                path         = any(),
                params       = any(),
                context      = any(),
                version      = any(),
                extraHeaders = mapOf("Gov-Test-Scenario" to "NOT_FOUND"),
            )
        }
    }
}
