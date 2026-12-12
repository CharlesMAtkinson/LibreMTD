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
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** Tests of the choice of years for the sweep, and of its pop-up. No JavaFX or network is needed. */
class FinalDeclarationSweepTest {

    // ── taxYearsToSweep ───────────────────────────────────────────────────────

    @Test
    fun `a year which has not started is left out`() {
        assertEquals(emptyList<String>(), taxYearsToSweep(listOf("2026-27"), LocalDate.of(2026, 4, 5)))
    }

    @Test
    fun `a year is included from the day it starts`() {
        assertEquals(listOf("2026-27"), taxYearsToSweep(listOf("2026-27"), LocalDate.of(2026, 4, 6)))
    }

    @Test
    fun `a year which has started but not ended is included`() {
        assertEquals(listOf("2026-27"), taxYearsToSweep(listOf("2026-27"), LocalDate.of(2026, 12, 9)))
    }

    @Test
    fun `years are sorted oldest first, and each appears once`() {
        val years = taxYearsToSweep(
            listOf("2027-28", "2026-27", "2026-27", "2028-29"),
            LocalDate.of(2027, 6, 1),
        )
        assertEquals(listOf("2026-27", "2027-28"), years)
    }

    @Test
    fun `strings which are not tax years are ignored`() {
        val years = taxYearsToSweep(
            listOf("garbage", "2026-27", "2026/27", "26-27", ""),
            LocalDate.of(2026, 12, 9),
        )
        assertEquals(listOf("2026-27"), years)
    }

    @Test
    fun `no years gives none`() {
        assertEquals(emptyList<String>(), taxYearsToSweep(emptyList(), LocalDate.of(2026, 12, 9)))
    }

    // ── sweepFoundMessage ─────────────────────────────────────────────────────

    private fun finding(year: String, recording: FoundOnHmrcRecording, received: String? = "2027-01-25") =
        SweepFinding(year, recording, received)

    @Test
    fun `no findings gives no pop-up`() {
        assertNull(sweepFoundMessage(emptyList()))
    }

    @Test
    fun `findings which were already recorded give no pop-up`() {
        assertNull(sweepFoundMessage(listOf(finding("2026-27", FoundOnHmrcRecording.AlreadyRecorded))))
    }

    @Test
    fun `one finding uses the wording of the section, with no lead-in`() {
        val one = finding("2026-27", FoundOnHmrcRecording.ConfirmedPending)

        assertEquals(
            declaredFoundMessage("2026-27", FoundOnHmrcRecording.ConfirmedPending, "2027-01-25"),
            sweepFoundMessage(listOf(one)),
        )
    }

    @Test
    fun `a finding which was already recorded does not count among several`() {
        val message = sweepFoundMessage(
            listOf(
                finding("2026-27", FoundOnHmrcRecording.AlreadyRecorded),
                finding("2027-28", FoundOnHmrcRecording.RecordedNew),
            )
        )

        assertEquals(declaredFoundMessage("2027-28", FoundOnHmrcRecording.RecordedNew, "2027-01-25"), message)
    }

    @Test
    fun `several findings are introduced with a count and each is given`() {
        val message = sweepFoundMessage(
            listOf(
                finding("2026-27", FoundOnHmrcRecording.ConfirmedPending),
                finding("2027-28", FoundOnHmrcRecording.RecordedNew),
            )
        )

        assertNotNull(message)
        assertTrue(
            message!!.startsWith(
                "LibreMTD asked HMRC about your final declarations and found 2 which it has now recorded."
            ),
            message,
        )
        assertTrue(message.contains("2026-27"), message)
        assertTrue(message.contains("2027-28"), message)
        assertTrue(message.contains("had sent it"), message)
        assertTrue(message.contains("has no record of making"), message)
        assertFalse(message.contains("found 1 "), message)
    }
}
