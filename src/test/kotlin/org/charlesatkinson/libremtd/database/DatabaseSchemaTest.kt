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

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.sql.DriverManager

/**
 * Runs the real Database.init against a new temporary file and reads the
 * table names and column names straight from SQLite with plain JDBC, so it
 * checks what the application really creates. It guards against removed
 * features coming back by accident, and pins the shape of the status and
 * request_body columns of the submissions table.
 */
class DatabaseSchemaTest {

    private data class ColumnInfo(val name: String, val notNull: Boolean, val default: String?)

    private fun tablesOf(file: Path): List<String> =
        DriverManager.getConnection("jdbc:sqlite:$file").use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT name FROM sqlite_master WHERE type = 'table'").use { rs ->
                    buildList { while (rs.next()) add(rs.getString(1)) }
                }
            }
        }

    private fun columnsOf(file: Path, table: String): List<String> =
        DriverManager.getConnection("jdbc:sqlite:$file").use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("PRAGMA table_info($table)").use { rs ->
                    buildList { while (rs.next()) add(rs.getString("name")) }
                }
            }
        }

    private fun columnInfoOf(file: Path, table: String): List<ColumnInfo> =
        DriverManager.getConnection("jdbc:sqlite:$file").use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("PRAGMA table_info($table)").use { rs ->
                    buildList {
                        while (rs.next()) {
                            add(
                                ColumnInfo(
                                    name    = rs.getString("name"),
                                    notNull = rs.getInt("notnull") == 1,
                                    default = rs.getString("dflt_value"),
                                )
                            )
                        }
                    }
                }
            }
        }

    @Test
    fun `init creates the schema but no allowance table`(@TempDir tempDir: Path) {
        val file = tempDir.resolve("schema-test.db")

        Database.init(file)
        try {
            val tables = tablesOf(file)

            assertTrue("properties" in tables, tables.toString())
            assertTrue("submissions" in tables, tables.toString())
            assertTrue(tables.none { it.contains("allowance", ignoreCase = true) }, tables.toString())
        } finally {
            Database.close()
        }
    }

    @Test
    fun `init creates no periods table and no period_id column anywhere`(@TempDir tempDir: Path) {
        val file = tempDir.resolve("schema-test.db")

        Database.init(file)
        try {
            val tables = tablesOf(file)

            assertTrue("periods" !in tables, tables.toString())
            for (table in tables.filter { it != "sqlite_sequence" }) {
                val columns = columnsOf(file, table)
                assertTrue("period_id" !in columns, "$table has period_id: $columns")
            }
        } finally {
            Database.close()
        }
    }

    @Test
    fun `init creates no submission elections table`(@TempDir tempDir: Path) {
        val file = tempDir.resolve("schema-test.db")

        Database.init(file)
        try {
            val tables = tablesOf(file)

            assertFalse("foreign_property_submission_elections" in tables, tables.toString())
        } finally {
            Database.close()
        }
    }

    @Test
    fun `submissions has a status column which must always be given a value`(@TempDir tempDir: Path) {
        val file = tempDir.resolve("schema-test.db")

        Database.init(file)
        try {
            val status = columnInfoOf(file, "submissions").firstOrNull { it.name == "status" }

            assertNotNull(status, "submissions has no status column")
            assertTrue(status!!.notNull, "the status column must be NOT NULL")
            assertNull(status.default, "the status column must have no default, so a forgotten status fails loudly")
        } finally {
            Database.close()
        }
    }

    @Test
    fun `submissions has a request_body column which may be empty`(@TempDir tempDir: Path) {
        val file = tempDir.resolve("schema-test.db")

        Database.init(file)
        try {
            val body = columnInfoOf(file, "submissions").firstOrNull { it.name == "request_body" }

            assertNotNull(body, "submissions has no request_body column")
            assertFalse(body!!.notNull, "final declarations and old rows have no request body")
        } finally {
            Database.close()
        }
    }

    @Test
    fun `no column is created for an HMRC refresh token`(@TempDir tempDir: Path) {
        val file = tempDir.resolve("schema-test.db")

        Database.init(file)
        try {
            val columns = columnsOf(file, "libremtd_users")

            assertTrue("hmrc_access_token" in columns, columns.toString())
            assertTrue("hmrc_refresh_token" !in columns, columns.toString())
        } finally {
            Database.close()
        }
    }
}
