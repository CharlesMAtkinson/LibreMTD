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

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.charlesatkinson.libremtd.network.TaxLiabilitySummary
import org.charlesatkinson.libremtd.network.jsonAt
import org.charlesatkinson.libremtd.network.numberOrNull
import org.charlesatkinson.libremtd.network.textOrNull
import org.charlesatkinson.libremtd.utils.formatMoney
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

// ── The layout of HMRC's tax liability summary ───────────────────────────────
//
// Free of JavaFX, so that it can be unit tested. The screen is drawn from the
// sections by LiabilitySummaryView.kt.
//
// What is shown is driven by what HMRC returns: a figure which is absent gives
// no row, and a section with no rows is left out. The tables below say only
// which label goes with which figure, and in which order. A figure which HMRC
// returns and which is not in the tables is shown at the end under "Other
// figures returned by HMRC", so that a figure HMRC adds later is not hidden
// from a screen which the user relies on before a declaration which cannot be
// undone.
//
// Money figures have no £ sign. Instead "(£)" is in the title of a section
// which has money rows, or in the column headings of a table of bands.

/** One row: a label and its cells (one for a plain figure, three for a band). */
internal data class LiabilityRow(val label: String, val cells: List<String>)

/** A titled group of rows, optionally with [headings] for the cells, or with plain [notes] instead of rows. */
internal data class LiabilitySection(
    val title:    String,
    val headings: List<String>       = emptyList(),
    val rows:     List<LiabilityRow> = emptyList(),
    val notes:    List<String>       = emptyList(),
)

// ── Formatting ────────────────────────────────────────────────────────────────

/** Added to the title of a section which has money rows. */
private const val MONEY_TITLE_SUFFIX = " (£)"

/** A percentage without needless decimals: 20 gives 20%, and 12.5 gives 12.5%. */
internal fun formatPercent(value: BigDecimal): String =
    value.stripTrailingZeros().toPlainString() + "%"

private val ACRONYMS = mapOf(
    "uk" to "UK", "cgt" to "CGT", "paye" to "PAYE", "nic" to "NIC", "nics" to "NICs", "isas" to "ISAs", "sa" to "SA",
)

/**
 * HMRC's name for something, in words: basic-rate gives "Basic rate",
 * plan1 gives "Plan 1" and incomeTaxDue gives "Income tax due".
 */
internal fun humanise(name: String): String {
    val spaced = name
        .replace(Regex("([a-z])([A-Z])"), "\$1 \$2")
        .replace(Regex("([A-Za-z])([0-9])"), "\$1 \$2")
        .replace(Regex("([0-9])([A-Za-z])"), "\$1 \$2")
        .replace('-', ' ')
        .replace('_', ' ')
    val words = spaced.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.map { it.lowercase() }
    if (words.isEmpty()) return name
    return words.mapIndexed { index, word ->
        ACRONYMS[word] ?: if (index == 0) word.replaceFirstChar { it.uppercase() } else word
    }.joinToString(" ")
}

private val TIMESTAMP_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("d MMM yyyy 'at' HH:mm 'UTC'", Locale.UK).withZone(ZoneOffset.UTC)

/** HMRC's timestamp as 14 May 2027 at 09:35 UTC, or unchanged if it cannot be read. */
internal fun formatTimestamp(text: String): String =
    try {
        TIMESTAMP_FORMAT.format(Instant.parse(text))
    } catch (e: Exception) {
        text
    }

// ── What goes where ───────────────────────────────────────────────────────────

private enum class Fmt { MONEY, PERCENT }

private class Field(val key: String, val label: String, val fmt: Fmt)

private fun m(key: String, label: String) = Field(key, label, Fmt.MONEY)
private fun p(key: String, label: String) = Field(key, label, Fmt.PERCENT)

private sealed class Spec(val title: String)

/** Plain figures. [path] is below taxCalculation, and each field's key is below [path]. */
private class Simple(title: String, val path: String, val fields: List<Field>) : Spec(title)

/** A table of bands: HMRC's array at [arrayKey] below [path]. Tax bands are [named]; NIC bands are not. */
private class Bands(title: String, val path: String, val arrayKey: String, val named: Boolean) : Spec(title)

/** The student loan repayments. */
private class Loans(title: String) : Spec(title)

