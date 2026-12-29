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
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.util.Locale

class MoneyFormatTest {

    @Test
    fun `money has pence and thousands separators`() {
        assertEquals("5,000.99", formatMoney(BigDecimal("5000.99")))
        assertEquals("12,500.00", formatMoney(BigDecimal("12500")))
        assertEquals("0.00", formatMoney(BigDecimal.ZERO))
        assertEquals("1,234,567.80", formatMoney(BigDecimal("1234567.8")))
    }

    @Test
    fun `a negative sum has a leading minus sign`() {
        assertEquals("-1,234.50", formatMoney(BigDecimal("-1234.5")))
        assertEquals("-1,234.50", formatMoney(-1234.5))
    }

    @Test
    fun `halves of a penny are rounded away from zero`() {
        assertEquals("1.01", formatMoney(1.005))
        assertEquals("-1.01", formatMoney(-1.005))
    }

    @Test
    fun `a value which rounds to zero has no minus sign`() {
        assertEquals("0.00", formatMoney(-0.001))
        assertEquals("0.00", formatMoney(-0.0))
        assertEquals("0.00", formatMoneyForInput(-0.001))
    }

    @Test
    fun `a sum of doubles is rounded to pence`() {
        assertEquals("0.30", formatMoney(0.1 + 0.2))
    }

    @Test
    fun `an amount for an input field has no thousands separators`() {
        assertEquals("1234567.80", formatMoneyForInput(1234567.8))
        assertEquals("-1250.00", formatMoneyForInput(-1250.0))
        assertEquals("10000000.00", formatMoneyForInput(1.0E7))
    }

    @Test
    fun `a value which is not finite is shown and does not throw`() {
        assertEquals("Infinity", formatMoney(Double.POSITIVE_INFINITY))
        assertEquals("NaN", formatMoneyForInput(Double.NaN))
    }

    @Test
    fun `the default locale makes no difference`() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("1,234.50", formatMoney(1234.5))
            assertEquals("1234.50", formatMoneyForInput(1234.5))
        } finally {
            Locale.setDefault(original)
        }
    }
}
