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

    private fun failure(result: ApiResult<Unit>): ApiResult.Failure {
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
    fun `the declaration is posted to the right path with version 8_0 and an empty body`() {
        val client = clientReturning(HmrcPostResult.Responded(responseOf(204)))

        submit(client)

        coVerify {
            client.postForOutcome(
                path         = "/individuals/calculations/AA111111A/self-assessment/2026-27/calc-1/final-declaration",
                body         = "{}",
                params       = any(),
                context      = any(),
                version      = "8.0",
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
}
