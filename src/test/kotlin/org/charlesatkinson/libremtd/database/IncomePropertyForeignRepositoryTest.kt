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

package org.charlesatkinson.libremtd.database

import org.charlesatkinson.libremtd.database.components.FinalDeclarationLockedException
import org.charlesatkinson.libremtd.database.tables.IncomePropertyForeignEntries
import org.charlesatkinson.libremtd.database.tables.Properties
import org.charlesatkinson.libremtd.database.tables.Submissions
import org.charlesatkinson.libremtd.database.tables.Users
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import kotlin.io.path.deleteIfExists

class IncomePropertyForeignRepositoryTest {

    private lateinit var db: Database
    private lateinit var dbFile: Path

    @BeforeEach
    fun setUp() {
        dbFile = Files.createTempFile("libremtd-test-", ".sqlite")
        db = Database.connect("jdbc:sqlite:${dbFile}", driver = "org.sqlite.JDBC")
        transaction(db) {
            SchemaUtils.create(Users, Submissions, Properties, IncomePropertyForeignEntries)
        }
    }

    @AfterEach
    fun tearDown() {
        transaction(db) {
            SchemaUtils.drop(IncomePropertyForeignEntries, Properties, Submissions, Users)
        }
        dbFile.deleteIfExists()
    }

    private fun insertUser(id: Int) {
        transaction(db) {
            Users.insert {
                it[Users.id]           = id
                it[Users.username]     = "user$id"
                it[Users.passwordHash] = "hash"
                it[Users.createdAt]    = LocalDateTime.now()
            }
        }
    }

    private fun createForeignProperty(userId: Int, address: String = "10 Rue de Paris") =
        PropertyRepository.create(
            userId = userId, address = address, propertyType = PropertyType.FOREIGN,
            countryCode = "FRA",
        )

    @Test
    fun `edit supersedes the old entry and inserts a new one with the updated values`() {
        insertUser(1)
        val property = createForeignProperty(1)
        val original = IncomePropertyForeignRepository.recordForeignPropertyIncome(
            userId = 1, propertyId = property.id,
            category = "RentIncome", amount = 1000.0,
            description = "Original", transactionDate = "2026-05-01",
        )

        val edited = IncomePropertyForeignRepository.edit(
            existingId = original.id, userId = 1, propertyId = property.id,
            category = "OtherPropertyIncome", amount = 1200.0,
            description = "Corrected", transactionDate = "2026-05-02",
        )

        assertEquals("OtherPropertyIncome", edited.category)
        assertEquals(1200.0, edited.amount)

        val history = IncomePropertyForeignRepository.historyForProperty(property.id)
        assertNotNull(history.single { it.id == original.id }.supersededAt)

        val current = IncomePropertyForeignRepository.currentForPropertyAndYear(property.id, "2026-27")
        assertEquals(1, current.size)
        assertEquals(edited.id, current.single().id)
    }

    @Test
    fun `edit throws FinalDeclarationLockedException when the tax year is finally declared`() {
        insertUser(1)
        val property = createForeignProperty(1)
        val original = IncomePropertyForeignRepository.recordForeignPropertyIncome(
            userId = 1, propertyId = property.id,
            category = "RentIncome", amount = 1000.0,
            description = "Original", transactionDate = "2026-05-01",
        )
        SubmissionRepository.record(
            userId = 1, taxYear = "2026-27",
            submissionType = "final_declaration", hmrcResponse = "204",
        )

        assertThrows(FinalDeclarationLockedException::class.java) {
            IncomePropertyForeignRepository.edit(
                existingId = original.id, userId = 1, propertyId = property.id,
                category = "OtherPropertyIncome", amount = 1200.0,
                description = "Corrected", transactionDate = "2026-05-02",
            )
        }
    }

    @Test
    fun `edit does not affect other entries`() {
        insertUser(1)
        val property = createForeignProperty(1)
        val target = IncomePropertyForeignRepository.recordForeignPropertyIncome(
            userId = 1, propertyId = property.id,
            category = "RentIncome", amount = 1000.0,
            description = "Target", transactionDate = "2026-05-01",
        )
        val other = IncomePropertyForeignRepository.recordForeignPropertyIncome(
            userId = 1, propertyId = property.id,
            category = "OtherPropertyIncome", amount = 500.0,
            description = "Other entry", transactionDate = "2026-05-03",
        )

        IncomePropertyForeignRepository.edit(
            existingId = target.id, userId = 1, propertyId = property.id,
            category = "OtherPropertyIncome", amount = 1200.0,
            description = "Corrected", transactionDate = "2026-05-02",
        )

        val current = IncomePropertyForeignRepository.currentForPropertyAndYear(property.id, "2026-27")
        assertEquals(2, current.size)
        val untouched = current.single { it.id == other.id }
        assertEquals("Other entry", untouched.description)
        assertEquals(500.0, untouched.amount)
    }

    @Test
    fun `historyForProperty lists every row for that property only, oldest first`() {
        insertUser(1)
        val property = createForeignProperty(1)
        val otherProperty = createForeignProperty(1, "20 Rue de Lyon")
        val first = IncomePropertyForeignRepository.recordForeignPropertyIncome(
            userId = 1, propertyId = property.id,
            category = "RentIncome", amount = 10.0, description = "First", transactionDate = "2026-05-01",
        )
        val edited = IncomePropertyForeignRepository.edit(
            existingId = first.id, userId = 1, propertyId = property.id,
            category = "RentIncome", amount = 12.0, description = "Second", transactionDate = "2026-05-01",
        )
        IncomePropertyForeignRepository.recordForeignPropertyIncome(
            userId = 1, propertyId = otherProperty.id,
            category = "RentIncome", amount = 99.0, description = "Elsewhere", transactionDate = "2026-05-01",
        )

        val history = IncomePropertyForeignRepository.historyForProperty(property.id)

        assertEquals(listOf(first.id, edited.id), history.map { it.id })
        assertNotNull(history[0].supersededAt)
        assertNull(history[1].supersededAt)
    }
}
