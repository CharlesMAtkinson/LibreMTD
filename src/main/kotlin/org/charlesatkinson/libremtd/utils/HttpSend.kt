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

package org.charlesatkinson.libremtd.utils

import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.time.Duration
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** How long to wait for a connection to be made. */
val HTTP_CONNECT_TIMEOUT: Duration = Duration.ofSeconds(30)

/**
 * How long to wait for a whole exchange. Longer than [HTTP_CONNECT_TIMEOUT],
 * so that a failure to connect is seen as one.
 */
val HTTP_REQUEST_DEADLINE: Duration = Duration.ofSeconds(60)

/**
 * Sends [request] and waits no longer than [deadline] for the whole reply,
 * body included. Blocks the calling thread.
 *
 * HttpRequest.Builder.timeout is not used because, before JDK 26, it stops
 * applying once the response headers arrive.
 *
 * Throws HttpTimeoutException if the deadline passes, otherwise whatever
 * ended the exchange.
 */
fun HttpClient.sendWithDeadline(request: HttpRequest, deadline: Duration): HttpResponse<String> {
    val future = sendAsync(request, HttpResponse.BodyHandlers.ofString())
    try {
        return future.get(deadline.toMillis(), TimeUnit.MILLISECONDS)
    } catch (e: TimeoutException) {
        future.cancel(true)
        throw HttpTimeoutException("No complete reply within ${deadline.toMillis()} ms")
    } catch (e: InterruptedException) {
        future.cancel(true)
        throw e
    } catch (e: ExecutionException) {
        var cause = e.cause
        while (cause is CompletionException && cause.cause != null) cause = cause.cause
        throw cause ?: e
    }
}
