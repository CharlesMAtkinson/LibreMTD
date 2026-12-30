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

package org.charlesatkinson.libremtd.fileio

import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.charlesatkinson.libremtd.fileio.components.ALL_SHEET_SPECS
import org.charlesatkinson.libremtd.fileio.components.IncomeDividendForeignSheetSpec
import org.charlesatkinson.libremtd.ui.components.DividendForeignCategory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Parse-level tests of the permitted range of amounts. No database. */
class SpreadsheetImporterAmountRangeTest {

    private val spec = IncomeDividendForeignSheetSpec

    private val optionalColumns = mapOf(
        "amount_before_tax"       to "Amt before tax (£)",
        "tax_taken_off"           to "Tax taken off (£)",
        "special_withholding_tax" to "SWT (£)",
    )

    /** Parses one row which is valid apart from anything in [amounts]. */
    private fun parse(
        amounts: Map<String, Double>,
        id: Int? = null,
        existing: Map<Int, Map<String, Any?>>? = null,
    ): Pair<List<ParsedRow>, List<String>> {
        val sheet = XSSFWorkbook().createSheet(spec.table.label)
        val cols  = spec.columns(emptyList())
        val names = sheet.createRow(1)
        cols.forEachIndexed { i, c -> names.createCell(i).setCellValue(c.dbName) }

        val text = mapOf(
            "transaction_date"          to "2026-05-01",
            "category"                  to DividendForeignCategory.entries.first().label,
            "country_code"              to "FRA",
            "foreign_tax_credit_relief" to "No",
        )
        val numbers = mapOf("taxable_amount" to 100.0) + amounts

        val row = sheet.createRow(2)
        cols.forEachIndexed { i, c ->
            if (c.dbName == "id") {
                id?.let { row.createCell(i).setCellValue(it.toDouble()) }
            } else {
                text[c.dbName]?.let { row.createCell(i).setCellValue(it) }
                numbers[c.dbName]?.let { row.createCell(i).setCellValue(it) }
            }
        }

        val errors = mutableListOf<String>()
        val rows = parseSheet(sheet, spec, cols, "2026-27", emptyList(), existing, errors)
        return rows to errors
    }

    @Test
    fun `blank optional amounts are accepted`() {
        val (rows, errors) = parse(emptyMap())

        assertTrue(errors.isEmpty(), errors.toString())
        optionalColumns.keys.forEach { assertEquals(null, rows.single().values[it]) }
    }

    @Test
    fun `zero and positive optional amounts are accepted`() {
        for (column in optionalColumns.keys) {
            for (amount in listOf(0.0, 12.34)) {
                val (rows, errors) = parse(mapOf(column to amount))

                assertTrue(errors.isEmpty(), errors.toString())
                assertEquals(amount, rows.single().values[column])
            }
        }
    }

    @Test
    fun `negative optional amounts are rejected`() {
        for ((column, name) in optionalColumns) {
            val (rows, errors) = parse(mapOf(column to -0.01))

            assertTrue(rows.isEmpty())
            assertTrue(errors.single().contains("$name must not be negative"), errors.toString())
        }
    }

    @Test
    fun `an unchanged negative amount on an existing row is still rejected`() {
        val existing = mapOf(5 to mapOf<String, Any?>("id" to 5, "tax_taken_off" to -2.0))

        val (rows, errors) = parse(mapOf("tax_taken_off" to -2.0), id = 5, existing = existing)

        assertTrue(rows.isEmpty())
        assertTrue(errors.single().contains("must not be negative"))
    }

    @Test
    fun `an amount above the maximum is rejected`() {
        for (column in optionalColumns.keys + "taxable_amount") {
            val (rows, errors) = parse(mapOf(column to 100_000_000_000.0))

            assertTrue(rows.isEmpty())
            assertTrue(errors.single().contains("must not be more than 99999999999.99"), errors.toString())
        }
    }

    @Test
    fun `only the optional foreign dividend columns are flagged as non-negative`() {
        val flagged = ALL_SHEET_SPECS
            .flatMap { it.columns(emptyList()) }
            .filter { it.nonNegative }
            .map { it.dbName }

        assertEquals(optionalColumns.keys.toList(), flagged)
    }
}
