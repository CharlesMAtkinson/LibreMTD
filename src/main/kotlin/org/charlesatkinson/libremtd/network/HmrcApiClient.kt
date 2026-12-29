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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mu.KotlinLogging
import org.charlesatkinson.libremtd.security.FraudPreventionHeaders
import org.charlesatkinson.libremtd.security.OAuth2Handler
import org.charlesatkinson.libremtd.utils.Config
import org.charlesatkinson.libremtd.utils.HTTP_CONNECT_TIMEOUT
import org.charlesatkinson.libremtd.utils.HTTP_REQUEST_DEADLINE
import org.charlesatkinson.libremtd.utils.PendingHmrcWork
import org.charlesatkinson.libremtd.utils.sendWithDeadline
import java.net.ConnectException
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpConnectTimeoutException
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration

private val logger = KotlinLogging.logger {}

/**
 * How a POST or PUT to HMRC ended, for callers which must know whether HMRC
 * could have received it (see [HmrcApiClient.postForOutcome] and
 * [HmrcApiClient.putForOutcome]).
 */
sealed class HmrcPostResult {
    /**
     * The request was never sent, so HMRC cannot have it: no valid token,
     * the request could not be put together, or no connection could be made.
     */
    data class NotSent(val reason: String, val cause: Throwable? = null) : HmrcPostResult()

    /** HMRC answered. Whatever the status, [response] is its reply. */
    data class Responded(val response: HttpResponse<String>) : HmrcPostResult()

    /**
     * The request was sent, or may have been, but no complete reply was
     * received (a timeout, a dropped connection, or another exception during
     * the exchange). HMRC may or may not have processed it.
     */
    data class Unknown(val cause: Throwable) : HmrcPostResult()
}

