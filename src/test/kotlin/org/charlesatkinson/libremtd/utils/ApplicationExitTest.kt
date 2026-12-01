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

import javafx.stage.Stage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.testfx.api.FxRobot
import org.testfx.framework.junit5.ApplicationExtension

/**
 * Platform.exit() cannot be called in a test, so every test passes its own
 * exit action which records that it was called. Runs against a real JavaFX
 * display, like ReadOnlyLabelsTest. The stages are created, shown and hidden
 * on the JavaFX thread through robot.interact.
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
}
