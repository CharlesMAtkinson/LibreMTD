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

import io.mockk.every
import io.mockk.just
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkObject
import io.mockk.verify
import org.charlesatkinson.libremtd.database.User
import org.charlesatkinson.libremtd.database.UserRepository
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.LocalDateTime

class TokenStoreTest {

    private val signIn = OAuth2Handler.OAuth2Result(accessToken = "access", expiresIn = 14400, scope = null)

    @BeforeEach
    fun setUp() {
        TokenStore.reset()
        mockkObject(UserRepository)
        every { UserRepository.updateHMRCTokens(any(), any(), any()) } just runs
        every { UserRepository.clearHMRCTokens(any()) } just runs
    }

    @AfterEach
    fun tearDown() {
        TokenStore.reset()
        unmockkObject(UserRepository)
    }

    private fun expiringIn(minutes: Long) =
        TokenStore.restore(1, "access", LocalDateTime.now().plusMinutes(minutes))

    private fun user(expiry: LocalDateTime) =
        User(id = 1, username = "alice", hmrcAccessToken = "access", tokenExpiry = expiry)

    @Test
    fun `not connected when there is no token`() {
        assertFalse(TokenStore.isConnected())
        assertNull(TokenStore.usableToken(1))
    }

    @Test
    fun `connected with more than five minutes left`() {
        expiringIn(6)
        assertTrue(TokenStore.isConnected())
    }

    @Test
    fun `in the last five minutes a running action may still use the token`() {
        expiringIn(4)
        assertFalse(TokenStore.isConnected())
        assertEquals("access", TokenStore.usableToken(1))
    }

    @Test
    fun `an expired token is not usable`() {
        expiringIn(-1)
        assertNull(TokenStore.usableToken(1))
    }

    @Test
    fun `one user's token is not given to another`() {
        expiringIn(60)
        assertNull(TokenStore.usableToken(2))
    }

    @Test
    fun `a sign-in is stored`() {
        assertTrue(TokenStore.storeIfStillLoggedIn(signIn, 1, TokenStore.sessionTicket()))
        assertEquals("access", TokenStore.usableToken(1))
        verify(exactly = 1) { UserRepository.updateHMRCTokens(1, "access", 14400) }
    }

    @Test
    fun `a sign-in which finishes after log out is not stored`() {
        val ticket = TokenStore.sessionTicket()
        TokenStore.clearMemory()

        assertFalse(TokenStore.storeIfStillLoggedIn(signIn, 1, ticket))
        assertNull(TokenStore.usableToken(1))
        verify(exactly = 0) { UserRepository.updateHMRCTokens(any(), any(), any()) }
    }

    @Test
    fun `login restores an unexpired token`() {
        TokenStore.restoreFromLogin(user(LocalDateTime.now().plusHours(1)))
        assertEquals("access", TokenStore.usableToken(1))
        verify(exactly = 0) { UserRepository.clearHMRCTokens(any()) }
    }

    @Test
    fun `login deletes an expired token`() {
        TokenStore.restoreFromLogin(user(LocalDateTime.now().minusMinutes(1)))
        assertNull(TokenStore.usableToken(1))
        verify(exactly = 1) { UserRepository.clearHMRCTokens(1) }
    }

    @Test
    fun `clearIfExpired deletes only an expired token`() {
        expiringIn(4)
        TokenStore.clearIfExpired(1)
        verify(exactly = 0) { UserRepository.clearHMRCTokens(any()) }

        expiringIn(-1)
        TokenStore.clearIfExpired(1)
        verify(exactly = 1) { UserRepository.clearHMRCTokens(1) }
    }
}
