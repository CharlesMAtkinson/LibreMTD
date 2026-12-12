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

import javafx.application.Platform
import javafx.scene.control.Button
import javafx.scene.control.ButtonBar
import javafx.scene.control.ButtonType
import javafx.scene.control.Dialog
import javafx.scene.layout.Region
import javafx.stage.Stage
import mu.KotlinLogging
import org.charlesatkinson.libremtd.ui.components.Dialogs.applyAppIcons
import org.charlesatkinson.libremtd.utils.PendingHmrcWork

private val logger = KotlinLogging.logger {}

/** What the user is trying to do which the guard may hold up. */
enum class GuardedAction(
    internal val keepButtonText:    String,
    internal val proceedButtonText: String,
    /** Starts a sentence: "Quitting now could leave HMRC holding...". */
    internal val gerund:            String,
    /** Completes "This window closes by itself when the work has finished, and ...". */
    internal val afterwards:        String,
) {
    Quit("Keep LibreMTD open", "Quit anyway", "Quitting", "LibreMTD will stay open"),
    LogOut("Stay logged in", "Log out anyway", "Logging out", "you will stay logged in"),
}

internal const val PENDING_WORK_TITLE = "HMRC work in progress"

/**
 * The text of the dialogue shown when [action] is held up by [work].
 *
 * There are three cases:
 *
 *  - Named entries are pending: they are listed, and the warning is firm,
 *    because a named entry is something being submitted to HMRC. Unnamed
 *    entries (the backstop in HmrcApiClient) are not mentioned, because a
 *    named entry normally has an unnamed one inside it for the same call,
 *    and listing both would show the same work twice.
 *  - Only unnamed entries are pending: LibreMTD does not know why the
 *    request was made. It may only be asking HMRC for figures, which loses
 *    nothing if abandoned, so the wording says that, and still warns about
 *    a submission in case that is what it was.
 *  - Nothing is pending.
 *
 * Top-level and free of JavaFX so that the wording can be unit tested.
 */
internal fun pendingWorkMessage(action: GuardedAction, work: PendingHmrcWork.Snapshot): String {
    val leaving = "now could leave HMRC holding something that LibreMTD has no record of."

    if (work.labels.isNotEmpty()) {
        val what = work.labels.joinToString("\n") { "  $it" }
        return "LibreMTD is still working with HMRC:\n\n" +
                "$what\n\n" +
                "${action.gerund} $leaving This window closes by itself when the work has " +
                "finished, and ${action.afterwards}, so that you can read the outcome."
    }

    if (work.anonymousCount == 0) return "No HMRC work is in progress."

    val waiting = if (work.anonymousCount == 1)
        "LibreMTD is waiting for a reply from HMRC."
    else
        "LibreMTD is waiting for replies from HMRC to ${work.anonymousCount} requests."

    return "$waiting\n\n" +
            "If you were only asking HMRC for figures, such as a tax calculation or an " +
            "adjustable summary, ${action.gerund.lowercase()} now loses nothing. If you were " +
            "submitting something, wait, because ${action.gerund.lowercase()} $leaving\n\n" +
            "This window closes by itself when HMRC has replied, and ${action.afterwards}, " +
            "so that you can read the outcome."
}

/**
 * Holds up quitting or logging out while HMRC work is in progress.
 *
 * [check] returns true when nothing is pending, so the caller can go ahead.
 * Otherwise it returns false and shows a dialogue which waits for the work:
 *
 *  - when the work finishes, the dialogue closes itself and nothing else
 *    happens, so the user stays where they are and can read the outcome;
 *  - "Keep ... open" (the default button, and what Escape does) closes the
 *    dialogue and changes nothing;
 *  - the "... anyway" button closes the dialogue and then runs the caller's
 *    `proceed`.
 *
 * The dialogue is shown without blocking (show, not showAndWait), so it can
 * close itself. It is modal, so the main window cannot be used while it is
 * up. Only one is shown at a time.
 *
 * Call on the JavaFX thread.
 */
object CloseGuard {

    private var current: Dialog<ButtonType>? = null

    /**
     * @param owner   The window the dialogue belongs to.
     * @param action  What the user is trying to do, for the wording.
     * @param work    The registry to consult. A parameter so that a test can
     *                use its own.
     * @param proceed Run if the user chooses to go ahead despite pending work.
     * @return true if nothing is pending (the caller should go ahead itself);
     *         false if the dialogue is showing (the caller must not).
     */
    fun check(
        owner:   Stage,
        action:  GuardedAction,
        work:    PendingHmrcWork = PendingHmrcWork.shared,
        proceed: () -> Unit,
    ): Boolean {
        val snapshot = work.snapshot()
        if (snapshot.isEmpty) return true

        val existing = current
        if (existing != null) {
            // A second attempt while the dialogue is up, for example Alt+F4
            // on a window manager which lets a blocked window be closed.
            (existing.dialogPane.scene?.window as? Stage)?.toFront()
            return false
        }

        logger.warn {
            "${action.gerund} held up by HMRC work in progress: ${snapshot.labels} " +
                    "(unnamed: ${snapshot.anonymousCount})"
        }
        showWarning(owner, action, snapshot, work, proceed)
        return false
    }

    private fun showWarning(
        owner:    Stage,
        action:   GuardedAction,
        snapshot: PendingHmrcWork.Snapshot,
        work:     PendingHmrcWork,
        proceed:  () -> Unit,
    ) {
        val keepType    = ButtonType(action.keepButtonText, ButtonBar.ButtonData.CANCEL_CLOSE)
        val proceedType = ButtonType(action.proceedButtonText, ButtonBar.ButtonData.OTHER)

        val dialog = Dialog<ButtonType>().apply {
            initOwner(owner)
            title                = PENDING_WORK_TITLE
            headerText           = null
            dialogPane.content   = wrappingLabel(pendingWorkMessage(action, snapshot)).apply { maxWidth = 480.0 }
            dialogPane.minHeight = Region.USE_PREF_SIZE
            dialogPane.buttonTypes.addAll(keepType, proceedType)
            applyAppIcons()
        }

        // The safe choice is the default button, and has the focus, so a
        // stray Enter keeps LibreMTD open.
        val keepButton    = dialog.dialogPane.lookupButton(keepType) as Button
        val proceedButton = dialog.dialogPane.lookupButton(proceedType) as Button
        keepButton.isDefaultButton    = true
        proceedButton.isDefaultButton = false
        dialog.setOnShown { keepButton.requestFocus() }

        // Stops the idle watch below, so a dialogue which the user has
        // already closed is not closed a second time. Assigned after the
        // dialogue is shown.
        var stopWatching: () -> Unit = {}

        dialog.setOnHidden {
            stopWatching()
            current = null
            // The result is null when the dialogue closed itself because the
            // work finished, and keepType when the user chose to keep going.
            if (dialog.result == proceedType) {
                logger.warn { "${action.gerund} anyway, with HMRC work in progress" }
                proceed()
            }
        }

        current = dialog
        dialog.show()

        // The registry's listener runs on whichever thread finished the last
        // piece of work, so the dialogue is closed on the JavaFX thread.
        stopWatching = work.whenIdle {
            Platform.runLater { if (dialog.isShowing) dialog.close() }
        }
    }
}
