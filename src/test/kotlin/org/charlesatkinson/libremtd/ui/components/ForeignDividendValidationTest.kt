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

class ForeignDividendValidationTest {

    private val valid = ForeignDividendInput(
        date                  = "2026-05-01",
        hasCategory           = true,
        countryCode           = "FRA",
        amountBeforeTax       = "",
        taxTakenOff           = "",
        specialWithholdingTax = "",
        taxableAmount         = "100.00",
    )

    private fun errorsFor(input: ForeignDividendInput) = validateForeignDividend(input)

    @Test
    fun `blank optional amounts are valid`() {
        assertEquals(emptyList<String>(), errorsFor(valid))
    }

    @Test
    fun `zero and the maximum are valid optional amounts`() {
        for (text in listOf("0", "0.00", "99999999999.99")) {
            val input = valid.copy(amountBeforeTax = text, taxTakenOff = text, specialWithholdingTax = text)

            assertEquals(emptyList<String>(), errorsFor(input), text)
        }
    }

    @Test
    fun `negative optional amounts are each reported, in form order`() {
        val input = valid.copy(amountBeforeTax = "-1", taxTakenOff = "-0.01", specialWithholdingTax = "-5.00")

        assertEquals(
            listOf(
                "Amount before tax must not be negative.",
                "Tax taken off must not be negative.",
                "Special withholding tax must not be negative.",
            ),
            errorsFor(input),
        )
    }

    @Test
    fun `taxable amount must be greater than zero`() {
        for (text in listOf("0", "-1.00")) {
            assertEquals(
                listOf("Taxable amount must be greater than zero."),
                errorsFor(valid.copy(taxableAmount = text)),
            )
        }
    }

    @Test
    fun `an amount above the maximum is rejected`() {
        assertEquals(
            listOf("Taxable amount must not be more than 99999999999.99."),
            errorsFor(valid.copy(taxableAmount = "100000000000")),
        )
    }

    @Test
    fun `three decimal places are rejected`() {
        assertEquals(
            listOf("Tax taken off must have no more than two decimal places."),
            errorsFor(valid.copy(taxTakenOff = "1.234")),
        )
    }

    @Test
    fun `text which is not a number is rejected`() {
        assertEquals(
            listOf("Special withholding tax must be a number."),
            errorsFor(valid.copy(specialWithholdingTax = "abc")),
        )
    }
}
