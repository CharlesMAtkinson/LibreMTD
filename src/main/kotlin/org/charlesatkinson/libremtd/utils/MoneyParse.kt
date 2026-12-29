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

import java.math.BigDecimal

/*
 * How LibreMTD reads money typed by the user or found in a spreadsheet.
 * Neither function depends on the default locale.
 */

/**
 * An optional sign and £ sign, then digits which either have no commas or
 * have them correctly as thousands separators, then an optional fraction.
 */
private val MONEY_REGEX =
    Regex("""^([+-]?)(?:£\s*)?([+-]?)((?:(?:[1-9]\d{0,2}(?:,\d{3})+|\d+)(?:\.\d*)?)|\.\d+)$""")

/** Far above any real amount, and small enough for a Double to hold the pence. */
private val LIMIT = BigDecimal("10000000000000")

/**
 * The amount in [text], or null if it is not a well-formed one. Sign, zero
 * and the number of decimal places are for the caller to check.
 */
internal fun parseMoney(text: String): BigDecimal? {
    val match = MONEY_REGEX.matchEntire(text.trim()) ?: return null
    val (firstSign, secondSign, number) = match.destructured
    if (firstSign.isNotEmpty() && secondSign.isNotEmpty()) return null
    val value = BigDecimal((firstSign + secondSign) + number.replace(",", ""))
    return if (value.abs() < LIMIT) value else null
}

/** True if [value] has more than two decimal places which are not zero. */
internal fun hasFractionOfPenny(value: BigDecimal?): Boolean =
    value != null && value.stripTrailingZeros().scale() > 2
