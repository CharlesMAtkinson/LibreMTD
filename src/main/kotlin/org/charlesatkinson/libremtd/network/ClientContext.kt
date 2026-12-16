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

package org.charlesatkinson.libremtd.network

/**
 * One screen of the device, as the desktop reports it: [width] and [height]
 * in the logical pixels the operating system presents to applications, and
 * the [scalingFactor] (1.0 for a standard screen, 2.0 for a high-density
 * screen, and so on). Used for Gov-Client-Screens.
 */
data class ScreenInfo(
    val width: Int,
    val height: Int,
    val scalingFactor: Double,
)

/**
 * Facts about the client which can only be read on the JavaFX thread, so
 * they are captured by MainWindow and passed to whoever builds the fraud
 * prevention headers.
 *
 * [screens] is empty if the screens are not known, in which case the headers
 * fall back to the default AWT screen.
 */
data class ClientContext(
    val windowWidth: Int,
    val windowHeight: Int,
    val screens: List<ScreenInfo> = emptyList(),
)
