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

package org.charlesatkinson.libremtd.ui

import javafx.geometry.Insets
import javafx.scene.Node
import javafx.scene.control.*
import javafx.scene.layout.BorderPane
import javafx.scene.layout.VBox
import mu.KotlinLogging
import org.charlesatkinson.libremtd.ui.components.attachCopyContextMenu
import org.charlesatkinson.libremtd.ui.components.hintLabel
import org.charlesatkinson.libremtd.ui.components.UiPreferences
import org.charlesatkinson.libremtd.ui.components.normalizeText
import org.charlesatkinson.libremtd.ui.components.wrappingLabel


private val logger = KotlinLogging.logger {}

private const val SOURCE_URL = "https://github.com/CharlesMAtkinson/LibreMTD"

class HelpPane(
    private val userId: Int,
    initialTopic: Topic = Topic.Introduction
) : BorderPane() {
    private val prefs = UiPreferences(userId)

    enum class Topic(val label: String) {
        Introduction("Introduction"),
        // OVERVIEW
        Dashboard("Dashboard"),
        TaxSummary("Tax summary"),
        // INCOME
        IncomeDividends("Dividends"),
        IncomeUkProperty("UK property"),
        IncomeForeignProperty("Foreign property"),
        IncomeSavings("Savings"),
        // EXPENSES
        ExpensesUkProperty("UK property"),
        ExpensesForeignProperty("Foreign property"),
        // PROPERTIES
        Manage("Manage"),
       // HMRC
        HmrcSettings("Settings"),
        HmrcConnect("Connect"),
        HmrcSubmissions("Submissions"),
        // File
        ExportImport("Export and import"),
        // LibreMTD settings
        LibreMtdSettings("Settings"),
        // About
        About("About LibreMTD"),
    }

    /** A sidebar entry is either a selectable topic or a non-selectable section label. */
    private sealed class SidebarItem {
        data class TopicItem(val topic: Topic) : SidebarItem()
        data class SectionLabel(val text: String) : SidebarItem()
    }

    private val sidebarItems: List<SidebarItem> = listOf(
        SidebarItem.TopicItem(Topic.Introduction),
        SidebarItem.SectionLabel("OVERVIEW"),
        SidebarItem.TopicItem(Topic.Dashboard),
        SidebarItem.TopicItem(Topic.TaxSummary),
        SidebarItem.SectionLabel("INCOME"),
        SidebarItem.TopicItem(Topic.IncomeDividends),
        SidebarItem.TopicItem(Topic.IncomeUkProperty),
        SidebarItem.TopicItem(Topic.IncomeForeignProperty),
        SidebarItem.TopicItem(Topic.IncomeSavings),
        SidebarItem.SectionLabel("EXPENSES"),
        SidebarItem.TopicItem(Topic.ExpensesUkProperty),
        SidebarItem.TopicItem(Topic.ExpensesForeignProperty),
        SidebarItem.SectionLabel("PROPERTIES"),
        SidebarItem.TopicItem(Topic.Manage),
        SidebarItem.SectionLabel("HMRC"),
        SidebarItem.TopicItem(Topic.HmrcSettings),
        SidebarItem.TopicItem(Topic.HmrcConnect),
        SidebarItem.TopicItem(Topic.HmrcSubmissions),
        SidebarItem.SectionLabel(""),   // spacer before File
        SidebarItem.SectionLabel("File"),
        SidebarItem.TopicItem(Topic.ExportImport),
        SidebarItem.SectionLabel("Settings"),
        SidebarItem.TopicItem(Topic.LibreMtdSettings),
        SidebarItem.SectionLabel(""),   // spacer before About
        SidebarItem.SectionLabel("About"),
        SidebarItem.TopicItem(Topic.About),
    )

    private val topicList = ListView<SidebarItem>().apply {
        items.addAll(sidebarItems)
        prefWidth = 200.0
        minWidth  = 160.0
        cellFactory = javafx.util.Callback {
            object : ListCell<SidebarItem>() {
                override fun updateItem(item: SidebarItem?, empty: Boolean) {
                    super.updateItem(item, empty)
                    text  = null
                    style = ""
                    graphic = null
                    isDisable = false

                    if (empty || item == null) return

                    when (item) {
                        is SidebarItem.TopicItem -> {
                            text = item.topic.label
                        }
                        is SidebarItem.SectionLabel -> {
                            text      = item.text
                            style     = "-fx-font-size: 10px; -fx-font-weight: bold; " +
                                    "-fx-text-fill: #888888; -fx-padding: 8 0 2 4;"
                            isDisable = true   // not selectable
                        }
                    }
                }
            }
        }
    }

    private val contentArea = ScrollPane().apply {
        isFitToWidth  = true
        isFitToHeight = true
        minHeight     = 0.0
        padding = Insets(16.0)
    }

    init {
        // Wire selection - skip section labels (they are disabled but guard anyway)
        topicList.selectionModel.selectedItemProperty().addListener { _, _, item ->
            if (item is SidebarItem.TopicItem) showTopic(item.topic)
        }

        left   = topicList
        center = contentArea

        minHeight = 0.0
        maxHeight = Double.MAX_VALUE

        // Resolve initial topic: prefer constructor arg, else last saved, else Introduction.
        // A saved name which is no longer a topic (such as the removed
        // "Allowances") matches nothing and so falls back to Introduction.
        val startTopic = initialTopic.takeIf { it != Topic.Introduction }
            ?: prefs.lastHelpTopic
                ?.let { name -> Topic.entries.firstOrNull { it.name == name } }
            ?: Topic.Introduction

        selectTopic(startTopic)
    }

    /**
     * Switches the pane to show [topic], updating the sidebar selection to match.
     * Public so a host such as HelpWindow can retarget an already-open HelpPane
     * (e.g. bringing the window to front on a different topic) without rebuilding it.
     */
    fun selectTopic(topic: Topic) {
        val index = sidebarItems.indexOfFirst {
            it is SidebarItem.TopicItem && it.topic == topic
        }.takeIf { it >= 0 } ?: 0

        if (topicList.selectionModel.selectedIndex == index) {
            // Selection unchanged - the listener above won't fire, so show explicitly.
            showTopic(topic)
        } else {
            topicList.selectionModel.select(index)
        }
    }

    private fun showTopic(topic: Topic) {
        contentArea.content = when (topic) {
            Topic.Introduction  -> buildIntroductionPane()
            Topic.Dashboard     -> buildPlaceholderPane("Dashboard",
                "The Dashboard gives an at-a-glance view of your estimated tax liability, " +
                        "next submission deadline, and how many quarterly updates you have submitted.")
            Topic.TaxSummary    -> buildPlaceholderPane("Tax summary",
                "Tax summary retrieves HMRC's latest calculation of your Income Tax and " +
                        "National Insurance contributions for the selected tax year.")
            Topic.IncomeDividends -> buildPlaceholderPane("Dividends income)",normalizeText(
                """
                     Record dividend income for the tax year. Dividends are reported to HMRC annually.
                     {NL}{NL}
                     The pane has three sections. UK dividends from companies and funds covers cash
                     dividends from UK companies and dividends from UK unit trusts and OEICs (shown on 
                     fund platform tax certificates). UK dividends – special types covers stock dividends 
                     (shares received instead of cash), redeemable shares, bonus issues of securities, and 
                     close company loans written off – these arise in unusual circumstances. Foreign 
                     dividends covers dividends from overseas companies and dividend income received 
                     whilst abroad; each entry is per country and requires the taxable amount; other fields 
                     are optional.
                     {NL}{NL}
                     Dividends within your annual dividend allowance are not taxable but must still be 
                     reported. The allowance has been £500 since April 2024.
                  """
            ))
            Topic.IncomeUkProperty -> buildPlaceholderPane("UK property income",
                "Record rental income for each property and period.")
            Topic.IncomeForeignProperty -> buildPlaceholderPane("Foreign property income",
                "Record rental income for each property and period.")
            Topic.IncomeSavings  -> buildPlaceholderPane("Savings income",
                "Record interest from bank accounts, building societies, and other savings sources.")
            Topic.ExpensesUkProperty      -> buildPlaceholderPane("UK property expenses",
                "Record allowable property expenses such as repairs, insurance, and agent fees.  " +
                        "The consolidated expenses scheme is not supported so all expenses are assigned " +
                        "to a category.")
            Topic.ExpensesForeignProperty      -> buildPlaceholderPane("Foreign property expenses",
                "Record allowable property expenses such as repairs, insurance, and agent fees.  " +
                        "The consolidated expenses scheme is not supported so all expenses are assigned " +
                        "to a category.")
            Topic.Manage    -> buildPlaceholderPane("Manage properties",
                "Add and manage the rental properties you report under MTD ITSA.")
            Topic.HmrcSettings      -> buildPlaceholderPane("HMRC settings",
                "Configure your HMRC Client ID, client secret, and National Insurance number (NINO).")
            Topic.HmrcConnect   -> buildPlaceholderPane("Connect to HMRC",
                "Authorise LibreMTD to communicate with HMRC. " +
                        "The resulting access token is valid for four hours. " +
                        "To discard the access token, click the Disconnect button.")
            Topic.HmrcSubmissions   -> buildPlaceholderPane("Submissions",
                "Submit quarterly updates and the final declaration to HMRC.")
            Topic.ExportImport  -> buildExportImportPane()
            Topic.LibreMtdSettings -> buildPlaceholderPane("LibreMTD settings", "Select the LibreMTD theme")
            Topic.About         -> buildAboutPane()
        }
        prefs.lastHelpTopic = topic.name
    }

    // ── Topic content builders ────────────────────────────────────────────────

    private fun buildPlaceholderPane(title: String, description: String): Node =
        VBox(14.0).apply {
            padding = Insets(8.0)
            children.addAll(
                heading(title),
                body(description),
            )
        }

    private fun buildIntroductionPane(): Node =
        VBox(14.0).apply {
            padding = Insets(8.0)
            children.addAll(
                heading("LibreMTD – introduction"),
                body(
                    "LibreMTD is free and open-source software (FOSS) for submitting " +
                            "quarterly updates and final declarations to HMRC under " +
                            "Making Tax Digital for Income Tax Self Assessment (MTD ITSA)."
                ),
                subheading("What LibreMTD supports"),
                body("Property income – record rental income and allowable expenses for " +
                        "UK and foreign property lettings.  " +
                        "The property income allowance and rent-a-room schemes are not supported."
                ),
                body("Dividend income – record dividends received from UK and overseas companies."),
                body("Savings income – record interest from UK bank and building society accounts."),
                body("Submissions – submit quarterly updates for 6 April to 5 April tax years " +
                        "and the final declaration directly to HMRC."),
                subheading("Copying user interface text"),
                body("Text in this window and dynamic text such as error messages may be copied by " +
                        "context clicking the text and choosing Copy.  The whole of the text is copied."),
                subheading("Platform"),
                body("LibreMTD is developed and tested on Linux.  Your home directory must be on " +
                        "a local file system, not NFS: the lock which keeps each user to one window, " +
                        "and SQLite's own locking, are not reliable on NFS."),
                subheading("One window per user"),
                body("Each LibreMTD user can be logged in to one LibreMTD window at a time.  " +
                        "Different users can have windows open at the same time.  If a window or the " +
                        "computer crashes there is nothing to clean up: the lock is released " +
                        "automatically."),
                subheading("Files"),
                body("Log directory: \$XDG_STATE_HOME/LibreMTD/log, normally ~/.local/state/LibreMTD/log.  " +
                        "The directory and the log files can be read only by you, because log files " +
                        "can contain sensitive data such as your NINO and UTR."),
                body("Log files: app.log before login and after logout, and <user name>.log while " +
                        "a user is logged in.  Characters in a user name other than letters, digits, " +
                        "full stops, hyphens and underscores are replaced by underscores in the file name."),
                body("Old log files: a log file holds one day's messages.  The first time something " +
                        "is logged to it on a later day, it is renamed with its date added to the " +
                        "name and a new file with the original name is started.  At the same moment, " +
                        "log files with that name which are older than 365 days are deleted.  This " +
                        "happens only to a log file which is being written to, so the log files of a " +
                        "user who does not log in again are left exactly as they are.  You can " +
                        "delete them yourself."),
                body("Database directory: \$XDG_DATA_HOME/LibreMTD, normally ~/.local/share/LibreMTD.  " +
                        "The database is app.db there.  The directory can be read only by you."),
                body("Lock files: \$XDG_DATA_HOME/LibreMTD/locks, normally ~/.local/share/LibreMTD/locks.  " +
                        "There is one per user.  They are never deleted and are safe to ignore.  " +
                        "They are kept beside the database rather than in \$XDG_RUNTIME_DIR, " +
                        "which the system may empty when you log out of the computer."),
                body("WebView directory: \$XDG_STATE_HOME/LibreMTD/webview, normally " +
                        "~/.local/state/LibreMTD/webview.  The window in which you sign in to HMRC " +
                        "keeps its browser storage in a separate sub-directory for each LibreMTD " +
                        "user, named after the user in the same way as the log file (for example " +
                        "webview/alice), so what HMRC's sign-in pages remember is not shared " +
                        "between LibreMTD users.  The directory can be read only by you.  " +
                        "It is safe to delete while LibreMTD is not running: you will just have " +
                        "to sign in to HMRC again.  An earlier version of LibreMTD used " +
                        "~/.org.charlesatkinson.libremtd.LibreMTD instead, which you can delete."),
                body("Device ID: /var/tmp/LibreMTD-deviceId"),
                body("Licence ID: /var/tmp/LibreMTD-licenceId"),
                body("The device ID and licence ID files are shared by every Linux user of the " +
                        "computer.  HMRC's fraud prevention headers require them to stay the same " +
                        "from one run to the next."),
                subheading("Free and open source (FOSS)"),
                body("LibreMTD is distributed under the GNU General Public License v3 (GPL-3.0). " +
                        "You are free to use, study, modify and redistribute it. The source code is available at:"),
                hyperlink(SOURCE_URL),
                subheading("Disclaimer"),
                body("LibreMTD is independent software. It is not affiliated with, endorsed by, " +
                        "or supported by HMRC. Tax rules change – always verify your figures and " +
                        "submission obligations against current guidance on gov.uk. " +
                        "LibreMTD does not provide tax advice."),
            )
        }

    private fun buildExportImportPane(): Node =
        VBox(14.0).apply {
            padding = Insets(8.0)
            children.addAll(
                heading("Export and import"),
                body("Entries can be exported to a spreadsheet, added to or changed there, and " +
                        "imported back. Spreadsheet data entry is often quicker than the entry " +
                        "forms in LibreMTD."),
                subheading("Exporting to a spreadsheet"),
                body("Use File > Export spreadsheet. Choose one table, or all tables in one file, " +
                        "and the tax year. For the property tables you can export all properties " +
                        "or just one. The tables are Income (dividends), Income (dividends, " +
                        "special), Income (dividends, foreign), Income (property, UK), Income " +
                        "(property, foreign), Income (savings), Expenses (property, UK) and " +
                        "Expenses (property, foreign). Each becomes one sheet, with the same " +
                        "columns as the table in LibreMTD. Amounts are in pounds, which is why " +
                        "the amount headings end with (£)."),
                body("Click 'Export to .xlsx spreadsheet', then accept or modify the file name " +
                        "and choose a destination folder."),
                subheading("Changing the spreadsheet"),
                body("Open the file in LibreOffice Calc, Microsoft Excel or any compatible " +
                        "application and change it however you like. Rows which were exported " +
                        "have an id value. To delete an entry, delete all the other cells in its " +
                        "row. To change an entry, change its other cell(s). To add an entry, " +
                        "create a new row with no id. You may delete any sheets you do not need. " +
                        "Do not add, remove or reorder columns: the importer finds columns by " +
                        "name. Bad values are reported when you import."),
                subheading("Importing from a spreadsheet"),
                body("Use File > Import spreadsheet and choose the tax year, then the file. " +
                        "Every sheet LibreMTD recognises by name is imported. Every date must " +
                        "fall inside the selected tax year, which must not have been finally " +
                        "declared. Either the whole file is imported or nothing is, and any " +
                        "problems are listed with their sheet and row number."),
                body("Entries are never overwritten. A changed entry replaces the old one, which " +
                        "is marked as superseded in the database for audit purposes. New rows " +
                        "which match an existing entry on every field are listed, and you can " +
                        "skip them, insert them anyway, or cancel."),
                subheading("Typical workflow"),
                body(
                    "1. Export the tables you want for the tax year.\n" +
                            "2. Add, change and delete rows in the spreadsheet, and save it.\n" +
                            "3. Import the spreadsheet and fix any reported problems.\n" +
                            "4. Check the entries in LibreMTD."
                ),
            )
        }

    private fun buildAboutPane(): Node {
        val props = loadBuildProperties()
        return VBox(14.0).apply {
            padding = Insets(8.0)
            children.addAll(
                heading("About LibreMTD"),
                infoRow("Version",  props.getProperty("version",   "development build")),
                infoRow("Built",    props.getProperty("buildDate", "unknown")),
                infoRow("Kotlin",   KotlinVersion.CURRENT.toString()),
                infoRow("JVM",      System.getProperty("java.version")),
                infoRow("OS",       "${System.getProperty("os.name")} ${System.getProperty("os.version")}"),
                Separator(),
                body("Source code and issue tracker:"),
                hyperlink(SOURCE_URL),
                Separator(),
                subheading("Licence"),
                body("LibreMTD is distributed under the GNU General Public License v3."),
                hyperlink("https://www.gnu.org/licenses/gpl-3.0.html"),
            )
        }
    }

    // ── Widget helpers ────────────────────────────────────────────────────────
    //
    // Every piece of text is a wrappingLabel (directly, or via hintLabel), which
    // carries the standard right-click > Copy menu, so all the help text is
    // copyable.

    private fun heading(text: String)    = wrappingLabel(text).apply { style = "-fx-font-size: 18px; -fx-font-weight: bold;" }
    private fun subheading(text: String) = wrappingLabel(text).apply { style = "-fx-font-size: 13px; -fx-font-weight: bold;" }
    private fun body(text: String)       = hintLabel(text).apply {
        isWrapText = true
        maxWidth   = Double.MAX_VALUE
        prefWidth = 1.0
        style = "-fx-font-size: 12px;"
    }
    private fun infoRow(key: String, value: String) = wrappingLabel("$key:  $value")

    private fun hyperlink(url: String) = Hyperlink(url).apply {
        setOnAction { openUrl(url) }
        tooltip = Tooltip(url)
        attachCopyContextMenu(this)
    }

    private fun openUrl(url: String) {
        Thread {
            try {
                ProcessBuilder("xdg-open", url)
                    .redirectErrorStream(true)
                    .start()
            } catch (e: Exception) {
                logger.warn { "Could not open $url: ${e.message}" }
            }
        }.apply { isDaemon = true }.start()
    }

    private fun loadBuildProperties(): java.util.Properties {
        val props = java.util.Properties()
        try { javaClass.getResourceAsStream("/build.properties")?.use { props.load(it) } }
        catch (e: Exception) { logger.warn { "Could not load build.properties: ${e.message}" } }
        return props
    }
}