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

import org.charlesatkinson.libremtd.network.SAMPLE_LIABILITY_CALCULATION_ID
import org.charlesatkinson.libremtd.network.SAMPLE_LIABILITY_SUMMARY
import org.charlesatkinson.libremtd.network.TaxLiabilitySummary
import org.charlesatkinson.libremtd.network.liabilitySummaryFrom
import org.charlesatkinson.libremtd.utils.ApiResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class LiabilitySummaryRowsTest {

    // ── Formatting ────────────────────────────────────────────────────────────

    @Test
    fun `a percentage has no needless decimals`() {
        assertEquals("20%", formatPercent(BigDecimal("20")))
        assertEquals("20%", formatPercent(BigDecimal("20.00")))
        assertEquals("12.5%", formatPercent(BigDecimal("12.5")))
        assertEquals("0%", formatPercent(BigDecimal("0")))
        assertEquals("8.75%", formatPercent(BigDecimal("8.75")))
    }

    @Test
    fun `names are put into words`() {
        assertEquals("Basic rate", humanise("basic-rate"))
        assertEquals("Savings starter rate", humanise("savings-starter-rate"))
        assertEquals("Plan 1", humanise("plan1"))
        assertEquals("Postgraduate", humanise("postgraduate"))
        assertEquals("Income tax due", humanise("incomeTaxDue"))
        assertEquals("Intent to finalise", humanise("intent-to-finalise"))
        assertEquals("Customer request", humanise("customer-request"))
        assertEquals("Dividends from UK companies", humanise("dividendsFromUkCompanies"))
        assertEquals("Class 4 NICs", humanise("class4Nics"))
        assertEquals("Lower rate", humanise("lower-rate"))
    }

    @Test
    fun `a timestamp is shown in words`() {
        assertEquals("14 May 2027 at 09:35 UTC", formatTimestamp("2027-05-14T09:35:15.094Z"))
    }

    @Test
    fun `a timestamp which cannot be read is shown as it was`() {
        assertEquals("yesterday", formatTimestamp("yesterday"))
    }

    // ── HMRC's own example ────────────────────────────────────────────────────

    private fun summaryOf(body: String, calculationId: String = "calc-1"): TaxLiabilitySummary {
        val result = liabilitySummaryFrom(body, calculationId, "2026-27", null)
        assertTrue(result is ApiResult.Success, "expected a Success but was $result")
        return (result as ApiResult.Success).data
    }

    private val sample = liabilitySections(summaryOf(SAMPLE_LIABILITY_SUMMARY, SAMPLE_LIABILITY_CALCULATION_ID))

    private fun section(title: String) =
        sample.firstOrNull { it.title == title } ?: throw AssertionError("no section \"$title\" in ${sample.map { it.title }}")

    private fun rowOf(section: LiabilitySection, label: String) =
        section.rows.firstOrNull { it.label == label }
            ?: throw AssertionError("no row \"$label\" in ${section.rows.map { it.label }}")

    @Test
    fun `HMRC's example gives the sections in the order of the SA302`() {
        assertEquals(
            listOf(
                "Calculation details",
                "Income received (£)",
                "Allowances and deductions (£)",
                "Taxable income (£)",
                "Basic rate limit (£)",
                "Income tax bands: pay, pensions and profit",
                "Income tax bands: savings interest",
                "Income tax bands: dividends",
                "Income tax bands: redundancy, lump sums and compensation",
                "Income tax bands: gains on life insurance policies with tax treated as paid",
                "Income tax (£)",
                "Tax reductions (£)",
                "Tax charges and adjustments (£)",
                "Income Tax liability (£)",
                "Class 4 NIC bands",
                "National Insurance contributions (£)",
                "Student loan repayments (£)",
                "Annuity and royalty payments (£)",
                "Income Tax and National Insurance charged (£)",
                "Tax already deducted (£)",
                "Income Tax and National Insurance due (£)",
                "Capital Gains Tax: business asset disposal and investors' relief (£)",
                "Capital Gains Tax bands: residential property and carried interest",
                "Capital Gains Tax bands: other gains",
                "Capital Gains Tax (£)",
                "Totals (£)",
                "Messages from HMRC",
            ),
            sample.map { it.title },
        )
    }

    @Test
    fun `every figure in HMRC's example has a label of its own`() {
        assertTrue(sample.none { it.title == OTHER_FIGURES_TITLE }, "unlabelled: ${sample.firstOrNull { it.title == OTHER_FIGURES_TITLE }?.rows}")
    }

    @Test
    fun `no section is empty`() {
        for (s in sample) assertTrue(s.rows.isNotEmpty() || s.notes.isNotEmpty(), "empty: ${s.title}")
    }

    @Test
    fun `no figure has a pound sign`() {
        val cells = sample.flatMap { s -> s.rows.flatMap { it.cells } }
        assertTrue(cells.none { "£" in it }, cells.toString())
    }

    @Test
    fun `the details say which calculation it is`() {
        val details = section("Calculation details")
        assertEquals(listOf(SAMPLE_LIABILITY_CALCULATION_ID), rowOf(details, "Calculation ID").cells)
        assertEquals(listOf("Intent to finalise"), rowOf(details, "Calculation type").cells)
        assertEquals(listOf("2026-27"), rowOf(details, "Tax year").cells)
        assertEquals(listOf("Customer request"), rowOf(details, "Reason for the calculation").cells)
        assertEquals(listOf("14 May 2027 at 09:35 UTC"), rowOf(details, "Calculated").cells)
        assertEquals(listOf("UK"), rowOf(details, "Tax regime").cells)
    }

    @Test
    fun `plain figures are shown as money`() {
        val income = section("Income received (£)")
        assertEquals(listOf("5,000.99"), rowOf(income, "Pay from all employments").cells)
        assertEquals(listOf("12,500.00"), rowOf(income, "Total income received").cells)
        assertEquals(listOf("12,500.00"), rowOf(section("Taxable income (£)"), "Total taxable income").cells)
    }

    @Test
    fun `figures nested in an object are found`() {
        val reductions = section("Tax reductions (£)")
        assertEquals(listOf("20%"), rowOf(reductions, "Marriage Allowance relief rate").cells)
        assertEquals(listOf("5,000.99"), rowOf(reductions, "Residential finance costs relief").cells)
        val charges = section("Tax charges and adjustments (£)")
        assertEquals(listOf("12,500.00"), rowOf(charges, "Gross Gift Aid payments").cells)
        assertEquals(listOf("5,000.99"), rowOf(charges, "Pension savings charges due after tax paid").cells)
    }

    @Test
    fun `tax bands have a row each with income, rate and tax`() {
        val bands = section("Income tax bands: pay, pensions and profit")
        assertEquals(listOf("Income (£)", "Rate", "Tax (£)"), bands.headings)
        assertEquals(1, bands.rows.size)
        assertEquals(LiabilityRow("Basic rate", listOf("12,500.00", "20%", "5,000.99")), bands.rows[0])
    }

    @Test
    fun `NIC bands are numbered and have no name`() {
        val bands = section("Class 4 NIC bands")
        assertEquals(listOf("Income (£)", "Rate", "NIC (£)"), bands.headings)
        assertEquals(LiabilityRow("Band 1", listOf("12,500.00", "20%", "5,000.99")), bands.rows[0])
    }

    @Test
    fun `Capital Gains Tax bands are named`() {
        val bands = section("Capital Gains Tax bands: other gains")
        assertEquals(LiabilityRow("Lower rate", listOf("5,000.99", "20%", "5,000.99")), bands.rows[0])
    }

    @Test
    fun `student loan repayments are shown by plan`() {
        assertEquals(
            listOf(LiabilityRow("Plan 1", listOf("5,000.99"))),
            section("Student loan repayments (£)").rows,
        )
    }

    @Test
    fun `HMRC's messages are shown with their ids`() {
        val notes = section("Messages from HMRC").notes
        assertEquals(1, notes.size)
        assertTrue(notes[0].startsWith("Your Basic Rate limit has been increased"), notes[0])
        assertTrue(notes[0].endsWith("(C22201)"), notes[0])
    }

    // ── What HMRC leaves out ──────────────────────────────────────────────────

    private fun minimal(extraTaxCalculation: String = ""): String =
        "{\"metadata\": {\"calculationId\": \"calc-1\", \"taxYear\": \"2026-27\", \"calculationType\": \"intent-to-finalise\"}, " +
                "\"taxCalculation\": {" +
                "\"incomeReceived\": {\"totalIncomeReceived\": 50000}, " +
                "\"allowancesAndDeductions\": {\"totalAllowancesAndDeductions\": 12570}, " +
                "\"totalTaxableIncomeDue\": 37430, " +
                "\"incomeTax\": {\"totalChargedTaxableIncome\": 37430, \"incomeTaxDueAfterAllowancesAndReliefs\": 7486}" +
                extraTaxCalculation + "}}"

    @Test
    fun `only what HMRC returns is shown`() {
        val sections = liabilitySections(summaryOf(minimal()))
        assertEquals(
            listOf(
                "Calculation details",
                "Income received (£)",
                "Allowances and deductions (£)",
                "Taxable income (£)",
                "Income tax (£)",
            ),
            sections.map { it.title },
        )
        assertEquals(1, sections[1].rows.size)
        assertEquals(listOf("50,000.00"), sections[1].rows[0].cells)
    }

    @Test
    fun `a section with only a percentage has no pound sign in its title`() {
        val sections = liabilitySections(
            summaryOf(minimal(", \"annuityAndRoyaltyPayments\": {\"rate\": 20}"))
        )
        assertEquals("Annuity and royalty payments", sections.last().title)
    }

    @Test
    fun `the details leave out what HMRC did not say`() {
        val details = liabilitySections(summaryOf(minimal())).first()
        assertEquals(listOf("Calculation ID", "Calculation type", "Tax year"), details.rows.map { it.label })
    }

    @Test
    fun `a negative figure keeps its minus sign`() {
        val sections = liabilitySections(summaryOf(minimal(", \"incomeTaxAndClass2NicsDue\": -1234.5")))
        val due = sections.first { it.title == "Income Tax and National Insurance due (£)" }
        assertEquals(listOf("-1,234.50"), due.rows[0].cells)
    }

    @Test
    fun `a band with a missing figure shows a dash for it`() {
        val sections = liabilitySections(
            summaryOf(
                minimal(
                    ", \"nics\": {\"class4Nics\": {\"nic4Bands\": [{\"rate\": 6, \"income\": 1000}]}}"
                )
            )
        )
        val bands = sections.first { it.title == "Class 4 NIC bands" }
        assertEquals(listOf("1,000.00", "6%", "–"), bands.rows[0].cells)
    }

    // ── What HMRC adds ────────────────────────────────────────────────────────

    @Test
    fun `a figure which has no label is shown under other figures`() {
        val sections = liabilitySections(
            summaryOf(minimal(", \"newThing\": 42, \"newBlock\": {\"fooBar\": 1.5, \"note\": \"text\"}"))
        )
        val other = sections.last()
        assertEquals(OTHER_FIGURES_TITLE, other.title)
        assertEquals(
            listOf(
                LiabilityRow("New thing", listOf("42")),
                LiabilityRow("New block – Foo bar", listOf("1.5")),
                LiabilityRow("New block – Note", listOf("text")),
            ),
            other.rows,
        )
    }

    @Test
    fun `a figure added within a table is shown under other figures`() {
        val sections = liabilitySections(
            summaryOf(
                minimal(
                    ", \"incomeTax2\": 0, " +
                            "\"studentLoanRepayments\": [{\"planType\": \"plan1\", \"amount\": 10, \"extra\": 5}]"
                )
            )
        )
        val other = sections.first { it.title == OTHER_FIGURES_TITLE }
        assertEquals(
            listOf("Income tax 2", "Student loan repayments – item 1 – Extra"),
            other.rows.map { it.label },
        )
    }

    @Test
    fun `a figure of an unexpected type is not hidden`() {
        val sections = liabilitySections(summaryOf(minimal(", \"totalTaxDue\": \"1000\"")))
        assertNull(sections.firstOrNull { it.title == "Totals (£)" })
        val other = sections.first { it.title == OTHER_FIGURES_TITLE }
        assertEquals(listOf(LiabilityRow("Total tax due", listOf("1000"))), other.rows)
    }

    @Test
    fun `a null is not shown`() {
        val sections = liabilitySections(summaryOf(minimal(", \"nothing\": null")))
        assertFalse(sections.any { it.title == OTHER_FIGURES_TITLE })
    }

    @Test
    fun `the section for 2027-28 onwards with property bands is shown`() {
        val sections = liabilitySections(
            summaryOf(
                minimal(
                    ", \"x\": 1"
                ).replace(
                    "\"incomeTax\": {",
                    "\"incomeTax\": {\"property\": {\"taxBands\": [{\"name\": \"basic-rate\", \"rate\": 20, \"income\": 100, \"taxAmount\": 20}]}, ",
                )
            )
        )
        val property = sections.first { it.title == "Income tax bands: property" }
        assertEquals(LiabilityRow("Basic rate", listOf("100.00", "20%", "20.00")), property.rows[0])
        assertEquals(listOf("X"), sections.first { it.title == OTHER_FIGURES_TITLE }.rows.map { it.label })
    }

    // ── As text ───────────────────────────────────────────────────────────────

    @Test
    fun `the text has the title of each section and its rows separated by tabs`() {
        val text = liabilitySummaryAsText(sample)
        val lines = text.lines()

        assertTrue("Income received (£)" in lines, text)
        assertTrue("Total income received\t12,500.00" in lines, text)
        assertTrue("\tIncome (£)\tRate\tTax (£)" in lines, text)
        assertTrue("Basic rate\t12,500.00\t20%\t5,000.99" in lines, text)
        assertTrue(lines.any { it.endsWith("(C22201)") }, text)
    }

    @Test
    fun `the text of no sections is empty`() {
        assertEquals("", liabilitySummaryAsText(emptyList()))
    }
}
