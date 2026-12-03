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

import ch.qos.logback.classic.spi.LoggingEvent
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class UserLoggingTest {

    @AfterEach
    fun reset() {
        UserLogging.clearCurrentUser()
    }

    // ── setCurrentUser ────────────────────────────────────────────────────

    @Test
    fun `no log name is current until a user is set`() {
        assertNull(UserLogging.currentLogNameOrNull())
    }

    @Test
    fun `a user name is used unchanged as the log name`() {
        UserLogging.setCurrentUser("alice")
        assertEquals("alice", UserLogging.currentLogNameOrNull())

        UserLogging.setCurrentUser("Jo Bloggs")
        assertEquals("Jo Bloggs", UserLogging.currentLogNameOrNull())

        UserLogging.setCurrentUser("a.b_c-d9!#@")
        assertEquals("a.b_c-d9!#@", UserLogging.currentLogNameOrNull())
    }

    @Test
    fun `every name the user name rules accept is used unchanged`() {
        for (c in ' '..'~') {
            val name = "ab${c}cd"
            if (UserNameRules.validate(name) == null) {
                UserLogging.setCurrentUser(name)
                assertEquals(name, UserLogging.currentLogNameOrNull(), "Character '$c'")
            }
        }
    }

    @Test
    fun `a name which breaks the user name rules is refused and changes nothing`() {
        UserLogging.setCurrentUser("alice")

        listOf("../etc/passwd", "ab/cd", "app", "", "   ", "..", "Zoë1", "ab\u0000cd").forEach { bad ->
            assertThrows(IllegalArgumentException::class.java, { UserLogging.setCurrentUser(bad) }, "Name \"$bad\"")
            assertEquals("alice", UserLogging.currentLogNameOrNull())
        }
    }

    @Test
    fun `clearing the user leaves no log name current`() {
        UserLogging.setCurrentUser("alice")
        UserLogging.clearCurrentUser()

        assertNull(UserLogging.currentLogNameOrNull())
    }

    // ── the discriminator ─────────────────────────────────────────────────

    @Test
    fun `with no user the discriminator returns its default value`() {
        val discriminator = CurrentUserLogDiscriminator()
        discriminator.setDefaultValue("fallback")

        assertEquals("fallback", discriminator.getDiscriminatingValue(LoggingEvent()))
    }

    @Test
    fun `with a user set the discriminator returns the user name`() {
        val discriminator = CurrentUserLogDiscriminator()
        UserLogging.setCurrentUser("bob smith")

        assertEquals("bob smith", discriminator.getDiscriminatingValue(LoggingEvent()))
    }

    @Test
    fun `clearing the user returns the discriminator to the default`() {
        val discriminator = CurrentUserLogDiscriminator()
        UserLogging.setCurrentUser("bobby")
        UserLogging.clearCurrentUser()

        assertEquals("app", discriminator.getDiscriminatingValue(LoggingEvent()))
    }

    @Test
    fun `the key and started state behave as logback expects`() {
        val discriminator = CurrentUserLogDiscriminator()
        discriminator.setKey("logName")

        assertEquals("logName", discriminator.getKey())
        assertFalse(discriminator.isStarted())
        discriminator.start()
        assertTrue(discriminator.isStarted())
        discriminator.stop()
        assertFalse(discriminator.isStarted())
    }
}