private val LAYOUT: List<Spec> = listOf(
    Simple("Income received", "incomeReceived", listOf(
        m("employments.payFromAllEmployments",                  "Pay from all employments"),
        m("employments.benefitsAndExpensesReceived",            "Benefits and expenses received from employment"),
        m("employments.allowableExpenses",                      "Allowable employment expenses"),
        m("employments.totalFromAllEmployments",                "Total from all employments"),
        m("shareSchemes",                                       "Share schemes"),
        m("profitFromSelfEmployment",                           "Profit from self-employment"),
        m("profitFromPartnerships",                             "Profit from partnerships"),
        m("interestFromPartnerships",                           "Interest from partnerships"),
        m("dividendsFromPartnerships",                          "Dividends from partnerships"),
        m("profitFromUkLandAndProperty",                        "Profit from UK land and property"),
        m("foreignProperty",                                    "Profit from foreign property"),
        m("foreignIncome",                                      "Foreign income"),
        m("dividendsFromForeignCompanies",                      "Dividends from foreign companies"),
        m("foreignSavings",                                     "Foreign savings income"),
        m("foreignGainsOnLifeInsurancePoliciesWithTaxPaid",     "Foreign gains on life insurance policies with tax treated as paid"),
        m("interestFromUkBanksBuildingSocietiesAndSecurities",  "Interest from UK banks, building societies and securities"),
        m("dividendsFromUkCompanies",                           "Dividends from UK companies"),
        m("ukPensionsAndStateBenefits",                         "UK pensions and State Benefits"),
        m("gainsOnLifeInsurancePolicies",                       "Gains on life insurance policies"),
        m("gainsOnLifeInsurancePoliciesWithTaxPaid",            "Gains on life insurance policies with tax treated as paid"),
        m("otherIncome",                                        "Other income"),
        m("redundancyLumpSumsAndCompensation",                  "Redundancy payments, lump sums and compensation"),
        m("totalIncomeReceived",                                "Total income received"),
    )),

    Simple("Allowances and deductions", "allowancesAndDeductions", listOf(
        m("paymentsIntoRetirementAnnuityContract",              "Payments into a retirement annuity contract"),
        m("incomeTaxRelief",                                    "Income Tax relief"),
        m("capitalGainsLosses",                                 "Capital Gains losses set against income"),
        m("tradeUnionDeathBenefitsPayments",                    "Trade union and friendly society death benefits payments"),
        m("postCessationTradeReceipts",                         "Trade reliefs and other losses after a business has ceased"),
        m("qualifyingLoanInterestPayments",                     "Qualifying loan interest payments"),
        m("annuities",                                          "Annuities"),
        m("giftOfInvestmentsAndPropertyToCharity",              "Gifts of investments and property to charity"),
        m("personalAllowance",                                  "Personal allowance"),
        m("reducedPersonalAllowance",                           "Reduced personal allowance"),
        m("marriageAllowanceTransfer",                          "Marriage Allowance transferred"),
        m("totalAllowancesAndDeductions",                       "Total allowances and deductions"),
    )),

    Simple("Taxable income", "", listOf(
        m("totalTaxableIncomeDue",                              "Total taxable income"),
    )),

    Simple("Basic rate limit", "incomeTax.basicRateLimitExtension", listOf(
        m("extendedBasicRateLimit",                             "Basic rate limit after extension"),
        m("pensionPayments",                                    "Pension payments which extend the limit"),
        m("giftAidPayments",                                    "Gift Aid payments which extend the limit"),
    )),

    Bands("Income tax bands: pay, pensions and profit",         "incomeTax.payPensionsAndProfit", "taxBands", true),
    Bands("Income tax bands: property",                         "incomeTax.property", "taxBands", true),
    Bands("Income tax bands: savings interest",                 "incomeTax.savingsInterestFromBanksBuildingSocietiesAndSecurities", "taxBands", true),
    Bands("Income tax bands: dividends",                        "incomeTax.dividendsFromCompanies", "taxBands", true),
    Bands("Income tax bands: redundancy, lump sums and compensation", "incomeTax.redundancyLumpSumsAndCompensation", "taxBands", true),
    Bands("Income tax bands: gains on life insurance policies with tax treated as paid", "incomeTax.gainsOnLifeInsurancePoliciesWithTaxPaid", "taxBands", true),

    Simple("Income tax", "incomeTax", listOf(
        m("totalChargedTaxableIncome",                          "Total income on which tax is charged"),
        m("incomeTaxDueAfterAllowancesAndReliefs",              "Income Tax due after allowances and reliefs"),
        m("totalTaxableTransitionProfit",                       "Total taxable transition profit"),
        m("taxDueOnTransitionProfit",                           "Income Tax due on transition profit"),
        m("totalIncomeTaxDueAfterAllowancesAndReliefs",         "Total Income Tax due after allowances and reliefs, with transition profit"),
    )),

    Simple("Tax reductions", "incomeTax.taxReductions", listOf(
        m("deficiencyRelief",                                   "Deficiency relief"),
        m("topSlicingRelief",                                   "Top slicing relief"),
        m("ventureCapitalTrustRelief",                          "Venture Capital Trust relief"),
        m("enterpriseInvestmentSchemeRelief",                   "Enterprise Investment Scheme relief"),
        m("seedEnterpriseInvestmentSchemeRelief",               "Seed Enterprise Investment Scheme relief"),
        m("communityInvestmentTaxRelief",                       "Community Investment Tax Relief"),
        m("maintenanceAndAlimonyPaid",                          "Maintenance and alimony paid"),
        m("marriageAllowanceTransferDetails.amount",            "Marriage Allowance transferred"),
        p("marriageAllowanceTransferDetails.rate",              "Marriage Allowance relief rate"),
        m("marriageAllowanceTransferDetails.marriageAllowanceRelief", "Marriage Allowance relief"),
        m("reliefForFinanceCosts.amount",                       "Residential finance costs on which relief is given"),
        p("reliefForFinanceCosts.rate",                         "Residential finance costs relief rate"),
        m("reliefForFinanceCosts.totalResidentialFinanceCostsRelief", "Residential finance costs relief"),
        m("reliefForLoanInterestFromInvestments.amount",        "Loan interest from investments on which relief is given"),
        p("reliefForLoanInterestFromInvestments.rate",          "Loan interest from investments relief rate"),
        m("reliefForLoanInterestFromInvestments.loanInterestFromInvestmentsRelief", "Loan interest from investments relief"),
        m("basicRateDifferenceTaxReduction",                    "Tax reduction where the basic rate differs"),
        m("foreignTaxCreditRelief",                             "Foreign tax credit relief"),
        m("reliefClaimedOnQualifyingDistribution",              "Relief claimed on a qualifying distribution"),
        m("notionalTaxFromGainsOnLifePolicies",                 "Notional tax from gains on life policies"),
        m("incomeTaxDueAfterTaxReductions",                     "Income Tax due after tax reductions"),
    )),

    Simple("Tax charges and adjustments", "incomeTax.taxChargesAndAdjustments", listOf(
        m("giftAid.grossGiftAidPayments",                       "Gross Gift Aid payments"),
        p("giftAid.rate",                                       "Gift Aid tax rate"),
        m("giftAid.incomeTaxDueOnGiftAidPayments",              "Income Tax due on Gift Aid payments"),
        m("basicRateDifferenceTaxCharge",                       "Tax charge where the basic rate differs"),
        m("pensionSavingsTaxCharges.grossPensionCharges",       "Gross pension charges"),
        m("pensionSavingsTaxCharges.totalTaxPaid",              "Tax paid on pension charges"),
        m("pensionSavingsTaxCharges.totalPensionSavingsCharges", "Pension savings charges due after tax paid"),
        m("statePensionLumpSum.amount",                         "State Pension lump sum"),
        p("statePensionLumpSum.rate",                           "State Pension lump sum tax rate"),
        m("statePensionLumpSum.statePensionLumpSumCharges",     "State Pension lump sum charges"),
        m("highIncomeChildBenefitCharge",                       "High Income Child Benefit charge"),
        m("winterFuelPaymentCharge",                            "Winter Fuel Payment charge"),
        m("underpaidTaxForEarlierYears",                        "Underpaid tax for earlier years"),
    )),

    Simple("Income Tax liability", "incomeTax", listOf(
        m("incomeTaxLiability",                                 "Income Tax liability"),
    )),

    Bands("Class 4 NIC bands", "nics.class4Nics", "nic4Bands", false),

    Simple("National Insurance contributions", "nics", listOf(
        m("class4Nics.totalClass4NicsDue",                      "Class 4 NICs due"),
        m("class2Nics.totalClass2NicsDue",                      "Class 2 NICs due"),
        m("totalClass2AndClass4NicsDue",                        "Total Class 2 and Class 4 NICs due"),
    )),

    Loans("Student loan repayments"),

    Simple("Annuity and royalty payments", "annuityAndRoyaltyPayments", listOf(
        m("amount",                                             "Gross annuity and royalty payments"),
        p("rate",                                               "Tax rate"),
        m("taxDueOnAnnuityAndRoyaltyPayments",                  "Tax due on annuity and royalty payments"),
    )),

    Simple("Income Tax and National Insurance charged", "taxAndNicsCharged", listOf(
        m("incomeTaxDue",                                       "Income Tax"),
        m("incomeTaxAndClass2NicsDue",                          "Income Tax and Class 2 NICs"),
        m("incomeTaxAndClass4NicsDue",                          "Income Tax and Class 4 NICs"),
        m("incomeTaxClass2AndClass4NicsDue",                    "Income Tax, Class 2 and Class 4 NICs"),
    )),

    Simple("Tax already deducted", "taxDeducted", listOf(
        m("payeTax.fromAllEmploymentsUkPensionsAndStateBenefits", "PAYE tax from employments, UK pensions and State Benefits"),
        m("payeTax.saUnderpaymentsCodedOut",                    "Self Assessment underpayments coded out"),
        m("payeTax.balanceOfPayeTax",                           "Balance of PAYE tax"),
        m("stateBenefits",                                      "Tax deducted from State Benefits"),
        m("cisAndTradingIncome",                                "Tax deducted under the Construction Industry Scheme and from trading income"),
        m("partnerships",                                       "Tax deducted from partnership income"),
        m("ukLandAndProperty",                                  "Tax deducted from UK land and property"),
        m("foreignIncome",                                      "Special Withholding Tax or UK tax paid on foreign income"),
        m("interestReceivedFromUkBanksAndBuildingSocieties",    "Tax deducted from UK bank and building society interest"),
        m("voidIsas",                                           "Tax deducted from voided ISAs"),
        m("otherIncome",                                        "Tax deducted from other income"),
        m("underpaidTaxIncludedInLaterTaxCode",                 "In-year adjustment coded in a later tax year"),
        m("totalTaxDeducted",                                   "Total tax deducted"),
    )),

    Simple("Income Tax and National Insurance due", "", listOf(
        m("incomeTaxOverpaid",                                  "Income Tax overpaid"),
        m("incomeTaxAndClass2NicsDue",                          "Income Tax and Class 2 NICs due"),
        m("incomeTaxAndClass4NicsDue",                          "Income Tax and Class 4 NICs due"),
        m("incomeTaxClass2AndClass4NicsDue",                    "Income Tax, Class 2 and Class 4 NICs due"),
        m("totalIncomeTaxDue",                                  "Total Income Tax due"),
    )),

    Simple("Capital Gains Tax: business asset disposal and investors' relief", "capitalGainsTax.businessAssetDisposalAndInvestorsRelief", listOf(
        m("taxableGains",                                       "Taxable gains"),
        p("rate",                                               "Rate"),
        m("taxAmount",                                          "Tax"),
    )),

    Bands("Capital Gains Tax bands: residential property and carried interest", "capitalGainsTax.residentialProperty", "cgtTaxBands", true),
    Bands("Capital Gains Tax bands: other gains",               "capitalGainsTax.otherGains", "cgtTaxBands", true),

    Simple("Capital Gains Tax", "capitalGainsTax", listOf(
        m("taxableCapitalGains",                                "Total taxable gains"),
        m("cgtAmount",                                          "Capital Gains Tax"),
        m("cgtAdjustment",                                      "Capital Gains Tax adjustment"),
        m("cgtDue",                                             "Capital Gains Tax due"),
        m("foreignTaxCreditReliefOnCapitalGains",               "Foreign tax credit relief on capital gains"),
        m("cgtLiability",                                       "Capital Gains Tax liability"),
        m("taxOnCapitalGainsAlreadyPaid",                       "Tax on capital gains already paid"),
        m("totalCgtDue",                                        "Total Capital Gains Tax due"),
        m("cgtOverpaid",                                        "Capital Gains Tax overpaid"),
    )),

    Simple("Totals", "", listOf(
        m("incomeTaxCgtAndClass2NicsDue",                       "Income Tax, Capital Gains Tax and Class 2 NICs due"),
        m("incomeTaxCgtAndClass4NicsDue",                       "Income Tax, Capital Gains Tax and Class 4 NICs due"),
        m("incomeTaxCgtClass2AndClass4NicsDue",                 "Income Tax, Capital Gains Tax, Class 2 and Class 4 NICs due"),
        m("incomeTaxAndCgtDue",                                 "Income Tax and Capital Gains Tax due"),
        m("taxAlreadyRefundedInTheYear",                        "Tax already refunded in the year"),
        m("totalTaxOverpaid",                                   "Total tax overpaid"),
        m("totalTaxAndNicsDue",                                 "Total tax and National Insurance contributions due"),
        m("totalTaxDue",                                        "Total tax due"),
    )),
)

