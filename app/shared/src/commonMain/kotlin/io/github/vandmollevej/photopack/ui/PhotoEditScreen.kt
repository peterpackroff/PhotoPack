package io.github.vandmollevej.photopack.ui

import io.github.vandmollevej.photopack.resources.menu_close
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.draw.blur
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.vandmollevej.photopack.domain.MediaKind
import io.github.vandmollevej.photopack.domain.Photo
import io.github.vandmollevej.photopack.net.PeopleResult
import io.github.vandmollevej.photopack.net.PictureBox
import io.github.vandmollevej.photopack.net.PictureChange
import io.github.vandmollevej.photopack.net.ThumbFit
import io.github.vandmollevej.photopack.net.ThumbSize
import io.github.vandmollevej.photopack.net.saveEdit
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.edit_brightness
import io.github.vandmollevej.photopack.resources.edit_contrast
import io.github.vandmollevej.photopack.resources.edit_cool
import io.github.vandmollevej.photopack.resources.edit_copy
import io.github.vandmollevej.photopack.resources.edit_crop
import io.github.vandmollevej.photopack.resources.edit_failed
import io.github.vandmollevej.photopack.resources.edit_flip
import io.github.vandmollevej.photopack.resources.edit_light
import io.github.vandmollevej.photopack.resources.edit_mono
import io.github.vandmollevej.photopack.resources.edit_no_video
import io.github.vandmollevej.photopack.resources.edit_original
import io.github.vandmollevej.photopack.resources.edit_overwrite
import io.github.vandmollevej.photopack.resources.edit_overwrite_warning
import io.github.vandmollevej.photopack.resources.edit_reset
import io.github.vandmollevej.photopack.resources.edit_rotate
import io.github.vandmollevej.photopack.resources.edit_saturation
import io.github.vandmollevej.photopack.resources.edit_save
import io.github.vandmollevej.photopack.resources.edit_straighten
import io.github.vandmollevej.photopack.resources.edit_warm
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

private val Whole = PictureBox(0f, 0f, 1f, 1f)
private const val SmallestCrop = 0.1f
private const val MaxAngle = 45f
private val CornerReach = 32.dp
private val EditPillWidth = 104.dp

/** A colour filter of the edit screen: how much red, green and blue there is left, or no colour at all. */
internal enum class Filter(val label: StringResource, val red: Float, val green: Float, val blue: Float, val mono: Boolean = false) {
    Original(Res.string.edit_original, 1f, 1f, 1f),
    Mono(Res.string.edit_mono, 1f, 1f, 1f, mono = true),
    Warm(Res.string.edit_warm, 1.1f, 1f, 0.9f),
    Cool(Res.string.edit_cool, 0.9f, 1f, 1.1f),
}

/**
 * The 4 by 5 colour matrix of the light and colours, or null when they are as they were. [brightness], [contrast] and
 * [saturation] go from -1 to 1. The server applies the very same numbers to the file.
 */
internal fun colorMatrixOf(brightness: Float, contrast: Float, saturation: Float, filter: Filter): List<Float>? {
    if (brightness == 0f && contrast == 0f && saturation == 0f && filter == Filter.Original) return null
    val s = if (filter.mono) 0f else 1f + saturation
    val c = 1f + contrast / 2f
    val add = 128f * (1f - c) + brightness * 100f
    val luma = floatArrayOf(0.2126f, 0.7152f, 0.0722f)
    val gain = floatArrayOf(filter.red, filter.green, filter.blue)
    val out = MutableList(20) { 0f }
    for (row in 0..2) {
        for (column in 0..2) {
            out[row * 5 + column] = gain[row] * c * (luma[column] * (1f - s) + if (row == column) s else 0f)
        }
        out[row * 5 + 4] = gain[row] * add
    }
    out[18] = 1f
    return out
}

/** How much a picture of [width] by [height] is made bigger so that, turned [degrees], it still fills its frame. */
internal fun straightenZoom(width: Float, height: Float, degrees: Float): Float {
    val radians = degrees * PI.toFloat() / 180f
    return cos(radians) + abs(sin(radians)) * max(width / height, height / width)
}

/**
 * The edit screen of one picture: cut, turn, mirror, straighten, light and colours. Saving asks each time whether the
 * result is a new picture or takes the place of the old one.
 */
