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

import org.charlesatkinson.libremtd.ui.components.ObligationStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.Locale

/**
 * Pure tests for [buildObligation]: no HTTP involved.
 */
class ObligationsClientTest {

    private fun detail(
        periodStartDate: String,
        periodEndDate:   String,
        status:          String = "Open",
    ) = ObligationDetail(
        status          = status,
        periodStartDate = periodStartDate,
        periodEndDate   = periodEndDate,
        dueDate         = "2026-08-07",
    )

    private fun label(start: String, end: String) = buildObligation(detail(start, end)).displayLabel

    @Test
    fun `taxYear comes from the obligation's own dates`() {
        assertEquals("2018-19", buildObligation(detail("2018-04-06", "2018-07-05")).taxYear)
    }

    @Test
    fun `a calendar period starting on 1 April belongs to the new tax year`() {
        assertEquals("2026-27: 1 Apr to 30 Jun", label("2026-04-01", "2026-06-30"))
    }

    @Test
    fun `the last quarter belongs to the tax year which began the previous April`() {
        assertEquals("2026-27: 6 Jan to 5 Apr", label("2027-01-06", "2027-04-05"))
        assertEquals("2026-27: 1 Jan to 31 Mar", label("2027-01-01", "2027-03-31"))
    }

    @Test
    fun `a period spanning two calendar years has one tax year`() {
        assertEquals("2026-27: 6 Oct to 5 Jan", label("2026-10-06", "2027-01-05"))
    }

    @Test
    fun `month names are British English whatever the default locale`() {
        val previous = Locale.getDefault(Locale.Category.FORMAT)
        try {
            Locale.setDefault(Locale.Category.FORMAT, Locale.FRANCE)

            assertEquals("2026-27: 1 Jul to 30 Sept", label("2026-07-01", "2026-09-30"))
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, previous)
        }
    }

    @Test
    fun `status is mapped case-insensitively`() {
        assertEquals(
            ObligationStatus.Fulfilled,
            buildObligation(detail("2026-04-06", "2026-07-05", status = "Fulfilled")).status,
        )
        assertEquals(
            ObligationStatus.Open,
            buildObligation(detail("2026-04-06", "2026-07-05", status = "open")).status,
        )
    }

    @Test
    fun `unparseable dates are shown as sent, with a blank tax year`() {
        val obligation = buildObligation(detail("not-a-date", "also-not-a-date"))

        assertEquals("", obligation.taxYear)
        assertEquals("not-a-date to also-not-a-date", obligation.displayLabel)
    }
}
