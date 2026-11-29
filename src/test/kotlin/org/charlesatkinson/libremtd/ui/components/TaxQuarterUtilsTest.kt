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
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDate

/**
 * Pure functions only: no JavaFX toolkit and no database. These dates decide
 * the "to" date of every cumulative submission, so the boundaries matter.
 */
class TaxQuarterUtilsTest {

    private val year = "2026-27"

    private fun latest(today: String) = latestEndedQuarterDate(year, LocalDate.parse(today))

    // ── latestEndedQuarterDate ────────────────────────────────────────────

    @Test
    fun `before the first quarter has ended there is no ended quarter`() {
        assertNull(latest("2026-04-06"))
        assertNull(latest("2026-07-04"))
    }

    @Test
    fun `a quarter counts as ended on its last day`() {
        assertEquals("2026-07-05", latest("2026-07-05"))
        assertEquals("2026-10-05", latest("2026-10-05"))
        assertEquals("2027-01-05", latest("2027-01-05"))
        assertEquals("2027-04-05", latest("2027-04-05"))
    }

    @Test
    fun `the day before a quarter ends the previous quarter is still the latest`() {
        assertEquals("2026-07-05", latest("2026-10-04"))
        assertEquals("2026-10-05", latest("2027-01-04"))
        assertEquals("2027-01-05", latest("2027-04-04"))
    }

    @Test
    fun `the day after a quarter ends it is still the latest until the next one ends`() {
        assertEquals("2026-07-05", latest("2026-07-06"))
        assertEquals("2026-10-05", latest("2026-12-25"))
    }

    @Test
    fun `the third quarter ends in the following calendar year`() {
        assertEquals("2026-10-05", latest("2026-12-31"))
        assertEquals("2027-01-05", latest("2027-01-06"))
    }

    @Test
    fun `a tax year which is over gives its last quarter end`() {
        assertEquals("2027-04-05", latest("2030-01-01"))
    }

    @Test
    fun `a tax year which has not started gives no ended quarter`() {
        assertNull(latestEndedQuarterDate("2027-28", LocalDate.parse("2026-12-01")))
    }

    // ── taxYearStart and taxYearEnd ───────────────────────────────────────

    @Test
    fun `the tax year starts on 6 April and ends on 5 April the next year`() {
        assertEquals("2026-04-06", taxYearStart("2026-27"))
        assertEquals("2027-04-05", taxYearEnd("2026-27"))
    }
}
