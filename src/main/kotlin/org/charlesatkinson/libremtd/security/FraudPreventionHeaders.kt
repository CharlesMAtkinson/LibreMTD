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

package org.charlesatkinson.libremtd.security

import mu.KotlinLogging
import org.charlesatkinson.libremtd.network.ClientContext
import org.charlesatkinson.libremtd.network.ScreenInfo
import org.charlesatkinson.libremtd.utils.AppPaths.deviceIdBackupFile
import org.charlesatkinson.libremtd.utils.AppPaths.deviceIdFile
import org.charlesatkinson.libremtd.utils.AppPaths.licenceIdBackupFile
import org.charlesatkinson.libremtd.utils.AppPaths.licenceIdFile
import org.charlesatkinson.libremtd.utils.Config
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.Paths
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.*

/**
 * Generates fraud prevention headers required by HMRC Making Tax Digital API
 * See: https://developer.service.hmrc.gov.uk/guides/fraud-prevention/
 * Header format for this connection method (DESKTOP_APP_DIRECT):
 * https://developer.service.hmrc.gov.uk/guides/fraud-prevention/connection-method/desktop-app-direct/
 */
class FraudPreventionHeaders {
    private val logger = KotlinLogging.logger {}

    /**
     * The full set of headers HMRC requires. Shared between [buildHeaders]'s
     * per-header error handling context and [buildValidatedHeaders]'s
     * missing-header reporting, so the two can't drift out of step.
     */
    private val requiredHeaders = listOf(
        "Gov-Client-Connection-Method",
        "Gov-Client-Device-ID",
        "Gov-Client-User-IDs",
        "Gov-Client-Timezone",
        "Gov-Client-Local-IPs",
        "Gov-Client-Local-IPs-Timestamp",
        "Gov-Client-Screens",
        "Gov-Client-Window-Size",
        "Gov-Client-User-Agent",
        "Gov-Vendor-Version",
        "Gov-Vendor-Product-Name",
        "Gov-Vendor-License-IDs"
    )

    /**
     * Runs a single header-generating block, catching and logging any
     * exception with the header's name and the exception's type and
     * message, rather than letting it abort the whole batch. Returns null
     * on failure so the caller can simply skip adding that header - this
     * means one failing header (for example, [getScreenInfo] on a headless
     * JVM) no longer silently prevents every header after it from being
     * generated.
     */
    private fun <T> attempt(headerName: String, block: () -> T): T? =
        try {
            block()
        } catch (e: Exception) {
            logger.error(e) {
                "Failed to generate $headerName: ${e.javaClass.simpleName}: ${e.message}"
            }
            null
        }

