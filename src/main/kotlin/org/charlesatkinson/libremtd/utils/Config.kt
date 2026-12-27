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

package org.charlesatkinson.libremtd.utils

import mu.KotlinLogging
import java.util.Properties

/**
 * Application-wide configuration.
 * Override values via environment variables or JVM system properties.
 * Set HMRC_SANDBOX=false when deploying against HMRC production APIs.
 * See: https://developer.service.hmrc.gov.uk/api-documentation/docs/testing
 */
object Config {
    private val logger = KotlinLogging.logger {}

    const val APP_NAME = "LibreMTD"

    /**
     * Loaded once from /build.properties on the classpath, which Gradle
     * generates at build time (see processResources in build.gradle.kts)
     * by filtering resources/build.properties with the project's real
     * `version` property. This is the single source of truth for the
     * app's version — nothing else should hardcode it separately.
     */
    private val buildProperties: Properties by lazy {
        val props = Properties()
        try {
            // NOTE: must use Config::class.java explicitly here, not a bare
            // "javaClass" inside a Properties().apply{} block - inside apply,
            // the receiver is the Properties instance itself, so an
            // unqualified javaClass would resolve to Properties::class.java
            // (a core JDK class) rather than Config's, silently searching
            // the wrong classloader and always finding nothing.
            val stream = Config::class.java.getResourceAsStream("/build.properties")
            if (stream != null) {
                stream.use { props.load(it) }
            } else {
                logger.warn { "build.properties not found on the classpath; VERSION will fall back to a placeholder" }
            }
        } catch (e: Exception) {
            logger.warn(e) { "Could not load build.properties; VERSION will fall back to a placeholder" }
        }
        props
    }

    /**
     * The app's version, taken from the Gradle project version via
     * build.properties. Falls back to a clearly-labelled placeholder if
     * build.properties couldn't be loaded (e.g. running from a raw class
     * directory that hasn't been through processResources).
     */
    val VERSION: String by lazy {
        buildProperties.getProperty("version")?.takeIf { it.isNotBlank() } ?: "0.0.0-unbuilt"
    }

    /** The date this build was produced, from the same generated properties file. */
    val BUILD_DATE: String by lazy {
        buildProperties.getProperty("buildDate")?.takeIf { it.isNotBlank() } ?: "unknown"
    }

    // ── HMRC API ──────────────────────────────────────────────────────────────
    const val HMRC_SANDBOX_URL    = "https://test-api.service.hmrc.gov.uk"
    const val HMRC_PRODUCTION_URL = "https://api.service.hmrc.gov.uk"

    // The OAuth authorise/token endpoints (/oauth/authorize, /oauth/token) live
    // on the same host as the rest of the API — there is no separate auth
    // subdomain — so these constants are deliberately identical to the ones
    // above. Kept as separate constants so callers express intent clearly and
    // so a future HMRC change to split the hosts only needs a change here.
    const val HMRC_SANDBOX_OAUTH_URL    = "https://test-api.service.hmrc.gov.uk"
    const val HMRC_PRODUCTION_OAUTH_URL = "https://api.service.hmrc.gov.uk"

    // Default hmrcSandbox to true when envar HMRC_SANDBOX not set (safe)
    val hmrcSandbox: Boolean by lazy {
        System.getenv("HMRC_SANDBOX")?.toBoolean() ?: true
    }

    /** Base URL for all HMRC REST API calls. */
    val hmrcApiBaseUrl: String get() = if (hmrcSandbox) HMRC_SANDBOX_URL else HMRC_PRODUCTION_URL

    /** Base URL for OAuth2 authorisation and token endpoints. */
    val hmrcOAuthBaseUrl: String get() = if (hmrcSandbox) HMRC_SANDBOX_OAUTH_URL else HMRC_PRODUCTION_OAUTH_URL

    val hmrcRedirectUri: String by lazy {
        System.getenv("HMRC_REDIRECT_URI") ?: "http://localhost:8080/oauth/callback"
    }

    // ── Developer / test helpers ──────────────────────────────────────────────
    private fun prop(name: String): String? =
        System.getProperty(name) ?: System.getenv(name)

