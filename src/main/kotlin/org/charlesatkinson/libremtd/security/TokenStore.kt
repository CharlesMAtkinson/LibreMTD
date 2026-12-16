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

import mu.KotlinLogging
import org.charlesatkinson.libremtd.database.User
import org.charlesatkinson.libremtd.database.UserRepository
import java.time.Duration
import java.time.LocalDateTime

private val logger = KotlinLogging.logger {}

// ── Token storage ─────────────────────────────────────────────────────────────

/**
 * Holds the logged-in user's HMRC access token. There is no refresh token:
 * LibreMTD discards it, so the user connects again when the access token
 * expires.
 *
 * Two questions are answered separately. [isConnected] is whether an action
 * may be started, which needs at least [START_MARGIN] left. [usableToken] is
 * for a request of an action already running, which may use the token until
 * it expires.
 */
object TokenStore {
    /** An action may only be started if the token has at least this long left. */
    val START_MARGIN: Duration = Duration.ofMinutes(5)

    private var ownerId:     Int?           = null
    private var accessToken: String?        = null
    private var expiresAt:   LocalDateTime? = null
    private var logOutCount = 0L

    /**
     * Taken before a sign-in starts and given to [storeIfStillLoggedIn], so
     * that a sign-in which finishes after a log out is thrown away.
     */
    @Synchronized
    fun sessionTicket(): Long = logOutCount

    /**
     * Stores the token from a sign-in, in memory and in the database, unless
     * a log out has happened since [ticket] was taken. Returns whether it was
     * stored.
     */
    @Synchronized
    fun storeIfStillLoggedIn(result: OAuth2Handler.OAuth2Result, userId: Int, ticket: Long): Boolean {
        if (ticket != logOutCount) {
            logger.info { "Sign-in finished after log out, so its token was not stored" }
            return false
        }
        ownerId     = userId
        accessToken = result.accessToken
        expiresAt   = LocalDateTime.now().plusSeconds(result.expiresIn.toLong())

        UserRepository.updateHMRCTokens(
            userId      = userId,
            accessToken = result.accessToken,
            expiresIn   = result.expiresIn,
        )
        logger.info { "Token stored for userId=$userId, expires at $expiresAt" }
        return true
    }

    /**
     * At login: takes the user's stored token into memory if it has not
     * expired, and otherwise deletes it from the database.
     */
    @Synchronized
    fun restoreFromLogin(user: User) {
        val token  = user.hmrcAccessToken
        val expiry = user.tokenExpiry
        if (token != null && expiry != null && expiry.isAfter(LocalDateTime.now())) {
            restore(user.id, token, expiry)
        } else if (token != null || expiry != null) {
            UserRepository.clearHMRCTokens(user.id)
            logger.info { "Deleted an expired token for userId=${user.id}" }
        }
    }

    /** Takes a token into memory, without touching the database. */
    @Synchronized
    fun restore(userId: Int, accessToken: String, expiresAt: LocalDateTime) {
        this.ownerId     = userId
        this.accessToken = accessToken
        this.expiresAt   = expiresAt
        logger.info { "Token restored, expires at $expiresAt" }
    }

    /** The token of [userId] if it has not expired, otherwise null. */
    @Synchronized
    fun usableToken(userId: Int): String? {
        val expiry = expiresAt ?: return null
        if (ownerId != userId || !LocalDateTime.now().isBefore(expiry)) return null
        return accessToken
    }

    /**
     * The time until which actions may be started, or null if none may be
     * started now.
     */
    @Synchronized
    fun connectedUntil(): LocalDateTime? {
        val until = expiresAt?.minus(START_MARGIN) ?: return null
        return until.takeIf { accessToken != null && LocalDateTime.now().isBefore(it) }
    }

    /**
     * Single source of truth for "may an HMRC action be started now".
     */
    fun isConnected(): Boolean = connectedUntil() != null

    /** Forgets the token, in memory and in the database. */
    @Synchronized
    fun clear(userId: Int) {
        forget()
        UserRepository.clearHMRCTokens(userId)
        logger.info { "Token cleared from memory and database" }
    }

    /** Calls [clear] if the token held for [userId] has expired. */
    @Synchronized
    fun clearIfExpired(userId: Int) {
        val expiry = expiresAt ?: return
        if (ownerId == userId && !LocalDateTime.now().isBefore(expiry)) clear(userId)
    }

    /** For log out: forgets the token in memory, leaving the database alone. */
    @Synchronized
    fun clearMemory() {
        forget()
        logOutCount++
        logger.info { "Token cleared from memory (not from database)" }
    }

    private fun forget() {
        ownerId     = null
        accessToken = null
        expiresAt   = null
    }

    /**
     * Test-only hook: resets in-memory state without touching the database.
     * Equivalent to clearMemory(), given a distinct name so its purpose in
     * test code is unambiguous.
     */
    fun reset() = clearMemory()
}
