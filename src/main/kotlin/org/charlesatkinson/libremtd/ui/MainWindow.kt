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

import javafx.animation.Animation
import javafx.animation.KeyFrame
import javafx.animation.Timeline
import javafx.application.Platform
import javafx.beans.binding.Bindings
import javafx.collections.ListChangeListener
import javafx.event.ActionEvent
import javafx.event.EventHandler
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.layout.*
import javafx.stage.Screen
import javafx.stage.Stage
import javafx.util.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mu.KotlinLogging
import org.charlesatkinson.libremtd.database.SettingsRepository
import org.charlesatkinson.libremtd.database.User
import org.charlesatkinson.libremtd.network.ClientContext
import org.charlesatkinson.libremtd.network.HmrcApiClient
import org.charlesatkinson.libremtd.network.ScreenInfo
import org.charlesatkinson.libremtd.security.AuthorisationWindow
import org.charlesatkinson.libremtd.security.FraudPreventionHeaders
import org.charlesatkinson.libremtd.security.OAuth2Handler
import org.charlesatkinson.libremtd.security.TokenStore
import org.charlesatkinson.libremtd.utils.Config
import org.charlesatkinson.libremtd.ui.components.CloseGuard
import org.charlesatkinson.libremtd.ui.components.Dialogs
import org.charlesatkinson.libremtd.ui.components.GuardedAction
import org.charlesatkinson.libremtd.ui.components.RefreshableRoot
import org.charlesatkinson.libremtd.ui.components.ThemeManager
import org.charlesatkinson.libremtd.ui.components.UiPreferences
import org.charlesatkinson.libremtd.ui.components.UiTheme
import org.charlesatkinson.libremtd.ui.components.wrappingLabel
import javafx.scene.control.MenuItem
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val logger = KotlinLogging.logger {}

enum class MtdConnectionStatus {
    Disconnected, Authenticating, Connected, Error
}

/**
 * [label] is the full descriptive text – used for the status bar ("Viewing: ...")
 * and anywhere else a fully-qualified destination name is needed.
 * [navLabel] is the short text shown on the sidebar button itself, where the
 * enclosing section header (INCOME / EXPENSES / PROPERTIES / etc.) already
 * supplies context, so it defaults to [label] and is only overridden where a
 * shorter form is needed to fit the sidebar width.
 */
enum class NavDestination(val label: String, val navLabel: String = label) {
    // AboutLibreMTD("About LibreMTD"),
    Dashboard("Dashboard"),
    DividendIncome("Income (dividends)", navLabel = "Dividends"),
    ExpensesPropertyUk("Expenses (property, UK)", navLabel = "UK property"),
    ExpensesPropertyForeign("Expenses (property, foreign)", navLabel = "Foreign property"),
    ExportSpreadsheet("Export spreadsheet"),
    HmrcConnect("Connect"),
    HmrcLinks("HMRC links"),
    ImportSpreadsheet("Import spreadsheet"),
    IncomePropertyUk("Income (property, UK)", navLabel = "UK property"),
    IncomePropertyForeign("Income (property, foreign)", navLabel = "Foreign property"),
    Properties("Properties", navLabel = "Manage"),
    SavingsIncome("Income (savings)", navLabel = "Savings"),
    Settings("Settings"),
    Submissions("Submissions"),
    TaxSummary("Tax summary"),
}

// Destinations whose panes must not be cached because they depend on
// connection / settings state that may change between visits.
private val UNCACHED_DESTINATIONS = setOf(NavDestination.HmrcConnect)

/**
 * The status bar message to show after navigating to [dest]. Normally
 * "Viewing: <label>", but the Connect pane, visited while an HMRC
 * authorisation window is open, keeps saying that authentication is in
 * progress: otherwise the "Viewing" message would replace it, as the pane
 * is rebuilt on every visit.
 *
 * A top-level function so it can be unit tested without the JavaFX toolkit.
 */