// ── Building the sections ─────────────────────────────────────────────────────

/** The title of the section of figures which no table knew about. It is also looked for, to log them. */
internal const val OTHER_FIGURES_TITLE = "Other figures returned by HMRC"

/** The dash which stands for a figure HMRC did not return within a table. */
private const val NO_FIGURE = "–"

/**
 * Walks the figures of one summary, remembering which it has used, so that
 * [others] can report those which no table above knew about.
 */
private class Builder(private val taxCalculation: JsonObject) {
    private val used = mutableSetOf<String>()

    private fun pathOf(base: String, key: String): String =
        if (base.isEmpty()) key else "$base.$key"

    private fun format(element: JsonElement, fmt: Fmt): String? {
        val number = element.numberOrNull() ?: return null
        return when (fmt) {
            Fmt.MONEY   -> formatMoney(number)
            Fmt.PERCENT -> formatPercent(number)
        }
    }

    fun simple(spec: Simple): LiabilitySection? {
        val rows     = mutableListOf<LiabilityRow>()
        var hasMoney = false
        for (field in spec.fields) {
            val path    = pathOf(spec.path, field.key)
            val element = jsonAt(taxCalculation, path) ?: continue
            val text    = format(element, field.fmt) ?: continue
            used.add(path)
            rows.add(LiabilityRow(field.label, listOf(text)))
            if (field.fmt == Fmt.MONEY) hasMoney = true
        }
        if (rows.isEmpty()) return null
        val title = if (hasMoney) spec.title + MONEY_TITLE_SUFFIX else spec.title
        return LiabilitySection(title, rows = rows)
    }

