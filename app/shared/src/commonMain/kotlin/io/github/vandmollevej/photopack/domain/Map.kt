package io.github.vandmollevej.photopack.domain

import io.github.vandmollevej.photopack.net.MapArea
import io.github.vandmollevej.photopack.net.MapPoint
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

/** The side of the square that the whole world is drawn in (the Web Mercator projection). */
const val WORLD_SIZE = 1000f

/** The latitude where the square ends. */
private const val MAX_LATITUDE = 85.0511

/** How far the map can be zoomed in, in pixels for one unit of the world: a pixel is then some tens of metres. */
private const val MAX_SCALE = 1500f

fun worldX(longitude: Double): Float = ((longitude + 180.0) / 360.0 * WORLD_SIZE).toFloat()

fun worldY(latitude: Double): Float {
    val radians = latitude.coerceIn(-MAX_LATITUDE, MAX_LATITUDE) * PI / 180.0
    return ((1.0 - ln(tan(PI / 4 + radians / 2)) / PI) / 2.0 * WORLD_SIZE).toFloat()
}

/** Where the map is: a point of the world at [x], [y] is drawn at x + pointX * [scale]. */
data class MapCamera(val scale: Float, val x: Float, val y: Float) {
    /** Zoomed by [zoom] about the point [atX], [atY] of the screen, and moved by [panX], [panY]. */
    fun moved(atX: Float, atY: Float, panX: Float, panY: Float, zoom: Float): MapCamera =
        MapCamera(scale * zoom, atX + (x - atX) * zoom + panX, atY + (y - atY) * zoom + panY)

    /** Kept so that the world is never smaller than the screen is wide, and never dragged out of sight. */
    fun limited(width: Float, height: Float): MapCamera {
        val least = width / WORLD_SIZE
        val s = scale.coerceIn(least, max(least, MAX_SCALE))
        val f = s / scale
        val zoomedX = width / 2 + (x - width / 2) * f
        val zoomedY = height / 2 + (y - height / 2) * f
        val world = WORLD_SIZE * s
        return MapCamera(
            s,
            zoomedX.coerceIn(min(0f, width - world), 0f),
            if (world <= height) (height - world) / 2 else zoomedY.coerceIn(height - world, 0f),
        )
    }

    companion object {
        /** How the map opens: zoomed in so that it fills the whole box, around Europe. */
        fun start(width: Float, height: Float): MapCamera {
            val scale = max(width, height) / WORLD_SIZE
            return MapCamera(scale, width / 2 - worldX(10.0) * scale, height / 2 - worldY(50.0) * scale)
        }

        /** The whole world, as wide as the screen. */
        fun whole(width: Float, height: Float): MapCamera = MapCamera(width / WORLD_SIZE, 0f, (height - width) / 2)
    }
}

/** Pins that are drawn as one: where (in the world square), how many photos, and the box around them. */
data class MapCluster(val x: Float, val y: Float, val count: Int, val area: MapArea)

/** The points that fall in the same square of side [cell] (in units of the world) become one. */
fun clusters(points: List<MapPoint>, cell: Float): List<MapCluster> =
    points.groupBy {
        floor(worldX(it.position.longitude) / cell).toInt() to floor(worldY(it.position.latitude) / cell).toInt()
    }.values.map { group ->
        var x = 0.0
        var y = 0.0
        var count = 0
        for (p in group) {
            x += worldX(p.position.longitude).toDouble() * p.count
            y += worldY(p.position.latitude).toDouble() * p.count
            count += p.count
        }
        val weight = max(count, 1)
        MapCluster(
            (x / weight).toFloat(),
            (y / weight).toFloat(),
            count,
            MapArea(
                group.minOf { it.area.south },
                group.minOf { it.area.west },
                group.maxOf { it.area.north },
                group.maxOf { it.area.east },
            ),
        )
    }

/**
 * The borders in composeResources/files/world.bin: a count of rings, and for each a count of points and then the
 * longitude and latitude of each, in hundredths of a degree (all big-endian). Each ring comes back as
 * longitude, latitude, longitude, latitude and so on, in degrees.
 */
fun worldRings(data: ByteArray): List<FloatArray> {
    var at = 0
    fun byte() = data[at++].toInt() and 0xff
    fun short() = ((byte() shl 8) or byte()).toShort().toInt()
    fun int() = (byte() shl 24) or (byte() shl 16) or (byte() shl 8) or byte()
    return List(int()) { FloatArray(int() * 2) { short() / 100f } }
}