internal fun navigationStatusText(dest: NavDestination, authorising: Boolean): String =
    if (dest == NavDestination.HmrcConnect && authorising) AUTHENTICATING_STATUS_TEXT
    else "Viewing: ${dest.label}"

private val UNTIL_FORMAT = DateTimeFormatter.ofPattern("HH:mm")

/** The status bar indicator while connected to HMRC. */
internal fun connectedStatusText(until: LocalDateTime?): String =
    if (until == null) "● Connected" else "● Connected until ${until.format(UNTIL_FORMAT)}"

/**
 * The panes which list entries from the database. They load their entries
 * once, when built, and are then cached, so anything which changes entries
 * behind their backs (currently only a spreadsheet import) must discard
 * them – see [discardCachedPanes] – so that the next visit builds them
 * afresh from the database.
 */
internal val ENTRY_DESTINATIONS = setOf(
    NavDestination.DividendIncome,
    NavDestination.IncomePropertyUk,
    NavDestination.IncomePropertyForeign,
    NavDestination.SavingsIncome,
    NavDestination.ExpensesPropertyUk,
    NavDestination.ExpensesPropertyForeign,
)

/**
 * The panes which read the user's properties once, when built: the four
 * property income and expenses panes (for their property selector) and the
 * export pane (for its property filter). They must be discarded whenever the
 * Properties pane changes a property, so the next visit sees the change. The
 * dividends and savings panes are deliberately not included: they have no
 * property selector, and discarding them would lose a half-typed form for
 * no reason.
 */
internal val PROPERTY_DEPENDENT_DESTINATIONS = setOf(
    NavDestination.IncomePropertyUk,
    NavDestination.IncomePropertyForeign,
    NavDestination.ExpensesPropertyUk,
    NavDestination.ExpensesPropertyForeign,
    NavDestination.ExportSpreadsheet,
)

/**
 * Removes the panes for [dests] from [cache], if present, so that
 * [resolvePane] rebuilds them on their next visit. Generic, like
 * [resolvePane], so it can be unit tested without a live Stage/Scene.
 */
internal fun <D> discardCachedPanes(
    cache: MutableMap<D, javafx.scene.Node>,
    dests: Set<D>,
) {
    dests.forEach { cache.remove(it) }
}

/**
 * Resolves the pane to show for [dest]: builds a fresh pane for
 * destinations in [uncached], otherwise reuses a pane from [cache] –
 * building and caching it on first visit.
 *
 * When a pane is reused from [cache] (i.e. this is NOT its first visit)
 * and it is a [RefreshableRoot], [RefreshableRoot.refresh] is called so
 * that data which may have changed since the pane was originally built –
 * for example, HMRC periods fetched later from a different pane – is
 * picked up. A freshly built pane is deliberately not also refreshed
 * immediately, since its own construction already loaded whatever data
 * existed at that moment; refreshing it again straight away would be
 * redundant.
 *
 * This fixes the bug where, e.g., IncomePropertyUkPane's PeriodSelector
 * only ever loaded periods once, at first visit – visiting Submissions
 * afterwards (which fetches and persists periods from HMRC) had no way to
 * reach an already-cached IncomePropertyUkPane, so it kept showing
 * "No periods yet" even once periods genuinely existed. Previously the
 * only refresh trigger for cached panes was [MainWindow.notifyConnected],
 * which only fires once, right at the moment of a successful HMRC
 * connection – not on every later visit.
 *
 * Extracted as a standalone, generically-typed function (rather than
 * inlined in [MainWindow.navigateTo]) so it can be unit tested without a
 * live JavaFX Stage/Scene – see MainWindowPaneResolutionTest.
 */
internal fun <D> resolvePane(
    dest:     D,
    uncached: Set<D>,
    cache:    MutableMap<D, javafx.scene.Node>,
    build:    (D) -> javafx.scene.Node,
): javafx.scene.Node {
    if (dest in uncached) return build(dest)

    val wasAlreadyCached = cache.containsKey(dest)
    val pane = cache.getOrPut(dest) { build(dest) }
    if (wasAlreadyCached && pane is RefreshableRoot) {
        pane.refresh()
    }
    return pane
}