    val devMode:     Boolean = prop("DEV_MODE")?.toBoolean() ?: false
    val devUsername: String  = prop("DEV_USERNAME") ?: ""
    val devPassword: String  = prop("DEV_PASSWORD") ?: ""

    // ── Sandbox Gov-Test-Scenario overrides ───────────────────────────────────
    //
    // These are only consulted when hmrcSandbox is true.
    // Set via IntelliJ run configuration > Environment variables, or shell export.
    // Leave unset (or set to empty string) for DEFAULT sandbox behaviour.
    //
    // The final declaration journey, in the order HMRC requires it:
    //   1. (only if the user wants accounting adjustments) Trigger a BSAS for each
    //      type of property the user has, which gives a calculationId for that BSAS
    //   2. Retrieve the BSAS with that calculationId, show it, and submit adjustments
    //   3. Trigger the intent-to-finalise tax calculation, which gives a different
    //      calculationId, and retrieve it
    //   4. Submit the final declaration with the intent-to-finalise calculationId
    // A BSAS can be adjusted only once, so every adjustment needs a freshly
    // triggered BSAS. Its calculationId must never be taken from step 3.
    //
    // Obligations API scenarios (GET /obligations/details/{nino}/income-and-expenditure):
    //   FULFILLED, OPEN, DYNAMIC, CUMULATIVE, NOT_FOUND, NO_OBLIGATIONS_FOUND, INSOLVENT_TRADER
    //
    // Obligations API 3.0 final declaration scenarios (GET /obligations/details/{nino}/crystallisation):
    //   DEFAULT (an open obligation), MULTIPLE, INSOLVENT_TRADER, NOT_FOUND, DYNAMIC
    //   (DYNAMIC changes periodStartDate, periodEndDate, dueDate and receivedDate to
    //   correspond to the request.) Taken from HMRC's specification.
    //
    // Individual Calculations API 9.0 trigger scenarios (POST …/trigger/{calculationType}):
    //   DEFAULT, SUBMISSION_FAILED, TAX_YEAR_NOT_SUPPORTED, …
    //
    // Individual Calculations API 9.0 tax liability summary scenarios
    // (GET …/{calculationId}/tax-liability-summary, 2026-27 onwards):
    //   DEFAULT, NOT_FOUND, CALCULATION_TYPE_NOT_SUPPORTED
    //   A scenario valid for the trigger or the final declaration is not valid here.
    //
    // Individual Calculations API 9.0 final declaration scenarios (POST …/{calculationId}/final-declaration):
    //   DEFAULT, OUTSIDE_AMENDMENT_WINDOW, FINAL_DECLARATION_IN_PROGRESS,
    //   FINAL_DECLARATION_RECEIVED, FINAL_DECLARATION_TAX_YEAR, INCOME_SOURCES_CHANGED,
    //   INCOME_SOURCES_INVALID, NO_INCOME_SUBMISSIONS_EXIST, RECENT_SUBMISSIONS_EXIST,
    //   RESIDENCY_CHANGED, SUBMISSION_FAILED, NOT_FOUND
    //
    // BSAS API 7.0 trigger scenarios (POST …/adjustable-summary/{nino}/trigger),
    // checked against HMRC's specification:
    //   DEFAULT (success: a non-stateful trigger works in the sandbox),
    //   NO_ACCOUNTING_PERIOD, OBLIGATIONS_NOT_MET, ACCOUNTING_PERIOD_NOT_ENDED,
    //   OUTSIDE_AMENDMENT_WINDOW (2025-26 onwards), NOT_FOUND, TAX_YEAR_NOT_SUPPORTED,
    //   REQUEST_CANNOT_BE_FULFILLED, STATEFUL
    //   Real errors also include RULE_ACCOUNTING_PERIOD_NOT_ALIGNED (the period must be
    //   a whole tax year) and RULE_ACCOUNTING_PERIOD_NOT_SUPPORTED. The tax year must
    //   have ended (RULE_ACCOUNTING_PERIOD_NOT_ENDED).
    //
    // BSAS API 7.0 retrieve scenarios (GET …/adjustable-summary/{nino}/uk-property/{calculationId}/{taxYear}):
    //   UK_PROPERTY_PROFIT, UK_PROPERTY_LOSS, UK_PROPERTY_ZERO_ADJUSTMENTS,
    //   UK_PROPERTY_ALLOWANCE, UK_PROPERTY_CONSOLIDATED, UK_PROPERTY_STATUS_INVALID,
    //   UK_PROPERTY_STATUS_SUPERSEDED, DYNAMIC_UK_PROPERTY_PROFIT, DYNAMIC_UK_PROPERTY_LOSS,
    //   NOT_UK_PROPERTY, TAX_YEAR_NOT_SUPPORTED, REQUEST_CANNOT_BE_FULFILLED, STATEFUL
    //   (and FHL variants for years before 2025-26)
    //   Foreign property: FOREIGN_PROPERTY_PROFIT, FOREIGN_PROPERTY_LOSS,
    //   FOREIGN_PROPERTY_ALLOWANCE, DYNAMIC_FOREIGN_PROPERTY_ALLOWANCE,
    //   FOREIGN_PROPERTY_STATUS_SUPERSEDED, REQUEST_CANNOT_BE_FULFILLED, STATEFUL.
    //   DYNAMIC_FOREIGN_PROPERTY_PROFIT also works in the sandbox, as seen in
    //   LibreMTD's own runs. Leave unset for DEFAULT, which gives 404 (no data).
    //   LibreMTD then carries on without an adjustment step. The canned scenarios
    //   return their data for any calculationId, including one from a default trigger.
    //
    // BSAS API 7.0 submit scenarios (POST …/adjust/{taxYear}):
    //   UK:      TYPE_OF_BUSINESS_INCORRECT, SUMMARY_STATUS_INVALID,
    //            SUMMARY_STATUS_SUPERSEDED, ALREADY_ADJUSTED, RESULTING_VALUE_NOT_PERMITTED,
    //            UK_PROPERTY_OVER_CONSOLIDATED_EXPENSES_THRESHOLD,
    //            UK_PROPERTY_INCOME_ALLOWANCE_CLAIMED, OUTSIDE_AMENDMENT_WINDOW,
    //            NOT_FOUND, TAX_YEAR_NOT_SUPPORTED, REQUEST_CANNOT_BE_FULFILLED, STATEFUL
    //   Foreign: the same, with FOREIGN_PROPERTY_ in place of UK_PROPERTY_ in the
    //            two allowance and threshold names, plus PROPERTY_ID_MISMATCH.
    //   The submit endpoints have their own scenario tables, separate from retrieve.

