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

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.charlesatkinson.libremtd.security.FraudPreventionHeaders
import org.charlesatkinson.libremtd.security.OAuth2Handler
import org.charlesatkinson.libremtd.utils.PendingHmrcWork
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.http.HttpConnectTimeoutException
import java.net.http.HttpTimeoutException
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertIs

@Timeout(value = 20, unit = TimeUnit.SECONDS)
class HmrcApiClientTest {

    private lateinit var server: HttpServer
    private val executor = Executors.newCachedThreadPool()
    private val release  = CountDownLatch(1)

    @BeforeEach
    fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = executor

        server.createContext("/prompt") { exchange ->
            exchange.requestBody.readBytes()
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        server.createContext("/no-headers") { exchange -> stall(exchange) }
        server.createContext("/no-body") { exchange ->
            exchange.requestBody.readBytes()
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.write('{'.code)
            exchange.responseBody.flush()
            stall(exchange)
        }
        server.start()
    }

    @AfterEach
    fun stopServer() {
        release.countDown()
        server.stop(0)
        executor.shutdownNow()
    }

    /** Holds the exchange open until the test has finished. */
    private fun stall(exchange: HttpExchange) {
        try {
            release.await()
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            exchange.close()
        }
    }

    private fun client(baseUrl: String = "http://127.0.0.1:${server.address.port}"): HmrcApiClient {
        val oauth2Handler = mockk<OAuth2Handler>()
        every { oauth2Handler.getValidToken(any()) } returns "token"
        val fraudHeaders = mockk<FraudPreventionHeaders>()
        every { fraudHeaders.buildHeaders(any()) } returns emptyMap()

        return HmrcApiClient(
            libreMtdUserId  = 1,
            isSandbox       = true,
            oauth2Handler   = oauth2Handler,
            fraudHeaders    = fraudHeaders,
            baseUrl         = baseUrl,
            requestDeadline = Duration.ofSeconds(1),
        )
    }

    private fun put(client: HmrcApiClient, path: String): HmrcPostResult = runBlocking {
        client.putForOutcome(path, "{}", context = mockk<ClientContext>(), version = "1.0")
    }

    @Test
    fun `a prompt reply is Responded`() {
        val result = put(client(), "/prompt")

        assertEquals(204, assertIs<HmrcPostResult.Responded>(result).response.statusCode())
    }

    @Test
    fun `no reply before the deadline is Unknown`() {
        val result = put(client(), "/no-headers")

        assertIs<HttpTimeoutException>(assertIs<HmrcPostResult.Unknown>(result).cause)
        assertTrue(PendingHmrcWork.shared.isIdle)
    }

    @Test
    fun `a body which stalls after the headers is Unknown`() {
        val result = put(client(), "/no-body")

        assertIs<HttpTimeoutException>(assertIs<HmrcPostResult.Unknown>(result).cause)
        assertTrue(PendingHmrcWork.shared.isIdle)
    }

    @Test
    fun `a refused connection is NotSent`() {
        val freePort = ServerSocket(0).use { it.localPort }

        val result = put(client("http://127.0.0.1:$freePort"), "/prompt")

        assertIs<HmrcPostResult.NotSent>(result)
        assertTrue(PendingHmrcWork.shared.isIdle)
    }

    @Test
    fun `a GET which times out returns null`() {
        val response = runBlocking {
            client().get("/no-headers", context = mockk<ClientContext>(), version = "1.0")
        }

        assertNull(response)
    }

    @Test
    fun `only a failure to connect counts as never sent`() {
        assertTrue(HmrcApiClient.wasNeverSent(ConnectException("refused")))
        assertTrue(HmrcApiClient.wasNeverSent(HttpConnectTimeoutException("connect")))
        assertFalse(HmrcApiClient.wasNeverSent(HttpTimeoutException("reply")))
        assertFalse(HmrcApiClient.wasNeverSent(IOException("dropped")))
    }
}
