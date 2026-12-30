package io.github.vandmollevej.photopack.ui

import androidx.compose.material3.Icon
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.domain.TileLayer
import io.github.vandmollevej.photopack.domain.parseTile
import io.github.vandmollevej.photopack.net.PlacePosition
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.places_radius
import io.github.vandmollevej.photopack.sync.MapStyle
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sinh
import kotlin.math.tan
import org.jetbrains.compose.resources.stringResource

private const val EARTH = 40_075_016.686
private const val MAX_TILE_ZOOM = 14
private const val MIN_ZOOM = 3.0
private const val MAX_ZOOM = 18.0

/** The least zoom under the circle, where it is about 50 km. */
internal const val CIRCLE_ZOOM = 8.0

/** From the middle of the circle to its edge on the screen, in dp. It never changes: the zoom says how large it is on the earth. */
private const val CIRCLE_SIZE = 90.0

/** How many metres the circle is from its middle to its edge in [view]. */
internal fun circleRadius(view: StreetView): Double =
    CIRCLE_SIZE * EARTH * cos(view.center.latitude * PI / 180) / (256.0 * 2.0.pow(view.zoom))

/** The view where the circle round [center] is [radius] metres. */
internal fun viewOfCircle(center: PlacePosition, radius: Double) =
    StreetView(center, (ln(CIRCLE_SIZE * EARTH * cos(center.latitude * PI / 180) / (256.0 * radius)) / ln(2.0)).coerceIn(CIRCLE_ZOOM, MAX_ZOOM))

/** Where the map is: its middle and how far it is zoomed in (the zoom of web maps). */
internal data class StreetView(val center: PlacePosition, val zoom: Double)

/**
 * A pin that is placed with the finger: a tap on the map puts it there ([onPlace]), it can be dragged ([onDrag]), and a
 * tap on it asks about where it stands ([onTap]). Moving the map leaves it where it is on the earth.
 */
internal class MapPin(
    val at: PlacePosition?,
    val onPlace: (PlacePosition) -> Unit,
    val onDrag: (PlacePosition) -> Unit,
    val onTap: (PlacePosition) -> Unit,
    /** The finger that dragged it is lifted. */
    val onDropped: (PlacePosition) -> Unit = {},
)

/** How the maps are drawn, as chosen in Settings under View. */
internal val LocalMapStyle = compositionLocalOf { MapStyle.Simple }

private fun mercatorX(longitude: Double) = (longitude + 180) / 360

private fun mercatorY(latitude: Double): Double {
    val radians = latitude.coerceIn(-85.0, 85.0) * PI / 180
    return (1 - ln(tan(PI / 4 + radians / 2)) / PI) / 2
}

private fun position(x: Double, y: Double) =
    PlacePosition(atan(sinh(PI * (1 - 2 * y.coerceIn(0.0, 1.0)))) * 180 / PI, x.coerceIn(0.0, 1.0) * 360 - 180)

private class Label(val name: String, val x: Int, val y: Int)

private class Road(val width: Float, val path: Path)

private class Tile(val extent: Float, val water: Path, val buildings: Path, val roads: List<Road>, val labels: List<Label>)

private fun Path.add(part: IntArray, close: Boolean) {
    for (i in part.indices step 2) {
        if (i == 0) moveTo(part[i].toFloat(), part[i + 1].toFloat()) else lineTo(part[i].toFloat(), part[i + 1].toFloat())
    }
    if (close) close()
}

private fun tileOf(layers: List<TileLayer>): Tile {
    val water = Path().apply { fillType = PathFillType.EvenOdd }
    val buildings = Path().apply { fillType = PathFillType.EvenOdd }
    val roads = mutableMapOf<Float, Path>()
    val labels = mutableListOf<Label>()
    layers.forEach { layer ->
        layer.features.forEach { feature ->
            when {
                layer.name == "water" && feature.type == 3 -> feature.parts.forEach { water.add(it, true) }
                layer.name == "building" && feature.type == 3 -> feature.parts.forEach { buildings.add(it, true) }
                layer.name == "transportation" && feature.type == 2 -> {
                    // The widths of the sketch the owner approved: 6 dp for the big roads, 4 for the middle ones, 2 else.
                    val width = when (feature.tags["class"]) {
                        "motorway", "trunk", "primary" -> 6f
                        "secondary", "tertiary" -> 4f
                        "path", "track" -> 1f
                        "rail", "transit", "ferry" -> null
                        else -> 2f
                    } ?: return@forEach
                    val path = roads.getOrPut(width) { Path() }
                    feature.parts.forEach { path.add(it, false) }
                }
                layer.name == "transportation_name" && feature.type == 2 -> {
                    val name = feature.tags["name"].orEmpty()
                    val part = feature.parts.firstOrNull()
                    if (name.isNotEmpty() && part != null) {
                        val middle = (part.size / 4) * 2
                        labels.add(Label(name, part[middle], part[middle + 1]))
                    }
                }
            }
        }
    }
    return Tile(
        layers.firstOrNull()?.extent?.toFloat() ?: 4096f,
        water,
        buildings,
        roads.entries.sortedBy { it.key }.map { Road(it.key, it.value) },
        labels.distinctBy { it.name },
    )
}

