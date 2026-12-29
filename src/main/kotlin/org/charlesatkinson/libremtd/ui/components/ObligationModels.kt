/*
 * Copyright (C) 2026 Charles Michael Atkinson
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */

package org.charlesatkinson.libremtd.ui.components

/**
 * One HMRC quarterly obligation. Obligations are fetched live from HMRC and
 * are not stored in the database.
 *
 * [displayLabel] is what the user sees, e.g. "2026-27: 6 Apr to 5 Jul".
 *
 * [taxYear] is the tax year this obligation's OWN dates fall in, derived
 * from [end]. HMRC's sandbox test data does not necessarily respect the
 * requested date range, so it can differ from the tax year being viewed.
 *
 * [start], [end] and [due] are ISO dates as sent by HMRC.
 */
data class Obligation(
    val displayLabel: String,
    val taxYear:      String,
    val start:        String,
    val end:          String,
    val due:          String,
    val status:       ObligationStatus,
)

enum class ObligationStatus { Open, Fulfilled, Overdue }

/**
 * Date order, by end date and then start date. The end date comes first
 * because cumulative periods can all start on the same day. ISO dates sort
 * correctly as text.
 */
val obligationOrder: Comparator<Obligation> = compareBy<Obligation>({ it.end }, { it.start })
