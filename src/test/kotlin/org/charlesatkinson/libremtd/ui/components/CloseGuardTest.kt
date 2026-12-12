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

import javafx.scene.Scene
import javafx.scene.control.Button
import javafx.scene.layout.StackPane
import javafx.stage.Stage
import javafx.stage.Window
import org.charlesatkinson.libremtd.utils.PendingHmrcWork
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.testfx.api.FxRobot
import org.testfx.framework.junit5.ApplicationExtension
import org.testfx.util.WaitForAsyncUtils

/**
 * Tests of the dialogue itself. Runs against a real JavaFX display, like
 * ApplicationExitTest. Each test uses its own PendingHmrcWork, and always
 * releases the work it begins, which also closes any dialogue left showing.
 *
 * The buttons are fired (Button.fire) and not clicked with the mouse, so the
 * tests do not depend on where the dialogue appears on the screen.
 *
 * The owner stage is given a scene, as the main window always has one: a
 * dialogue whose owner has no scene cannot be shown.
 */
@ExtendWith(ApplicationExtension::class)
class CloseGuardTest {

    private fun <T> onFx(robot: FxRobot, block: () -> T): T {
        var result: Any? = null
        robot.interact { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun newOwner(robot: FxRobot): Stage {
        val owner = onFx(robot) {
            Stage().apply { scene = Scene(StackPane(), 300.0, 200.0) }
        }
        robot.interact { owner.show() }
        return owner
    }

    private fun dialogCount(robot: FxRobot): Int = onFx(robot) {
        Window.getWindows().count { it.isShowing && (it as? Stage)?.title == PENDING_WORK_TITLE }
    }

    private fun fireButton(robot: FxRobot, text: String) {
        val button = onFx(robot) {
            Window.getWindows()
                .filter { it.isShowing && (it as? Stage)?.title == PENDING_WORK_TITLE }
                .flatMap { it.scene.root.lookupAll(".button").toList() }
                .filterIsInstance<Button>()
                .first { it.text == text }
        }
        robot.interact { button.fire() }
        WaitForAsyncUtils.waitForFxEvents()
    }

    @Test
    fun `nothing pending means the caller may go ahead and no dialogue is shown`(robot: FxRobot) {
        val work   = PendingHmrcWork()
        val owner  = newOwner(robot)
        var proceeded = false

        val clear = onFx(robot) { CloseGuard.check(owner, GuardedAction.Quit, work, proceed = { proceeded = true }) }

        assertTrue(clear)
        assertEquals(0, dialogCount(robot))
        assertFalse(proceeded)
        robot.interact { owner.hide() }
    }

    @Test
    fun `pending work holds the caller up with one dialogue, which closes itself when the work ends`(robot: FxRobot) {
        val work  = PendingHmrcWork()
        val owner = newOwner(robot)
        var proceeded = false
        val id = work.begin("Final declaration for 2026-27")

        val clear = onFx(robot) { CloseGuard.check(owner, GuardedAction.Quit, work, proceed = { proceeded = true }) }
        WaitForAsyncUtils.waitForFxEvents()

        assertFalse(clear)
        assertEquals(1, dialogCount(robot))

        work.end(id)
        WaitForAsyncUtils.waitForFxEvents()

        assertEquals(0, dialogCount(robot))
        assertFalse(proceeded, "a dialogue which closes itself must not run proceed")
        robot.interact { owner.hide() }
    }

    @Test
    fun `a second check while the dialogue is showing does not open another`(robot: FxRobot) {
        val work  = PendingHmrcWork()
        val owner = newOwner(robot)
        val id = work.begin("Final declaration for 2026-27")

        onFx(robot) { CloseGuard.check(owner, GuardedAction.Quit, work, proceed = {}) }
        WaitForAsyncUtils.waitForFxEvents()
        val second = onFx(robot) { CloseGuard.check(owner, GuardedAction.Quit, work, proceed = {}) }
        WaitForAsyncUtils.waitForFxEvents()

        assertFalse(second)
        assertEquals(1, dialogCount(robot))

        work.end(id)
        WaitForAsyncUtils.waitForFxEvents()
        robot.interact { owner.hide() }
    }

    @Test
    fun `the anyway button closes the dialogue and runs proceed`(robot: FxRobot) {
        val work  = PendingHmrcWork()
        val owner = newOwner(robot)
        var proceeded = false
        val id = work.begin("Final declaration for 2026-27")

        onFx(robot) { CloseGuard.check(owner, GuardedAction.Quit, work, proceed = { proceeded = true }) }
        WaitForAsyncUtils.waitForFxEvents()

        fireButton(robot, "Quit anyway")

        assertTrue(proceeded)
        assertEquals(0, dialogCount(robot))

        work.end(id)
        robot.interact { owner.hide() }
    }

    @Test
    fun `the keep button closes the dialogue and does not run proceed`(robot: FxRobot) {
        val work  = PendingHmrcWork()
        val owner = newOwner(robot)
        var proceeded = false
        val id = work.begin("Final declaration for 2026-27")

        onFx(robot) { CloseGuard.check(owner, GuardedAction.Quit, work, proceed = { proceeded = true }) }
        WaitForAsyncUtils.waitForFxEvents()

        fireButton(robot, "Keep LibreMTD open")

        assertFalse(proceeded)
        assertEquals(0, dialogCount(robot))

        work.end(id)
        robot.interact { owner.hide() }
    }

    @Test
    fun `logging out is worded with its own buttons`(robot: FxRobot) {
        val work  = PendingHmrcWork()
        val owner = newOwner(robot)
        var proceeded = false
        val id = work.begin("Final declaration for 2026-27")

        onFx(robot) { CloseGuard.check(owner, GuardedAction.LogOut, work, proceed = { proceeded = true }) }
        WaitForAsyncUtils.waitForFxEvents()

        fireButton(robot, "Log out anyway")

        assertTrue(proceeded)

        work.end(id)
        robot.interact { owner.hide() }
    }
}