    /** Gov-Test-Scenario for the obligations fetch. Null → DEFAULT. */
    val sandboxObligationsScenario: String? by lazy {
        System.getenv("HMRC_SANDBOX_OBLIGATIONS_SCENARIO")?.takeIf { it.isNotBlank() }
    }

    /**
     * Gov-Test-Scenario for the final declaration obligations check
     * (Retrieve Income Tax (Self Assessment) Final Declaration Obligations).
     * Null → DEFAULT, which simulates one open obligation. Values: MULTIPLE,
     * INSOLVENT_TRADER, NOT_FOUND, DYNAMIC. DEFAULT's dates may not fall in
     * the tax year asked about, in which case LibreMTD cannot tell whether the
     * year is declared; DYNAMIC adjusts the dates to the request.
     */
    val sandboxFinalDeclObligationsScenario: String? by lazy {
        System.getenv("HMRC_SANDBOX_FINAL_DECL_OBLIGATIONS_SCENARIO")?.takeIf { it.isNotBlank() }
    }

    /**
     * Gov-Test-Scenario for the intent-to-finalise calculation trigger and fetch.
     * Null → DEFAULT.
     */
    val sandboxCalcScenario: String? by lazy {
        System.getenv("HMRC_SANDBOX_CALC_SCENARIO")?.takeIf { it.isNotBlank() }
    }

    /**
     * Gov-Test-Scenario for Retrieve a Self Assessment Tax Liability Summary,
     * which the final declaration retrieves for 2026-27 onwards, after the
     * intent-to-finalise calculation. Null → DEFAULT, which succeeds. Values:
     * NOT_FOUND and CALCULATION_TYPE_NOT_SUPPORTED, which stop the final
     * declaration (LibreMTD will not let the user declare without seeing the
     * summary), and so test the Retry button. Not the same table as the
     * calculation's: a scenario valid there is rejected here.
     */
    val sandboxLiabilitySummaryScenario: String? by lazy {
        System.getenv("HMRC_SANDBOX_LIABILITY_SUMMARY_SCENARIO")?.takeIf { it.isNotBlank() }
    }

