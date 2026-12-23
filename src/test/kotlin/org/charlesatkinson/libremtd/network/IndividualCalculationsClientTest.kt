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
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.http.HttpResponse

class IndividualCalculationsClientTest {

    private val context = ClientContext(800, 600)

    @Test
    fun `the final declaration path ends in final-declaration`() {
        assertEquals(
            "/individuals/calculations/AA111111A/self-assessment/2026-27/calc-1/final-declaration",
            finalDeclarationPath("AA111111A", "2026-27", "calc-1"),
        )
    }

    @Test
    fun `the final declaration path no longer uses crystallisation`() {
        assertFalse(finalDeclarationPath("AA111111A", "2026-27", "calc-1").contains("crystallisation"))
    }

    // ── finalDeclarationResultFor ─────────────────────────────────────────────

    private fun failure(result: ApiResult<*>): ApiResult.Failure {
        assertTrue(result is ApiResult.Failure, "expected a Failure but was $result")
        return result as ApiResult.Failure
    }

    @Test
    fun `204 is success`() {
        assertEquals(ApiResult.Success(Unit), finalDeclarationResultFor(204, ""))
    }

    @Test
    fun `a 2xx other than 204 is not taken as acceptance`() {
        val result = failure(finalDeclarationResultFor(200, ""))
        assertFalse(result.outcomeUnknown)
    }

    @Test
    fun `a client error is a definite refusal`() {
        for (status in listOf(400, 403, 404, 409, 422, 499)) {
            val result = failure(finalDeclarationResultFor(status, ""))
            assertFalse(result.outcomeUnknown, "HTTP $status should be a definite refusal")
            assertTrue(result.message.contains("HTTP $status"), result.message)
            assertFalse(result.message.contains("cannot tell"), result.message)
        }
    }

    @Test
    fun `every server error leaves the outcome unknown`() {
        for (status in listOf(500, 502, 503, 504, 599)) {
            val result = failure(finalDeclarationResultFor(status, ""))
            assertTrue(result.outcomeUnknown, "HTTP $status should leave the outcome unknown")
            assertTrue(result.message.contains("cannot tell whether HMRC processed the declaration"), result.message)
        }
    }

    @Test
    fun `the body of the reply is part of the message`() {
        val result = failure(
            finalDeclarationResultFor(400, """  {"code":"RULE_OUTSIDE_AMENDMENT_WINDOW"}  """)
        )
        assertEquals(
            "HMRC returned HTTP 400 submitting final declaration:\n" +
                    """{"code":"RULE_OUTSIDE_AMENDMENT_WINDOW"}""",
            result.message,
        )
    }

    @Test
    fun `an empty body adds nothing to the message`() {
        val result = failure(finalDeclarationResultFor(400, "   "))
        assertEquals("HMRC returned HTTP 400 submitting final declaration", result.message)
    }

    // ── submitFinalDeclaration, with a mocked HmrcApiClient ───────────────────

    private fun clientReturning(outcome: HmrcPostResult): HmrcApiClient {
        val client = mockk<HmrcApiClient>()
        coEvery { client.postForOutcome(any(), any(), any(), any(), any(), any()) } returns outcome
        return client
    }

    private fun responseOf(status: Int, body: String = ""): HttpResponse<String> {
        val response = mockk<HttpResponse<String>>()
        every { response.statusCode() } returns status
        every { response.body() } returns body
        return response
    }

    private fun submit(client: HmrcApiClient, scenario: String? = null) = runBlocking {
        IndividualCalculationsClient(client).submitFinalDeclaration(
            nino          = "AA111111A",
            taxYear       = "2026-27",
            calculationId = "calc-1",
            context       = context,
            testScenario  = scenario,
        )
    }

    @Test
    fun `a declaration which was not sent is a definite failure`() {
        val result = failure(submit(clientReturning(HmrcPostResult.NotSent("no token"))))

        assertFalse(result.outcomeUnknown)
        assertTrue(result.message.contains("nothing has reached HMRC"), result.message)
        assertTrue(result.message.contains("no token"), result.message)
    }

