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

import org.charlesatkinson.libremtd.network.ClientContext
import org.charlesatkinson.libremtd.network.ScreenInfo
import org.charlesatkinson.libremtd.utils.Config
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.ZoneOffset

class FraudPreventionHeadersTest {

    private val fraudHeaders = FraudPreventionHeaders()
    private val context = ClientContext(windowWidth = 1024, windowHeight = 768)

    @Test
    fun `buildHeaders includes all required headers`() {
        val headers = fraudHeaders.buildHeaders(context)
        assertTrue(fraudHeaders.validateHeaders(headers))
    }

    @Test
    fun `Gov-Vendor-Version is derived from Config VERSION`() {
        val headers = fraudHeaders.buildHeaders(context)
        val vendorVersion = headers["Gov-Vendor-Version"]

        assertNotNull(vendorVersion)
        // "1.0.0-SNAPSHOT" contains only unreserved characters, so percent
        // encoding should leave it unchanged; this assertion will still pass
        // if VERSION is later bumped, as long as it stays free of reserved chars.
        assertEquals("${Config.APP_NAME}=${Config.VERSION}", vendorVersion)
    }

    @Test
    fun `buildKeyValueHeader percent-encodes reserved characters`() {
        // Simulates what would happen if a value ever contained a reserved
        // character (e.g. a space or plus sign), to prove the encoding path works.
        val encoded = fraudHeaders.buildKeyValueHeader("name" to "a b+c")
        assertEquals("name=a%20b%2Bc", encoded)
    }

    @Test
    fun `percentEncode leaves unreserved characters untouched`() {
        assertEquals("1.0.0-SNAPSHOT", fraudHeaders.percentEncode("1.0.0-SNAPSHOT"))
    }

    @Test
    fun `Gov-Client-User-Agent uses the required key-value structure`() {
        val headers = fraudHeaders.buildHeaders(context)
        val userAgent = headers["Gov-Client-User-Agent"]

        assertNotNull(userAgent)
        // Must contain exactly these four keys, in the key=value&key=value form,
        // per https://developer.service.hmrc.gov.uk/guides/fraud-prevention/connection-method/desktop-app-direct/
        val pairs = userAgent!!.split("&").associate {
            val (k, v) = it.split("=", limit = 2)
            k to v
        }

        assertEquals(setOf("os-family", "os-version", "device-manufacturer", "device-model"), pairs.keys)
        assertTrue(pairs["os-family"]!!.isNotBlank(), "os-family must not be blank")
        assertTrue(pairs["os-version"]!!.isNotBlank(), "os-version must not be blank")
        // device-manufacturer / device-model are allowed to be empty (advisory only)
    }

    @Test
    fun `Gov-Client-Local-IPs-Timestamp is present in UTC ISO-8601 format`() {
        val headers = fraudHeaders.buildHeaders(context)
        val timestamp = headers["Gov-Client-Local-IPs-Timestamp"]

        assertNotNull(timestamp)
        assertTrue(
            timestamp!!.matches(Regex("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z""")),
            "Expected yyyy-MM-ddTHH:mm:ss.SSSZ, got: $timestamp"
        )
    }

    @Test
    fun `Gov-Vendor-Product-Name is present and percent-encoded`() {
        val headers = fraudHeaders.buildHeaders(context)
        assertEquals(fraudHeaders.percentEncode(Config.APP_NAME), headers["Gov-Vendor-Product-Name"])
    }

    @Test
    fun `Gov-Vendor-License-IDs is present with a persistent hashed pseudo-license`() {
        val headers1 = fraudHeaders.buildHeaders(context)
        val headers2 = fraudHeaders.buildHeaders(context)
        val license1 = headers1["Gov-Vendor-License-IDs"]
        val license2 = headers2["Gov-Vendor-License-IDs"]

        assertNotNull(license1)
        assertTrue(
            license1!!.matches(Regex("^${Regex.escape(Config.APP_NAME)}=[0-9a-f]{64}$")),
            "Expected ${Config.APP_NAME}=<64 hex chars>, got: $license1"
        )
        assertEquals(license1, license2, "Should be stable across calls within the same installation")
    }

    @Test
    fun `Gov-Client-Device-ID is a UUID and stable across calls`() {
        val id1 = fraudHeaders.buildHeaders(context)["Gov-Client-Device-ID"]
        val id2 = fraudHeaders.buildHeaders(context)["Gov-Client-Device-ID"]

        assertNotNull(id1)
        assertTrue(
            id1!!.matches(Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")),
            "Expected a UUID, got: $id1"
        )
        assertEquals(id1, id2)
    }

    @Test
    fun `Gov-Client-Local-IPs values are percent-encoded`() {
        val headers = fraudHeaders.buildHeaders(context)
        val localIps = headers["Gov-Client-Local-IPs"]!!
        // Any IPv6 address present would leave a raw colon if not encoded
        assertFalse(localIps.contains(":"), "Expected no raw colons in: $localIps")
    }

    @Test
    fun `Gov-Client-MAC-Addresses values are percent-encoded when the header is sent`() {
        // The header is left out on a machine with no MAC address, so only
        // check the encoding when it is present.
        val macs = fraudHeaders.buildHeaders(context)["Gov-Client-MAC-Addresses"]
        if (macs != null) {
            assertFalse(macs.contains(":"), "Expected no raw colons in: $macs")
        }
    }

    @Test
    fun `formatMacAddresses returns null when there are no addresses`() {
        assertNull(fraudHeaders.formatMacAddresses(emptyList()))
    }

    @Test
    fun `formatMacAddresses writes one address as percent-encoded upper-case hex`() {
        val mac = byteArrayOf(0xC4.toByte(), 0x0F, 0x08, 0x1B, 0x86.toByte(), 0xEF.toByte())
        assertEquals("C4%3A0F%3A08%3A1B%3A86%3AEF", fraudHeaders.formatMacAddresses(listOf(mac)))
    }

    @Test
    fun `formatMacAddresses separates several addresses with unencoded commas`() {
        val mac1 = byteArrayOf(0, 1, 2, 3, 4, 5)
        val mac2 = byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0xDD.toByte(), 0xEE.toByte(), 0xFF.toByte())
        assertEquals(
            "00%3A01%3A02%3A03%3A04%3A05,AA%3ABB%3ACC%3ADD%3AEE%3AFF",
            fraudHeaders.formatMacAddresses(listOf(mac1, mac2))
        )
    }