/**
 * @param onLogOut Called on the JavaFX thread when the user chooses File >
 *                 Log out, after this window has cleared its own state
 *                 (tokens, API client, pane cache). The caller (LoginScreen)
 *                 puts the login screen back and releases the instance lock.
 *                 If HMRC work is in progress, the user is first asked
 *                 whether to wait (see CloseGuard), so this may be called
 *                 later than the menu choice, or not at all.
 */
class MainWindow(
    private val scope:              CoroutineScope,
    private val stage:              Stage,
    private val user:               User,
    private val settingsRepository: SettingsRepository = SettingsRepository(),
    private val initialMtdStatus:   MtdConnectionStatus = MtdConnectionStatus.Disconnected,
    private val onLogOut:           () -> Unit,
) {
    private val prefs = UiPreferences(user.id)
    val root: BorderPane = BorderPane().apply {
        styleClass.add("main-root")
    }

    private var currentNav: NavDestination = NavDestination.Dashboard

    private val statusLabel    = wrappingLabel("Ready")
    private val mtdStatusLabel = wrappingLabel("● Disconnected").apply {
        styleClass.add("mtd-status-disconnected")
    }

    private val contentArea = BorderPane().apply {
        padding = Insets(20.0)
    }

    private val fraudPrevention = FraudPreventionHeaders()
    private var apiClient: HmrcApiClient? = null

    // The screens of the device, for Gov-Client-Screens. JavaFX's Screen must
    // be read on the JavaFX thread, but currentClientContext() can be called
    // from other threads, so the screens are copied here, on the JavaFX
    // thread, at start-up and again whenever the set of screens changes.
    @Volatile
    private var screenSnapshot: List<ScreenInfo> = emptyList()

    private val screensListener = ListChangeListener<Screen> { refreshScreenSnapshot() }

    // Pane cache: built once, reused on subsequent visits.
    // Destinations in UNCACHED_DESTINATIONS are excluded and rebuilt every time.
    private val paneCache = mutableMapOf<NavDestination, javafx.scene.Node>()

    // True once the user has logged out. A background sweep which is still
    // running then stops, and never reports to whoever logs in next.
    private var loggedOut = false

    // Asks HMRC about final declarations which LibreMTD has no record of,
    // after a connection to HMRC is made or restored. See FinalDeclarationSweep.
    private val declarationSweep = FinalDeclarationSweep(
        scope              = scope,
        userId             = user.id,
        settingsRepository = settingsRepository,
        getApiClient       = { ensureApiClient() },
        getContext         = { currentClientContext() },
        shouldContinue     = { !loggedOut },
        onFound            = { findings -> declarationsFound(findings) },
    )

    // What the status bar indicator shows. JavaFX thread only.
    private var mtdStatus = initialMtdStatus

    // Notices that the connection has run out: see checkConnection.
    private val connectionWatch = Timeline(
        KeyFrame(Duration.seconds(15.0), EventHandler<ActionEvent> { checkConnection() }),
    ).apply { cycleCount = Animation.INDEFINITE }

    private suspend fun ensureApiClient(): HmrcApiClient? {
        apiClient?.let { return it }

        val settings = withContext(Dispatchers.IO) {
            settingsRepository.load(user.id)
        }

        if (settings == null || settings.clientId.isBlank()) {
            setStatus("Enter Client ID and client secret in Settings first")
            return null
        }

        return HmrcApiClient(
            libreMtdUserId = user.id,
            isSandbox      = Config.hmrcSandbox,
            oauth2Handler  = OAuth2Handler(
                clientId     = settings.clientId,
                clientSecret = settings.clientSecret,
                prefs        = prefs,
                isSandbox    = Config.hmrcSandbox,
            ),
            fraudHeaders   = fraudPrevention,
        ).also { apiClient = it }
    }

    init {
        refreshScreenSnapshot()
        Screen.getScreens().addListener(screensListener)

        buildUI()
        connectionWatch.play()

        // A login which restored valid tokens is already connected to HMRC,
        // so ConnectPane will not report a connection for it.
        if (initialMtdStatus == MtdConnectionStatus.Connected) {
            declarationSweep.start()
        }
    }

    /**
     * Copies the device's screens into [screenSnapshot]. Width and height
     * are in the logical pixels JavaFX reports, and the scaling factor is
     * JavaFX's output scale for the screen. JavaFX thread only.
     */
    private fun refreshScreenSnapshot() {
        screenSnapshot = Screen.getScreens().map { screen ->
            ScreenInfo(
                width         = screen.bounds.width.roundToInt(),
                height        = screen.bounds.height.roundToInt(),
                scalingFactor = screen.outputScaleX,
            )
        }
    }

    private fun buildUI() {
        root.top    = buildMenuBar()
        root.left   = buildSidebar()
        root.bottom = buildStatusBar()

        val scroll = ScrollPane(contentArea).apply {
            isFitToWidth  = true
            isFitToHeight = false
            hbarPolicy    = ScrollPane.ScrollBarPolicy.NEVER
            vbarPolicy    = ScrollPane.ScrollBarPolicy.AS_NEEDED
            styleClass.add("edge-to-edge-scroll")
        }

        contentArea.minHeightProperty().bind(
            Bindings.createDoubleBinding(
                { scroll.viewportBounds.height },
                scroll.viewportBoundsProperty()
            )
        )

        root.center = scroll

        navigateTo(NavDestination.Dashboard)
    }

    private fun buildMenuBar(): MenuBar {
        val fileMenu = Menu("File").apply {
            items.addAll(
                MenuItem("Export spreadsheet").apply {
                    setOnAction { navigateTo(NavDestination.ExportSpreadsheet) }
                },
                MenuItem("Import spreadsheet").apply {
                    setOnAction { navigateTo(NavDestination.ImportSpreadsheet) }
                },
                SeparatorMenuItem(),
                MenuItem("Log out").apply {
                    setOnAction { handleLogOut() }
                },
            )
        }

        val settingsMenu = Menu("Settings").apply {
            val themeMenu = Menu("Theme").apply {
                val toggleGroup = ToggleGroup()
                UiTheme.entries.forEach { theme ->
                    items.add(RadioMenuItem(theme.label).apply {
                        this.toggleGroup = toggleGroup
                        isSelected = (prefs.theme == theme)
                        setOnAction {
                            val scene = parentMenu?.parentPopup?.ownerNode?.scene
                                ?: parentMenu?.parentMenu?.parentPopup?.ownerNode?.scene
                            if (scene != null) ThemeManager.switchTo(scene, theme, prefs)
                        }
                    })
                }
                setOnShown { applyMenuItemColors() }
            }

            items.add(themeMenu)
        }

        val helpMenu = Menu("Help").apply {
            items.addAll(
                MenuItem("LibreMTD help").apply {
                    setOnAction { HelpWindow.show(user.id, HelpPane.Topic.Introduction) }
                },
                MenuItem("HMRC links").apply {
                    setOnAction { navigateTo(NavDestination.HmrcLinks) }
                },
            )
        }

        val menuBar = MenuBar().apply {
            menus.addAll(fileMenu, settingsMenu, helpMenu)
        }

        listOf(fileMenu, settingsMenu, helpMenu).forEach { menu ->
            menu.setOnShown { applyMenuItemColors() }
        }

        return menuBar
    }

    private fun buildSidebar(): VBox {
        val sidebar = VBox(4.0).apply {
            padding   = Insets(12.0)
            prefWidth = 190.0
            styleClass.add("menu-bar")
        }

        val sectionLabel: (String) -> Label = { text ->
            wrappingLabel(text).apply {
                styleClass.setAll("menu")
                style   = "-fx-font-size: 10px; -fx-font-weight: bold;"
                padding = Insets(8.0, 0.0, 2.0, 4.0)
            }
        }

        fun navButton(dest: NavDestination) = Button(dest.navLabel).apply {
            maxWidth           = Double.MAX_VALUE
            isFocusTraversable = false
            styleClass.setAll("menu")
            setOnAction { navigateTo(dest) }
        }

        sidebar.children.addAll(
            wrappingLabel(user.username).apply {
                styleClass.add("menu")
                style   = "-fx-font-weight: bold; -fx-font-size: 13px;"
                padding = Insets(0.0, 0.0, 8.0, 4.0)
            },
            Separator(),
            sectionLabel("OVERVIEW"),
            navButton(NavDestination.Dashboard),
            navButton(NavDestination.TaxSummary),
            Separator(),
            sectionLabel("INCOME"),
            navButton(NavDestination.DividendIncome),
            navButton(NavDestination.IncomePropertyUk),
            navButton(NavDestination.IncomePropertyForeign),
            navButton(NavDestination.SavingsIncome),
            sectionLabel("EXPENSES"),
            navButton(NavDestination.ExpensesPropertyUk),
            navButton(NavDestination.ExpensesPropertyForeign),
            sectionLabel("PROPERTIES"),
            navButton(NavDestination.Properties),
            Separator(),
            sectionLabel("HMRC"),
            navButton(NavDestination.Settings),
            navButton(NavDestination.HmrcConnect),
            navButton(NavDestination.Submissions),
        )

        return sidebar
    }

    private fun buildStatusBar(): HBox {
        updateMtdStatus(initialMtdStatus)

        return HBox(12.0).apply {
            padding   = Insets(5.0, 10.0, 5.0, 10.0)
            styleClass.add("status-bar")
            alignment = Pos.CENTER_LEFT
            children.addAll(
                statusLabel,
                Region().apply { HBox.setHgrow(this, Priority.ALWAYS) },
                mtdStatusLabel,
            )
        }
    }

    private fun navigateTo(dest: NavDestination) {
        currentNav = dest
        try {
            val pane = resolvePane(dest, UNCACHED_DESTINATIONS, paneCache, ::buildFreshPane)
            contentArea.center = pane
            // Written after the pane is built, so it replaces anything the
            // pane wrote while being built. navigationStatusText takes that
            // into account for the Connect pane.
            setStatus(navigationStatusText(dest, AuthorisationWindow.isActive()))
        } catch (e: Exception) {
            logger.error(e) { "Failed to build pane for $dest" }
            setStatus("Error opening ${dest.label} – see log")
        }
    }

    private fun buildFreshPane(dest: NavDestination): javafx.scene.Node = when (dest) {
        // NavDestination.AboutLibreMTD          -> HelpPane(
        //    userId         = user.id,
        //    initialTopic   = HelpPane.Topic.About,
        // )
        NavDestination.Dashboard              -> DashboardPane().root
        NavDestination.DividendIncome         -> DividendIncomePane(
            scope          = scope,
            userId         = user.id,
            onStatusChange = { msg -> setStatus(msg) },
        ).root
        NavDestination.ExpensesPropertyUk     -> ExpensesPropertyUkPane(
            scope          = scope,
            userId         = user.id,
            onStatusChange = { msg -> setStatus(msg) },
        ).root
        NavDestination.ExpensesPropertyForeign -> ExpensesPropertyForeignPane(
            scope          = scope,
            userId         = user.id,
            onStatusChange = { msg -> setStatus(msg) },
        ).root
        NavDestination.ExportSpreadsheet      -> ExportSpreadsheetPane(
            scope          = scope,
            userId         = user.id,
            onStatusChange = { msg -> setStatus(msg) },
        ).root
        NavDestination.HmrcConnect            -> ConnectPane(
            scope              = scope,
            userId             = user.id,
            settingsRepository = settingsRepository,
            onStatusChange     = { msg -> setStatus(msg) },
            onMtdStatusChange  = { status ->
                updateMtdStatus(status)
                if (status == MtdConnectionStatus.Connected) {
                    notifyConnected()
                }
            },
        ).root
        NavDestination.HmrcLinks              -> HelpHmrcPane()
        NavDestination.ImportSpreadsheet      -> ImportSpreadsheetPane(
            scope          = scope,
            userId         = user.id,
            onStatusChange = { msg -> setStatus(msg) },
            onImported     = { discardCachedPanes(paneCache, ENTRY_DESTINATIONS) },
        ).root
        NavDestination.IncomePropertyUk       -> IncomePropertyUkPane(
            scope          = scope,
            userId         = user.id,
            onStatusChange = { msg -> setStatus(msg) },
        ).root
        NavDestination.IncomePropertyForeign  -> IncomePropertyForeignPane(
            scope          = scope,
            userId         = user.id,
            onStatusChange = { msg -> setStatus(msg) },
        ).root
        NavDestination.Properties             -> PropertiesPane(
            scope               = scope,
            userId              = user.id,
            settingsRepository  = settingsRepository,
            getApiClient        = { ensureApiClient() },
            getContext          = { currentClientContext() },
            onStatusChange      = { msg -> setStatus(msg) },
            onPropertiesChanged = { discardCachedPanes(paneCache, PROPERTY_DEPENDENT_DESTINATIONS) },
        ).root
        NavDestination.SavingsIncome          -> IncomeSavingsPane(
            scope          = scope,
            userId         = user.id,
            onStatusChange = { msg -> setStatus(msg) },
        ).root
        NavDestination.Settings               -> SettingsPane(
            scope              = scope,
            userId             = user.id,
            settingsRepository = settingsRepository,
            getApiClient       = { ensureApiClient() },
            getContext         = { currentClientContext() },
            onStatusChange     = { msg -> setStatus(msg) },
            onSettingsSaved    = {
                apiClient = null
                paneCache.remove(NavDestination.Submissions)
                paneCache.remove(NavDestination.TaxSummary)
            },
        ).root
        NavDestination.Submissions            -> SubmissionsPane(
            scope              = scope,
            userId             = user.id,
            settingsRepository = settingsRepository,
            getApiClient       = { ensureApiClient() },
            getContext         = { currentClientContext() },
            onStatusChange     = { msg -> setStatus(msg) },
        ).root
        NavDestination.TaxSummary             -> TaxSummaryPane(
            scope              = scope,
            userId             = user.id,
            settingsRepository = settingsRepository,
            getApiClient       = { ensureApiClient() },
            getContext         = { currentClientContext() },
            onStatusChange     = { msg -> setStatus(msg) },
        ).root
    }

    /**
     * Called when ConnectPane signals a successful HMRC connection. Calls
     * refresh() on every cached pane that needs to reload data not known
     * at construction time – periods and obligations, chiefly – regardless
     * of which pane it is, by looking for the shared RefreshableRoot
     * wrapper rather than checking each destination by name. It also starts
     * a sweep for final declarations which HMRC has and LibreMTD has no
     * record of.
     *
     * This complements – rather than duplicates – the refresh that
     * [resolvePane] now performs on every revisit to an already-cached
     * pane: this one covers panes that were already cached BEFORE the
     * connection succeeded (so they can pick up newly-available data
     * without the user needing to navigate away and back), while
     * [resolvePane]'s covers panes revisited after data has changed for
     * some other reason (e.g. periods fetched from a separate visit to
     * Submissions).
     */
    private fun notifyConnected() {
        paneCache.values.filterIsInstance<RefreshableRoot>().forEach { it.refresh() }
        declarationSweep.start()
    }

    /**
     * Called on the JavaFX thread when the sweep has found and recorded
     * final declarations. Each of those years is now locked, so the panes
     * which show whether a year is locked are discarded, and rebuilt at once
     * if one of them is on view (a half-typed form on it is lost, which is
     * right: that year can no longer be changed). Then the user is told, in
     * one pop-up.
     */
    private fun declarationsFound(findings: List<SweepFinding>) {
        if (loggedOut) return

        val stale = ENTRY_DESTINATIONS + NavDestination.Submissions
        discardCachedPanes(paneCache, stale)
        if (currentNav in stale) navigateTo(currentNav)

        setStatus("Final declaration found at HMRC for ${findings.joinToString { it.taxYear }}")
        sweepFoundMessage(findings)?.let { message ->
            Dialogs.showInfo(message, title = "Final declaration found at HMRC")
        }
    }

    fun setStatus(message: String) {
        Platform.runLater { statusLabel.text = message }
    }

    /**
     * Deletes an expired token, and changes the status bar from Connected
     * once no more HMRC actions may be started.
     */
    private fun checkConnection() {
        TokenStore.clearIfExpired(user.id)
        if (mtdStatus == MtdConnectionStatus.Connected && !TokenStore.isConnected()) {
            updateMtdStatus(MtdConnectionStatus.Disconnected)
            // The Connect pane is rebuilt, so that it offers Connect again.
            if (currentNav == NavDestination.HmrcConnect) navigateTo(currentNav)
        }
    }

    fun updateMtdStatus(status: MtdConnectionStatus) {
        Platform.runLater {
            mtdStatus = status
            mtdStatusLabel.text = when (status) {
                MtdConnectionStatus.Disconnected   -> "● Disconnected"
                MtdConnectionStatus.Authenticating -> "◌ Authenticating…"
                MtdConnectionStatus.Connected      -> connectedStatusText(TokenStore.connectedUntil())
                MtdConnectionStatus.Error          -> "● Error"
            }
            mtdStatusLabel.styleClass.removeIf { it.startsWith("mtd-status-") }
            mtdStatusLabel.styleClass.add(when (status) {
                MtdConnectionStatus.Connected      -> "mtd-status-connected"
                MtdConnectionStatus.Error          -> "mtd-status-error"
                MtdConnectionStatus.Authenticating -> "mtd-status-authenticating"
                MtdConnectionStatus.Disconnected   -> "mtd-status-disconnected"
            })
        }
    }

    /**
     * The File > Log out menu choice. If HMRC work is in progress, a
     * dialogue is shown instead (see CloseGuard): the log out happens only if
     * the user chooses "Log out anyway". Otherwise it happens straight away.
     */
    private fun handleLogOut() {
        val clear = CloseGuard.check(stage, GuardedAction.LogOut) { performLogOut() }
        if (clear) performLogOut()
    }

    /**
     * Clears everything this window holds for the user, then hands over to
     * [onLogOut], which replaces this window with the login screen.
     */
    private fun performLogOut() {
        loggedOut = true
        connectionWatch.stop()
        Screen.getScreens().removeListener(screensListener)
        TokenStore.clearMemory()
        apiClient = null
        paneCache.clear()
        onLogOut()
    }

    /**
     * The facts about the client which the fraud prevention headers need.
     * Safe to call from any thread: the screens come from [screenSnapshot],
     * not from JavaFX directly.
     */
    fun currentClientContext(): ClientContext =
        ClientContext(
            windowWidth  = stage.width.toInt(),
            windowHeight = stage.height.toInt(),
            screens      = screenSnapshot,
        )

    private fun currentThemeMenuItemColor(): javafx.scene.paint.Color = when (prefs.theme) {
        UiTheme.GREEN -> javafx.scene.paint.Color.web("#1a2e22")
        UiTheme.LIGHT -> javafx.scene.paint.Color.web("#212121")
        UiTheme.DARK  -> javafx.scene.paint.Color.web("#bbbbbb")
    }

    private fun applyMenuItemColors() {
        val color = currentThemeMenuItemColor()
        javafx.stage.Window.getWindows()
            .filterIsInstance<javafx.stage.PopupWindow>()
            .forEach { popup ->
                popup.scene?.root?.lookupAll(".menu-item")?.forEach { node ->
                    node.lookupAll(".label").forEach { labelNode ->
                        if (labelNode is javafx.scene.control.Labeled) {
                            labelNode.textFill = color
                        }
                    }
                }
            }
    }
}
