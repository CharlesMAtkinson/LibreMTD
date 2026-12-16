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

package org.charlesatkinson.libremtd.ui

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.charlesatkinson.libremtd.database.HmrcSettings
import org.charlesatkinson.libremtd.database.SettingsRepository
import org.charlesatkinson.libremtd.network.HmrcApiClient
import org.charlesatkinson.libremtd.security.TokenStore
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.LocalDateTime

class ConnectionGuardTest {

    private val repository = mockk<SettingsRepository>()
    private val client     = mockk<HmrcApiClient>()
    private val messages   = mutableListOf<String>()

    @BeforeEach
    fun connect() {
        TokenStore.restore(1, "access", LocalDateTime.now().plusHours(1))
    }

    @AfterEach
    fun disconnect() {
        TokenStore.reset()
    }

    private fun saved(nino: String = "QQ123456C", uk: String = "", foreign: String = "") {
        every { repository.load(1) } returns HmrcSettings(
            userId = 1,
            clientId = "id",
            clientSecret = "secret",
            nino = nino,
            utr = "",
            fullName = "",
            dateOfBirth = "",
            addressLine1 = "",
            addressLine2 = "",
            addressLine3 = "",
            postcode = "",
            ukPropertyBusinessId = uk,
            foreignPropertyBusinessId = foreign,
        )
    }

    private suspend fun check(foreignRequired: Boolean = false, apiClient: HmrcApiClient? = client) =
        requireConnected(
            userId                   = 1,
            settingsRepository       = repository,
            getApiClient             = { apiClient },
            requireForeignPropertyBusinessId = foreignRequired,
        ) { messages += it }

    @Test
    fun `returns the shared client when everything needed is present`() = runTest {
        saved()
        assertSame(client, check()?.client)
        assertEquals(emptyList<String>(), messages)
    }

    @Test
    fun `refuses without a NINO`() = runTest {
        saved(nino = "")
        assertNull(check())
        assertEquals(listOf("NINO not set – go to Settings"), messages)
    }

    @Test
    fun `refuses with an expired token`() = runTest {
        saved()
        TokenStore.restore(1, "access", LocalDateTime.now().minusHours(1))
        assertNull(check())
        assertEquals(listOf("Not connected to HMRC"), messages)
    }

    @Test
    fun `refuses to start an action in the last five minutes`() = runTest {
        saved()
        TokenStore.restore(1, "access", LocalDateTime.now().plusMinutes(4))
        assertNull(check())
        assertEquals(listOf("Not connected to HMRC"), messages)
    }

    @Test
    fun `requires the foreign business ID only when asked to`() = runTest {
        saved(uk = "UK-ID")
        assertNull(check(foreignRequired = true))
        assertEquals(listOf("Foreign property business ID not set – go to Settings"), messages)
        assertNotNull(check(foreignRequired = false))
    }

    @Test
    fun `the foreign business ID does not depend on the UK one`() = runTest {
        saved(foreign = "FOREIGN-ID")
        assertNotNull(check(foreignRequired = true))
    }

    @Test
    fun `refuses when there is no API client`() = runTest {
        saved()
        assertNull(check(apiClient = null))
        assertEquals(listOf("API client not configured – check Settings"), messages)
    }
}
