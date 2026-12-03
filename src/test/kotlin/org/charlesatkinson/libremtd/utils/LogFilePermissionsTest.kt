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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

class LogFilePermissionsTest {

    private val ownerOnly = PosixFilePermissions.fromString("rw-------")
    private val wide      = PosixFilePermissions.fromString("rw-rw-r--")

    private fun assumePosix() =
        assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"))

    private fun fileWithWidePermissions(dir: Path, name: String): Path {
        val file = dir.resolve(name)
        Files.writeString(file, "log line")
        Files.setPosixFilePermissions(file, wide)
        return file
    }

    @Test
    fun `log files are made owner only`(@TempDir dir: Path) {
        assumePosix()
        val app   = fileWithWidePermissions(dir, "app.log")
        val alice = fileWithWidePermissions(dir, "alice.log")

        enforceLogFilePermissions(dir)

        assertEquals(ownerOnly, Files.getPosixFilePermissions(app))
        assertEquals(ownerOnly, Files.getPosixFilePermissions(alice))
    }

    @Test
    fun `rolled-over log files are made owner only`(@TempDir dir: Path) {
        assumePosix()
        val rolled = fileWithWidePermissions(dir, "alice-2026-01-08.log")

        enforceLogFilePermissions(dir)

        assertEquals(ownerOnly, Files.getPosixFilePermissions(rolled))
    }

    @Test
    fun `log files for user names with spaces and punctuation are made owner only`(@TempDir dir: Path) {
        assumePosix()
        val names = listOf("Jo Bloggs.log", "a!b#c@d.log", "Jo Bloggs-2026-01-08.log", "(abc)~.log")
        val files = names.map { fileWithWidePermissions(dir, it) }

        enforceLogFilePermissions(dir)

        files.forEach { assertEquals(ownerOnly, Files.getPosixFilePermissions(it), it.fileName.toString()) }
    }

    @Test
    fun `files which are not log files are left alone`(@TempDir dir: Path) {
        assumePosix()
        val other = fileWithWidePermissions(dir, "notes.txt")

        enforceLogFilePermissions(dir)

        assertEquals(wide, Files.getPosixFilePermissions(other))
    }

    @Test
    fun `a directory whose name ends in dot log is left alone`(@TempDir dir: Path) {
        assumePosix()
        val sub = dir.resolve("odd.log")
        Files.createDirectory(sub)
        val before = Files.getPosixFilePermissions(sub)

        enforceLogFilePermissions(dir)

        assertEquals(before, Files.getPosixFilePermissions(sub))
    }

    @Test
    fun `a log directory which does not exist does not throw`(@TempDir dir: Path) {
        enforceLogFilePermissions(dir.resolve("missing"))
    }
}