@Composable
internal fun PhotoEditScreen(photo: Photo, services: AppServices, onSaved: () -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var rotate by remember { mutableStateOf(0) }
    var flip by remember { mutableStateOf(false) }
    var angle by remember { mutableStateOf(0f) }
    var crop by remember { mutableStateOf(Whole) }
    var brightness by remember { mutableStateOf(0f) }
    var contrast by remember { mutableStateOf(0f) }
    var saturation by remember { mutableStateOf(0f) }
    var filter by remember { mutableStateOf(Filter.Original) }
    var light by remember { mutableStateOf(false) } // which tools are shown: light and colours, or crop
    var asking by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val picture by rememberPicture(photo.id, photo.turn) { services.thumbnails.load(photo.id, ThumbSize.Large, ThumbFit.Original, photo.turn) }
    val matrix = colorMatrixOf(brightness, contrast, saturation, filter)
    val change = PictureChange(rotate, flip, angle, crop.takeIf { it != Whole }, matrix)
    val video = photo.kind == MediaKind.Video
    SystemBack { if (asking) asking = false else onBack() }

    fun save(overwrite: Boolean) {
        busy = true
        asking = false
        scope.launch {
            when (val result = services.api.saveEdit(photo.id, change, overwrite)) {
                is PeopleResult.Ok -> {
                    services.thumbnails.drop(photo.id)
                    onSaved()
                }
                is PeopleResult.Failed -> message = result.message ?: getString(result.problem.sentence())
                PeopleResult.NotSetUp -> message = getString(Res.string.edit_failed)
            }
            busy = false
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .then(if (asking) Modifier.blur(BackgroundBlur) else Modifier)
            .background(PhotoPackColors.Cream)
            .pointerInput(Unit) { detectTapGestures { } }
            .safeDrawingPadding(),
    ) {
        Box(Modifier.fillMaxWidth().padding(horizontal = EdgePadding, vertical = EdgePadding / 2)) {
            CircleButton(PeopleSymbols.Close, stringResource(Res.string.menu_close), onBack, Modifier.align(Alignment.CenterStart))
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(EdgePadding), contentAlignment = Alignment.Center) {
            val bitmap = picture.image
            if (video) {
                Text(stringResource(Res.string.edit_no_video), color = PhotoPackColors.Brown)
            } else if (bitmap != null) {
                EditPreview(bitmap, rotate, flip, angle, crop, matrix) { crop = it }
            } else if (picture.loading) {
                val shape = if (photo.width > 0 && photo.height > 0) Modifier.aspectRatio(photo.width.toFloat() / photo.height) else Modifier.fillMaxSize()
                Box(shape.loadingGradient(true))
            }
        }
        message?.let { Text(it, color = PhotoPackColors.Brown, modifier = Modifier.padding(horizontal = EdgePadding + TextInset)) }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = EdgePadding, vertical = EdgePadding / 2),
            verticalArrangement = Arrangement.spacedBy(EdgePadding / 2),
        ) {
            if (light) {
                Amount(Res.string.edit_brightness, brightness, 1f) { brightness = it }
                Amount(Res.string.edit_contrast, contrast, 1f) { contrast = it }
                Amount(Res.string.edit_saturation, saturation, 1f) { saturation = it }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(EdgePadding / 4)) {
                    Filter.entries.forEach { choice ->
                        Choice(choice.label, choice == filter, Modifier.weight(1f)) { filter = choice }
                    }
                }
            } else {
                Amount(Res.string.edit_straighten, angle, MaxAngle) { angle = it }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(EdgePadding / 4)) {
                    QuietPill(
                        Res.string.edit_rotate,
                        {
                            // The server turns before it mirrors: a mirrored picture is turned the other way there.
                            rotate = (rotate + if (flip) 270 else 90) % 360
                            crop = Whole
                        },
                        Modifier.weight(1f),
                    )
                    QuietPill(
                        Res.string.edit_flip,
                        {
                            flip = !flip
                            angle = -angle
                            crop = crop.copy(x = 1f - crop.x - crop.w)
                        },
                        Modifier.weight(1f),
                    )
                    QuietPill(
                        Res.string.edit_reset,
                        {
                            rotate = 0
                            flip = false
                            angle = 0f
                            crop = Whole
                        },
                        Modifier.weight(1f),
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(EdgePadding / 2)) {
                Choice(Res.string.edit_crop, !light, Modifier.weight(1f)) { light = false }
                Choice(Res.string.edit_light, light, Modifier.weight(1f)) { light = true }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = BottomPadding, end = BottomPadding, top = EdgePadding, bottom = EdgePadding),
            horizontalArrangement = Arrangement.End,
        ) {
            PillButton(Res.string.edit_save, { asking = true }, Modifier.widthIn(min = EditPillWidth), enabled = !busy && !video && !change.isNothing, saving = busy, kind = "photo-edit")
        }
    }
    if (asking) {
        BoxOverlay({ asking = false }) {
            Text(stringResource(Res.string.edit_overwrite_warning), color = PhotoPackColors.Brown, modifier = TextSides)
            PillButton(Res.string.edit_copy, { save(overwrite = false) }, Modifier.fillMaxWidth())
            QuietPill(Res.string.edit_overwrite, { save(overwrite = true) }, Modifier.fillMaxWidth())
        }
    }
}

/** One of several choices: the blue pill when it is the chosen one, the quiet pill otherwise. */
@Composable
private fun Choice(label: StringResource, chosen: Boolean, modifier: Modifier, onClick: () -> Unit) {
    if (chosen) TextPill(stringResource(label), onClick, modifier) else QuietPill(label, onClick, modifier)
}

