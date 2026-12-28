package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.domain.MapCamera
import io.github.vandmollevej.photopack.domain.clusters
import io.github.vandmollevej.photopack.domain.worldRings
import io.github.vandmollevej.photopack.domain.worldX
import io.github.vandmollevej.photopack.domain.worldY
import io.github.vandmollevej.photopack.net.MapArea
import io.github.vandmollevej.photopack.net.MapPoint
import io.github.vandmollevej.photopack.net.OwnPlace
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.ExperimentalResourceApi

/**
 * A map of the world drawn by the app itself, from borders that come with it: nothing is asked of any map service, so
 * no position ever leaves the phone and the NAS. Land is cream, water and borders are in the edge colour. Pins that
 * would cover each other are one blue circle with the number of photos; a tap opens them.
 */
@OptIn(ExperimentalResourceApi::class)
@Composable
internal fun WorldMap(
    points: List<MapPoint>,
    camera: MapCamera?,
    onCameraChange: (MapCamera) -> Unit,
    onOpen: (MapArea, Int) -> Unit,
    modifier: Modifier = Modifier,
    /** The places that people made, each shown with its icon. */
    places: List<OwnPlace> = emptyList(),
    icons: IconSet? = null,
    onPlace: (OwnPlace) -> Unit = {},
) {
    var land by remember { mutableStateOf<Path?>(null) }
    LaunchedEffect(Unit) {
        val path = Path().apply { fillType = PathFillType.EvenOdd }
        worldRings(Res.readBytes("files/world.bin")).forEach { ring ->
            for (i in ring.indices step 2) {
                val x = worldX(ring[i].toDouble())
                val y = worldY(ring[i + 1].toDouble())
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
        }
        land = path
    }
    BoxWithConstraints(modifier.clipToBounds().background(PhotoPackColors.Edge)) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val density = LocalDensity.current
        val line = with(density) { 1.dp.toPx() }
        val pin = with(density) { PillHeight.toPx() }
        val shown = (camera ?: MapCamera.whole(width, height)).limited(width, height)
        val current = remember { mutableStateOf(shown) }
        current.value = shown
        Canvas(
            Modifier.fillMaxSize().pointerInput(width, height) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    val next = current.value.moved(centroid.x, centroid.y, pan.x, pan.y, zoom).limited(width, height)
                    current.value = next
                    onCameraChange(next)
                }
            },
        ) {
            val path = land ?: return@Canvas
            withTransform({
                translate(shown.x, shown.y)
                scale(shown.scale, shown.scale, Offset.Zero)
            }) {
                drawPath(path, PhotoPackColors.Cream)
                drawPath(path, PhotoPackColors.Edge, style = Stroke(line / shown.scale))
            }
        }
        places.forEach { place ->
            val icon = icons?.icon(place.icon) ?: return@forEach
            val x = shown.x + worldX(place.position.longitude) * shown.scale
            val y = shown.y + worldY(place.position.latitude) * shown.scale
            if (x > -pin && x < width + pin && y > -pin && y < height + pin) {
                Box(
                    Modifier
                        .offset { IntOffset((x - pin / 2).roundToInt(), (y - pin * 1.5f).roundToInt()) }
                        .size(PillHeight)
                        .clip(CircleShape)
                        .background(PhotoPackColors.RoyalBlue)
                        .clickable(role = Role.Button) { onPlace(place) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = place.name, tint = PhotoPackColors.Cream)
                }
            }
        }
        val pins = remember(points, shown.scale) { clusters(points, pin / shown.scale) }
        pins.forEach { cluster ->
            val x = shown.x + cluster.x * shown.scale
            val y = shown.y + cluster.y * shown.scale
            if (x > -pin && x < width + pin && y > -pin && y < height + pin) {
                Box(
                    Modifier
                        .offset { IntOffset((x - pin / 2).roundToInt(), (y - pin / 2).roundToInt()) }
                        .size(PillHeight)
                        .clip(CircleShape)
                        .background(PhotoPackColors.RoyalBlue)
                        .clickable(role = Role.Button) { onOpen(cluster.area, cluster.count) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(cluster.count.toString(), color = PhotoPackColors.Cream, maxLines = 1)
                }
            }
        }
    }
}
