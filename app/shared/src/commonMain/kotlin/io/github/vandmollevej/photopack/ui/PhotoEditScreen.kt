package io.github.vandmollevej.photopack.ui

import io.github.vandmollevej.photopack.resources.back
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.draw.blur
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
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
import androidx.compose.material3.Slider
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
import io.github.vandmollevej.photopack.resources.edit_copy
import io.github.vandmollevej.photopack.resources.edit_crop
import io.github.vandmollevej.photopack.resources.edit_failed
import io.github.vandmollevej.photopack.resources.edit_flip
import io.github.vandmollevej.photopack.resources.edit_light
import io.github.vandmollevej.photopack.resources.edit_no_video
import io.github.vandmollevej.photopack.resources.edit_overwrite
import io.github.vandmollevej.photopack.resources.edit_overwrite_warning
import io.github.vandmollevej.photopack.resources.edit_reset
import io.github.vandmollevej.photopack.resources.edit_cool
import io.github.vandmollevej.photopack.resources.edit_rotate_left
import io.github.vandmollevej.photopack.resources.edit_rotate_right
import io.github.vandmollevej.photopack.resources.edit_saturation
import io.github.vandmollevej.photopack.resources.edit_save
import io.github.vandmollevej.photopack.resources.edit_straighten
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
private val ToolSize = 44.dp
private val LightPillWidth = 136.dp
private val BigIcon = 28.dp
private val SmallIcon = 18.dp
private const val ZeroHold = 0.08f

// The colours that only the edit screen has: they show what a slider does (the owner, 2026-12-30).
private val SunYellow = Color(0xFFFDD835)
private val ColdBlue = Color(0xFF2196F3)
private val WarmOrange = Color(0xFFFF9800)
private val Rainbow = listOf(Color(0xFFF44336), WarmOrange, Color(0xFFFFEB3B), Color(0xFF4CAF50), ColdBlue, Color(0xFF9C27B0))

/**
 * The 4 by 5 colour matrix of the light and colours, or null when they are as they were. All four go from -1 to 1;
 * [warmth] is cold below 0 and warm above it. The server applies the very same numbers to the file.
 */
