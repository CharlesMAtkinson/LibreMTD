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

package org.charlesatkinson.libremtd.security

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.charlesatkinson.libremtd.ui.components.UiPreferences
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.net.InetSocketAddress
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertNotNull

@Timeout(value = 20, unit = TimeUnit.SECONDS)
class OAuth2HandlerTest {

    private lateinit var server: HttpServer
    private val executor = Executors.newCachedThreadPool()
    private val release  = CountDownLatch(1)

    @BeforeEach
    fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = executor

        server.createContext("/prompt") { exchange ->
            exchange.requestBody.readBytes()
            val reply = """{"access_token":"abc","expires_in":14400,"token_type":"bearer"}"""
                .toByteArray()
            exchange.sendResponseHeaders(200, reply.size.toLong())
            exchange.responseBody.write(reply)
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

    private fun exchange(path: String): OAuth2Handler.OAuth2Result? {
        val handler = OAuth2Handler(
            clientId        = "id",
            clientSecret    = "secret",
            prefs           = mockk<UiPreferences>(),
            redirectUri     = "http://localhost/callback",
            isSandbox       = true,
            tokenUrl        = "http://127.0.0.1:${server.address.port}$path",
            requestDeadline = Duration.ofSeconds(1),
        )
        return runBlocking { handler.exchangeCodeForToken("code") }
    }

    /** Checks that [path] gives no token, and only after waiting for it. */
    private fun assertTimesOut(path: String) {
        val start = System.nanoTime()

        assertNull(exchange(path))

        val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        assertTrue(elapsedMillis >= 900, "Gave up after only $elapsedMillis ms")
    }

    @Test
    fun `a prompt reply gives a token`() {
        val result = assertNotNull(exchange("/prompt"))

        assertEquals("abc", result.accessToken)
        assertEquals(14400, result.expiresIn)
    }

    @Test
    fun `no reply before the deadline gives no token`() {
        assertTimesOut("/no-headers")
    }

    @Test
    fun `a body which stalls after the headers gives no token`() {
        assertTimesOut("/no-body")
    }
}
