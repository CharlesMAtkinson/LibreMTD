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
 * What the registration dialog needs to decide: whether the Register button
 * is enabled, and which hint to show while it is not. Kept out of the
 * dialog so that it can be tested without JavaFX.
 *
 * The user name rules are in [UserNameRules]. The password must be at least
 * [MIN_PASSWORD_LENGTH] characters, which is what
 * [org.charlesatkinson.libremtd.security.PasswordManager.hashPassword]
 * requires.
 */
object RegistrationRules {
    const val MIN_PASSWORD_LENGTH = 8

    /**
     * The hint to show now, or an empty string for none. It is quiet about a
     * field the user has not yet typed in, and otherwise names the first
     * problem in the order user name, password length, confirmation.
     * [username] should already be trimmed.
     */
    fun hint(username: String, password: String, confirmPassword: String): String {
        if (username.isNotEmpty()) {
            UserNameRules.validate(username)?.let { return it }
        }
        if (password.isNotEmpty() && password.length < MIN_PASSWORD_LENGTH) {
            return "The password must be at least $MIN_PASSWORD_LENGTH characters"
        }
        if (confirmPassword.isNotEmpty() && confirmPassword != password) {
            return "The two passwords do not match"
        }
        return ""
    }

    /** True when the Register button should be enabled. [username] should already be trimmed. */
    fun canRegister(username: String, password: String, confirmPassword: String): Boolean =
        UserNameRules.validate(username) == null &&
                password.length >= MIN_PASSWORD_LENGTH &&
                password == confirmPassword
}