    fun bands(spec: Bands): LiabilitySection? {
        val arrayPath = pathOf(spec.path, spec.arrayKey)
        val array     = jsonAt(taxCalculation, arrayPath) as? JsonArray ?: return null

        val amountKey = if (spec.named) "taxAmount" else "amount"
        val rows      = mutableListOf<LiabilityRow>()

        for ((index, element) in array.withIndex()) {
            val band = element as? JsonObject ?: continue
            val at   = "$arrayPath.$index"

            fun cell(key: String, fmt: Fmt): String {
                val text = format(band[key] ?: return NO_FIGURE, fmt) ?: return NO_FIGURE
                used.add("$at.$key")
                return text
            }

            val name = if (spec.named) band["name"].textOrNull() else null
            val label = if (name != null) {
                used.add("$at.name")
                humanise(name)
            } else {
                "Band ${index + 1}"
            }

            rows.add(
                LiabilityRow(
                    label,
                    listOf(cell("income", Fmt.MONEY), cell("rate", Fmt.PERCENT), cell(amountKey, Fmt.MONEY)),
                )
            )
        }

        if (rows.isEmpty()) return null
        return LiabilitySection(
            spec.title,
            headings = listOf("Income (£)", "Rate", if (spec.named) "Tax (£)" else "NIC (£)"),
            rows     = rows,
        )
    }