internal fun colorMatrixOf(brightness: Float, contrast: Float, saturation: Float, warmth: Float): List<Float>? {
    if (brightness == 0f && contrast == 0f && saturation == 0f && warmth == 0f) return null
    val s = 1f + saturation
    val c = 1f + contrast / 2f
    val add = 128f * (1f - c) + brightness * 100f
    val luma = floatArrayOf(0.2126f, 0.7152f, 0.0722f)
    val gain = floatArrayOf(1f + warmth / 10f, 1f, 1f - warmth / 10f)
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
    var warmth by remember { mutableStateOf(0f) }
    var turnedLeft by remember { mutableStateOf(false) } // which turn button was last used
    var light by remember { mutableStateOf(false) } // which tools are shown: light and colours, or crop
    var asking by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val picture by rememberPicture(photo.id, photo.turn) { services.thumbnails.load(photo.id, ThumbSize.Large, ThumbFit.Original, photo.turn) }
    val matrix = colorMatrixOf(brightness, contrast, saturation, warmth)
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
            CircleButton(Symbols.ArrowBack, stringResource(Res.string.back), onBack, Modifier.align(Alignment.CenterStart))
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(EdgePadding), contentAlignment = Alignment.Center) {
            val bitmap = picture.image
            if (video) {
                Text(stringResource(Res.string.edit_no_video), color = PhotoPackColors.Brown)
            } else if (bitmap != null) {
                EditPreview(bitmap, rotate, flip, angle, crop, matrix, framed = !light) { crop = it }
            } else if (picture.loading) {
                val shape = if (photo.width > 0 && photo.height > 0) Modifier.aspectRatio(photo.width.toFloat() / photo.height) else Modifier.fillMaxSize()
                Box(shape.loadingGradient(true))
            }
        }
        message?.let { Text(it, color = PhotoPackColors.Brown, modifier = Modifier.padding(horizontal = EdgePadding + TextInset)) }
        Column(Modifier.fillMaxWidth().padding(horizontal = EdgePadding)) {
            if (light) {
                Amount(EditSymbols.Brightness, Res.string.edit_brightness, brightness, 1f, listOf(PhotoPackColors.Cream, SunYellow), tint = SunYellow) { brightness = it }
                Amount(EditSymbols.Contrast, Res.string.edit_contrast, contrast, 1f, listOf(Color.White, Color.Black), edge = PhotoPackColors.Brown) { contrast = it }
                Amount(null, Res.string.edit_saturation, saturation, 1f, listOf(Color.Gray) + Rainbow) { saturation = it }
                Amount(EditSymbols.Cold, Res.string.edit_cool, warmth, 1f, listOf(ColdBlue, PhotoPackColors.Cream, WarmOrange)) { warmth = it }
            } else {
                Amount(EditSymbols.Straighten, Res.string.edit_straighten, angle, MaxAngle, listOf(PhotoPackColors.Edge, PhotoPackColors.Edge)) { angle = it }
            }
            // How far the picture is turned as it is seen: a mirrored picture is turned the other way on the server.
            val turned = if (flip) (360 - rotate) % 360 else rotate
            val leftArc = if (turned == 270) 180f else if (turned == 180 && turnedLeft) 90f else null
            val rightArc = if (turned == 90) 270f else if (turned == 180 && !turnedLeft) 0f else null
            fun turn(left: Boolean) {
                val seen = if (left) 270 else 90
                rotate = (rotate + if (flip) 360 - seen else seen) % 360
                turnedLeft = left
                crop = Whole
            }
            Row(
                Modifier.fillMaxWidth().padding(top = EdgePadding / 2),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Tool(stringResource(Res.string.edit_rotate_left), { turn(left = true) }, arc = leftArc) { ToolIcon(EditSymbols.RotateLeft) }
                Tool(stringResource(Res.string.edit_rotate_right), { turn(left = false) }, arc = rightArc) { ToolIcon(EditSymbols.RotateRight) }
                Tool(
                    stringResource(Res.string.edit_flip),
                    {
                        flip = !flip
                        angle = -angle
                        crop = crop.copy(x = 1f - crop.x - crop.w)
                    },
                    // Half the ring: the right half, from the top to the bottom.
                    arc = if (flip) 270f else null,
                    sweep = 180f,
                ) { ToolIcon(EditSymbols.Mirror) }
                Tool(stringResource(Res.string.edit_crop), { light = false }, chosen = !light) { ToolIcon(EditSymbols.Crop) }
                Tool(stringResource(Res.string.edit_light), { light = true }, chosen = light, width = LightPillWidth) {
                    Row(horizontalArrangement = Arrangement.spacedBy(EdgePadding / 2), verticalAlignment = Alignment.CenterVertically) {
                        ToolIcon(EditSymbols.Brightness, SunYellow, BigIcon)
                        Palette(BigIcon)
                        ToolIcon(EditSymbols.Cold, size = BigIcon)
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = EdgePadding, end = BottomPadding, top = EdgePadding, bottom = EdgePadding),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .height(ToolSize)
                    .clip(CircleShape)
                    .clickable {
                        rotate = 0
                        flip = false
                        angle = 0f
                        crop = Whole
                        brightness = 0f
                        contrast = 0f
                        saturation = 0f
                        warmth = 0f
                    }
                    .padding(horizontal = EdgePadding / 2),
                horizontalArrangement = Arrangement.spacedBy(EdgePadding / 4),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ToolIcon(EditSymbols.Reset, size = SmallIcon)
                Text(stringResource(Res.string.edit_reset), color = PhotoPackColors.Brown)
            }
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

/** A round button of the tool strip, blue when its tools are shown. [arc] is where its blue quarter or half starts. */
@Composable
private fun Tool(
    label: String,
    onClick: () -> Unit,
    chosen: Boolean = false,
    arc: Float? = null,
    sweep: Float = 90f,
    width: Dp = ToolSize,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier
            .size(width, ToolSize)
            .clip(CircleShape)
            .background(if (chosen) PhotoPackColors.RoyalBlue else Color.Transparent)
            .border(1.dp, if (chosen) PhotoPackColors.RoyalBlue else PhotoPackColors.Edge, CircleShape)
            .drawWithContent {
                drawContent()
                if (arc != null) {
                    val stroke = 2.dp.toPx()
                    drawArc(
                        PhotoPackColors.RoyalBlue,
                        startAngle = arc,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = Offset(stroke / 2, stroke / 2),
                        size = Size(size.width - stroke, size.height - stroke),
                        style = Stroke(stroke),
                    )
                }
            }
            .clickable(onClick = onClick)
            .semantics {
                contentDescription = label
                selected = chosen
            },
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides if (chosen) PhotoPackColors.Cream else PhotoPackColors.Brown) { content() }
    }
}