class HmrcApiClient(
    private val libreMtdUserId: Int,
    private val isSandbox:      Boolean = Config.hmrcSandbox,
    private val oauth2Handler:  OAuth2Handler,
    private val fraudHeaders:   FraudPreventionHeaders,
    // The last two are parameters so that tests can change them
    private val baseUrl:         String = if (isSandbox) Config.HMRC_SANDBOX_URL
    else Config.HMRC_PRODUCTION_URL,
    private val requestDeadline: Duration = HTTP_REQUEST_DEADLINE,
) {
    private val httpClient = HttpClient.newBuilder()
        .connectTimeout(HTTP_CONNECT_TIMEOUT)
        .build()

    /**
     * Builds a request URI from [path] and [params], URL-encoding each
     * parameter name and value. Shared by all the request methods so there
     * is exactly one place that knows how to combine baseUrl + path + query.
     */
    private fun buildUri(path: String, params: Map<String, String>): URI {
        val query = if (params.isEmpty()) ""
        else "?" + params.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, StandardCharsets.UTF_8)}=${URLEncoder.encode(v, StandardCharsets.UTF_8)}"
        }
        return URI.create("$baseUrl$path$query")
    }

    /**
     * Builds the fraud prevention headers for [context] and adds them to
     * [builder]. At DEBUG log level, also logs them as ready-to-paste
     * curl -H flags, so they can be tried directly against HMRC's Test
     * Fraud Prevention Headers API:
     * https://developer.service.hmrc.gov.uk/guides/fraud-prevention/test-api/
     *
     * Enable via logback.xml, e.g.:
     *   <logger name="org.charlesatkinson.libremtd.network.HmrcApiClient" level="DEBUG"/>
     *
     * Note: that validate endpoint needs an application-restricted bearer
     * token (client_credentials grant), not the user-restricted token this
     * class uses for real API calls — get that token separately.
     */
    private fun applyFraudPreventionHeaders(builder: HttpRequest.Builder, context: ClientContext) {
        val headers = fraudHeaders.buildHeaders(context)

        logger.debug {
            val curlFlags = headers.entries.joinToString(" \\\n  ") { (name, value) ->
                "-H \"$name: $value\""
            }
            "Fraud prevention headers (paste into curl):\n$curlFlags"
        }

        headers.forEach { (name, value) -> builder.header(name, value) }
    }

    /**
     * Makes an authenticated GET request to the HMRC API.
     * Returns the response, or null on failure, including when no complete
     * reply arrives before the deadline.
     *
     * A GET changes nothing at HMRC, so it is not registered as pending
     * work: losing one costs nothing.
     *
     * [version] has no default: each API has its own version, and a default
     * would silently give a caller which forgot it the wrong one.
     */
    suspend fun get(
        path:    String,
        params:  Map<String, String> = emptyMap(),
        context: ClientContext,
        version: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ): HttpResponse<String>? = withContext(Dispatchers.IO) {
        val token = oauth2Handler.getValidToken(libreMtdUserId) ?: run {
            logger.error { "No valid token available for API call to $path" }
            return@withContext null
        }

        val uri = buildUri(path, params)

        val builder = HttpRequest.newBuilder()
            .uri(uri)
            .header("Authorization",  "Bearer $token")
            .header("Accept",         "application/vnd.hmrc.$version+json")
            .header("Content-Type",   "application/json")
            .GET()
        logger.info { "GET request to: $uri with version $version" }

        // Add fraud prevention headers
        applyFraudPreventionHeaders(builder, context)

        if (extraHeaders.isNotEmpty()) {
            logger.info { "Extra headers: $extraHeaders" }
        }
        extraHeaders.forEach { (name, value) ->
            builder.header(name, value)
        }

        try {
            val response = httpClient.sendWithDeadline(builder.build(), requestDeadline)
            logger.info { "GET $path → ${response.statusCode()}" }
            ResponseStatusNullOr504.record("GET", path, body = null, statusCode = response.statusCode())
            response
        } catch (e: Exception) {
            logger.error(e) { "GET $path failed" }
            if (!wasNeverSent(e)) {
                ResponseStatusNullOr504.record("GET", path, body = null, statusCode = null)
            }
            null
        }
    }

    /**
     * Makes an authenticated POST request to the HMRC API, and returns the
     * response, or null if there is none. Null does not say why: a caller
     * which must know whether HMRC could have received the request uses
     * [postForOutcome].
     *
     * [version] has no default, as for [get].
     */
    suspend fun post(
        path:    String,
        body:    String,
        // When params was added it was not used by any caller
        params:  Map<String, String> = emptyMap(),
        context: ClientContext,
        version: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ): HttpResponse<String>? =
        responseOf(postForOutcome(path, body, params, context, version, extraHeaders))

    /**
     * Makes an authenticated POST request to the HMRC API, and says how it
     * ended in a way which separates "HMRC cannot have this" from "HMRC may
     * have this": see [HmrcPostResult]. Never throws, except to propagate a
     * coroutine cancellation.
     */
    suspend fun postForOutcome(
        path:    String,
        body:    String,
        params:  Map<String, String> = emptyMap(),
        context: ClientContext,
        version: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ): HmrcPostResult =
        sendForOutcome("POST", path, body, params, context, version, extraHeaders, setOf(200, 201, 202, 204))

    /**
     * Makes an authenticated PUT request to the HMRC API, and returns the
     * response, or null if there is none. A caller which must know whether
     * HMRC could have received the request uses [putForOutcome].
     *
     * [version] has no default, as for [get].
     */
    suspend fun put(
        path:    String,
        body:    String,
        // When params was added it was not used by any caller
        params:  Map<String, String> = emptyMap(),
        context: ClientContext,
        version: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ): HttpResponse<String>? =
        responseOf(putForOutcome(path, body, params, context, version, extraHeaders))

    /** As [postForOutcome], for a PUT. */
    suspend fun putForOutcome(
        path:    String,
        body:    String,
        params:  Map<String, String> = emptyMap(),
        context: ClientContext,
        version: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ): HmrcPostResult =
        sendForOutcome("PUT", path, body, params, context, version, extraHeaders, setOf(204))

    private fun responseOf(outcome: HmrcPostResult): HttpResponse<String>? = when (outcome) {
        is HmrcPostResult.Responded -> outcome.response
        is HmrcPostResult.NotSent, is HmrcPostResult.Unknown -> null
    }

    /**
     * The POST and PUT exchange.
     *
     * While the HTTP exchange runs, an unnamed entry is held in
     * [PendingHmrcWork.shared]. This is a backstop: callers which submit
     * something to HMRC should also wrap the call and the local recording
     * which follows it in a named entry, but a caller which forgets is
     * still covered while the request is in flight. The cost is that the
     * trigger calls, which are also POSTs, count as pending too.
     */
    private suspend fun sendForOutcome(
        method:       String,
        path:         String,
        body:         String,
        params:       Map<String, String>,
        context:      ClientContext,
        version:      String,
        extraHeaders: Map<String, String>,
        successCodes: Set<Int>,
    ): HmrcPostResult = withContext(Dispatchers.IO) {
        // Everything which can fail before anything is sent. A failure here
        // means HMRC cannot have the request.
        val request: HttpRequest = try {
            val token = oauth2Handler.getValidToken(libreMtdUserId) ?: run {
                logger.error { "No valid token available for $method $path" }
                return@withContext HmrcPostResult.NotSent("No valid HMRC token is available.")
            }

            val uri = buildUri(path, params)

            val builder = HttpRequest.newBuilder()
                .uri(uri)
                .header("Authorization", "Bearer $token")
                .header("Accept",        "application/vnd.hmrc.$version+json")
                .header("Content-Type",  "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(body))
            logger.info { "$method request to: $uri with version $version" }

            applyFraudPreventionHeaders(builder, context)

            extraHeaders.forEach { (name, value) ->
                builder.header(name, value)
            }

            builder.build()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.error(e) { "$method $path could not be prepared, so nothing was sent" }
            return@withContext HmrcPostResult.NotSent("The request could not be prepared: ${e.message}", e)
        }

        try {
            // The next statements are uncommented when testing
            // if (path.endsWith("/final-declaration")) throw java.io.IOException("test")
            // if (path.contains("/cumulative/")) throw java.io.IOException("test")
            val response = PendingHmrcWork.shared.track(null) {
                httpClient.sendWithDeadline(request, requestDeadline)
            }
            logger.info { "$method $path → ${response.statusCode()}" }
            if (response.statusCode() !in successCodes) {
                logger.warn { "$method $path non-success body: ${response.body()}" }
            }
            ResponseStatusNullOr504.record(method, path, body = body, statusCode = response.statusCode())
            HmrcPostResult.Responded(response)
        } catch (e: Exception) {
            logger.error(e) { "$method $path failed" }
            if (wasNeverSent(e)) {
                HmrcPostResult.NotSent("Could not connect to HMRC.", e)
            } else {
                ResponseStatusNullOr504.record(method, path, body = body, statusCode = null)
                HmrcPostResult.Unknown(e)
            }
        }
    }

    companion object {
        /** True if [e] shows that no connection was made, so nothing was sent. */
        internal fun wasNeverSent(e: Throwable): Boolean =
            e is ConnectException || e is HttpConnectTimeoutException
    }
}