    fun loans(spec: Loans): LiabilitySection? {
        val arrayPath = "studentLoanRepayments"
        val array     = jsonAt(taxCalculation, arrayPath) as? JsonArray ?: return null
        val rows      = mutableListOf<LiabilityRow>()

        for ((index, element) in array.withIndex()) {
            val repayment = element as? JsonObject ?: continue
            val amount    = repayment["amount"].numberOrNull() ?: continue
            val plan      = repayment["planType"].textOrNull()
            used.add("$arrayPath.$index.amount")
            if (plan != null) used.add("$arrayPath.$index.planType")
            rows.add(LiabilityRow(if (plan != null) humanise(plan) else "Repayment ${index + 1}", listOf(formatMoney(amount))))
        }

        return if (rows.isEmpty()) null else LiabilitySection(spec.title + MONEY_TITLE_SUFFIX, rows = rows)
    }

    /** Every figure HMRC returned which no table used, in HMRC's order. */
    fun others(): LiabilitySection? {
        val rows = mutableListOf<LiabilityRow>()

        fun walk(element: JsonElement, segments: List<String>) {
            if (element is JsonObject) {
                for ((key, child) in element) walk(child, segments + key)
            } else if (element is JsonArray) {
                for ((index, child) in element.withIndex()) walk(child, segments + index.toString())
            } else if (element is JsonPrimitive && element !is JsonNull) {
                if (segments.joinToString(".") !in used) {
                    rows.add(LiabilityRow(otherLabel(segments), listOf(element.content)))
                }
            }
        }
        walk(taxCalculation, emptyList())

        return if (rows.isEmpty()) null else LiabilitySection(OTHER_FIGURES_TITLE, rows = rows)
    }
}

