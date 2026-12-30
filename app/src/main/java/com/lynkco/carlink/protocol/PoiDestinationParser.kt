package com.lynkco.carlink.protocol

import java.net.URLDecoder
import java.util.Locale

data class SavedPoiDestination(
    val id: String,
    val name: String,
    val address: String = "",
    val latitude: Double,
    val longitude: Double,
    val slot: String = "", // "home", "company", or ""
)

data class ParsedPoiDestination(
    val name: String,
    val address: String,
    val latitude: Double,
    val longitude: Double,
    val swappedLngLat: Boolean = false,
)

/**
 * Pure-Kotlin navigation destination parser supporting:
 * - `geo:lat,lng?q=name` and `geo:0,0?q=lat,lng(name)` URIs
 * - AMap / Baidu / Tencent map share links (`location=lng,lat`, `position=lng,lat`, `lat=...&lon/lng=...`)
 * - Direct `"lat, lng"` or `"lng, lat"` text with automatic China mainland bounds correction
 *   (lat 3..54, lng 73..136) so pasting AMap `"120.1551,30.2741"` works out of the box.
 */
object PoiDestinationParser {

    const val SLOT_HOME = "home"
    const val SLOT_COMPANY = "company"

    private val GEO_URI_REGEX = Regex("""geo:\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)(?:\?([^\s]+))?""", RegexOption.IGNORE_CASE)
    private val PAREN_NAME_REGEX = Regex("""(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*\(([^)]+)\)""")
    private val PAIR_REGEX = Regex("""(-?\d+(?:\.\d+)?)\s*[,，\s]\s*(-?\d+(?:\.\d+)?)""")

    fun parse(input: String, explicitName: String = "", explicitAddress: String = ""): ParsedPoiDestination? {
        val raw = input.trim()
        if (raw.isEmpty()) return null

        // 1. Standard Android geo: URI
        GEO_URI_REGEX.find(raw)?.let { m ->
            val lat0 = m.groupValues[1].toDoubleOrNull()
            val lng0 = m.groupValues[2].toDoubleOrNull()
            val query = m.groupValues[3]
            val params = parseQueryParams(query)
            val qVal = params["q"].orEmpty()
            var qName = ""
            var lat = lat0
            var lng = lng0
            if (qVal.isNotEmpty()) {
                val paren = PAREN_NAME_REGEX.find(qVal)
                if (paren != null) {
                    val qLat = paren.groupValues[1].toDoubleOrNull()
                    val qLng = paren.groupValues[2].toDoubleOrNull()
                    if (qLat != null && qLng != null && isValidLatLng(qLat, qLng)) {
                        lat = qLat
                        lng = qLng
                    }
                    qName = paren.groupValues[3].trim()
                } else {
                    qName = qVal.trim()
                }
            }
            if (lat != null && lng != null && !(lat == 0.0 && lng == 0.0) && isValidLatLng(lat, lng)) {
                val finalName = explicitName.trim().ifBlank { qName }.ifBlank { "导航目的地" }
                return ParsedPoiDestination(finalName, explicitAddress.trim(), lat, lng)
            }
        }

        // 2. Map share URL query params (AMap / Baidu / Tencent / generic)
        if (raw.contains("://") || raw.contains('?') || raw.contains('=')) {
            val queryPart = raw.substringAfter('?', raw)
            val params = parseQueryParams(queryPart)
            val nameFromUrl = params["name"]
                ?: params["poiname"]
                ?: params["dname"]
                ?: params["title"]
                ?: params["q"]?.takeIf { !PAIR_REGEX.matches(it.trim()) }
                ?: ""
            val addrFromUrl = params["address"] ?: params["addr"] ?: ""

            // Explicit lat + lon/lng
            val latParam = (params["lat"] ?: params["dlat"] ?: params["latitude"])?.toDoubleOrNull()
            val lngParam = (params["lon"] ?: params["lng"] ?: params["dlon"] ?: params["longitude"])?.toDoubleOrNull()
            if (latParam != null && lngParam != null && isValidLatLng(latParam, lngParam)) {
                return ParsedPoiDestination(
                    name = explicitName.trim().ifBlank { nameFromUrl.trim() }.ifBlank { "导航目的地" },
                    address = explicitAddress.trim().ifBlank { addrFromUrl.trim() },
                    latitude = latParam,
                    longitude = lngParam,
                )
            }

            // AMap `location=lng,lat` or `position=lng,lat` (AMap uses lng,lat order)
            val amapLoc = params["location"] ?: params["position"] ?: params["to"] ?: params["dest"]
            if (amapLoc != null) {
                parseCoordinatePair(amapLoc, preferLngFirst = true)?.let { (lat, lng, swapped) ->
                    return ParsedPoiDestination(
                        name = explicitName.trim().ifBlank { nameFromUrl.trim() }.ifBlank { "导航目的地" },
                        address = explicitAddress.trim().ifBlank { addrFromUrl.trim() },
                        latitude = lat,
                        longitude = lng,
                        swappedLngLat = swapped,
                    )
                }
            }
        }

        // 3. Plain coordinate pair ("30.2741, 120.1551" or AMap "120.1551, 30.2741")
        parseCoordinatePair(raw, preferLngFirst = false)?.let { (lat, lng, swapped) ->
            return ParsedPoiDestination(
                name = explicitName.trim().ifBlank { "导航目的地" },
                address = explicitAddress.trim(),
                latitude = lat,
                longitude = lng,
                swappedLngLat = swapped,
            )
        }

        return null
    }

    internal fun parseCoordinatePair(text: String, preferLngFirst: Boolean): Triple<Double, Double, Boolean>? {
        val m = PAIR_REGEX.find(text.trim()) ?: return null
        val a = m.groupValues[1].toDoubleOrNull() ?: return null
        val b = m.groupValues[2].toDoubleOrNull() ?: return null
        if (!a.isFinite() || !b.isFinite()) return null

        // If `a` is outside latitude bounds [-90, 90] (e.g. China longitude 120.15), it must be (lng, lat)
        if (a !in -90.0..90.0 && b in -90.0..90.0 && a in -180.0..180.0) {
            return Triple(b, a, !preferLngFirst)
        }
        // China mainland heuristic: a in [73, 136] and b in [3, 54] -> almost certainly (lng, lat)
        if (a in 73.0..136.0 && b in 3.0..54.0) {
            return Triple(b, a, !preferLngFirst)
        }
        if (preferLngFirst && b in -90.0..90.0 && a in -180.0..180.0) {
            return Triple(b, a, false)
        }
        if (isValidLatLng(a, b)) {
            return Triple(a, b, false)
        }
        return null
    }

    fun isValidLatLng(lat: Double, lng: Double): Boolean =
        lat.isFinite() && lng.isFinite() && lat in -90.0..90.0 && lng in -180.0..180.0

    private fun parseQueryParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (part in query.split('&')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val k = part.substring(0, eq).trim().lowercase(Locale.US)
            val v = runCatching { URLDecoder.decode(part.substring(eq + 1), "UTF-8") }
                .getOrDefault(part.substring(eq + 1))
            if (k.isNotEmpty() && v.isNotEmpty()) {
                out[k] = v
            }
        }
        return out
    }
}
