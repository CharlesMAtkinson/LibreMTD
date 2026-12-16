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

import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.LocalDateTime

class FinalDeclarationConnectionTest {

    private val now      = LocalDateTime.of(2026, 12, 15, 10, 0)
    private val required = Duration.ofMinutes(30)

    @Test
    fun `no problem when the connection lasts long enough`() {
        assertNull(connectionProblem(now.plusMinutes(31), now, required))
    }

    @Test
    fun `no problem when it lasts exactly the required time`() {
        assertNull(connectionProblem(now.plusMinutes(30), now, required))
    }

    @Test
    fun `a problem when the connection is too short, naming the time it ends`() {
        val problem = connectionProblem(now.plusMinutes(29), now, required)

        assertNotNull(problem)
        assertTrue(problem!!.message.contains("10:29"), problem.message)
        assertTrue(problem.message.contains("30 minutes"), problem.message)
    }

    @Test
    fun `a problem when not connected`() {
        val problem = connectionProblem(null, now, required)

        assertNotNull(problem)
        assertTrue(problem!!.title.contains("Not Connected"), problem.title)
    }
}
