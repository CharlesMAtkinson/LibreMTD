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
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.http.HttpResponse

/**
 * Tests of the final declaration check: the decision which is made from
 * HMRC's obligations (pure, with canned obligations), and the client which
 * asks (with a mocked HmrcApiClient, so no network).
 */
class FinalDeclarationObligationsClientTest {

    private val context = ClientContext(800, 600)

    private fun obligation(
        start:        String,
        status:       String,
        receivedDate: String? = null,
        end:          String = "2099-01-01",
    ) = ObligationDetail(
        status          = status,
        periodStartDate = start,
        periodEndDate   = end,
        dueDate         = "2099-01-31",
        receivedDate    = receivedDate,
    )

    private fun couldNotTell(result: FinalDeclarationCheck): FinalDeclarationCheck.CouldNotTell {
        assertTrue(result is FinalDeclarationCheck.CouldNotTell, "expected CouldNotTell but was $result")
        return result as FinalDeclarationCheck.CouldNotTell
    }

    // ── decideFinalDeclaration ────────────────────────────────────────────────

    @Test
    fun `a fulfilled obligation for the year means declared, with HMRC's date`() {
        val result = decideFinalDeclaration(
            "2026-27",
            listOf(obligation("2026-04-06", "fulfilled", receivedDate = "2027-01-25")),
        )
        assertEquals(FinalDeclarationCheck.Declared("2027-01-25"), result)
    }

    @Test
    fun `a fulfilled obligation without a received date is still declared`() {
        val result = decideFinalDeclaration("2026-27", listOf(obligation("2026-04-06", "fulfilled")))
        assertEquals(FinalDeclarationCheck.Declared(null), result)
    }

    @Test
    fun `only open obligations for the year mean not declared`() {
        val result = decideFinalDeclaration("2026-27", listOf(obligation("2026-04-06", "open")))
        assertEquals(FinalDeclarationCheck.NotDeclared, result)
    }

    @Test
    fun `no obligations at all means could not tell`() {
        val result = couldNotTell(decideFinalDeclaration("2026-27", emptyList()))
        assertTrue(result.reason.contains("no final declaration obligations"), result.reason)
    }

    @Test
    fun `obligations only for another year mean could not tell`() {
        val result = couldNotTell(
            decideFinalDeclaration("2026-27", listOf(obligation("2018-04-06", "fulfilled", "2019-05-01")))
        )
        assertTrue(result.reason.contains("2026-27"), result.reason)
    }

    @Test
    fun `a fulfilled obligation for another year does not make this year declared`() {
        val result = decideFinalDeclaration(
            "2026-27",
            listOf(
                obligation("2025-04-06", "fulfilled", "2026-01-20"),
                obligation("2026-04-06", "open"),
            ),
        )
        assertEquals(FinalDeclarationCheck.NotDeclared, result)
    }

    @Test
    fun `any fulfilled obligation for the year means declared even if another is open`() {
        val result = decideFinalDeclaration(
            "2026-27",
            listOf(
                obligation("2026-04-06", "open"),
                obligation("2026-04-06", "fulfilled", "2027-01-25"),
            ),
        )
        assertEquals(FinalDeclarationCheck.Declared("2027-01-25"), result)
    }

    @Test
    fun `an unrecognised status means could not tell`() {
        val result = couldNotTell(decideFinalDeclaration("2026-27", listOf(obligation("2026-04-06", "overdue"))))
        assertTrue(result.reason.contains("overdue"), result.reason)
    }

    @Test
    fun `an obligation with an unreadable date is ignored`() {
        val result = decideFinalDeclaration("2026-27", listOf(obligation("not-a-date", "fulfilled")))
        couldNotTell(result)
    }

    @Test
    fun `the status is compared without regard to case`() {
        assertEquals(
            FinalDeclarationCheck.Declared(null),
            decideFinalDeclaration("2026-27", listOf(obligation("2026-04-06", "FULFILLED"))),
        )
        assertEquals(
            FinalDeclarationCheck.NotDeclared,
            decideFinalDeclaration("2026-27", listOf(obligation("2026-04-06", "Open"))),
        )
    }

    @Test
    fun `an obligation starting on 5 April belongs to the previous tax year`() {
        couldNotTell(decideFinalDeclaration("2026-27", listOf(obligation("2026-04-05", "fulfilled"))))
        assertEquals(
            FinalDeclarationCheck.Declared(null),
            decideFinalDeclaration("2025-26", listOf(obligation("2026-04-05", "fulfilled"))),
        )
    }

