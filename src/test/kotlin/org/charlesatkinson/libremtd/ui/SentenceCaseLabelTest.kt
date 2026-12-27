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

package org.charlesatkinson.libremtd.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SentenceCaseLabelTest {

    // Words which keep their capital when they are not the first word.
    private val properNames = setOf("HMRC", "LibreMTD", "UK")

    private fun titleCaseLabels(labels: List<String>): List<String> =
        labels.filter { label ->
            label.split(" ")
                .drop(1)
                .map { word -> word.filter { it.isLetter() } }
                .any { it.isNotEmpty() && it.first().isUpperCase() && it !in properNames }
        }

    @Test
    fun `navigation labels are in sentence case`() {
        val labels = NavDestination.entries.flatMap { listOf(it.label, it.navLabel) }
        assertEquals(emptyList<String>(), titleCaseLabels(labels))
    }

    @Test
    fun `help topic labels are in sentence case`() {
        val labels = HelpPane.Topic.entries.map { it.label }
        assertEquals(emptyList<String>(), titleCaseLabels(labels))
    }
}