@Composable
private fun ToolIcon(icon: ImageVector, tint: Color? = null, size: Dp = 24.dp) {
    Icon(icon, contentDescription = null, tint = tint ?: LocalContentColor.current, modifier = Modifier.size(size))
}

/** The colour wheel, the sign of the colours. */
@Composable
private fun Palette(size: Dp) {
    Box(Modifier.size(size).background(Brush.sweepGradient(Rainbow + Rainbow.first()), CircleShape))
}

/**
 * A slider with its sign in front of it and a track that shows what it does. It holds for a moment at 0 when it is
 * dragged across it. Without an [icon] the sign is the colour wheel.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Amount(
    icon: ImageVector?,
    label: StringResource,
    value: Float,
    limit: Float,
    track: List<Color>,
    tint: Color? = null,
    edge: Color? = null,
    onChange: (Float) -> Unit,
) {
    val name = stringResource(label)
    var holdFrom by remember { mutableStateOf<Float?>(null) }
    Row(Modifier.height(ToolSize), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(EdgePadding * 3 / 4)) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            if (icon == null) Palette(24.dp) else ToolIcon(icon, tint ?: PhotoPackColors.Brown)
        }
        Slider(
            value = value,
            onValueChange = { to ->
                val from = holdFrom
                when {
                    from != null && abs(to - from) < limit * ZeroHold -> onChange(0f)
                    from == null && value * to < 0f -> {
                        holdFrom = to
                        onChange(0f)
                    }
                    else -> {
                        holdFrom = null
                        onChange(to)
                    }
                }
            },
            onValueChangeFinished = { holdFrom = null },
            valueRange = -limit..limit,
            thumb = { Box(Modifier.size(20.dp).background(PhotoPackColors.RoyalBlue, CircleShape).border(2.dp, PhotoPackColors.Cream, CircleShape)) },
            track = {
                val shape = RoundedCornerShape(4.dp)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .background(Brush.horizontalGradient(track), shape)
                        .then(if (edge != null) Modifier.border(1.dp, edge, shape) else Modifier),
                )
            },
            modifier = Modifier.weight(1f).height(PillHeight).semantics { contentDescription = name },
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
    framed: Boolean,
    onCrop: (PictureBox) -> Unit,
) {
    val sideways = rotate == 90 || rotate == 270
    val frameWidth = (if (sideways) bitmap.height else bitmap.width).toFloat()
    val frameHeight = (if (sideways) bitmap.width else bitmap.height).toFloat()
    val current by rememberUpdatedState(crop)
    val changed by rememberUpdatedState(onCrop)
    val movable by rememberUpdatedState(framed)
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
                    onDrag = drag@{ event, by ->
                        event.consume()
                        if (!movable) return@drag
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
        if (!framed) return@Canvas
        drawRect(PhotoPackColors.RoyalBlue, Offset(left, top), Size(width, height), style = Stroke(2.dp.toPx()))
        val arm = 32.dp.toPx()
        val thick = 6.dp.toPx()
        // The outer side of a corner lies 4 dp outside the frame line.
        val out = 3.dp.toPx()
        for ((x, inX) in listOf(left - out to 1f, left + width + out to -1f)) {
            for ((y, inY) in listOf(top - out to 1f, top + height + out to -1f)) {
                drawRect(PhotoPackColors.RoyalBlue, Offset(minOf(x, x + inX * arm), minOf(y, y + inY * thick)), Size(arm, thick))
                drawRect(PhotoPackColors.RoyalBlue, Offset(minOf(x, x + inX * thick), minOf(y, y + inY * arm)), Size(thick, arm))
            }
        }
    }
}
