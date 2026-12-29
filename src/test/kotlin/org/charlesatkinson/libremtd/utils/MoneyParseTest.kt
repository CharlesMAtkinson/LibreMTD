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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class MoneyParseTest {

    private fun assertParses(expected: String, text: String) {
        val actual = parseMoney(text)
        assertTrue(actual != null && actual.compareTo(BigDecimal(expected)) == 0, "\"$text\" gave $actual")
    }

    @Test
    fun `plain and correctly grouped amounts are read`() {
        assertParses("1250.50", "1250.50")
        assertParses("1250.50", "1,250.50")
        assertParses("1234567", "1,234,567")
        assertParses("1250.50", " £1,250.50 ")
        assertParses("0.50", ".50")
        assertParses("12", "12.")
    }

    @Test
    fun `a sign may be before or after the pound sign, but only once`() {
        assertParses("-50", "-50")
        assertParses("-50", "-£50")
        assertParses("-50", "£-50")
        assertNull(parseMoney("-£-50"))
    }

    @Test
    fun `misplaced commas are rejected`() {
        for (text in listOf("12,50", "1,23,456", "1250,000", "0,500", ",500", "1,250,", "1.250,50")) {
            assertNull(parseMoney(text), text)
        }
    }

    @Test
    fun `text which is not an ordinary number is rejected`() {
        for (text in listOf("", "£", ".", "abc", "NaN", "Infinity", "1e3", "1 000", "12d", "100000000000000")) {
            assertNull(parseMoney(text), text)
        }
    }

    @Test
    fun `a fraction of a penny is found, but trailing zeros are not one`() {
        assertTrue(hasFractionOfPenny(parseMoney("10.123")))
        assertFalse(hasFractionOfPenny(parseMoney("10.1200")))
        assertFalse(hasFractionOfPenny(null))
    }
}