    @Test
    fun `a declaration which was sent and got no reply leaves the outcome unknown`() {
        val cause  = IOException("boom")
        val result = failure(submit(clientReturning(HmrcPostResult.Unknown(cause))))

        assertTrue(result.outcomeUnknown)
        assertTrue(result.message.contains("boom"), result.message)
        assertTrue(result.message.contains("cannot tell whether HMRC received it"), result.message)
        assertSame(cause, result.cause)
    }

    @Test
    fun `a 204 reply is success`() {
        val result = submit(clientReturning(HmrcPostResult.Responded(responseOf(204))))
        assertEquals(ApiResult.Success(Unit), result)
    }

    @Test
    fun `a 400 reply is a definite refusal`() {
        val result = failure(submit(clientReturning(HmrcPostResult.Responded(responseOf(400, "bad")))))
        assertFalse(result.outcomeUnknown)
        assertTrue(result.message.contains("bad"), result.message)
    }

    @Test
    fun `a 503 reply leaves the outcome unknown`() {
        val result = failure(submit(clientReturning(HmrcPostResult.Responded(responseOf(503)))))
        assertTrue(result.outcomeUnknown)
    }

    @Test
    fun `the declaration is posted to the right path with version 9_0 and an empty body`() {
        val client = clientReturning(HmrcPostResult.Responded(responseOf(204)))

        submit(client)

        coVerify {
            client.postForOutcome(
                path         = "/individuals/calculations/AA111111A/self-assessment/2026-27/calc-1/final-declaration",
                body         = "{}",
                params       = any(),
                context      = any(),
                version      = "9.0",
                extraHeaders = emptyMap(),
            )
        }
    }

    @Test
    fun `the sandbox scenario is sent as a header`() {
        val client = clientReturning(HmrcPostResult.Responded(responseOf(204)))

        submit(client, scenario = "OUTSIDE_AMENDMENT_WINDOW")

        coVerify {
            client.postForOutcome(
                path         = any(),
                body         = any(),
                params       = any(),
                context      = any(),
                version      = any(),
                extraHeaders = mapOf("Gov-Test-Scenario" to "OUTSIDE_AMENDMENT_WINDOW"),
            )
        }
    }

    // ── summaryFrom ───────────────────────────────────────────────────────────

    private val fullIncomeTax = IncomeTax(
        totalIncomeReceivedFromAllSources = 50_000.0,
        totalAllowancesAndDeductions      = 12_570.0,
        totalTaxableIncome                = 37_430.0,
        incomeTaxCharged                  = 7_486.0,
    )

    private fun response(
        incomeTax:             IncomeTax? = fullIncomeTax,
        personalAllowance:     Double?    = 12_570.0,
        class4:                Double?    = 250.0,
        totalIncomeTaxNics:    Double?    = 7_800.0,
        calculationType:       String?    = "intent-to-finalise",
        includeCalculation:    Boolean    = true,
        includeTaxCalculation: Boolean    = true,
    ) = CalculationResponse(
        metadata = CalculationMetadata("calc-1", "2026-27", calculationType),
        calculation = if (!includeCalculation) null else CalculationDetail(
            allowancesAndDeductions = AllowancesAndDeductions(personalAllowance),
            taxCalculation = if (!includeTaxCalculation) null else TaxCalculation(
                incomeTax                 = incomeTax,
                nics                      = if (class4 == null) null else Nics(Class4Nics(class4)),
                totalIncomeTaxNicsCharged = totalIncomeTaxNics,
            ),
        ),
    )

    private fun summaryOf(result: ApiResult<TaxCalculationSummary>): TaxCalculationSummary {
        assertTrue(result is ApiResult.Success, "expected a Success but was $result")
        return (result as ApiResult.Success).data
    }

