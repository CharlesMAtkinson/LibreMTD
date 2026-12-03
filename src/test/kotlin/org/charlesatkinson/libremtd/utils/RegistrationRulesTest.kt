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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RegistrationRulesTest {

    @Test
    fun `an untouched form shows no hint and cannot be submitted`() {
        assertEquals("", RegistrationRules.hint("", "", ""))
        assertFalse(RegistrationRules.canRegister("", "", ""))
    }

    @Test
    fun `a good name and matching long passwords can be submitted with no hint`() {
        assertEquals("", RegistrationRules.hint("alice", "Password1", "Password1"))
        assertTrue(RegistrationRules.canRegister("alice", "Password1", "Password1"))
    }

    @Test
    fun `a bad user name is named in the hint`() {
        val hint = RegistrationRules.hint("abc", "Password1", "Password1")

        assertEquals(UserNameRules.validate("abc"), hint)
        assertFalse(RegistrationRules.canRegister("abc", "Password1", "Password1"))
    }

    @Test
    fun `a short password is named in the hint`() {
        assertEquals(
            "The password must be at least 8 characters",
            RegistrationRules.hint("alice", "short", "short")
        )
        assertFalse(RegistrationRules.canRegister("alice", "short", "short"))
    }

    @Test
    fun `a password of exactly the minimum length is accepted`() {
        assertTrue(RegistrationRules.canRegister("alice", "12345678", "12345678"))
    }

    @Test
    fun `a mismatched confirmation is named in the hint`() {
        assertEquals(
            "The two passwords do not match",
            RegistrationRules.hint("alice", "Password1", "Password2")
        )
        assertFalse(RegistrationRules.canRegister("alice", "Password1", "Password2"))
    }

    @Test
    fun `an empty confirmation cannot be submitted but is not yet complained about`() {
        assertEquals("", RegistrationRules.hint("alice", "Password1", ""))
        assertFalse(RegistrationRules.canRegister("alice", "Password1", ""))
    }

    @Test
    fun `an empty user name is not complained about while the user is still typing the passwords`() {
        assertEquals("", RegistrationRules.hint("", "Password1", "Password1"))
        assertFalse(RegistrationRules.canRegister("", "Password1", "Password1"))
    }

    @Test
    fun `the user name problem is reported before the password problems`() {
        assertEquals(
            UserNameRules.validate("ab"),
            RegistrationRules.hint("ab", "short", "different")
        )
    }
}
