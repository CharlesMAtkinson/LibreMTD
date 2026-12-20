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

package org.charlesatkinson.libremtd.ui

import javafx.scene.control.Button
import javafx.scene.control.Label
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import mu.KotlinLogging
import org.charlesatkinson.libremtd.database.SubmissionRepository
import org.charlesatkinson.libremtd.network.HmrcPostResult
import org.charlesatkinson.libremtd.network.cumulativeRefusalMessage
import org.charlesatkinson.libremtd.ui.components.*
import org.charlesatkinson.libremtd.utils.PendingHmrcWork

private val logger = KotlinLogging.logger {}

// ── What HMRC's reply means ───────────────────────────────────────────────────

internal sealed class CumulativeReply {
    object Accepted : CumulativeReply()

    /** HMRC cannot have the submission. [statusCode] is 0 if it was never sent. */
    data class Refused(val statusCode: Int, val message: String) : CumulativeReply()

    /** HMRC may or may not have it. [statusCode] is 0 if there was no reply. */
    data class Unknown(val statusCode: Int, val message: String) : CumulativeReply()
}

/**
 * 204 is acceptance and a 4xx is a definite refusal. Anything else, including
 * any 5xx, does not say how far HMRC got.
 */
internal fun cumulativeReplyFor(result: HmrcPostResult): CumulativeReply = when (result) {
    is HmrcPostResult.NotSent ->
        CumulativeReply.Refused(0, "LibreMTD could not send the submission, so nothing has reached HMRC: ${result.reason}")

    is HmrcPostResult.Unknown ->
        CumulativeReply.Unknown(0, "LibreMTD received no reply from HMRC (${result.cause.message}).")

    is HmrcPostResult.Responded -> {
        val status = result.response.statusCode()
        val body   = result.response.body()
        when (status) {
            204         -> CumulativeReply.Accepted
            in 400..499 -> CumulativeReply.Refused(status, cumulativeRefusalMessage(status, body))
            else        -> CumulativeReply.Unknown(status, "Unexpected response from HMRC (HTTP $status): $body")
        }
    }
}

// ── Record, send, record ──────────────────────────────────────────────────────

/** What a cumulative submission came to, including what happened to its record. */
internal sealed class CumulativeOutcome {
    /** The marker could not be written, so the submission was NOT sent. */
    data class NotMarked(val error: String) : CumulativeOutcome()
    object Accepted : CumulativeOutcome()
    /** HMRC accepted it but the record still says pending. */
    data class AcceptedNotRecorded(val error: String) : CumulativeOutcome()
    data class Refused(val statusCode: Int, val message: String) : CumulativeOutcome()
    data class Unknown(val statusCode: Int, val message: String) : CumulativeOutcome()
}

/**
 * Sends a cumulative submission and keeps the record of it:
 *
 *  1. Write a pending row holding [requestBody]. If that fails, send nothing.
 *  2. Send.
 *  3. Accepted: mark the row accepted. Refused: delete it. Unknown: leave it.
 *
 * The whole sequence is registered in [work] and is NonCancellable, so that
 * the record is still completed if the application is shutting down.
 *
 * [writeMarker], [confirmMarker] and [deleteMarker] are parameters so that
 * tests can make them fail.
 */