    @Test
    fun `a complete calculation gives every figure`() {
        val s = summaryOf(summaryFrom(response(), "calc-1", "in-year"))

        assertEquals("calc-1", s.calculationId)
        assertEquals("2026-27", s.taxYear)
        assertEquals("intent-to-finalise", s.calculationType)
        assertEquals(50_000.0, s.totalIncome)
        assertEquals(12_570.0, s.totalDeductions)
        assertEquals(37_430.0, s.taxableIncome)
        assertEquals(12_570.0, s.personalAllowance)
        assertEquals(7_486.0, s.incomeTax)
        assertEquals(250.0, s.class4Nics)
        assertEquals(7_800.0, s.totalLiability)
    }

    @Test
    fun `the total liability falls back to income tax plus Class 4 NICs`() {
        val s = summaryOf(summaryFrom(response(totalIncomeTaxNics = null), "calc-1", "in-year"))
        assertEquals(7_486.0 + 250.0, s.totalLiability)
    }

    @Test
    fun `optional figures which are absent are taken as zero`() {
        val s = summaryOf(
            summaryFrom(
                response(personalAllowance = null, class4 = null, totalIncomeTaxNics = null),
                "calc-1", "in-year",
            )
        )
        assertEquals(0.0, s.personalAllowance)
        assertEquals(0.0, s.class4Nics)
        assertEquals(7_486.0, s.totalLiability)
    }

    @Test
    fun `the requested calculation type is used when HMRC does not say`() {
        val s = summaryOf(summaryFrom(response(calculationType = null), "calc-1", "in-year"))
        assertEquals("in-year", s.calculationType)
    }

    @Test
    fun `a response without a calculation is a failure`() {
        val result = failure(summaryFrom(response(includeCalculation = false), "calc-1", "in-year"))
        assertTrue(result.message.contains("Missing: calculation."), result.message)
        assertTrue(result.message.contains("calc-1"), result.message)
        assertFalse(result.outcomeUnknown)
    }

    @Test
    fun `a calculation without a tax calculation is a failure`() {
        val result = failure(summaryFrom(response(includeTaxCalculation = false), "calc-1", "in-year"))
        assertTrue(result.message.contains("calculation.taxCalculation"), result.message)
    }

    @Test
    fun `a tax calculation without income tax is a failure`() {
        val result = failure(summaryFrom(response(incomeTax = null), "calc-1", "in-year"))
        assertTrue(result.message.contains("calculation.taxCalculation.incomeTax"), result.message)
    }

    @Test
    fun `each of the four required income tax figures is required`() {
        val withoutEach = mapOf(
            "totalIncomeReceivedFromAllSources" to fullIncomeTax.copy(totalIncomeReceivedFromAllSources = null),
            "totalAllowancesAndDeductions"      to fullIncomeTax.copy(totalAllowancesAndDeductions = null),
            "totalTaxableIncome"                to fullIncomeTax.copy(totalTaxableIncome = null),
            "incomeTaxCharged"                  to fullIncomeTax.copy(incomeTaxCharged = null),
        )

        for ((name, incomeTax) in withoutEach) {
            val result = failure(summaryFrom(response(incomeTax = incomeTax), "calc-1", "in-year"))
            assertTrue(result.message.contains("Missing: $name."), "$name: ${result.message}")
        }
    }

    @Test
    fun `a zero figure is a real figure and not a missing one`() {
        val allZero = IncomeTax(0.0, 0.0, 0.0, 0.0)
        val s = summaryOf(summaryFrom(response(incomeTax = allZero, class4 = null, totalIncomeTaxNics = null), "calc-1", "in-year"))
        assertEquals(0.0, s.totalLiability)
    }

    @Test
    fun `every missing figure is listed`() {
        val result = failure(
            summaryFrom(
                response(incomeTax = IncomeTax(totalTaxableIncome = 1.0, incomeTaxCharged = 2.0)),
                "calc-1", "in-year",
            )
        )
        assertTrue(result.message.contains("totalIncomeReceivedFromAllSources"), result.message)
        assertTrue(result.message.contains("totalAllowancesAndDeductions"), result.message)
        assertFalse(result.message.contains("totalTaxableIncome"), result.message)
        assertFalse(result.message.contains("incomeTaxCharged"), result.message)
    }
}
