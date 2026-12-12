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

import org.charlesatkinson.libremtd.utils.PendingHmrcWork
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Tests of the wording of the dialogue which holds up quitting and logging out. No JavaFX is needed. */
class CloseGuardMessageTest {

    private fun snapshot(labels: List<String> = emptyList(), unnamed: Int = 0) =
        PendingHmrcWork.Snapshot(labels, unnamed)

    private val leaving = "could leave HMRC holding something that LibreMTD has no record of."

    // ── Named entries ─────────────────────────────────────────────────────────

    @Test
    fun `one named entry is listed with the firm warning`() {
        val message = pendingWorkMessage(GuardedAction.Quit, snapshot(listOf("Final declaration for 2026-27")))

        assertTrue(message.contains("LibreMTD is still working with HMRC:"), message)
        assertTrue(message.contains("  Final declaration for 2026-27"), message)
        assertTrue(message.contains("Quitting now $leaving"), message)
        assertTrue(message.contains("LibreMTD will stay open"), message)
    }

    @Test
    fun `several named entries are all listed, in order`() {
        val message = pendingWorkMessage(
            GuardedAction.Quit,
            snapshot(listOf("Final declaration for 2026-27", "UK property submission for 2026-27")),
        )

        val first  = message.indexOf("Final declaration for 2026-27")
        val second = message.indexOf("UK property submission for 2026-27")
        assertTrue(first in 0 until second, message)
    }

    @Test
    fun `unnamed entries are not mentioned when there are named ones`() {
        val message = pendingWorkMessage(GuardedAction.Quit, snapshot(listOf("Final declaration for 2026-27"), unnamed = 2))

        assertFalse(message.contains("waiting for"), message)
        assertFalse(message.contains("An HMRC request"), message)
        assertFalse(message.contains("2 requests"), message)
    }

    // ── Unnamed entries only ──────────────────────────────────────────────────

    @Test
    fun `one unnamed entry says it is only waiting for a reply and a submission is the concern`() {
        val message = pendingWorkMessage(GuardedAction.Quit, snapshot(unnamed = 1))

        assertTrue(message.contains("LibreMTD is waiting for a reply from HMRC."), message)
        assertTrue(message.contains("quitting now loses nothing"), message)
        assertTrue(message.contains("wait, because quitting now $leaving"), message)
        assertFalse(message.contains("still working with HMRC"), message)
    }

    @Test
    fun `several unnamed entries are counted`() {
        val message = pendingWorkMessage(GuardedAction.Quit, snapshot(unnamed = 3))

        assertTrue(message.contains("LibreMTD is waiting for replies from HMRC to 3 requests."), message)
    }

    // ── Nothing pending ───────────────────────────────────────────────────────

    @Test
    fun `nothing pending says so`() {
        assertEquals("No HMRC work is in progress.", pendingWorkMessage(GuardedAction.Quit, snapshot()))
    }

    // ── Logging out ───────────────────────────────────────────────────────────

    @Test
    fun `logging out uses its own words for a named entry`() {
        val message = pendingWorkMessage(GuardedAction.LogOut, snapshot(listOf("Final declaration for 2026-27")))

        assertTrue(message.contains("Logging out now $leaving"), message)
        assertTrue(message.contains("you will stay logged in"), message)
        assertFalse(message.contains("Quitting"), message)
    }

    @Test
    fun `logging out uses its own words for an unnamed entry, in lower case mid-sentence`() {
        val message = pendingWorkMessage(GuardedAction.LogOut, snapshot(unnamed = 1))

        assertTrue(message.contains("logging out now loses nothing"), message)
        assertTrue(message.contains("wait, because logging out now $leaving"), message)
        assertTrue(message.contains("you will stay logged in"), message)
    }

    // ── The buttons and the snapshot ──────────────────────────────────────────

    @Test
    fun `the buttons are worded for what the user is doing`() {
        assertEquals("Keep LibreMTD open", GuardedAction.Quit.keepButtonText)
        assertEquals("Quit anyway", GuardedAction.Quit.proceedButtonText)
        assertEquals("Stay logged in", GuardedAction.LogOut.keepButtonText)
        assertEquals("Log out anyway", GuardedAction.LogOut.proceedButtonText)
    }

    @Test
    fun `a snapshot is empty only when it has no named and no unnamed entries`() {
        assertTrue(snapshot().isEmpty)
        assertFalse(snapshot(listOf("x")).isEmpty)
        assertFalse(snapshot(unnamed = 1).isEmpty)
    }
}
