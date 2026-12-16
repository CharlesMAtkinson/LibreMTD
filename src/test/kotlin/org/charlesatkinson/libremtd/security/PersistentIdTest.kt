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

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class PersistentIdTest {

    @TempDir
    lateinit var dir: Path

    private val idA = "103bbc0e-48b9-4b48-8a13-c17c9ca15a55"
    private val idB = "beec798b-b366-47fa-b1f8-92cede14a1ce"

    private fun shared(): Path = dir.resolve("shared")
    private fun backup(): Path = dir.resolve("backup")

    @Test
    fun `creates a new id in both files when neither exists`() {
        val id = readOrCreatePersistentId(shared(), backup())

        assertNotNull(id)
        assertEquals(id, Files.readString(shared()).trim())
        assertEquals(id, Files.readString(backup()).trim())
    }

    @Test
    fun `returns the same id on later calls`() {
        val first = readOrCreatePersistentId(shared(), backup())
        val second = readOrCreatePersistentId(shared(), backup())

        assertEquals(first, second)
    }

    @Test
    fun `the shared file is readable by everyone and the backup by its owner only`() {
        readOrCreatePersistentId(shared(), backup())

        assertEquals("rw-r--r--", java.nio.file.attribute.PosixFilePermissions.toString(
            Files.getPosixFilePermissions(shared())))
        assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(
            Files.getPosixFilePermissions(backup())))
    }

    @Test
    fun `uses the shared id and creates the missing backup from it`() {
        Files.writeString(shared(), idA)

        val id = readOrCreatePersistentId(shared(), backup())

        assertEquals(idA, id)
        assertEquals(idA, Files.readString(backup()).trim())
    }

    @Test
    fun `the shared id wins over a different backup, which is brought into line`() {
        Files.writeString(shared(), idA)
        Files.writeString(backup(), idB)

        val id = readOrCreatePersistentId(shared(), backup())

        assertEquals(idA, id)
        assertEquals(idA, Files.readString(backup()).trim())
    }

    @Test
    fun `restores the shared file from the backup when the shared file has gone`() {
        Files.writeString(backup(), idB)

        val id = readOrCreatePersistentId(shared(), backup())

        assertEquals(idB, id)
        assertEquals(idB, Files.readString(shared()).trim())
    }

    @Test
    fun `an id cleaned from the shared location comes back unchanged`() {
        val original = readOrCreatePersistentId(shared(), backup())
        Files.delete(shared())

        val afterCleaning = readOrCreatePersistentId(shared(), backup())

        assertEquals(original, afterCleaning)
        assertTrue(Files.exists(shared()))
    }

    @Test
    fun `ignores a shared file which does not hold a UUID`() {
        Files.writeString(shared(), "not a uuid")
        Files.writeString(backup(), idB)

        assertEquals(idB, readOrCreatePersistentId(shared(), backup()))
    }

    @Test
    fun `ignores an empty backup file`() {
        Files.writeString(shared(), idA)
        Files.writeString(backup(), "")

        assertEquals(idA, readOrCreatePersistentId(shared(), backup()))
        assertEquals(idA, Files.readString(backup()).trim())
    }

    @Test
    fun `accepts an id with a trailing newline`() {
        Files.writeString(shared(), idA + "\n")

        assertEquals(idA, readOrCreatePersistentId(shared(), backup()))
    }

    @Test
    fun `still returns a new id when only the backup can be written`() {
        val unwritableShared = dir.resolve("missing-directory").resolve("shared")

        val id = readOrCreatePersistentId(unwritableShared, backup())

        assertNotNull(id)
        assertEquals(id, Files.readString(backup()).trim())
    }

    @Test
    fun `still returns a new id when only the shared file can be written`() {
        val unwritableBackup = dir.resolve("missing-directory").resolve("backup")

        val id = readOrCreatePersistentId(shared(), unwritableBackup)

        assertNotNull(id)
        assertEquals(id, Files.readString(shared()).trim())
    }

    @Test
    fun `returns null when a new id cannot be written anywhere`() {
        val missing = dir.resolve("missing-directory")

        assertNull(readOrCreatePersistentId(missing.resolve("shared"), missing.resolve("backup")))
    }
}