/**
 * A map with streets, drawn by the app in its own colours from vector tiles that the NAS fetches: land cream, water and
 * buildings in the edge colour, roads and their names brown. A circle lies in the middle of it: the map is moved under the
 * circle, and zooming makes its radius, which stands over it, larger or smaller (the owner, 2026-12-30).
 */
@Composable
internal fun StreetMap(
    loadTile: suspend (z: Int, x: Int, y: Int) -> ByteArray?,
    view: StreetView,
    onView: (StreetView) -> Unit,
    modifier: Modifier = Modifier,
    /** Whether the circle and its radius are there. */
    circle: Boolean = true,
    pin: MapPin? = null,
    /** A ring of so many metres round a place, which stays where it is when the map is moved. */
    ring: Pair<PlacePosition, Double>? = null,
    style: MapStyle = LocalMapStyle.current,
    /** Only a picture of a map: it cannot be moved, and a touch goes to what it lies in. */
    still: Boolean = false,
) {
    val tiles = remember { mutableStateMapOf<Triple<Int, Int, Int>, Tile>() }
    val now = rememberUpdatedState(view)
    val changeView = rememberUpdatedState(onView)
    val pinNow = rememberUpdatedState(pin)
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.bodySmall.copy(color = PhotoPackColors.Brown)
    BoxWithConstraints(modifier.clipToBounds().background(PhotoPackColors.Cream)) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val density = LocalDensity.current.density
        fun worldPixels(zoom: Double) = 256.0 * density * 2.0.pow(zoom)
        fun metresPerPixel(at: StreetView) = EARTH * cos(at.center.latitude * PI / 180) / worldPixels(at.zoom)

        val size = worldPixels(view.zoom)
        // Inside the drawing "size" is that of the canvas.
        val size0 = size
        val left = mercatorX(view.center.longitude) * size - width / 2
        val top = mercatorY(view.center.latitude) * size - height / 2
        val z = floor(view.zoom).toInt().coerceIn(0, MAX_TILE_ZOOM)
        val tileSize = size / (1 shl z)
        val last = (1 shl z) - 1
        val columns = floor(left / tileSize).toInt().coerceIn(0, last)..floor((left + width) / tileSize).toInt().coerceIn(0, last)
        val rows = floor(top / tileSize).toInt().coerceIn(0, last)..floor((top + height) / tileSize).toInt().coerceIn(0, last)
        val wanted = columns.flatMap { x -> rows.map { y -> Triple(z, x, y) } }
        LaunchedEffect(wanted) {
            wanted.filter { it !in tiles }.forEach { key ->
                val bytes = loadTile(key.first, key.second, key.third) ?: return@forEach
                val layers = runCatching {
                    parseTile(bytes, setOf("water", "building", "transportation", "transportation_name"))
                }.getOrNull() ?: return@forEach
                if (tiles.size > 64) tiles.clear()
                tiles[key] = tileOf(layers)
            }
        }
        /** The place on the earth under a point of the map. */
        fun under(point: Offset): PlacePosition {
            val at = now.value
            val pixels = worldPixels(at.zoom)
            return position(
                mercatorX(at.center.longitude) + (point.x - width / 2) / pixels,
                mercatorY(at.center.latitude) + (point.y - height / 2) / pixels,
            )
        }
        Canvas(
            if (still) Modifier.fillMaxSize() else Modifier.fillMaxSize().pointerInput(width, height) {
                detectTapGestures { pinNow.value?.onPlace?.invoke(under(it)) }
            }.pointerInput(width, height, circle) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val at = now.value
                    val next = (at.zoom + ln(zoom.toDouble()) / ln(2.0)).coerceIn(if (circle) CIRCLE_ZOOM else MIN_ZOOM, MAX_ZOOM)
                    val pixels = worldPixels(at.zoom)
                    val x = mercatorX(at.center.longitude) - pan.x / pixels
                    val y = mercatorY(at.center.latitude) - pan.y / pixels
                    changeView.value(StreetView(position(x, y), next))
                }
            },
        ) {
            val names = mutableSetOf<String>()
            wanted.forEach { key ->
                val tile = tiles[key] ?: return@forEach
                val scale = (tileSize / tile.extent).toFloat()
                val x = (key.second * tileSize - left).toFloat()
                val y = (key.third * tileSize - top).toFloat()
                withTransform({
                    translate(x, y)
                    scale(scale, scale, Offset.Zero)
                    clipRect(0f, 0f, tile.extent, tile.extent)
                }) {
                    drawPath(tile.water, PhotoPackColors.Edge)
                    if (style != MapStyle.Simple) drawPath(tile.buildings, PhotoPackColors.Edge)
                    if (style == MapStyle.Houses) drawPath(tile.buildings, PhotoPackColors.Brown, style = Stroke(1.dp.toPx() / scale))
                    // The simple map leaves out the paths, which are the thinnest.
                    tile.roads.filter { style != MapStyle.Simple || it.width > 1f }.forEach { road ->
                        drawPath(
                            road.path,
                            PhotoPackColors.Brown,
                            style = Stroke(road.width.dp.toPx() / scale, cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                    }
                }
            }
            // Names of streets only when near enough to tell the streets apart.
            if (view.zoom >= 15 && style != MapStyle.Simple) {
                wanted.forEach names@{ key ->
                    val tile = tiles[key] ?: return@names
                    val scale = (tileSize / tile.extent).toFloat()
                    tile.labels.forEach { label ->
                        val at = Offset(
                            (key.second * tileSize - left).toFloat() + label.x * scale,
                            (key.third * tileSize - top).toFloat() + label.y * scale,
                        )
                        if (at.x in 0f..width && at.y in 0f..height && names.add(label.name)) {
                            val text = measurer.measure(label.name, labelStyle)
                            drawRect(PhotoPackColors.Cream, at, androidx.compose.ui.geometry.Size(text.size.width.toFloat(), text.size.height.toFloat()))
                            drawText(text, topLeft = at)
                        }
                    }
                }
            }
            ring?.let { (at, metres) ->
                val middle = Offset((mercatorX(at.longitude) * size0 - left).toFloat(), (mercatorY(at.latitude) * size0 - top).toFloat())
                drawCircle(PhotoPackColors.RoyalBlue, (metres / metresPerPixel(view)).toFloat(), middle, style = Stroke(2.dp.toPx()))
            }
            if (circle) {
                val middle = Offset(width / 2, height / 2)
                drawCircle(PhotoPackColors.RoyalBlue, CIRCLE_SIZE.dp.toPx(), middle, style = Stroke(2.dp.toPx()))
                drawCircle(PhotoPackColors.RoyalBlue, 5.dp.toPx(), middle)
            }
        }
        if (!circle) {
            val placed = pin?.at ?: return@BoxWithConstraints
            val x = (mercatorX(placed.longitude) * size - left).toFloat()
            val y = (mercatorY(placed.latitude) * size - top).toFloat()
            val reach = with(LocalDensity.current) { 22.dp.toPx() }
            Box(
                Modifier
                    .offset { IntOffset((x - reach).roundToInt(), (y - reach).roundToInt()) }
                    .size(44.dp)
                    .then(if (still) Modifier else Modifier.pointerInput(width, height) {
                        detectTapGestures { pinNow.value?.let { p -> p.at?.let(p.onTap) } }
                    }
                    .pointerInput(width, height) {
                        detectDragGestures(onDragEnd = { pinNow.value?.let { p -> p.at?.let(p.onDropped) } }) { change, drag ->
                            change.consume()
                            val held = pinNow.value?.at ?: return@detectDragGestures
                            val pixels = worldPixels(now.value.zoom)
                            pinNow.value?.onDrag?.invoke(
                                position(mercatorX(held.longitude) + drag.x / pixels, mercatorY(held.latitude) + drag.y / pixels),
                            )
                        }
                    }),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Symbols.LocationOn, contentDescription = null, tint = PhotoPackColors.RoyalBlue, modifier = Modifier.size(40.dp))
            }
            return@BoxWithConstraints
        }
        val metres = circleRadius(view).roundToInt()
        val tall = NameHeight
        Row(
            Modifier.align(Alignment.Center)
                // Just over the circle.
                .offset(y = -(CIRCLE_SIZE.dp + 12.dp + tall / 2))
                .height(tall).clip(CircleShape)
                .background(PhotoPackColors.Cream)
                .border(1.dp, PhotoPackColors.Edge, CircleShape)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(Res.string.places_radius) + ": ", color = PhotoPackColors.Brown, style = MaterialTheme.typography.bodySmall)
            Text(
                if (metres < 1000) "$metres m" else "${metres / 1000}.${metres % 1000 / 100} km",
                color = PhotoPackColors.Brown,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
