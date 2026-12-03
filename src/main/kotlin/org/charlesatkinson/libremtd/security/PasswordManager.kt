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

package org.charlesatkinson.libremtd.security

import org.mindrot.jbcrypt.BCrypt
import mu.KotlinLogging

private val logger = KotlinLogging.logger {}

object PasswordManager {
    private const val BCRYPT_ROUNDS = 12

    fun hashPassword(password: String): String {
        require(password.length >= 8) { "Password must be at least 8 characters" }
        return BCrypt.hashpw(password, BCrypt.gensalt(BCRYPT_ROUNDS))
    }

    /**
     * True if [password] matches [hash]. A wrong password simply returns
     * false. The only time BCrypt throws is when [hash] is not a valid
     * BCrypt hash (a damaged or hand-edited database row), which is logged
     * and also returns false.
     */
    fun verifyPassword(password: String, hash: String): Boolean {
        return try {
            BCrypt.checkpw(password, hash)
        } catch (e: Exception) {
            logger.error(e) { "Could not verify password: the stored hash is not a valid BCrypt hash" }
            false
        }
    }

    sealed class ValidationResult {
        object Valid : ValidationResult()
        data class Invalid(val errors: List<String>) : ValidationResult()
    }
}
