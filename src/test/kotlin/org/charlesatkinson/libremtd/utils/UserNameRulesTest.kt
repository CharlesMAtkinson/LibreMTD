/*
 * Copyright (C) 2026 Charles Michael Atkinson
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */

package org.charlesatkinson.libremtd.utils

import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class UserNameRulesTest {

    private fun assertAccepted(name: String) =
        assertNull(UserNameRules.validate(name), "Expected \"$name\" to be accepted")

    private fun assertRejected(name: String) =
        assertNotNull(UserNameRules.validate(name), "Expected \"$name\" to be rejected")

    @Test
    fun `ordinary names are accepted`() {
        listOf("alice", "Alice99", "a.b-c_d", "1abc", "Jo Bloggs", "a!b#c@d", "a(bc)~").forEach(::assertAccepted)
    }

    @Test
    fun `every printable ASCII character is accepted in the middle of a name except the excluded ones`() {
        val excluded = "/\\%\${}"

        for (c in ' '..'~') {
            val name = "ab${c}cd"
            if (c in excluded) assertRejected(name) else assertAccepted(name)
        }
    }

    @Test
    fun `path separators are rejected`() {
        assertRejected("ab/cd")
        assertRejected("../etc")
        assertRejected("ab\\cd")
    }

    @Test
    fun `characters special in a Logback path are rejected`() {
        listOf("ab%cd", "ab\$cd", "ab{cd", "ab}cd", "ab\\cd").forEach(::assertRejected)
    }

    @Test
    fun `non-ASCII characters are rejected`() {
        listOf("Zoë1", "José", "李小龙们", "ab😀cd", "ab\u00A0cd", "ab\u2003cd").forEach(::assertRejected)
    }

    @Test
    fun `control characters are rejected`() {
        listOf("ab\tcd", "ab\ncd", "ab\u0000cd", "ab\u007Fcd").forEach(::assertRejected)
    }

    @Test
    fun `minimum and maximum lengths are enforced`() {
        assertRejected("")
        assertRejected("app")
        assertRejected("abc")
        assertAccepted("abcd")
        assertAccepted("a".repeat(30))
        assertRejected("a".repeat(31))
    }

    @Test
    fun `the first character must be a letter or digit`() {
        listOf(".abcd", "-abcd", "_abcd", " abcd", "!abcd", "(abc)").forEach(::assertRejected)
        assertAccepted("9abc")
    }

    @Test
    fun `a trailing space is rejected`() {
        assertRejected("abcd ")
    }

    @Test
    fun `two spaces together are rejected`() {
        assertRejected("ab  cd")
    }
}
