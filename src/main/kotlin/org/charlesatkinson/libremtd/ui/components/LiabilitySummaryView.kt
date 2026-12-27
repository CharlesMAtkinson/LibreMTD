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

package org.charlesatkinson.libremtd.ui.components

import javafx.geometry.HPos
import javafx.geometry.Insets
import javafx.scene.control.Label
import javafx.scene.control.Separator
import javafx.scene.layout.ColumnConstraints
import javafx.scene.layout.GridPane
import javafx.scene.layout.Priority
import javafx.scene.layout.VBox

/**
 * Draws the sections of [liabilitySections]: a bold title for each, then a
 * grid with the labels on the left and the figures, right-aligned, on the
 * right. What the sections contain is decided in LiabilitySummaryRows.kt.
 *
 * Not tied to the final declaration, so that a later screen which shows the
 * summary of an earlier calculation can use it too.
 */
internal fun buildLiabilitySummaryView(sections: List<LiabilitySection>): VBox =
    VBox(12.0).apply {
        maxWidth = Double.MAX_VALUE
        padding  = Insets(4.0, 0.0, 4.0, 0.0)

        children.add(
            wrappingLabel("HMRC tax liability summary (the equivalent of the SA302)").apply {
                style = "-fx-font-size: 14px; -fx-font-weight: bold;"
            }
        )
        children.add(Separator())

        for (section in sections) {
            children.add(buildLiabilitySectionView(section))
        }
    }

private fun buildLiabilitySectionView(section: LiabilitySection): VBox =
    VBox(4.0).apply {
        maxWidth = Double.MAX_VALUE

        children.add(wrappingLabel(section.title).apply { style = "-fx-font-weight: bold;" })

        if (section.rows.isNotEmpty()) {
            val grid = GridPane().apply {
                hgap = 16.0
                vgap = 3.0
                columnConstraints.add(ColumnConstraints().apply {
                    hgrow    = Priority.ALWAYS
                    minWidth = 280.0
                })
            }

            var gridRow = 0

            if (section.headings.isNotEmpty()) {
                section.headings.forEachIndexed { index, heading ->
                    val label = Label(heading).apply { style = "-fx-font-weight: bold;" }
                    GridPane.setHalignment(label, HPos.RIGHT)
                    grid.add(label, index + 1, gridRow)
                }
                gridRow++
            }

            for (row in section.rows) {
                grid.add(wrappingLabel(row.label), 0, gridRow)
                row.cells.forEachIndexed { index, cell ->
                    val label = Label(cell)
                    GridPane.setHalignment(label, HPos.RIGHT)
                    grid.add(label, index + 1, gridRow)
                }
                gridRow++
            }

            children.add(grid)
        }

        for (note in section.notes) {
            children.add(wrappingLabel(note))
        }
    }