private fun otherLabel(segments: List<String>): String =
    segments.joinToString(" – ") { segment ->
        val number = segment.toIntOrNull()
        if (number != null) "item ${number + 1}" else humanise(segment)
    }

private fun detailsSection(summary: TaxLiabilitySummary): LiabilitySection {
    val rows = mutableListOf<LiabilityRow>()
    rows.add(LiabilityRow("Calculation ID", listOf(summary.calculationId)))
    if (summary.calculationType.isNotEmpty()) {
        rows.add(LiabilityRow("Calculation type", listOf(humanise(summary.calculationType))))
    }
    rows.add(LiabilityRow("Tax year", listOf(summary.taxYear)))
    summary.calculationReason?.let { rows.add(LiabilityRow("Reason for the calculation", listOf(humanise(it)))) }
    summary.calculationTimestamp?.let { rows.add(LiabilityRow("Calculated", listOf(formatTimestamp(it)))) }
    summary.taxRegime?.let {
        rows.add(LiabilityRow("Tax regime", listOf(if (it.lowercase() == "uk") "UK" else humanise(it))))
    }
    return LiabilitySection("Calculation details", rows = rows)
}

/**
 * HMRC's summary as sections, in the order of the SA302, followed by any
 * figures which are not in the tables above and by HMRC's own messages.
 */
internal fun liabilitySections(summary: TaxLiabilitySummary): List<LiabilitySection> {
    val builder  = Builder(summary.taxCalculation)
    val sections = mutableListOf(detailsSection(summary))

    for (spec in LAYOUT) {
        val section = when (spec) {
            is Simple -> builder.simple(spec)
            is Bands  -> builder.bands(spec)
            is Loans  -> builder.loans(spec)
        }
        if (section != null) sections.add(section)
    }

    builder.others()?.let { sections.add(it) }

    if (summary.messages.isNotEmpty()) {
        sections.add(
            LiabilitySection(
                "Messages from HMRC",
                notes = summary.messages.map { if (it.id.isEmpty()) it.text else "${it.text} (${it.id})" },
            )
        )
    }
    return sections
}

/** The sections as tab-separated text, to be pasted into a spreadsheet or a document. */
internal fun liabilitySummaryAsText(sections: List<LiabilitySection>): String = buildString {
    for (section in sections) {
        appendLine(section.title)
        if (section.headings.isNotEmpty()) appendLine("\t" + section.headings.joinToString("\t"))
        for (row in section.rows) appendLine(row.label + "\t" + row.cells.joinToString("\t"))
        for (note in section.notes) appendLine(note)
        appendLine()
    }
}
