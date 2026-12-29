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

package org.charlesatkinson.libremtd.ui.components

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ObligationOrderTest {

    private fun obligation(start: String, end: String) = Obligation(
        displayLabel = "$start to $end",
        taxYear      = "2026-27",
        start        = start,
        end          = end,
        due          = "2026-08-07",
        status       = ObligationStatus.Open,
    )

    @Test
    fun `quarters sort by date, with January last`() {
        val april   = obligation("2026-04-06", "2026-07-05")
        val july    = obligation("2026-07-06", "2026-10-05")
        val october = obligation("2026-10-06", "2027-01-05")
        val january = obligation("2027-01-06", "2027-04-05")

        assertEquals(
            listOf(april, july, october, january),
            listOf(january, july, april, october).sortedWith(obligationOrder),
        )
    }

    @Test
    fun `cumulative periods with the same start sort by end date`() {
        val first  = obligation("2026-04-06", "2026-07-05")
        val second = obligation("2026-04-06", "2026-10-05")

        assertEquals(listOf(first, second), listOf(second, first).sortedWith(obligationOrder))
    }
}
