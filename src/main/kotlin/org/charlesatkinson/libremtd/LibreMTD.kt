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

package org.charlesatkinson.libremtd

import javafx.application.Application
import javafx.scene.Scene
import javafx.scene.image.Image
import javafx.stage.Stage
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import mu.KotlinLogging
import org.charlesatkinson.libremtd.database.Database
import org.charlesatkinson.libremtd.security.AuthorisationWindow
import org.charlesatkinson.libremtd.ui.HelpWindow
import org.charlesatkinson.libremtd.ui.LoginScreen
import org.charlesatkinson.libremtd.ui.components.CloseGuard
import org.charlesatkinson.libremtd.ui.components.GuardedAction
import org.charlesatkinson.libremtd.utils.AppPaths
import org.charlesatkinson.libremtd.utils.Config
import org.charlesatkinson.libremtd.utils.PendingHmrcWork
import org.charlesatkinson.libremtd.utils.SessionInstanceLock
import org.charlesatkinson.libremtd.utils.enforceLogFilePermissions
import org.charlesatkinson.libremtd.utils.exitWhenClosed
import org.charlesatkinson.libremtd.utils.scheduleLogFilePermissionEnforcement

private val logger = KotlinLogging.logger {}

/**
 * How long stop() waits for HMRC work still in progress (a call, and the
 * local recording of its result) before it cancels everything and closes
 * the database. The main window has already gone by then, so the user does
 * not see the wait.
 */
private const val SHUTDOWN_GRACE_MILLIS = 3_000L

class LibreMTD : Application() {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun start(primaryStage: Stage) {
        logger.info { "Starting LibreMTD version ${Config.VERSION}" }
        logger.info { "Log directory: ${AppPaths.logDir}" }
        logger.info { "Data directory: ${AppPaths.dataDir}" }
        logger.info { "Lock directory: ${AppPaths.locksDir}" }
        logger.info { "Database file: ${AppPaths.dbPath}" }
        logger.info { "Device ID file: ${AppPaths.deviceIdFile}" }
        logger.info { "Licence ID file: ${AppPaths.licenceIdFile}" }

        try {
            // Fix up log file permissions now, and keep fixing them
            // periodically in case the app is left running across a
            // daily log rollover. LoginScreen also calls this straight
            // after a login, when that user's log file is first created.
            enforceLogFilePermissions(AppPaths.logDir)
            scheduleLogFilePermissionEnforcement(AppPaths.logDir)

            // Initialize database
            Database.init(AppPaths.dbPath)
            logger.info { "Database initialized successfully" }

            // Create login screen
            val loginScreen = LoginScreen(primaryStage, applicationScope)
            val scene = Scene(loginScreen.root, 900.0, 600.0)

            val cssPath = javaClass.getResource("/styles/application.css")?.toExternalForm()
                ?: throw IllegalStateException("CSS file not found: /styles/application.css")
            scene.stylesheets.add(cssPath)

            val greenCssPath = javaClass.getResource("/styles/green-theme.css")?.toExternalForm()
                ?: throw IllegalStateException("CSS file not found: /styles/green-theme.css")
            scene.stylesheets.add(greenCssPath)

            primaryStage.apply {
                title = "LibreMTD - Making Tax Digital"
                this.scene = scene
                minWidth = 800.0
                minHeight = 600.0

                // Load window icons – JavaFX picks the closest size for each context
                listOf(16, 32, 48, 128, 256).forEach { size ->
                    val path = "icons/libremtd-$size.png"
                    val stream = Thread.currentThread().contextClassLoader.getResourceAsStream(path)
                    if (stream != null) {
                        icons.add(Image(stream))
                    } else {
                        logger.warn { "Icon not found: $path" }
                    }
                }

                show()
            }

            // Closing the main window quits LibreMTD, whatever other
            // windows are open. The primary stage is reused for the login
            // screen and the main window, and is never hidden for any other
            // reason, so "main window closed" and "quit" mean the same thing.
            // The two explicit closes let the authorisation flow end as
            // cancelled, and are the same two that a log out makes.
            // Platform.exit() then closes any other window and calls stop().
            //
            // confirmClose is asked first, when the user closes the window.
            // While HMRC work is in progress it shows a dialogue and vetoes
            // the close; if the user chooses "Quit anyway" the dialogue hides
            // the stage itself, which skips the veto and goes straight to the
            // exit below. See CloseGuard.
            exitWhenClosed(
                primaryStage,
                beforeExit = {
                    logger.info { "Main window closed, so quitting" }
                    HelpWindow.close()
                    AuthorisationWindow.closeIfOpen()
                },
                confirmClose = {
                    CloseGuard.check(primaryStage, GuardedAction.Quit) { primaryStage.hide() }
                },
            )

            logger.info { "Application started successfully" }

        } catch (e: Exception) {
            logger.error(e) { "Failed to start application" }
            throw e
        }
    }

    override fun stop() {
        logger.info { "Shutting down LibreMTD" }

        // Give HMRC work already in progress a chance to finish, including
        // the local recording of its result, before the database is closed
        // and the scope cancelled. A call which has been sent cannot be
        // recalled, so this is the last chance to record what HMRC did.
        try {
            if (!PendingHmrcWork.shared.awaitIdle(SHUTDOWN_GRACE_MILLIS)) {
                val pending = PendingHmrcWork.shared.snapshot()
                logger.warn {
                    "HMRC work was still in progress after ${SHUTDOWN_GRACE_MILLIS} ms, so shutting down anyway: " +
                            "${pending.labels} (unnamed: ${pending.anonymousCount})"
                }
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }

        // The operating system would release the lock at process exit
        // anyway; releasing it explicitly just makes the intent visible.
        SessionInstanceLock.release()
        Database.close()
        applicationScope.cancel()
        super.stop()
    }
}

fun main() {
    Application.launch(LibreMTD::class.java)
}
