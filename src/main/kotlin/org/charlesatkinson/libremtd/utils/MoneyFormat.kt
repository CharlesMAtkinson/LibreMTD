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
import java.math.RoundingMode
import java.util.Locale

/*
 * How LibreMTD writes money. All amounts are GBP, so no £ sign is added: the
 * heading or label beside a figure says "(£)". Neither function depends on
 * the default locale.
 */

/** Rounded to pence, with halves rounded away from zero. */
private fun toPence(value: BigDecimal): BigDecimal = value.setScale(2, RoundingMode.HALF_UP)

/** An amount to be read: two decimal places and thousands separators, such as -1,234.50. */
internal fun formatMoney(value: BigDecimal): String =
    String.format(Locale.UK, "%,.2f", toPence(value))

/**
 * As [formatMoney] for a BigDecimal. A value which is not a finite number is
 * returned as its name (such as Infinity), so that a bad figure is seen and
 * does not stop a screen being drawn.
 */
internal fun formatMoney(value: Double): String =
    if (value.isFinite()) formatMoney(BigDecimal.valueOf(value)) else value.toString()

/** An amount to be put in a field for editing: two decimal places and no separators, such as -1234.50. */
internal fun formatMoneyForInput(value: Double): String =
    if (value.isFinite()) toPence(BigDecimal.valueOf(value)).toPlainString() else value.toString()
