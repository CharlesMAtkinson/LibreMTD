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

import org.charlesatkinson.libremtd.database.MAX_FOREIGN_DIVIDEND_AMOUNT
import org.charlesatkinson.libremtd.utils.hasFractionOfPenny
import org.charlesatkinson.libremtd.utils.parseMoney
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** The foreign dividend form's contents, as trimmed text. */
internal data class ForeignDividendInput(
    val date: String,
    val hasCategory: Boolean,
    val countryCode: String,
    val amountBeforeTax: String,
    val taxTakenOff: String,
    val specialWithholdingTax: String,
    val taxableAmount: String,
)

/**
 * Returns the error messages for [input], in the same order as the form and
 * table. An empty list means the input is valid. There is at most one
 * message for each field.
 */
internal fun validateForeignDividend(input: ForeignDividendInput): List<String> {
    val errors = mutableListOf<String>()

    if (input.date.isBlank())          errors += "Please enter a transaction date."
    else if (!isIsoDate(input.date))   errors += "Date must be in format YYYY-MM-DD."
    if (!input.hasCategory)            errors += "Please select a type."
    if (input.countryCode.isBlank())   errors += "Please enter a country code."
    else if (input.countryCode.length != 3 || !input.countryCode.all { it.isLetter() })
        errors += "Country code must be exactly 3 letters (e.g. FRA, DEU, USA)."

    optionalAmountError("Amount before tax", input.amountBeforeTax)?.let { errors += it }
    optionalAmountError("Tax taken off", input.taxTakenOff)?.let { errors += it }
    optionalAmountError("Special withholding tax", input.specialWithholdingTax)?.let { errors += it }
    taxableAmountError(input.taxableAmount)?.let { errors += it }

    return errors
}

/** Blank is valid, and so is zero. */
private fun optionalAmountError(name: String, text: String): String? {
    if (text.isBlank()) return null
    val amount = parseMoney(text) ?: return "$name must be a number."
    return if (amount.signum() < 0) "$name must not be negative."
    else sizeError(name, amount)
}

private fun taxableAmountError(text: String): String? {
    if (text.isBlank()) return "Please enter the taxable amount."
    val amount = parseMoney(text) ?: return "Taxable amount must be a number."
    return if (amount.signum() <= 0) "Taxable amount must be greater than zero."
    else sizeError("Taxable amount", amount)
}

private fun sizeError(name: String, amount: BigDecimal): String? {
    val maximum = BigDecimal.valueOf(MAX_FOREIGN_DIVIDEND_AMOUNT)
    return when {
        amount > maximum ->
            "$name must not be more than ${maximum.toPlainString()}."
        hasFractionOfPenny(amount) ->
            "$name must have no more than two decimal places."
        else -> null
    }
}

private fun isIsoDate(text: String): Boolean =
    try { LocalDate.parse(text); true } catch (_: DateTimeParseException) { false }