@Composable
private fun Amount(label: StringResource, value: Float, limit: Float, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(EdgePadding / 2)) {
        Text(stringResource(label), color = PhotoPackColors.Brown, modifier = Modifier.width(EditPillWidth))
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = -limit..limit,
            colors = SliderDefaults.colors(
                thumbColor = PhotoPackColors.RoyalBlue,
                activeTrackColor = PhotoPackColors.RoyalBlue,
                inactiveTrackColor = PhotoPackColors.Edge,
            ),
            modifier = Modifier.weight(1f),
        )
    }
}

/** The picture as it will be saved, with the crop frame on it. A corner of the frame is dragged, or the whole frame. */
@Composable
private fun EditPreview(
    bitmap: ImageBitmap,
    rotate: Int,
    flip: Boolean,
    angle: Float,
    crop: PictureBox,
    matrix: List<Float>?,
    onCrop: (PictureBox) -> Unit,
) {
    val sideways = rotate == 90 || rotate == 270
    val frameWidth = (if (sideways) bitmap.height else bitmap.width).toFloat()
    val frameHeight = (if (sideways) bitmap.width else bitmap.height).toFloat()
    val current by rememberUpdatedState(crop)
    val changed by rememberUpdatedState(onCrop)
    Canvas(
        Modifier
            .aspectRatio(frameWidth / frameHeight)
            .pointerInput(Unit) {
                var left = false
                var top = false
                var right = false
                var bottom = false
                detectDragGestures(
                    onDragStart = { at ->
                        val c = current
                        val reach = CornerReach.toPx()
                        left = abs(at.x - c.x * size.width) < reach
                        right = !left && abs(at.x - (c.x + c.w) * size.width) < reach
                        top = abs(at.y - c.y * size.height) < reach
                        bottom = !top && abs(at.y - (c.y + c.h) * size.height) < reach
                    },
                    onDrag = { event, by ->
                        event.consume()
                        val dx = by.x / size.width
                        val dy = by.y / size.height
                        var x0 = current.x
                        var y0 = current.y
                        var x1 = x0 + current.w
                        var y1 = y0 + current.h
                        if (left || right || top || bottom) {
                            if (left) x0 = (x0 + dx).coerceIn(0f, max(0f, x1 - SmallestCrop))
                            if (right) x1 = (x1 + dx).coerceIn(minOf(1f, x0 + SmallestCrop), 1f)
                            if (top) y0 = (y0 + dy).coerceIn(0f, max(0f, y1 - SmallestCrop))
                            if (bottom) y1 = (y1 + dy).coerceIn(minOf(1f, y0 + SmallestCrop), 1f)
                        } else {
                            val mx = dx.coerceIn(-x0, max(-x0, 1f - x1))
                            val my = dy.coerceIn(-y0, max(-y0, 1f - y1))
                            x0 += mx
                            x1 += mx
                            y0 += my
                            y1 += my
                        }
                        changed(PictureBox(x0, y0, x1 - x0, y1 - y0))
                    },
                )
            },
    ) {
        val k = size.width / frameWidth
        val drawn = IntSize((bitmap.width * k).roundToInt(), (bitmap.height * k).roundToInt())
        val filter = matrix?.let { ColorFilter.colorMatrix(ColorMatrix(it.toFloatArray())) }
        clipRect {
            translate(size.width / 2f, size.height / 2f) {
                rotate(angle, Offset.Zero) {
                    val zoom = straightenZoom(frameWidth, frameHeight, angle)
                    scale(zoom, zoom, Offset.Zero) {
                        scale(if (flip) -1f else 1f, 1f, Offset.Zero) {
                            rotate(rotate.toFloat(), Offset.Zero) {
                                drawImage(
                                    bitmap,
                                    dstOffset = IntOffset(-drawn.width / 2, -drawn.height / 2),
                                    dstSize = drawn,
                                    colorFilter = filter,
                                )
                            }
                        }
                    }
                }
            }
        }
        val left = crop.x * size.width
        val top = crop.y * size.height
        val width = crop.w * size.width
        val height = crop.h * size.height
        val shade = PhotoPackColors.Cream.copy(alpha = ButtonAlpha)
        drawRect(shade, Offset.Zero, Size(size.width, top))
        drawRect(shade, Offset(0f, top + height), Size(size.width, size.height - top - height))
        drawRect(shade, Offset(0f, top), Size(left, height))
        drawRect(shade, Offset(left + width, top), Size(size.width - left - width, height))
        drawRect(PhotoPackColors.RoyalBlue, Offset(left, top), Size(width, height), style = Stroke(2.dp.toPx()))
        for (corner in listOf(Offset(left, top), Offset(left + width, top), Offset(left, top + height), Offset(left + width, top + height))) {
            drawCircle(PhotoPackColors.RoyalBlue, radius = 8.dp.toPx(), center = corner)
        }
    }
}
