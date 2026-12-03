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

/**
 * The rules for a user name.
 *
 * A name is 4 to 30 characters, each a printable ASCII character (space to
 * tilde) other than those in [EXCLUDED]. The first character must be an
 * ASCII letter or digit, and the name must not end with a space or contain
 * two spaces together.
 *
 * Every character allowed is safe in a Linux file name and in the Logback
 * file path, so a valid name is used unchanged as its log file name (see
 * [UserLogging]). The 4 character minimum also keeps "app", the pre-login
 * log name, from being registered.
 *
 * Names are trimmed (with [String.trim]) before they are validated, stored
 * or looked up; nothing else is done to them.
 */
object UserNameRules {
    const val MIN_LENGTH = 4
    const val MAX_LENGTH = 30

    /**
     * Printable ASCII characters which are not allowed. "/" is a path
     * separator. The others are special in the Logback file path, where the
     * user name is substituted into a fileNamePattern: "%" starts a
     * conversion word, "\" is the escape character, and "$", "{" and "}"
     * are variable syntax.
     */
    private const val EXCLUDED = "/\\%\${}"

    private fun isAllowedChar(c: Char): Boolean = c in ' '..'~' && c !in EXCLUDED

    private fun isAsciiLetterOrDigit(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'

    /**
     * Returns null if [name] is acceptable, otherwise a short explanation of
     * the first rule it breaks. [name] is checked exactly as given, so trim
     * it first.
     */
    fun validate(name: String): String? {
        if (name.length < MIN_LENGTH) return "The user name must be at least $MIN_LENGTH characters"
        if (name.length > MAX_LENGTH) return "The user name must be at most $MAX_LENGTH characters"

        if (!isAsciiLetterOrDigit(name.first())) {
            return "The user name must start with a letter or digit"
        }

        if (!name.all { isAllowedChar(it) }) {
            return "Only printable ASCII characters are allowed, but not / \\ % \$ { }"
        }

        if (name.endsWith(' ')) return "The user name must not end with a space"
        if (name.contains("  ")) return "The user name must not contain two spaces together"

        return null
    }
}