    /**
     * Gets all required fraud prevention headers for API requests.
     * Each header is generated independently, so a failure generating one
     * header does not prevent the others from being generated - see
     * [attempt]. Callers that need to guarantee HMRC's required set is
     * complete should use [buildValidatedHeaders] instead.
     *
     * An optional header whose value cannot be found (the public IP, or the
     * MAC addresses) is left out, never invented.
     */
    fun buildHeaders(context: ClientContext): Map<String, String> {
        val headers = mutableMapOf<String, String>()

        // Gov-Client-Connection-Method (REQUIRED)
        attempt("Gov-Client-Connection-Method") { "DESKTOP_APP_DIRECT" }
            ?.let { headers["Gov-Client-Connection-Method"] = it }

        // Gov-Client-Device-ID (REQUIRED)
        attempt("Gov-Client-Device-ID") { getOrCreateDeviceId() }
            ?.let { headers["Gov-Client-Device-ID"] = it }

        // Gov-Client-User-IDs (REQUIRED)
        attempt("Gov-Client-User-IDs") { getUserIds() }
            ?.let { headers["Gov-Client-User-IDs"] = it }

        // Gov-Client-Timezone (REQUIRED)
        attempt("Gov-Client-Timezone") { getTimezone() }
            ?.let { headers["Gov-Client-Timezone"] = it }

        // Gov-Client-Local-IPs (REQUIRED)
        attempt("Gov-Client-Local-IPs") { getLocalIPs() }
            ?.let { headers["Gov-Client-Local-IPs"] = it }

        // Gov-Client-Local-IPs-Timestamp (REQUIRED) — captured as close as
        // possible to when Gov-Client-Local-IPs itself was collected, above.
        attempt("Gov-Client-Local-IPs-Timestamp") { getLocalIpsTimestamp() }
            ?.let { headers["Gov-Client-Local-IPs-Timestamp"] = it }

        // Gov-Client-Screens (REQUIRED)
        attempt("Gov-Client-Screens") { getScreenInfo(context) }
            ?.let { headers["Gov-Client-Screens"] = it }

        // Gov-Client-Window-Size (REQUIRED)
        attempt("Gov-Client-Window-Size") {
            "width=${context.windowWidth}&height=${context.windowHeight}"
        }?.let { headers["Gov-Client-Window-Size"] = it }

        // Gov-Client-User-Agent (REQUIRED)
        attempt("Gov-Client-User-Agent") { getUserAgent() }
            ?.let { headers["Gov-Client-User-Agent"] = it }

        // Gov-Vendor-Version (REQUIRED for vendor software)
        attempt("Gov-Vendor-Version") { getVendorVersion() }
            ?.let { headers["Gov-Vendor-Version"] = it }

        // Gov-Vendor-Product-Name (REQUIRED)
        attempt("Gov-Vendor-Product-Name") { getVendorProductName() }
            ?.let { headers["Gov-Vendor-Product-Name"] = it }

        // Gov-Vendor-License-IDs (REQUIRED — sent as a hashed, persistent,
        // installation-specific value, since LibreMTD is FOSS and has no
        // licence key to report)
        attempt("Gov-Vendor-License-IDs") { getVendorLicenseIds() }
            ?.let { headers["Gov-Vendor-License-IDs"] = it }

        // Gov-Client-Public-IP (RECOMMENDED)
        attempt("Gov-Client-Public-IP") { getPublicIP() }
            ?.let { headers["Gov-Client-Public-IP"] = it }

        // Gov-Client-MAC-Addresses (OPTIONAL but recommended). Left out when
        // no address can be found.
        attempt("Gov-Client-MAC-Addresses") { getMACAddresses() }
            ?.let { headers["Gov-Client-MAC-Addresses"] = it }

        return headers
    }

    /**
     * Builds and validates fraud prevention headers.
     * Fails fast if headers are not compliant, and names the specific
     * headers that are missing so the underlying cause (logged by
     * [attempt] when [buildHeaders] ran) can be found quickly.
     */
    fun buildValidatedHeaders(context: ClientContext): Map<String, String> {
        val headers = buildHeaders(context)
        val missing = requiredHeaders.filter { it !in headers }

        require(missing.isEmpty()) {
            "Invalid fraud prevention headers - missing: ${missing.joinToString(", ")}. " +
                    "See the log for the exception recorded against each missing header."
        }

        return headers
    }

    /**
     * Percent-encodes a single key or value per HMRC's fraud prevention spec.
     * URLEncoder encodes spaces as "+", but the spec requires "%20", so we fix that up.
     * Do NOT pass "=" or "&" through this function when they are being used as
     * separators — only encode the key and value either side of them.
     */
    internal fun percentEncode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    /**
     * Joins key-value pairs into the "<key>=<value>&<key2>=<value2>&..." structure
     * HMRC requires for several of these headers, percent-encoding each key and
     * value but leaving the "=" and "&" separators untouched.
     */
    internal fun buildKeyValueHeader(vararg pairs: Pair<String, String>): String =
        pairs.joinToString("&") { (key, value) -> "${percentEncode(key)}=${percentEncode(value)}" }

    /**
     * Gets the Device ID, which HMRC wants to identify the device, so it is
     * shared by every Linux user of the computer: it is kept in
     * AppPaths.deviceIdFile (in /var/tmp, readable by everyone), with a
     * backup copy in the user's own data directory
     * (AppPaths.deviceIdBackupFile). /var/tmp can be cleaned by
     * systemd-tmpfiles, so if the shared file has gone, it is restored from
     * the backup instead of a new ID being made. See [readOrCreatePersistentId].
     *
     * Only if neither location can be used is an ID derived from the machine.
     */
    private fun getOrCreateDeviceId(): String =
        readOrCreatePersistentId(deviceIdFile, deviceIdBackupFile)
            ?: getDerivedDeviceId().also {
                logger.warn { "Could not store a Device ID in either location; using one derived from the machine" }
            }

