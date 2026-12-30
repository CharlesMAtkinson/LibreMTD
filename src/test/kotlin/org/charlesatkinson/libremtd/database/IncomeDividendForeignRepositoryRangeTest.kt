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

package org.charlesatkinson.libremtd.database

import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

/**
 * The range check runs before any database access, so these tests need no
 * database.
 */
class IncomeDividendForeignRepositoryRangeTest {

    private fun record(
        amountBeforeTax: Double? = null,
        taxTakenOff: Double? = null,
        specialWithholdingTax: Double? = null,
        taxableAmount: Double = 100.0,
    ) {
        IncomeDividendForeignRepository.record(
            userId                 = 1,
            taxYear                = "2026-27",
            category               = "ForeignDividend",
            countryCode            = "FRA",
            amountBeforeTax        = amountBeforeTax,
            taxTakenOff            = taxTakenOff,
            specialWithholdingTax  = specialWithholdingTax,
            foreignTaxCreditRelief = false,
            taxableAmount          = taxableAmount,
            transactionDate        = "2026-05-01",
        )
    }

    @Test
    fun `record rejects a negative value in each amount`() {
        assertThrows(IllegalArgumentException::class.java) { record(amountBeforeTax = -0.01) }
        assertThrows(IllegalArgumentException::class.java) { record(taxTakenOff = -0.01) }
        assertThrows(IllegalArgumentException::class.java) { record(specialWithholdingTax = -0.01) }
        assertThrows(IllegalArgumentException::class.java) { record(taxableAmount = -0.01) }
    }

    @Test
    fun `record rejects an amount above the maximum`() {
        assertThrows(IllegalArgumentException::class.java) { record(taxableAmount = 100_000_000_000.0) }
    }

    @Test
    fun `edit rejects a negative amount`() {
        assertThrows(IllegalArgumentException::class.java) {
            IncomeDividendForeignRepository.edit(
                existingId             = 1,
                userId                 = 1,
                taxYear                = "2026-27",
                category               = "ForeignDividend",
                countryCode            = "FRA",
                amountBeforeTax        = null,
                taxTakenOff            = -1.0,
                specialWithholdingTax  = null,
                foreignTaxCreditRelief = false,
                taxableAmount          = 100.0,
                transactionDate        = "2026-05-01",
            )
        }
    }
}