    /**
     * Gov-Test-Scenario for Trigger a BSAS, used for both UK and foreign
     * property. Null → DEFAULT, which succeeds. Useful values for testing
     * LibreMTD's handling of failures: OBLIGATIONS_NOT_MET,
     * ACCOUNTING_PERIOD_NOT_ENDED, NO_ACCOUNTING_PERIOD, OUTSIDE_AMENDMENT_WINDOW.
     */
    val sandboxBsasTriggerScenario: String? by lazy {
        System.getenv("HMRC_SANDBOX_BSAS_TRIGGER_SCENARIO")?.takeIf { it.isNotBlank() }
    }

    /**
     * Gov-Test-Scenario for the UK property BSAS GET
     * (Retrieve a UK Property Business Source Adjustable Summary).
     * Null → DEFAULT (404, no data; the flow proceeds without a UK adjustment step).
     * Useful values:
     *   UK_PROPERTY_PROFIT  — success response with profit figures
     *   UK_PROPERTY_LOSS    — success response with loss figures
     */
    val sandboxBsasUkPropGetScenario: String? by lazy {
        System.getenv("HMRC_SANDBOX_BSAS_UKPROP_GET_SCENARIO")?.takeIf { it.isNotBlank() }
    }

    /**
     * Gov-Test-Scenario for the UK property BSAS POST
     * (Submit UK Property Accounting Adjustments).
     * Null → DEFAULT (sandbox accepts the submission and returns 200).
     * The POST endpoint has a separate scenario table from the GET;
     * UK_PROPERTY_PROFIT is not valid here. ALREADY_ADJUSTED,
     * SUMMARY_STATUS_SUPERSEDED and RESULTING_VALUE_NOT_PERMITTED are useful for
     * testing LibreMTD's messages.
     */
    val sandboxBsasUkPropPostScenario: String? by lazy {
        System.getenv("HMRC_SANDBOX_BSAS_UKPROP_POST_SCENARIO")?.takeIf { it.isNotBlank() }
    }

    /**
     * Gov-Test-Scenario for the foreign property BSAS GET
     * (Retrieve a Foreign Property Business Source Adjustable Summary).
     * Null → DEFAULT (404, no data; the flow proceeds without a foreign adjustment step).
     * Useful values:
     *   FOREIGN_PROPERTY_PROFIT  — success response with profit figures
     *   FOREIGN_PROPERTY_LOSS    — success response with loss figures
     * Full scenario table:
     * https://developer.service.hmrc.gov.uk/api-documentation/docs/api/service/self-assessment-bsas-api/7.0/oas/page#tag/Foreign-property-business
     */
    val sandboxBsasForeignPropGetScenario: String? by lazy {
        System.getenv("HMRC_SANDBOX_BSAS_FOREIGNPROP_GET_SCENARIO")?.takeIf { it.isNotBlank() }
    }

    /**
     * Gov-Test-Scenario for the foreign property BSAS POST
     * (Submit Foreign Property Accounting Adjustments).
     * Null → DEFAULT (sandbox accepts the submission and returns 200).
     * The POST endpoint has a separate scenario table from the GET;
     * FOREIGN_PROPERTY_PROFIT is not valid here. ALREADY_ADJUSTED,
     * SUMMARY_STATUS_SUPERSEDED, PROPERTY_ID_MISMATCH and
     * RESULTING_VALUE_NOT_PERMITTED are useful for testing.
     */
    val sandboxBsasForeignPropPostScenario: String? by lazy {
        System.getenv("HMRC_SANDBOX_BSAS_FOREIGNPROP_POST_SCENARIO")?.takeIf { it.isNotBlank() }
    }

    /**
     * Gov-Test-Scenario for the final declaration POST.
     * Null → DEFAULT (simulates success, returns 204).
     */
    val sandboxFinalDeclScenario: String? by lazy {
        System.getenv("HMRC_SANDBOX_FINAL_DECL_SCENARIO")?.takeIf { it.isNotBlank() }
    }

}