    @Test
    fun `Gov-Client-User-Agent no longer contains the app name or version`() {
        val headers = fraudHeaders.buildHeaders(context)
        val userAgent = headers["Gov-Client-User-Agent"]!!

        assertFalse(userAgent.contains(Config.APP_NAME), "Gov-Client-User-Agent should not carry the app name")
        assertFalse(userAgent.contains(Config.VERSION), "Gov-Client-User-Agent should not carry the app version")
    }

    @Test
    fun `formatUtcOffset writes a zero offset in full, not as Z`() {
        assertEquals("UTC+00:00", fraudHeaders.formatUtcOffset(ZoneOffset.UTC))
    }

    @Test
    fun `formatUtcOffset writes positive and negative offsets`() {
        assertEquals("UTC+01:00", fraudHeaders.formatUtcOffset(ZoneOffset.ofHours(1)))
        assertEquals("UTC+05:45", fraudHeaders.formatUtcOffset(ZoneOffset.ofHoursMinutes(5, 45)))
        assertEquals("UTC-03:30", fraudHeaders.formatUtcOffset(ZoneOffset.ofHoursMinutes(-3, -30)))
    }

    @Test
    fun `Gov-Client-Timezone has the UTC offset format`() {
        val timezone = fraudHeaders.buildHeaders(context)["Gov-Client-Timezone"]!!
        assertTrue(timezone.matches(Regex("""UTC[+-]\d{2}:\d{2}""")), "Got: $timezone")
    }

    @Test
    fun `formatScalingFactor drops trailing zeros`() {
        assertEquals("1", fraudHeaders.formatScalingFactor(1.0))
        assertEquals("2", fraudHeaders.formatScalingFactor(2.0))
        assertEquals("1.25", fraudHeaders.formatScalingFactor(1.25))
        assertEquals("1.5", fraudHeaders.formatScalingFactor(1.5))
    }

    @Test
    fun `formatScalingFactor rounds to two decimal places`() {
        assertEquals("1.33", fraudHeaders.formatScalingFactor(1.3333333))
    }

    @Test
    fun `formatScalingFactor reports 1 for a factor which is not positive and finite`() {
        assertEquals("1", fraudHeaders.formatScalingFactor(0.0))
        assertEquals("1", fraudHeaders.formatScalingFactor(-2.0))
        assertEquals("1", fraudHeaders.formatScalingFactor(Double.NaN))
        assertEquals("1", fraudHeaders.formatScalingFactor(Double.POSITIVE_INFINITY))
    }

    @Test
    fun `formatScreens writes one screen`() {
        assertEquals(
            "width=1920&height=1080&scaling-factor=1&colour-depth=24",
            fraudHeaders.formatScreens(listOf(ScreenInfo(1920, 1080, 1.0)))
        )
    }

    @Test
    fun `formatScreens joins several screens with commas`() {
        assertEquals(
            "width=1920&height=1080&scaling-factor=1&colour-depth=24," +
                    "width=3000&height=2000&scaling-factor=1.25&colour-depth=24",
            fraudHeaders.formatScreens(listOf(ScreenInfo(1920, 1080, 1.0), ScreenInfo(3000, 2000, 1.25)))
        )
    }

    @Test
    fun `Gov-Client-Screens uses the screens in the client context`() {
        val withScreens = ClientContext(
            windowWidth = 1024,
            windowHeight = 768,
            screens = listOf(ScreenInfo(1920, 1080, 1.0), ScreenInfo(2560, 1440, 2.0)),
        )

        assertEquals(
            "width=1920&height=1080&scaling-factor=1&colour-depth=24," +
                    "width=2560&height=1440&scaling-factor=2&colour-depth=24",
            fraudHeaders.buildHeaders(withScreens)["Gov-Client-Screens"]
        )
    }

    @Test
    fun `Gov-Client-Screens falls back to one screen when the context has none`() {
        val screens = fraudHeaders.buildHeaders(context)["Gov-Client-Screens"]

        assertNotNull(screens)
        assertTrue(
            screens!!.matches(Regex("""width=\d+&height=\d+&scaling-factor=1&colour-depth=24""")),
            "Got: $screens"
        )
    }
}
