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

import mu.KotlinLogging
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.TRUNCATE_EXISTING
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.PosixFilePermissions
import java.util.UUID

private val logger = KotlinLogging.logger {}

private val UUID_PATTERN = Regex(
    "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
)

private const val SHARED_PERMISSIONS = "rw-r--r--"
private const val BACKUP_PERMISSIONS = "rw-------"

/**
 * Returns an identifier (a UUID) which stays the same from run to run, kept
 * in two places:
 *
 *  - [sharedFile], which every user of the computer can read, so that they
 *    all get the same identifier (the file is normally in /var/tmp). It can
 *    disappear, because systemd-tmpfiles may clean /var/tmp.
 *  - [backupFile], in the user's own data directory, which nothing cleans.
 *
 * What happens:
 *  1. If [sharedFile] holds a valid identifier, that is used, and
 *     [backupFile] is brought into line with it.
 *  2. Otherwise, if [backupFile] holds a valid one, that is used, and
 *     [sharedFile] is restored from it.
 *  3. Otherwise a new identifier is made and written to both.
 *
 * Writing is best-effort: a failure is logged and does not stop the other
 * write. Returns null only if a new identifier was made and could not be
 * written to either file, so the caller must choose a fallback.
 *
 * Takes its paths as parameters, rather than reading AppPaths, so tests can
 * use temporary directories.
 */
internal fun readOrCreatePersistentId(sharedFile: Path, backupFile: Path): String? {
    val shared = readValidId(sharedFile)
    val backup = readValidId(backupFile)

    if (shared != null) {
        if (backup != shared) writeId(backupFile, shared, BACKUP_PERMISSIONS, overwrite = true)
        return shared
    }

    if (backup != null) {
        logger.info { "Restoring $sharedFile from the backup in $backupFile" }
        writeId(sharedFile, backup, SHARED_PERMISSIONS, overwrite = true)
        return backup
    }

    val newId = UUID.randomUUID().toString()

    // CREATE_NEW, so that if another user of the computer creates the shared
    // file at the same moment, theirs wins and is used by both.
    val sharedWritten = writeId(sharedFile, newId, SHARED_PERMISSIONS, overwrite = false)
    if (!sharedWritten) {
        readValidId(sharedFile)?.let { winner ->
            writeId(backupFile, winner, BACKUP_PERMISSIONS, overwrite = true)
            return winner
        }
    }

    val backupWritten = writeId(backupFile, newId, BACKUP_PERMISSIONS, overwrite = true)
    return if (sharedWritten || backupWritten) newId else null
}

private fun readValidId(file: Path): String? =
    try {
        if (Files.isReadable(file)) {
            Files.readString(file).trim().takeIf { UUID_PATTERN.matches(it) }
        } else {
            null
        }
    } catch (e: IOException) {
        logger.warn { "Could not read $file: ${e.message}" }
        null
    }

private fun writeId(file: Path, id: String, permissions: String, overwrite: Boolean): Boolean =
    try {
        if (overwrite) {
            Files.writeString(file, id, CREATE, WRITE, TRUNCATE_EXISTING)
        } else {
            Files.writeString(file, id, CREATE_NEW, WRITE)
        }
        try {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString(permissions))
        } catch (e: UnsupportedOperationException) {
            // Not a POSIX filesystem: nothing more to do.
        }
        true
    } catch (e: FileAlreadyExistsException) {
        false
    } catch (e: IOException) {
        logger.warn { "Could not write $file: ${e.message}" }
        false
    }