    @Test
    fun `an obligation starting on 6 April belongs to the new tax year`() {
        assertEquals(
            FinalDeclarationCheck.Declared(null),
            decideFinalDeclaration("2026-27", listOf(obligation("2026-04-06", "fulfilled"))),
        )
    }

    @Test
    fun `the path is the crystallisation endpoint of the nino`() {
        assertEquals(
            "/obligations/details/AA111111A/crystallisation",
            finalDeclarationObligationsPath("AA111111A"),
        )
    }

    // ── The client, with a mocked HmrcApiClient ───────────────────────────────

    private fun responseOf(status: Int, body: String): HttpResponse<String> {
        val response = mockk<HttpResponse<String>>()
        every { response.statusCode() } returns status
        every { response.body() } returns body
        return response
    }

    private fun clientReturning(response: HttpResponse<String>?): HmrcApiClient {
        val client = mockk<HmrcApiClient>()
        coEvery { client.get(any(), any(), any(), any(), any()) } returns response
        return client
    }

    private fun check(client: HmrcApiClient, taxYear: String = "2026-27", scenario: String? = null) = runBlocking {
        FinalDeclarationObligationsClient(client).check("AA111111A", taxYear, context, scenario)
    }

    private val hmrcSampleBody = """
        {
          "obligations": [
            {
              "periodStartDate": "2018-04-06",
              "periodEndDate": "2019-04-05",
              "dueDate": "2020-01-31",
              "status": "fulfilled",
              "receivedDate": "2020-01-25"
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `HMRC's own sample response means declared for its year`() {
        val result = check(clientReturning(responseOf(200, hmrcSampleBody)), taxYear = "2018-19")
        assertEquals(FinalDeclarationCheck.Declared("2020-01-25"), result)
    }

    @Test
    fun `HMRC's own sample response says nothing about another year`() {
        couldNotTell(check(clientReturning(responseOf(200, hmrcSampleBody)), taxYear = "2026-27"))
    }

    @Test
    fun `an open obligation without a received date is not declared`() {
        val body = """{"obligations":[{"periodStartDate":"2026-04-06","periodEndDate":"2027-04-05",""" +
                """"dueDate":"2028-01-31","status":"open"}]}"""
        assertEquals(FinalDeclarationCheck.NotDeclared, check(clientReturning(responseOf(200, body))))
    }

    @Test
    fun `an empty list of obligations means could not tell`() {
        couldNotTell(check(clientReturning(responseOf(200, """{"obligations":[]}"""))))
    }

    @Test
    fun `a response without an obligations field means could not tell`() {
        couldNotTell(check(clientReturning(responseOf(200, "{}"))))
    }

    @Test
    fun `no response at all means could not tell`() {
        val result = couldNotTell(check(clientReturning(null)))
        assertTrue(result.reason.contains("Could not reach HMRC"), result.reason)
    }

    @Test
    fun `every HTTP error means could not tell, and says which`() {
        for (status in listOf(400, 403, 404, 500, 503)) {
            val result = couldNotTell(check(clientReturning(responseOf(status, """{"code":"X","message":"y"}"""))))
            assertTrue(result.reason.contains("HTTP $status"), result.reason)
            assertTrue(result.reason.contains(""""code":"X""""), result.reason)
        }
    }

    @Test
    fun `a body which is not JSON means could not tell`() {
        val result = couldNotTell(check(clientReturning(responseOf(200, "<html>not json</html>"))))
        assertTrue(result.reason.contains("Could not read"), result.reason)
    }

    @Test
    fun `the request asks for version 3_0 with the tax year and no scenario by default`() {
        val client = clientReturning(responseOf(200, """{"obligations":[]}"""))

        check(client, taxYear = "2026-27")

        coVerify {
            client.get(
                path         = "/obligations/details/AA111111A/crystallisation",
                params       = mapOf("taxYear" to "2026-27"),
                context      = any(),
                version      = "3.0",
                extraHeaders = emptyMap(),
            )
        }
    }

    @Test
    fun `the request sends the sandbox scenario as a header when one is given`() {
        val client = clientReturning(responseOf(200, """{"obligations":[]}"""))

        check(client, scenario = "DYNAMIC")

        coVerify {
            client.get(
                path         = any(),
                params       = any(),
                context      = any(),
                version      = "3.0",
                extraHeaders = mapOf("Gov-Test-Scenario" to "DYNAMIC"),
            )
        }
    }
}
