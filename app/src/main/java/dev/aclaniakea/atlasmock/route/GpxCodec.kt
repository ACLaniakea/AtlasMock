package dev.aclaniakea.atlasmock.route

import dev.aclaniakea.atlasmock.model.MapPoint
import dev.aclaniakea.atlasmock.model.SavedRoute
import org.w3c.dom.Element
import org.w3c.dom.NodeList
import java.io.InputStream
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Minimal, XXE-safe GPX 1.1 parser and exporter for saved routes.
 */
object GpxCodec {
    fun parse(inputStream: InputStream): Result<List<MapPoint>> = runCatching {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isXIncludeAware = false
            isExpandEntityReferences = false
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        }
        val document = factory.newDocumentBuilder().parse(inputStream)
        val trackPoints = extractPoints(document.getElementsByTagName("trkpt"), "GPX")
        if (trackPoints.isNotEmpty()) return@runCatching trackPoints
        val routePoints = extractPoints(document.getElementsByTagName("rtept"), "GPX")
        if (routePoints.isNotEmpty()) return@runCatching routePoints
        extractPoints(document.getElementsByTagName("wpt"), "GPX")
    }

    fun export(route: SavedRoute): String = buildString {
        val safeName = escapeXml(route.name.ifBlank { "AtlasMock Route" })
        appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        appendLine("""<gpx version="1.1" creator="AtlasMock" xmlns="http://www.topografix.com/GPX/1/1">""")
        appendLine("  <trk>")
        appendLine("    <name>$safeName</name>")
        appendLine("    <trkseg>")
        route.points.forEach { point ->
            val lat = String.format(Locale.US, "%.7f", point.latitude)
            val lon = String.format(Locale.US, "%.7f", point.longitude)
            val pointName = point.name.trim()
            if (pointName.isNotEmpty()) {
                appendLine("""      <trkpt lat="$lat" lon="$lon"><name>${escapeXml(pointName)}</name></trkpt>""")
            } else {
                appendLine("""      <trkpt lat="$lat" lon="$lon" />""")
            }
        }
        appendLine("    </trkseg>")
        appendLine("  </trk>")
        appendLine("</gpx>")
    }

    private fun extractPoints(nodes: NodeList, defaultPrefix: String): List<MapPoint> = buildList {
        for (index in 0 until nodes.length) {
            val element = nodes.item(index) as? Element ?: continue
            val lat = element.getAttribute("lat").toDoubleOrNull() ?: continue
            val lon = element.getAttribute("lon").toDoubleOrNull() ?: continue
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) continue
            val name = element.getElementsByTagName("name")
                .item(0)
                ?.textContent
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: "$defaultPrefix ${size + 1}"
            add(MapPoint(latitude = lat, longitude = lon, name = name))
        }
    }

    private fun escapeXml(value: String): String = buildString(value.length) {
        value.forEach { ch ->
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }
}