internal suspend fun recordAndSendCumulative(
    userId:         Int,
    taxYear:        String,
    submissionType: String,
    requestBody:    String,
    workLabel:      String,
    send:           suspend () -> HmrcPostResult,
    writeMarker:    () -> Int = {
        SubmissionRepository.recordPendingCumulative(userId, taxYear, submissionType, requestBody)
    },
    confirmMarker:  (Int) -> Unit = { SubmissionRepository.confirmPendingCumulative(it) },
    deleteMarker:   (Int) -> Unit = { SubmissionRepository.deletePendingCumulative(it) },
    work:           PendingHmrcWork = PendingHmrcWork.shared,
): CumulativeOutcome =
    work.track(workLabel) {
        withContext<CumulativeOutcome>(NonCancellable) {
            val markerId = try {
                withContext(Dispatchers.IO) { writeMarker() }
            } catch (e: Exception) {
                logger.error(e) { "Could not write the pending marker for $submissionType $taxYear, so nothing was sent" }
                return@withContext CumulativeOutcome.NotMarked(e.message ?: e.toString())
            }

            // The next statement is uncommented when testing LibreMTD being killed during a submission
            // kotlinx.coroutines.delay(30_000)

            val reply = try {
                cumulativeReplyFor(send())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.error(e) { "Sending $submissionType $taxYear failed unexpectedly" }
                CumulativeReply.Unknown(0, "Sending failed unexpectedly (${e.message}).")
            }

            when (reply) {
                is CumulativeReply.Accepted ->
                    try {
                        withContext(Dispatchers.IO) { confirmMarker(markerId) }
                        CumulativeOutcome.Accepted
                    } catch (e: Exception) {
                        logger.error(e) { "HMRC accepted $submissionType $taxYear but recording that failed" }
                        CumulativeOutcome.AcceptedNotRecorded(e.message ?: e.toString())
                    }

                is CumulativeReply.Refused -> {
                    try {
                        withContext(Dispatchers.IO) { deleteMarker(markerId) }
                    } catch (e: Exception) {
                        logger.error(e) { "Submission refused, but its pending marker could not be deleted" }
                    }
                    CumulativeOutcome.Refused(reply.statusCode, reply.message)
                }

                is CumulativeReply.Unknown ->
                    CumulativeOutcome.Unknown(reply.statusCode, reply.message)
            }
        }
    }

// ── Telling the user ──────────────────────────────────────────────────────────

/**
 * Shows [outcome] on the section and, if something went wrong, in a pop-up.
 * [what] is "UK property" or "foreign property". Call on the JavaFX thread.
 */
internal fun showCumulativeOutcome(
    outcome:        CumulativeOutcome,
    what:           String,
    taxYear:        String,
    submitBtn:      Button,
    statusLabel:    Label,
    onStatusChange: (String) -> Unit,
) {
    val replaces = "Submitting again is safe, because a new submission replaces the earlier one."

    fun show(text: String, style: String, status: String) {
        statusLabel.text = text
        statusLabel.setStatusStyle(style)
        onStatusChange(status)
    }

    submitBtn.isDisable = false
    when (outcome) {
        is CumulativeOutcome.NotMarked -> {
            show("Not sent", "status-error", "The $what submission was not sent")
            Dialogs.showError(
                "LibreMTD could not record that it was about to send the $what submission for " +
                        "$taxYear, so it did not send it. Nothing has reached HMRC: ${outcome.error}\n\n" +
                        "The details are in the log.",
                title = "Submission not sent",
            )
        }
        is CumulativeOutcome.Accepted ->
            show("Submission accepted by HMRC ✓", "status-success", "Submission accepted by HMRC ✓")
        is CumulativeOutcome.AcceptedNotRecorded -> {
            show(
                "Accepted by HMRC, but not recorded locally",
                "status-warning",
                "The $what submission was accepted by HMRC, but not recorded locally",
            )
            Dialogs.showError(
                notRecordedMessage("the $what submission for $taxYear", outcome.error) +
                        "\n\nYour submission is safe with HMRC. $replaces",
                title = "Submission not recorded",
            )
        }
        is CumulativeOutcome.Refused -> {
            val suffix = if (outcome.statusCode == 0) "" else " – HTTP ${outcome.statusCode}"
            show("Failed$suffix", "status-error", "The $what submission failed$suffix")
            Dialogs.showError(outcome.message, title = "Submission Failed$suffix")
        }
        is CumulativeOutcome.Unknown -> {
            show("Outcome unknown", "status-warning", "The $what submission outcome is unknown")
            Dialogs.showError(
                "${outcome.message}\n\nHMRC may or may not have received the submission. $replaces",
                title = "Submission outcome unknown",
            )
        }
    }
}