    /**
     * Last resort for the Device ID. Deliberately leaves out the OS version,
     * which includes the kernel version and so would change the "device"
     * with every kernel update.
     */
    private fun getDerivedDeviceId(): String {
        val osName = System.getProperty("os.name", "Unknown")
        val hostName = try {
            InetAddress.getLocalHost().hostName
        } catch (e: Exception) {
            "Unknown"
        }

        return UUID.nameUUIDFromBytes(
            "$osName-$hostName".toByteArray()
        ).toString()
    }

    /**
     * Gets user identifiers (OS username), percent-encoded per spec.
     */
    private fun getUserIds(): String {
        val osUsername = System.getProperty("user.name", "unknown")
        return buildKeyValueHeader("os" to osUsername)
    }

    /**
     * Gets the timezone of this device now, in the format UTC±hh:mm
     */
    private fun getTimezone(): String =
        formatUtcOffset(ZonedDateTime.now(ZoneId.systemDefault()).offset)

    /**
     * Formats [offset] as HMRC requires. ZoneOffset's own text is "Z" for a
     * zero offset (the UK in winter), which would give the invalid "UTCZ",
     * so the hours and minutes are written out here.
     */
    internal fun formatUtcOffset(offset: ZoneOffset): String {
        val totalMinutes = offset.totalSeconds / 60
        val sign         = if (totalMinutes < 0) "-" else "+"
        val minutes      = kotlin.math.abs(totalMinutes)
        return "UTC%s%02d:%02d".format(Locale.ROOT, sign, minutes / 60, minutes % 60)
    }

    /**
     * Gets local IP addresses, comma-separated. Each value is percent-encoded
     * (this matters for IPv6 addresses, whose colons are reserved characters);
     * the comma separators themselves are left unencoded per spec.
     */
    private fun getLocalIPs(): String {
        val ips = mutableListOf<String>()

        try {
            NetworkInterface.getNetworkInterfaces().asSequence()
                .filter { !it.isLoopback && it.isUp }
                .flatMap { it.inetAddresses.asSequence() }
                .forEach { addr ->
                    val ip = addr.hostAddress
                    // Filter out IPv6 zone IDs
                    val cleanIp = ip?.split("%")?.get(0)
                    if (cleanIp != null && cleanIp.isNotEmpty()) {
                        ips.add(cleanIp)
                    }
                }
        } catch (e: Exception) {
            logger.error(e) { "Error getting local IP addresses" }
            // Fallback to localhost
            ips.add(InetAddress.getLocalHost().hostAddress)
        }

        if (ips.isEmpty()) {
            logger.warn { "No local IP addresses found; reporting 127.0.0.1" }
        }
        val result = if (ips.isEmpty()) listOf("127.0.0.1") else ips
        return result.joinToString(",") { percentEncode(it) }
    }

    /**
     * Gets a UTC timestamp showing when Gov-Client-Local-IPs was collected,
     * in the format HMRC requires: yyyy-MM-ddThh:mm:ss.sssZ
     */
    private fun getLocalIpsTimestamp(): String {
        val formatter = DateTimeFormatter
            .ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
            .withZone(ZoneOffset.UTC)
        return formatter.format(Instant.now())
    }

    /**
     * Gets public IP address (optional but recommended)
     */
    private fun getPublicIP(): String? {
        // In a real application, you would query an external service
        // For now, return null as it's optional
        return null
    }

    /**
     * Gets MAC addresses of network interfaces, comma-separated. Returns
     * null, so that the header is left out, when no address is found: the
     * header is optional, and sending an all-zero address would be a made-up
     * value. See [formatMacAddresses].
     */
    private fun getMACAddresses(): String? {
        val macs = mutableListOf<ByteArray>()

        try {
            NetworkInterface.getNetworkInterfaces().asSequence()
                .filter { !it.isLoopback && it.isUp }
                .forEach { ni ->
                    ni.hardwareAddress
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { macs.add(it) }
                }
        } catch (e: Exception) {
            logger.error(e) { "Error getting MAC addresses" }
        }

        if (macs.isEmpty()) {
            logger.warn { "No MAC addresses found; Gov-Client-MAC-Addresses will not be sent" }
        }
        return formatMacAddresses(macs)
    }

