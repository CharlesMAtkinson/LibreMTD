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

package org.charlesatkinson.libremtd.utils

import javafx.application.Platform
import javafx.stage.Stage
import mu.KotlinLogging

private val logger = KotlinLogging.logger {}

/**
 * Makes closing [stage] quit the application.
 *
 * JavaFX normally exits only when the LAST window closes, so a Help window
 * or an HMRC authorisation window left open would keep the process alive
 * after the main window was closed. The process would then go on holding
 * the per-user instance lock and the database.
 *
 * When [stage] is hidden, [beforeExit] runs first (for tidying up windows
 * which should end cleanly), then [exit]. [exit] runs even if [beforeExit]
 * throws, because failing to quit is worse than failing to tidy.
 *
 * [exit] defaults to Platform.exit(), which closes every remaining window
 * and then calls Application.stop(). It is a parameter so that a test can
 * observe it without ending the test JVM.
 *
 * This replaces any handler already set with setOnHidden on [stage].
 * Call it on the JavaFX thread.
 */
fun exitWhenClosed(
    stage: Stage,
    beforeExit: () -> Unit = {},
    exit: () -> Unit = { Platform.exit() },
) {
    stage.setOnHidden {
        try {
            beforeExit()
        } catch (e: Exception) {
            logger.error(e) { "Tidying up before exit failed; exiting anyway" }
        } finally {
            exit()
        }
    }
}