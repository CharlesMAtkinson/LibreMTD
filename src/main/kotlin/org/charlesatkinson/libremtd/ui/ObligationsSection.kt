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

package org.charlesatkinson.libremtd.ui

import javafx.application.Platform
import javafx.beans.property.SimpleObjectProperty
import javafx.geometry.Pos
import javafx.scene.control.Button
import javafx.scene.control.Label
import javafx.scene.control.TableCell
import javafx.scene.control.TableColumn
import javafx.scene.control.TableView
import javafx.scene.layout.HBox
import javafx.scene.layout.VBox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mu.KotlinLogging
import org.charlesatkinson.libremtd.database.*
import org.charlesatkinson.libremtd.network.*
import org.charlesatkinson.libremtd.security.TokenStore
import org.charlesatkinson.libremtd.ui.components.*
import org.charlesatkinson.libremtd.utils.ApiResult
import org.charlesatkinson.libremtd.utils.Config

private val logger = KotlinLogging.logger {}

/**
 * Shows HMRC's quarterly obligations for a tax year. The table is fetched
 * live from HMRC each time and is never stored in the database.
 */
class ObligationsSection(
    private val scope:              CoroutineScope,
    private val userId:             Int,
    private val settingsRepository: SettingsRepository,
    private val getApiClient:       suspend () -> HmrcApiClient?,
    private val getContext:         () -> ClientContext,
) {
    private val isSandbox: Boolean = Config.hmrcSandbox

    /** Minimum time "Refreshing…" stays on screen before being replaced by
     *  the outcome message, so a fast reply doesn't flash past unnoticed. */
    private val minRefreshDisplayMs = 3_000L

    lateinit var table:  TableView<Obligation>
        private set
    private lateinit var status: Label

    /** Read-only snapshot for other sections (e.g. final declaration). */
    fun currentObligations(): List<Obligation> =
        if (::table.isInitialized) table.items.toList() else emptyList()

    /**
     * The column's value is the whole obligation, not its label, so that
     * sorting can go by date. Sorting the label text would put January
     * before July.
     */
    private fun periodColumn() = TableColumn<Obligation, Obligation>("Period").apply {
        prefWidth = 240.0
        setCellValueFactory { SimpleObjectProperty(it.value) }
        setCellFactory {
            object : TableCell<Obligation, Obligation>() {
                override fun updateItem(item: Obligation?, empty: Boolean) {
                    super.updateItem(item, empty)
                    text = if (empty || item == null) null else item.displayLabel
                }
            }
        }
        comparator = obligationOrder
    }

    fun build(taxYear: String): VBox {
        table = TableView<Obligation>().apply {
            prefHeight = 160.0
            minHeight  = 160.0
            placeholder = wrappingLabel("Connect to HMRC to load obligations")
            columns.addAll(
                periodColumn(),
                TableColumn<Obligation, String>("Due").apply {
                    prefWidth = 100.0
                    setCellValueFactory { it.value.due.toObservable() }
                },
                TableColumn<Obligation, String>("Status").apply {
                    prefWidth = 90.0
                    setCellValueFactory { it.value.status.name.toObservable() }
                },
            )
        }

        status = wrappingLabel("").apply { styleClass.add("hint-label") }

        val refreshBtn = Button("Refresh").apply {
            styleClass.add("secondary-action-button")
            setOnAction { refresh(taxYear) }
        }

        return buildSection(
            title    = "Quarterly obligations – $taxYear",
            infoText = "HMRC's record of which quarterly submissions it has received for this tax year. " +
                    "All four quarters must show Fulfilled before you can make a final declaration. " +
                    "This table refreshes automatically when you change tax year, submit, or revisit " +
                    "this pane, as well as when you click Refresh.",
            rows = listOf(
                HBox(8.0).apply {
                    alignment = Pos.CENTER_LEFT
                    children.addAll(refreshBtn, status)
                },
                table,
            ),
        ).also {
            VBox.setVgrow(it, javafx.scene.layout.Priority.NEVER)
        }
    }

    fun refresh(taxYear: String) {
        if (!TokenStore.isConnected()) {
            logger.info { "ObligationsSection.refresh: skipped – not connected" }
            return
        }

        // Shown the instant a refresh starts, on the FX thread regardless of
        // which thread called refresh(). Held on screen for at least
        // minRefreshDisplayMs below. Updating the *table* is never delayed,
        // only this status text, so the message has time to be read even
        // when the underlying fetch (e.g. HMRC's sandbox) returns almost
        // instantly.
        Platform.runLater {
            status.text = "Refreshing…"
            status.setStatusStyle("hint-label")
        }
        val refreshStartedAt = System.currentTimeMillis()

        suspend fun showStatusAfterMinDisplay(text: String, styleClass: String) {
            val elapsed = System.currentTimeMillis() - refreshStartedAt
            if (elapsed < minRefreshDisplayMs) delay(minRefreshDisplayMs - elapsed)
            Platform.runLater {
                status.text = text
                status.setStatusStyle(styleClass)
            }
        }

        val testScenario = if (isSandbox) Config.sandboxObligationsScenario else null
        if (isSandbox && testScenario != null) {
            logger.info { "ObligationsSection.refresh: using Gov-Test-Scenario=$testScenario" }
        }

        scope.launch {
            val settings = withContext(Dispatchers.IO) { settingsRepository.load(userId) }
            val nino = settings?.nino?.takeIf { it.isNotBlank() } ?: run {
                logger.warn { "ObligationsSection.refresh: skipped – NINO not set" }
                showStatusAfterMinDisplay("NINO not set – go to Settings", "status-error")
                return@launch
            }
            val client = getApiClient() ?: run {
                logger.warn { "ObligationsSection.refresh: skipped – API client returned null" }
                showStatusAfterMinDisplay("Could not connect – check Settings", "status-error")
                return@launch
            }

            val fromDate = taxYearStart(taxYear)
            val toDate   = taxYearEnd(taxYear)

            logger.info { "ObligationsSection.refresh: fetching for $taxYear ($fromDate to $toDate)" }

            val result = ObligationsClient(client).fetchObligations(
                nino         = nino,
                fromDate     = fromDate,
                toDate       = toDate,
                context      = getContext(),
                testScenario = testScenario,
            )

            when (result) {
                is ApiResult.Failure -> {
                    showStatusAfterMinDisplay("Could not load obligations: ${result.message}", "status-error")
                }
                is ApiResult.Success -> {
                    val obligations = result.data

                    // Table updates immediately: no reason to hold this back
                    // while the status message's minimum display time
                    // finishes elapsing.
                    Platform.runLater { table.items.setAll(obligations) }

                    val fulfilled = obligations.count { it.status == ObligationStatus.Fulfilled }
                    showStatusAfterMinDisplay(
                        "$fulfilled of ${obligations.size} quarters fulfilled",
                        if (fulfilled == obligations.size) "status-success" else "hint-label",
                    )
                }
            }
        }
    }
}