    /**
     * Formats [macs] as "AA:BB:CC:DD:EE:FF" values, each percent-encoded (the
     * colons are reserved characters) and comma-separated. Returns null if
     * there are none.
     */
    internal fun formatMacAddresses(macs: List<ByteArray>): String? {
        if (macs.isEmpty()) return null
        return macs.joinToString(",") { mac ->
            percentEncode(mac.joinToString(":") { String.format("%02X", it) })
        }
    }

    /**
     * Gets Gov-Client-Screens: one "width=W&height=H&scaling-factor=S&colour-depth=D"
     * structure for each screen, comma-separated. The screens come from
     * [context], where MainWindow captured them on the JavaFX thread. If
     * there are none, the default AWT screen is reported, with a scaling
     * factor of 1 (AWT cannot say what the real factor is).
     */
    private fun getScreenInfo(context: ClientContext): String {
        if (context.screens.isNotEmpty()) return formatScreens(context.screens)

        logger.warn { "No screen information in the client context; reporting the default AWT screen" }
        val size = java.awt.Toolkit.getDefaultToolkit().screenSize
        return formatScreens(listOf(ScreenInfo(size.width, size.height, 1.0)))
    }

    /**
     * Formats [screens] as HMRC requires for Gov-Client-Screens: one
     * key-value structure per screen, joined with commas. The colour depth is
     * always 24: neither JavaFX nor AWT reports it reliably, and 24 bits is
     * standard for modern displays.
     */
    internal fun formatScreens(screens: List<ScreenInfo>): String =
        screens.joinToString(",") { screen ->
            "width=${screen.width}&height=${screen.height}" +
                    "&scaling-factor=${formatScalingFactor(screen.scalingFactor)}" +
                    "&colour-depth=$COLOUR_DEPTH"
        }

    /**
     * Formats a scaling factor to at most two decimal places without trailing
     * zeros: 1.0 gives "1", 1.25 gives "1.25". A factor which is not a
     * positive, finite number is reported as "1".
     */
    internal fun formatScalingFactor(factor: Double): String {
        if (!factor.isFinite() || factor <= 0.0) return "1"
        return BigDecimal.valueOf(factor)
            .setScale(2, RoundingMode.HALF_UP)
            .stripTrailingZeros()
            .toPlainString()
    }

    /**
     * Maps the JVM's os.name to the coarse OS family HMRC expects
     * (e.g. "Windows", "MacOS", "Linux").
     */
    private fun getOsFamily(): String {
        val osName = System.getProperty("os.name", "Unknown")
        return when {
            osName.startsWith("Windows", ignoreCase = true) -> "Windows"
            osName.contains("Mac", ignoreCase = true)        -> "MacOS"
            osName.contains("Linux", ignoreCase = true)      -> "Linux"
            else -> osName
        }
    }

    /**
     * Best-effort device manufacturer/model, cached once per process since
     * hardware doesn't change mid-run. Both fall back to "" if undetermined
     * — HMRC documents an empty value here as acceptable (an advisory, not
     * a hard error) for machines where this genuinely isn't known.
     */
    private val deviceManufacturer: String by lazy { detectDeviceInfo().first }
    private val deviceModel: String by lazy { detectDeviceInfo().second }

    private fun detectDeviceInfo(): Pair<String, String> {
        val osName = System.getProperty("os.name", "")
        return try {
            when {
                osName.contains("Linux", ignoreCase = true) -> readLinuxDmiInfo()
                // Windows/macOS detection would need to shell out (wmic /
                // Get-CimInstance, or system_profiler) and parse the result.
                // Left unimplemented rather than shipped untested — this is
                // an advisory-only field, so "" is a safe, honest fallback.
                else -> "" to ""
            }
        } catch (e: Exception) {
            logger.debug(e) { "Could not determine device manufacturer/model" }
            "" to ""
        }
    }

