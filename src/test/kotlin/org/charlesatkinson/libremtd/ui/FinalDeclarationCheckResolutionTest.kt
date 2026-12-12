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

import org.charlesatkinson.libremtd.database.FoundOnHmrcRecording
import org.charlesatkinson.libremtd.network.FinalDeclarationCheck
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Tests of what the Final Declaration section does with HMRC's answer
 * (resolveCheck) and of the wording of its notices and pop-ups. No JavaFX or
 * network is needed.
 */
class FinalDeclarationCheckResolutionTest {

    private val year = "2026-27"
    private val declared = FinalDeclarationCheck.Declared("2027-01-25")
    private val notDeclared = FinalDeclarationCheck.NotDeclared
    private val couldNotTell = FinalDeclarationCheck.CouldNotTell("no answer")

    private val allCombinations = CheckPurpose.entries.flatMap { purpose ->
        listOf(true, false).map { unconfirmed -> purpose to unconfirmed }
    }

    // ── resolveCheck ──────────────────────────────────────────────────────────

    @Test
    fun `a declaration found at HMRC is always recorded`() {
        for ((purpose, unconfirmed) in allCombinations) {
            assertEquals(
                CheckResolution.RecordDeclared,
                resolveCheck(purpose, unconfirmed, declared, year),
                "$purpose unconfirmed=$unconfirmed",
            )
        }
    }

    @Test
    fun `not declared clears the marker when the section is built or the user asks`() {
        for (purpose in listOf(CheckPurpose.OnBuild, CheckPurpose.Manual)) {
            for (unconfirmed in listOf(true, false)) {
                assertEquals(
                    CheckResolution.ClearMarker,
                    resolveCheck(purpose, unconfirmed, notDeclared, year),
                    "$purpose unconfirmed=$unconfirmed",
                )
            }
        }
    }

    @Test
    fun `not declared straight after an uncertain outcome waits instead of clearing`() {
        val resolution = resolveCheck(CheckPurpose.AfterUncertainOutcome, true, notDeclared, year)

        assertEquals(CheckResolution.StayUnconfirmed(notYetShownMessage(year)), resolution)
    }

    @Test
    fun `could not tell keeps an unconfirmed year unconfirmed, with HMRC's reason`() {
        for (purpose in CheckPurpose.entries) {
            assertEquals(
                CheckResolution.StayUnconfirmed("no answer"),
                resolveCheck(purpose, true, couldNotTell, year),
                "$purpose",
            )
        }
    }

    @Test
    fun `could not tell with no marker just carries on`() {
        for (purpose in CheckPurpose.entries) {
            assertEquals(CheckResolution.GoIdle, resolveCheck(purpose, false, couldNotTell, year), "$purpose")
        }
    }

    @Test
    fun `could not tell never clears a marker and never records a declaration`() {
        for ((purpose, unconfirmed) in allCombinations) {
            val resolution = resolveCheck(purpose, unconfirmed, couldNotTell, year)
            assertFalse(resolution is CheckResolution.ClearMarker, "$purpose unconfirmed=$unconfirmed")
            assertFalse(resolution is CheckResolution.RecordDeclared, "$purpose unconfirmed=$unconfirmed")
        }
    }

    // ── unconfirmedMessage ────────────────────────────────────────────────────

    @Test
    fun `the unconfirmed notice names the year, the rule and the button`() {
        val message = unconfirmedMessage(year, null)

        assertTrue(message.contains(year), message)
        assertTrue(message.contains("LibreMTD will not send another"), message)
        assertTrue(message.contains("Click Check with HMRC to ask HMRC again."), message)
    }

    @Test
    fun `the unconfirmed notice includes the detail, trimmed`() {
        val message = unconfirmedMessage(year, "  HMRC returned HTTP 503.  ")

        assertTrue(message.contains("\n\nHMRC returned HTTP 503.\n\n"), message)
    }

    @Test
    fun `a missing or blank detail leaves no gap in the notice`() {
        assertFalse(unconfirmedMessage(year, null).contains("\n\n\n"))
        assertFalse(unconfirmedMessage(year, "   ").contains("\n\n\n"))
        assertEquals(unconfirmedMessage(year, null), unconfirmedMessage(year, ""))
    }

    // ── declaredFoundMessage ──────────────────────────────────────────────────

    @Test
    fun `nothing is said when the declaration was already recorded`() {
        assertNull(declaredFoundMessage(year, FoundOnHmrcRecording.AlreadyRecorded, "2027-01-25"))
    }

    @Test
    fun `a confirmed marker says LibreMTD had sent it, and that the year is locked`() {
        val message = declaredFoundMessage(year, FoundOnHmrcRecording.ConfirmedPending, "2027-01-25")

        assertNotNull(message)
        assertTrue(message!!.contains("HMRC has received the final declaration for $year (received on 2027-01-25)."), message)
        assertTrue(message.contains("LibreMTD had sent it"), message)
        assertTrue(message.contains("$year is locked"), message)
    }

    @Test
    fun `a declaration LibreMTD never knew about says so, and that the year is locked`() {
        val message = declaredFoundMessage(year, FoundOnHmrcRecording.RecordedNew, "2027-01-25")

        assertNotNull(message)
        assertTrue(message!!.contains("HMRC shows a final declaration for $year (received on 2027-01-25)"), message)
        assertTrue(message.contains("has no record of making"), message)
        assertTrue(message.contains("$year is locked"), message)
    }

    @Test
    fun `the received date is left out when HMRC gave none`() {
        for (recording in listOf(FoundOnHmrcRecording.ConfirmedPending, FoundOnHmrcRecording.RecordedNew)) {
            assertFalse(declaredFoundMessage(year, recording, null)!!.contains("received on"), "$recording")
            assertFalse(declaredFoundMessage(year, recording, "  ")!!.contains("received on"), "$recording")
        }
    }

    // ── The other wording ─────────────────────────────────────────────────────

    @Test
    fun `the cleared marker message says nothing was declared and that it can be made again`() {
        val message = markerClearedMessage(year)

        assertTrue(message.contains("HMRC has no final declaration for $year"), message)
        assertTrue(message.contains("did not go through"), message)
        assertTrue(message.contains("Nothing has been declared."), message)
        assertTrue(message.contains("make the final declaration again"), message)
    }

    @Test
    fun `the not yet shown message says to wait and then check`() {
        val message = notYetShownMessage(year)

        assertTrue(message.contains(year), message)
        assertTrue(message.contains("may still be processing"), message)
        assertTrue(message.contains("Check with HMRC"), message)
    }
}
