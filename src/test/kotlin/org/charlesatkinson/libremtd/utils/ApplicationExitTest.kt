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

import javafx.event.Event
import javafx.stage.Stage
import javafx.stage.WindowEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.testfx.api.FxRobot
import org.testfx.framework.junit5.ApplicationExtension

/**
 * Platform.exit() cannot be called in a test, so every test passes its own
 * exit action which records that it was called. Runs against a real JavaFX
 * display, like ReadOnlyLabelsTest. The stages are created, shown and hidden
 * on the JavaFX thread through robot.interact.
 *
 * A user closing the window is simulated by firing a WINDOW_CLOSE_REQUEST
 * event at the stage. JavaFX's own handling of that event runs as part of
 * the same dispatch: if no handler consumes the event, it hides the stage
 * and then consumes the event itself. So whether the event was consumed
 * cannot tell a veto from an allowed close. A veto is recognised by the
 * stage still showing and nothing having exited, and an allowed close by the
 * stage having been hidden and exit having run.
 */
@ExtendWith(ApplicationExtension::class)
class ApplicationExitTest {

    private fun showAll(robot: FxRobot, vararg stages: Stage) =
        robot.interact { stages.forEach { it.show() } }

    private fun hide(robot: FxRobot, stage: Stage) =
        robot.interact { stage.hide() }

    private fun newStage(robot: FxRobot): Stage {
        lateinit var stage: Stage
        robot.interact { stage = Stage() }
        return stage
    }

    /** Fires a close request at [stage], as if the user had closed its window. */
    private fun fireCloseRequest(robot: FxRobot, stage: Stage) {
        robot.interact {
            Event.fireEvent(stage, WindowEvent(stage, WindowEvent.WINDOW_CLOSE_REQUEST))
        }
    }

    @Test
    fun `hiding the stage calls exit exactly once`(robot: FxRobot) {
        val events = mutableListOf<String>()
        val main = newStage(robot)
        robot.interact { exitWhenClosed(main, exit = { events += "exit" }) }
        showAll(robot, main)

        hide(robot, main)

        assertEquals(listOf("exit"), events)
    }

    @Test
    fun `exit is not called while the stage is merely shown`(robot: FxRobot) {
        val events = mutableListOf<String>()
        val main = newStage(robot)
        robot.interact { exitWhenClosed(main, exit = { events += "exit" }) }

        showAll(robot, main)

        assertEquals(emptyList<String>(), events)
        hide(robot, main)
    }

    @Test
    fun `hiding a different stage does not call exit`(robot: FxRobot) {
        val events = mutableListOf<String>()
        val main  = newStage(robot)
        val other = newStage(robot)
        robot.interact { exitWhenClosed(main, exit = { events += "exit" }) }
        showAll(robot, main, other)

        hide(robot, other)

        assertEquals(emptyList<String>(), events)
        hide(robot, main)
    }

    @Test
    fun `exit is called even when another stage is still open`(robot: FxRobot) {
        val events = mutableListOf<String>()
        val main  = newStage(robot)
        val other = newStage(robot)
        robot.interact { exitWhenClosed(main, exit = { events += "exit" }) }
        showAll(robot, main, other)

        hide(robot, main)

        assertEquals(listOf("exit"), events)
        hide(robot, other)
    }

    @Test
    fun `beforeExit runs before exit`(robot: FxRobot) {
        val events = mutableListOf<String>()
        val main = newStage(robot)
        robot.interact {
            exitWhenClosed(main, beforeExit = { events += "tidy" }, exit = { events += "exit" })
        }
        showAll(robot, main)

        hide(robot, main)

        assertEquals(listOf("tidy", "exit"), events)
    }

    @Test
    fun `exit is still called when beforeExit throws`(robot: FxRobot) {
        val events = mutableListOf<String>()
        val main = newStage(robot)
        robot.interact {
            exitWhenClosed(
                main,
                beforeExit = { throw IllegalStateException("simulated failure") },
                exit = { events += "exit" },
            )
        }
        showAll(robot, main)

        hide(robot, main)

        assertEquals(listOf("exit"), events)
    }

    // ── The veto ──────────────────────────────────────────────────────────────

    @Test
    fun `a vetoed close request leaves the stage showing, and nothing exits`(robot: FxRobot) {
        val events = mutableListOf<String>()
        val main = newStage(robot)
        robot.interact {
            exitWhenClosed(
                main,
                beforeExit   = { events += "tidy" },
                confirmClose = { events += "asked"; false },
                exit         = { events += "exit" },
            )
        }
        showAll(robot, main)

        fireCloseRequest(robot, main)

        assertTrue(main.isShowing)
        assertEquals(listOf("asked"), events)
        hide(robot, main)
    }

    @Test
    fun `an allowed close request hides the stage and exits`(robot: FxRobot) {
        val events = mutableListOf<String>()
        val main = newStage(robot)
        robot.interact {
            exitWhenClosed(
                main,
                beforeExit   = { events += "tidy" },
                confirmClose = { events += "asked"; true },
                exit         = { events += "exit" },
            )
        }
        showAll(robot, main)

        fireCloseRequest(robot, main)

        assertFalse(main.isShowing)
        assertEquals(listOf("asked", "tidy", "exit"), events)
    }

    @Test
    fun `by default a close request is allowed`(robot: FxRobot) {
        val events = mutableListOf<String>()
        val main = newStage(robot)
        robot.interact { exitWhenClosed(main, exit = { events += "exit" }) }
        showAll(robot, main)

        fireCloseRequest(robot, main)

        assertFalse(main.isShowing)
        assertEquals(listOf("exit"), events)
    }

    @Test
    fun `a confirmClose which throws lets the close go ahead`(robot: FxRobot) {
        val events = mutableListOf<String>()
        val main = newStage(robot)
        robot.interact {
            exitWhenClosed(
                main,
                confirmClose = { throw IllegalStateException("simulated failure") },
                exit         = { events += "exit" },
            )
        }
        showAll(robot, main)

        fireCloseRequest(robot, main)

        assertFalse(main.isShowing)
        assertEquals(listOf("exit"), events)
    }

    @Test
    fun `hiding the stage from code never asks confirmClose`(robot: FxRobot) {
        val events = mutableListOf<String>()
        val main = newStage(robot)
        robot.interact {
            exitWhenClosed(
                main,
                confirmClose = { events += "asked"; false },
                exit         = { events += "exit" },
            )
        }
        showAll(robot, main)

        hide(robot, main)

        assertEquals(listOf("exit"), events)
    }

    @Test
    fun `after a veto, hiding the stage still exits`(robot: FxRobot) {
        val events = mutableListOf<String>()
        val main = newStage(robot)
        robot.interact {
            exitWhenClosed(
                main,
                beforeExit   = { events += "tidy" },
                confirmClose = { events += "asked"; false },
                exit         = { events += "exit" },
            )
        }
        showAll(robot, main)
        fireCloseRequest(robot, main)

        hide(robot, main)

        assertEquals(listOf("asked", "tidy", "exit"), events)
    }
}