    /**
     * Reads the motherboard vendor/model from Linux's DMI/SMBIOS data,
     * exposed read-only under /sys/class/dmi/id/. Even a self-built PC has
     * a motherboard, and its vendor usually populates these fields — so
     * this is meaningful, non-fabricated data, not a guess. Some boards
     * report a placeholder like "To Be Filled By O.E.M." for the product
     * name; that's treated as "unknown" rather than sent verbatim.
     */
    private fun readLinuxDmiInfo(): Pair<String, String> {
        val vendor = readDmiField("/sys/class/dmi/id/sys_vendor")
        val model  = readDmiField("/sys/class/dmi/id/product_name")
            ?.takeUnless { it.contains("O.E.M", ignoreCase = true) || it.contains("To Be Filled", ignoreCase = true) }
        return (vendor ?: "") to (model ?: "")
    }

    private fun readDmiField(path: String): String? =
        try {
            val p = Paths.get(path)
            if (Files.isReadable(p)) Files.readString(p).trim().takeIf { it.isNotBlank() } else null
        } catch (e: Exception) {
            null
        }

    /**
     * Gets Gov-Client-User-Agent as the key-value structure HMRC requires for
     * this connection method: os-family, os-version, device-manufacturer,
     * device-model. See:
     * https://developer.service.hmrc.gov.uk/guides/fraud-prevention/connection-method/desktop-app-direct/
     */
    private fun getUserAgent(): String {
        val osVersion = System.getProperty("os.version", "Unknown")
        return buildKeyValueHeader(
            "os-family" to getOsFamily(),
            "os-version" to osVersion,
            "device-manufacturer" to deviceManufacturer,
            "device-model" to deviceModel
        )
    }

    /**
     * Gets Gov-Vendor-Version: a single "<app-name>=<version>" pair, both
     * percent-encoded, derived from Config so there is one source of truth
     * for the app's version number.
     */
    private fun getVendorVersion(): String =
        buildKeyValueHeader(Config.APP_NAME to Config.VERSION)

    /**
     * Gets Gov-Vendor-Product-Name: the name of the product as marketed to
     * end users, percent-encoded. This is a plain value, not a key-value
     * structure — distinct from Gov-Vendor-Version.
     */
    private fun getVendorProductName(): String =
        percentEncode(Config.APP_NAME)

    /**
     * Gets Gov-Vendor-License-IDs. LibreMTD is FOSS and has no real licence
     * key to report — but HMRC's validator treats an empty value here as a
     * hard error ("value is missing" / "value is not hashed"), not merely
     * a warning, contrary to older anecdotal guidance. So this generates a
     * persistent, installation-specific identifier (same pattern as
     * getOrCreateDeviceId() above), hashed with SHA-256 before sending.
     * It doesn't represent a real software licence — it exists purely to
     * satisfy the header's technical requirement for a persistent hashed
     * value — but it's stable across runs on the same installation, which
     * is the property HMRC's spec actually asks for. This is a workaround
     * pending discussion with HMRC when applying for production approval.
     *
     * The identifier is kept as the Device ID is: in AppPaths.licenceIdFile
     * (/var/tmp/LibreMTD-licenceId), with a backup in the user's data
     * directory (AppPaths.licenceIdBackupFile).
     */
    private fun getVendorLicenseIds(): String =
        buildKeyValueHeader(Config.APP_NAME to sha256Hex(getOrCreatePseudoLicenceId()))

    private fun getOrCreatePseudoLicenceId(): String =
        readOrCreatePersistentId(licenceIdFile, licenceIdBackupFile)
            ?: UUID.randomUUID().toString().also {
                // Not stable across runs, but still satisfies the header's format.
                logger.warn { "Could not persist pseudo-licence id; using a session-only value" }
            }

    private fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * Validates that all required headers are present
     */
    fun validateHeaders(headers: Map<String, String>): Boolean {
        val missingHeaders = requiredHeaders.filter { !headers.containsKey(it) }

        if (missingHeaders.isNotEmpty()) {
            logger.error { "Missing required fraud prevention headers: $missingHeaders" }
            return false
        }

        return true
    }

    private companion object {
        const val COLOUR_DEPTH = 24
    }
}
