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

package org.charlesatkinson.libremtd.security

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** BCrypt at 12 rounds is deliberately slow, so these tests take a moment. */
class PasswordManagerTest {

    @Test
    fun `a password shorter than eight characters is refused`() {
        assertThrows(IllegalArgumentException::class.java) {
            PasswordManager.hashPassword("1234567")
        }
    }

    @Test
    fun `a password of exactly eight characters is hashed`() {
        val hash = PasswordManager.hashPassword("12345678")

        assertEquals(60, hash.length)
        assertNotEquals("12345678", hash)
    }

    @Test
    fun `the right password verifies`() {
        val hash = PasswordManager.hashPassword("Password1")

        assertTrue(PasswordManager.verifyPassword("Password1", hash))
    }

    @Test
    fun `the wrong password does not verify`() {
        val hash = PasswordManager.hashPassword("Password1")

        assertFalse(PasswordManager.verifyPassword("Password2", hash))
    }

    @Test
    fun `a stored value which is not a BCrypt hash does not verify and does not throw`() {
        assertFalse(PasswordManager.verifyPassword("Password1", "not-a-hash"))
        assertFalse(PasswordManager.verifyPassword("Password1", ""))
    }
}
