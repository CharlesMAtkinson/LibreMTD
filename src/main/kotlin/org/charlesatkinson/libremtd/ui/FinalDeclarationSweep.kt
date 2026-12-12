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

import javafx.application.Platform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mu.KotlinLogging
import org.charlesatkinson.libremtd.database.*
import org.charlesatkinson.libremtd.network.*
import org.charlesatkinson.libremtd.ui.components.*
import org.charlesatkinson.libremtd.utils.Config
import org.charlesatkinson.libremtd.utils.PendingHmrcWork
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean

private val logger = KotlinLogging.logger {}

// ── Which years to ask about, and what to say ─────────────────────────────────
//
// Top-level and free of JavaFX and the network so that they can be unit tested.

private val TAX_YEAR_PATTERN = Regex("^(\\d{4})-\\d{2}$")

/** The first day of [taxYear] ("2026-27" is 6 April 2026), or null if it is not in that format. */
private fun startDateOf(taxYear: String): LocalDate? {
    val match = TAX_YEAR_PATTERN.matchEntire(taxYear) ?: return null
    return LocalDate.of(match.groupValues[1].toInt(), 4, 6)
}

/**
 * The tax years of [available] which have started by [today], oldest first.
 * Years which have not started cannot have a final declaration, and a string
 * which is not a tax year is ignored.
 *
 * Years which have started but not ended are included, although HMRC may not
 * yet accept a final declaration for them. Asking is cheap and harmless (HMRC
 * simply has nothing), and not relying on the rule for when a declaration
 * becomes possible keeps this working however that rule is applied.
 */
internal fun taxYearsToSweep(available: List<String>, today: LocalDate): List<String> =
    available
        .filter { year -> startDateOf(year)?.let { !it.isAfter(today) } == true }
        .distinct()
        .sorted()

/** One final declaration which the sweep found at HMRC and recorded. */
internal data class SweepFinding(
    val taxYear:      String,
    val recording:    FoundOnHmrcRecording,
    val receivedDate: String?,
)

/**
 * The one pop-up which tells the user what the sweep found, or null if there
 * is nothing to say. Each finding is worded as [declaredFoundMessage] words
 * it; with more than one, a sentence in front says how many.
 */
internal fun sweepFoundMessage(findings: List<SweepFinding>): String? {
    val messages = findings.mapNotNull { declaredFoundMessage(it.taxYear, it.recording, it.receivedDate) }
    return when (messages.size) {
        0    -> null
        1    -> messages.single()
        else -> "LibreMTD asked HMRC about your final declarations and found ${messages.size} which it " +
                "has now recorded.\n\n" + messages.joinToString("\n\n")
    }
}

// ── The sweep ─────────────────────────────────────────────────────────────────

/**
 * Asks HMRC, one tax year at a time, whether it has a final declaration which
 * LibreMTD has no record of, and records any it finds, which locks those
 * years. It is what finds a declaration made outside LibreMTD (for example on
 * HMRC's own service) for a year the user has not opened on the Submissions
 * pane yet, and one which HMRC went on to process after LibreMTD gave up
 * waiting.
 *
 * The sweep only ever adds knowledge of declarations. It never clears a
 * pending marker and never changes a year which is already recorded as
 * declared: deciding that a declaration did not go through is left to the
 * Final Declaration section, where the user can see it.
 *
 * Years are looked at one at a time. A year whose declaration is unconfirmed
 * while HMRC work is in progress is skipped, because the declaration may be
 * in flight at this moment and its own record is about to be made.
 *
 * Only one sweep runs at a time: [start] while one is running does nothing.
 * Every failure (not connected, no answer from HMRC, anything else) simply
 * means nothing was found.
 *
 * @param shouldContinue Asked before each year and before reporting. False
 *                       once the user has logged out, so that a sweep which
 *                       is still running never reports to the next user.
 * @param onFound        Called on the JavaFX thread, once, with everything
 *                       found, if anything was.
 */
internal class FinalDeclarationSweep(
    private val scope:              CoroutineScope,
    private val userId:             Int,
    private val settingsRepository: SettingsRepository,
    private val getApiClient:       suspend () -> HmrcApiClient?,
    private val getContext:         () -> ClientContext,
    private val shouldContinue:     () -> Boolean,
    private val onFound:            (List<SweepFinding>) -> Unit,
    private val work:               PendingHmrcWork = PendingHmrcWork.shared,
    private val today:              () -> LocalDate = { LocalDate.now() },
) {
    private val running = AtomicBoolean(false)

    /** Starts a sweep in the background, unless one is already running. */
    fun start() {
        if (!running.compareAndSet(false, true)) {
            logger.info { "Final declaration sweep requested while one is running – ignored" }
            return
        }
        scope.launch {
            try {
                sweep()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.error(e) { "Final declaration sweep failed" }
            } finally {
                running.set(false)
            }
        }
    }

    private suspend fun sweep() {
        // The next statement is uncommented when testing sweep features that pass quickly
        // kotlinx.coroutines.delay(15_000)
        val years = taxYearsToSweep(withContext(Dispatchers.IO) { availableTaxYears() }, today())
        if (years.isEmpty()) {
            logger.info { "Final declaration sweep: no tax year to check" }
            return
        }

        val connection = requireConnected(userId, settingsRepository, getApiClient) { message ->
            logger.info { "Final declaration sweep skipped: $message" }
        } ?: return
        val (settings, client) = connection

        val scenario = if (Config.hmrcSandbox) Config.sandboxFinalDeclObligationsScenario else null
        val checker  = FinalDeclarationObligationsClient(client)

        logger.info { "Final declaration sweep: checking $years" }

        val findings = mutableListOf<SweepFinding>()
        for (year in years) {
            if (!shouldContinue()) {
                logger.info { "Final declaration sweep stopped: the user has logged out" }
                return
            }

            val finding = try {
                sweepYear(year, settings.nino, checker, scenario)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.error(e) { "Final declaration sweep: checking $year failed" }
                null
            }
            if (finding != null) findings += finding
        }

        if (findings.isNotEmpty() && shouldContinue()) {
            logger.info { "Final declaration sweep found: ${findings.map { it.taxYear to it.recording }}" }
            Platform.runLater { onFound(findings) }
        }
    }

    /** Asks about one year, and records what HMRC says if it has the declaration. */
    private suspend fun sweepYear(
        year:     String,
        nino:     String,
        checker:  FinalDeclarationObligationsClient,
        scenario: String?,
    ): SweepFinding? {
        val state = withContext(Dispatchers.IO) { SubmissionRepository.finalDeclarationState(userId, year) }

        if (state == FinalDeclarationState.Declared) return null

        if (state == FinalDeclarationState.Unconfirmed && !work.isIdle) {
            logger.info { "Final declaration sweep: $year skipped, a declaration may be in flight" }
            return null
        }

        val check = checker.check(

            nino         = nino,
            taxYear      = year,
            context      = getContext(),
            testScenario = scenario,
        )
        // The above block replaced with the following statement when testing a declaration done outside LibreMTD
        // val check: FinalDeclarationCheck = FinalDeclarationCheck.Declared("2026-12-09")
        if (check !is FinalDeclarationCheck.Declared) return null

        val recording = withContext(Dispatchers.IO) {
            SubmissionRepository.recordDeclarationFoundOnHmrc(userId, year)
        }
        if (recording == FoundOnHmrcRecording.AlreadyRecorded) return null

        return SweepFinding(year, recording, check.receivedDate)
    }
}
