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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class NotRecordedMessageTest {

    @Test
    fun `the message says what HMRC accepted and why recording failed`() {
        assertEquals(
            "HMRC accepted the UK property submission for 2026-27, but LibreMTD could not record that: disk full\n\n" +
                    "LibreMTD and HMRC may now disagree. The details are in the log.",
            notRecordedMessage("the UK property submission for 2026-27", "disk full"),
        )
    }

    @Test
    fun `a missing error is described as unknown`() {
        assertEquals(
            "HMRC accepted the ending of 1 High Street, but LibreMTD could not record that: unknown error\n\n" +
                    "LibreMTD and HMRC may now disagree. The details are in the log.",
            notRecordedMessage("the ending of 1 High Street", null),
        )
    }
}
