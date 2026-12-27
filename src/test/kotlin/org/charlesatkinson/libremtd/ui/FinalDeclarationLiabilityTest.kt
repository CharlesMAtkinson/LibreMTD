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

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FinalDeclarationLiabilityTest {

    @Test
    fun `the message names the tax year and says nothing has been submitted`() {
        val message = liabilityFailedMessage("2026-27", "HMRC returned HTTP 404")

        assertTrue(message.contains("2026-27"), message)
        assertTrue(message.contains("Nothing has been submitted"), message)
        assertTrue(message.contains("cannot go on"), message)
    }

    @Test
    fun `the message includes HMRC's reason without the white space round it`() {
        val message = liabilityFailedMessage("2026-27", "  HMRC returned HTTP 404  ")

        assertTrue(message.contains("\n\nHMRC returned HTTP 404\n\n"), message)
    }

    @Test
    fun `the message explains Retry and Cancel`() {
        val message = liabilityFailedMessage("2026-27", "why")

        assertTrue(message.contains("Retry"), message)
        assertTrue(message.contains("Cancel"), message)
        assertTrue(message.contains("does not ask HMRC for a new calculation"), message)
    }

    @Test
    fun `the message does not offer to make the declaration`() {
        assertFalse(liabilityFailedMessage("2026-27", "why").contains("Confirm and submit"))
    }
}
