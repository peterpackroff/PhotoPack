package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.Measured
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.ParentDataModifier
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.VerticalAlignmentLine
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import io.github.vandmollevej.photopack.domain.MenuItem
import io.github.vandmollevej.photopack.resources.items_favourites
import io.github.vandmollevej.photopack.resources.menu_close
import io.github.vandmollevej.photopack.resources.menu_face_recognition
import io.github.vandmollevej.photopack.resources.menu_geotags
import io.github.vandmollevej.photopack.resources.menu_help
import io.github.vandmollevej.photopack.resources.menu_log_out
import io.github.vandmollevej.photopack.resources.menu_people
import io.github.vandmollevej.photopack.resources.menu_settings
import io.github.vandmollevej.photopack.resources.menu_shared_items
import io.github.vandmollevej.photopack.resources.menu_sharing
import io.github.vandmollevej.photopack.resources.Res
import io.github.vandmollevej.photopack.resources.settings_section_tags
import io.github.vandmollevej.photopack.resources.who_title
import io.github.vandmollevej.photopack.theme.PhotoPackColors
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.StringResource

// UNSPECIFIED: no sizes have been given yet (see docs/DESIGN.md). These are numbers that were already in the app: 24 dp round
// the buttons (the padding of the old menu window) and 12 dp between them (as in the footer).
/** The room at each side of every box, so that they all have the same width. */
internal val BoxSides = 40.dp

private val BoxPadding = 24.dp
private val ButtonGap = 12.dp
private const val ButtonsPerRow = 3

// The owner's choice (2026-12-27): twice as big as before, both the circle (64 dp) and the icon (28 dp), with small text below.
private val MenuButtonSize = 128.dp
private val MenuIconSize = 56.dp

// The owner asked for rounded corners and a blurred background. 28 dp is the corner of the dialog of Material 3.
internal val BoxShape = RoundedCornerShape(28.dp)

/** How much the screen behind an open box is blurred (see docs/DESIGN.md). */
internal val BackgroundBlur = 20.dp

/** The white glow round the button that opened an overlay (the owner, 2026-12-30). */
private val TriggerGlow = Shadow(radius = 24.dp, color = Color.White, spread = 8.dp)

/** The one way anything behind an overlay is blurred. */
internal fun Modifier.veiled(on: Boolean): Modifier = if (on) blur(BackgroundBlur) else this

/**
 * What lies in a window of its own (a [androidx.compose.ui.window.Popup]) cannot blur what is behind it by itself: it says
 * so here, and the app is blurred from its root.
 */
internal object WindowVeil {
    var open by mutableStateOf(0)
        private set

    @Composable
    fun Register() {
        DisposableEffect(Unit) {
            open++
            onDispose { open-- }
        }
    }
}

/**
 * The burger menu (requirement R65): a wide box in its full height over the whole screen, the left column included, with
 * the items as icons without circles, three in a row, each with its name below; the three ways to recognise faces on a line
 * of their own under a heading; and Settings and Log out as words at the very bottom. [tags] is false for a user who may not
 * change tags: the page of all tags is not for them.
 */
@Composable
internal fun MenuOverlay(tags: Boolean, onDismiss: () -> Unit, onChoose: (MenuItem) -> Unit) {
    BoxOverlay(
        onDismiss,
        // Help at the top right, on the line of the cross: words alone, as large as the heading of a part but not heavy
        // (the owner, 2027-01-02).
        topRight = { MenuWord(MenuItem.Help, symbol = PeopleSymbols.QuestionMark, symbolSize = 16.dp, onClick = { onChoose(MenuItem.Help) }) },
        // Words at the very bottom: Settings to the left and Log out, heavier and with its symbol, to the right (the owner, 2026-12-30).
        bar = {
            MenuWord(MenuItem.Settings, onClick = { onChoose(MenuItem.Settings) })
            Spacer(Modifier.weight(1f))
            MenuWord(MenuItem.LogOut, strong = true, onClick = { onChoose(MenuItem.LogOut) })
        },
    ) {
        val below = setOf(MenuItem.Settings, MenuItem.LogOut, MenuItem.Help)
        MenuRows(MenuItem.entries.filter { it !in FaceItems && it !in below && (tags || it != MenuItem.Tags) }, onChoose)
        SectionHeading(Res.string.menu_face_recognition, Modifier.headingPart(), air = 0.dp)
        MenuRows(FaceItems, onChoose)
    }
}

/** The ways to recognise faces, under a heading of their own (the owner, 2026-12-30 and 2027-01-02). */
private val FaceItems = listOf(MenuItem.FaceTraining, MenuItem.CheckFaces, MenuItem.SwipeFaces, MenuItem.WhoIsIt)

@Composable
private fun MenuRows(items: List<MenuItem>, onChoose: (MenuItem) -> Unit) {
    items.chunked(ButtonsPerRow).forEach { row ->
        Row(Modifier.fillMaxWidth()) {
            row.forEach { item ->
                MenuCell(item, Modifier.weight(1f), onClick = { onChoose(item) })
            }
            if (row.size < ButtonsPerRow) Spacer(Modifier.weight((ButtonsPerRow - row.size).toFloat()))
        }
    }
}

/** An item of the burger menu that is its name in brown text; a [strong] one is heavier and has its symbol in front. */
@Composable
private fun MenuWord(
    item: MenuItem,
    strong: Boolean = false,
    symbol: ImageVector? = if (strong) item.icon() else null,
    symbolSize: Dp = 24.dp,
    onClick: () -> Unit,
) {
    Row(
        Modifier.clickable(role = Role.Button, onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (symbol != null) Icon(symbol, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.size(symbolSize))
        Text(stringResource(item.title()), color = PhotoPackColors.Brown, fontWeight = if (strong) FontWeight.SemiBold else null)
    }
}

/** An item of the burger menu: its symbol alone, with its name in small brown text below. */
@Composable
private fun MenuCell(item: MenuItem, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clickable(role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box {
            Icon(item.icon(), contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.size(MenuIconSize))
            // "Who is it?" is the bust with the question mark across it, as the face finder.
            if (item == MenuItem.WhoIsIt) {
                Icon(Symbols.FaceFinderGap, contentDescription = null, tint = PhotoPackColors.Cream, modifier = Modifier.size(MenuIconSize))
                Icon(Symbols.FaceFinderMark, contentDescription = null, tint = PhotoPackColors.Brown, modifier = Modifier.size(MenuIconSize))
            }
        }
        Text(stringResource(item.title()), color = PhotoPackColors.Brown, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
    }
}

/**
 * A box with rounded corners, inside the safe area, with the closing X at its top left. The screen behind it is blurred by
 * whoever shows the box (see [BackgroundBlur]). A touch anywhere outside the box calls [onDismiss]; the layer that catches
 * it is invisible, because no colour for a dimmed one has been given. Every ordinary box starts at the same height, under
 * the buttons at the top of the screen; a [large] window starts at the top (the owner, 2026-12-28).
 */
@Composable
internal fun BoxOverlay(
    onDismiss: () -> Unit,
    scrolls: Boolean = true,
    /** Given for a box that hangs from the top of the screen, under this. */
    header: (@Composable () -> Unit)? = null,
    large: Boolean = false,
    /** False for a box without the cross: it is closed by the button that opened it, or a touch outside it. */
    cross: Boolean = true,
    /** Only as wide as what is in it, at the right. */
    narrow: Boolean = false,
    /** A wide box that hangs under the button of the [header] that opened it, so that the two are seen to belong together. */
    attached: Boolean = false,
    /**
     * The box reaches down to the bottom (or the bar). Every box does, as the large ones; not one that only hangs under or
     * beside the button that opened it.
     */
    tall: Boolean = !narrow && !attached,
    /** The content fills the box to its edges, as a map does, and the cross lies on top of it. */
    bleed: Boolean = false,
    title: String? = null,
    /** What stands at the right on the line of the cross. */
    topRight: (@Composable () -> Unit)? = null,
    /** What stands over the screen outside the box, in the safe area. */
    corner: (@Composable BoxScope.() -> Unit)? = null,
    /** The buttons of the box, inside it at the bottom right, with the same room above and below (the owner, 2026-12-30). */
    bar: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val close = stringResource(Res.string.menu_close)
    val trigger = OverlayTrigger.hold()?.shown()
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
        Box(
            Modifier
                .fillMaxSize()
                .semantics { contentDescription = close }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onClick = onDismiss,
                ),
        )
        // The button that opened the box, where it stands, over the blur: sharp and blue (the owner, 2026-12-29).
        if (trigger != null) {
            val place = with(LocalDensity.current) {
                Modifier
                    .offset { IntOffset((trigger.at.left - origin.x).roundToInt(), (trigger.at.top - origin.y).roundToInt()) }
                    .size(trigger.at.width.toDp(), trigger.at.height.toDp())
                    .dropShadow(CircleShape, TriggerGlow)
                    // Solid under the button, so that the glow does not shine through its see-through blue.
                    .background(PhotoPackColors.RoyalBlue, CircleShape)
            }
            trigger.blue(place, onDismiss)
        }
        val box: @Composable () -> Unit = if (bleed) {
            {
                Box(
                    Modifier
                        .padding(horizontal = EdgePadding, vertical = EdgePadding)
                        .clip(BoxShape)
                        .background(PhotoPackColors.Cream)
                        .border(1.dp, PhotoPackColors.Edge, BoxShape)
                        .pointerInput(Unit) { detectTapGestures { } }
                        .fillMaxSize(),
                ) {
                    Column(Modifier.fillMaxSize()) {
                        Column(Modifier.weight(1f).fillMaxWidth(), content = content)
                        if (bar != null) BoxButtons(Modifier.padding(BoxPadding), bar)
                    }
                    CircleButton(PeopleSymbols.Close, close, onDismiss, Modifier.padding(BoxPadding))
                }
            }
        } else {
            {
            Column(
                Modifier
                    .padding(
                        // As wide as the Geotags box, the same for every box (the owner, 2026-12-29).
                        start = EdgePadding,
                        end = EdgePadding,
                        top = if (attached) 0.dp else EdgePadding,
                        bottom = EdgePadding,
                    )
                    // A little shadow under a box that hangs from its button (the owner, 2026-12-30).
                    .then(if (attached) Modifier.shadow(16.dp, BoxShape, ambientColor = PhotoPackColors.Brown, spotColor = PhotoPackColors.Brown) else Modifier)
                    .clip(BoxShape)
                    .background(PhotoPackColors.Cream)
                    .border(1.dp, PhotoPackColors.Edge, BoxShape)
                    // A touch in the box, between the buttons, must not reach the layer behind it that closes the box.
                    .pointerInput(Unit) { detectTapGestures { } }
                    .then(if (narrow) Modifier.width(IntrinsicSize.Max) else Modifier.fillMaxWidth())
                    .then(if (tall) Modifier.fillMaxHeight() else Modifier)
                    .padding(BoxPadding),
                verticalArrangement = Arrangement.spacedBy(ButtonGap),
            ) {
                if (cross || title != null) {
                    Row(
                        if (topRight != null) Modifier.fillMaxWidth() else Modifier,
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(ButtonGap),
                    ) {
                        if (cross) CircleButton(PeopleSymbols.Close, close, onDismiss)
                        if (title != null) Text(title, color = PhotoPackColors.Brown, style = MaterialTheme.typography.titleLarge)
                        if (topRight != null) {
                            Spacer(Modifier.weight(1f))
                            topRight()
                        }
                    }
                }
                Stack(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = tall)
                        // A box with a list of its own scrolls that list instead.
                        .then(if (scrolls) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                    above = if (cross || title != null) ButtonGap else null,
                    content = content,
                )
                // With the gap of the column there is as much room over the buttons as under them.
                if (bar != null) BoxButtons(Modifier.padding(top = BoxPadding - ButtonGap), bar)
            }
            }
        }
        if (header != null) {
            // The keyboard lies over a box that hangs from the top; it does not squeeze the box (the owner, 2026-12-29).
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))) {
                header()
                Box(Modifier.weight(1f, fill = false).fillMaxWidth(), contentAlignment = if (narrow || attached) Alignment.TopEnd else Alignment.TopCenter) { box() }
            }
        } else {
            val sides = WindowInsetsSides.Top + WindowInsetsSides.Horizontal
            val insets = sides + WindowInsetsSides.Bottom
            // Under the buttons at the top only where one of them must stay in sight: the one that opened the box.
            val top = if (large || (trigger == null && corner == null)) 0.dp else BoxTop - EdgePadding
            Column(Modifier.fillMaxSize()) {
                Box(
                    Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(insets)).padding(top = top),
                    contentAlignment = if (narrow) Alignment.TopEnd else Alignment.TopCenter,
                ) { box() }
            }
        }
        if (corner != null) Box(Modifier.fillMaxSize().safeDrawingPadding(), content = corner)
    }
}

/** The buttons of a box, at its right. */
@Composable
private fun BoxButtons(modifier: Modifier, content: @Composable RowScope.() -> Unit) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ButtonGap, Alignment.End), content = content)
}

/** The cream bar at the bottom of a page that is kept for buttons, always at the same place. */
@Composable
internal fun BottomBar(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(PhotoPackColors.Cream)
            .pointerInput(Unit) { detectTapGestures { } }
            // Only the keyboard lifts the buttons: the room under them is the same as over them, in every box (the owner, 2026-12-29).
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .windowInsetsPadding(WindowInsets.ime.only(WindowInsetsSides.Bottom))
            .padding(start = BottomPadding, end = BottomPadding, top = EdgePadding, bottom = EdgePadding),
        horizontalArrangement = Arrangement.spacedBy(ButtonGap, Alignment.End),
        content = content,
    )
}

/**
 * The only rooms there are between parts that stand over each other, in every box, in Settings and in the setup
 * (docs/DESIGN.md, "The room between the parts"). [Stack] gives them; nothing sets a room of its own.
 */
internal object Room {
    /** From the words over a field down to their own field. */
    val Label = 8.dp

    /** Between two boxes, fields or texts. */
    val Part = 12.dp

    /** Over and under a line, a heading, and words with their field, so that nobody doubts what the words belong to. */
    val Section = 24.dp

    /** From a dropdown to its open list. */
    val List = 4.dp

    /** On a page of Settings: over the heading of a section. */
    val TitleOver = 28.dp

    /** On a page of Settings: under the heading of a section. */
    val TitleUnder = 16.dp

    /** On a page of Settings: between everything else. */
    val Even = 16.dp
}

/** The room above and below a line, the same everywhere in the app (the owner, 2026-12-28). */
internal val LineSpace = Room.Part

/** Where an ordinary box starts, under the safe area: below the buttons at the top of a screen. */
private val BoxTop = TopButtonSize + EdgePadding

/** The line between two parts. Its room is given by what stands around it ([Stack]). */
@Composable
internal fun BoxDivider() {
    HorizontalDivider(Modifier.linePart(), color = PhotoPackColors.Edge)
}

/**
 * True on a page with even room (the pages of Settings): [Room.TitleOver] over and [Room.TitleUnder] under the heading of a
 * section, [Room.Even] between everything else, and [Room.Label] between the words over a field and the field (the owner,
 * 2026-12-30).
 */
internal val LocalEvenRoom = staticCompositionLocalOf { false }

/** The room a check box has in itself, over and under its words, on a page with even room. */
internal val EvenRowAir = 8.dp

/** What a part of a box is, as far as the room around it goes. A part with no mark is a box. */
internal enum class Kind {
    Box,

    /** A line of a list: 44 high with its text in the middle, so it has [LineSpace] of room in itself. */
    Row,
    Line,
    Heading,

    /** The heading of a section of a page: more room over it than under it, so that it is seen to belong to what follows. */
    Title,

    /** A filled box: the room is seen in full on both sides, also next to a line of a list. */
    Block,

    /** The words over a field: far from what is before them, close to their own field. */
    Label,

    /** Words with their field, as one. */
    Group,
}

/**
 * The room to set between two parts, on a page with [even] room or in any other box. What a line of a list has in itself is
 * taken off, so that the room seen is the same.
 */
internal fun roomBetween(before: Kind, now: Kind, even: Boolean = false): Dp {
    fun air(kind: Kind) = if (kind == Kind.Row) rowAir(even) else 0.dp
    fun apart(kind: Kind) = kind != Kind.Box && kind != Kind.Block && kind != Kind.Row
    val seen = when {
        even && now == Kind.Title -> Room.TitleOver
        before == Kind.Label -> Room.Label
        even && before == Kind.Title -> Room.TitleUnder
        even -> Room.Even
        apart(before) || apart(now) -> Room.Section
        else -> Room.Part
    }
    if (!even && (before == Kind.Block || now == Kind.Block)) return seen
    return (seen - air(before) - air(now)).coerceAtLeast(0.dp)
}

private fun rowAir(even: Boolean) = if (even) EvenRowAir else Room.Part

private data class Part(val kind: Kind = Kind.Box, val weight: Float = 0f, val fill: Boolean = true, val align: Alignment.Horizontal? = null)

private class PartData(private val change: (Part) -> Part) : ParentDataModifier {
    override fun Density.modifyParentData(parentData: Any?): Any = change(parentData as? Part ?: Part())
}

/** A line of a list, or a list of them. */
internal fun Modifier.rowPart(): Modifier = then(PartData { it.copy(kind = Kind.Row) })

internal fun Modifier.titlePart(): Modifier = then(PartData { it.copy(kind = Kind.Title) })

internal fun Modifier.blockPart(): Modifier = then(PartData { it.copy(kind = Kind.Block) })

internal fun Modifier.headingPart(): Modifier = then(PartData { it.copy(kind = Kind.Heading) })

/** The words over a field; [FieldLabel] has it. */
internal fun Modifier.labelPart(): Modifier = then(PartData { it.copy(kind = Kind.Label) })

/** Words with their field; [FieldGroup] has it. */
internal fun Modifier.groupPart(): Modifier = then(PartData { it.copy(kind = Kind.Group) })

private fun Modifier.linePart(): Modifier = then(PartData { it.copy(kind = Kind.Line) })

private object StackScope : ColumnScope {
    override fun Modifier.weight(weight: Float, fill: Boolean): Modifier = then(PartData { it.copy(weight = weight, fill = fill) })

    override fun Modifier.align(alignment: Alignment.Horizontal): Modifier = then(PartData { it.copy(align = alignment) })

    override fun Modifier.alignBy(alignmentLineBlock: (Measured) -> Int): Modifier = this

    override fun Modifier.alignBy(alignmentLine: VerticalAlignmentLine): Modifier = this
}

/**
 * The column of every box (docs/DESIGN.md, "The room between the parts"): the rooms of [Room],
 * none between the lines of a list, and no line at the top. Change it here and
 * nowhere else. What is narrower than the box stands at its left (the owner, 2026-12-30).
 * [above] is the room there already is over the stack, under the cross; null when nothing stands over it.
 */
@Composable
internal fun Stack(modifier: Modifier = Modifier, above: Dp? = null, content: @Composable ColumnScope.() -> Unit) {
    val even = LocalEvenRoom.current
    Layout({ StackScope.content() }, modifier) { all, constraints ->
        fun part(m: Measurable) = m.parentData as? Part ?: Part()
        // Never a line where the content starts (the owner, 2026-12-30).
        val measurables = all.dropWhile { part(it).kind == Kind.Line }
        val parts = measurables.map { part(it) }
        fun air(p: Part) = if (p.kind == Kind.Row) rowAir(even) else 0.dp
        val gaps = IntArray(parts.size) { i ->
            val gap = if (i == 0) {
                if (above == null) 0.dp else Room.Section - above - air(parts[i])
            } else {
                roomBetween(parts[i - 1].kind, parts[i].kind, even)
            }
            gap.roundToPx().coerceAtLeast(0)
        }
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val placed = arrayOfNulls<Placeable>(parts.size)
        var used = gaps.sum()
        measurables.forEachIndexed { i, m ->
            if (parts[i].weight == 0f) {
                val left = if (constraints.hasBoundedHeight) (constraints.maxHeight - used).coerceAtLeast(0) else constraints.maxHeight
                placed[i] = m.measure(loose.copy(maxHeight = left)).also { used += it.height }
            }
        }
        val weights = parts.sumOf { it.weight.toDouble() }.toFloat()
        val rest = if (constraints.hasBoundedHeight) (constraints.maxHeight - used).coerceAtLeast(0) else 0
        measurables.forEachIndexed { i, m ->
            if (parts[i].weight > 0f) {
                val share = (rest * parts[i].weight / weights).toInt()
                val fixed = if (!constraints.hasBoundedHeight) loose else loose.copy(minHeight = if (parts[i].fill) share else 0, maxHeight = share)
                placed[i] = m.measure(fixed).also { used += it.height }
            }
        }
        val width = maxOf(constraints.minWidth, placed.maxOfOrNull { it!!.width } ?: 0).coerceAtMost(constraints.maxWidth)
        layout(width, used.coerceIn(constraints.minHeight, constraints.maxHeight)) {
            var y = 0
            placed.forEachIndexed { i, p ->
                y += gaps[i]
                p!!.place((parts[i].align ?: Alignment.Start).align(p.width, width, layoutDirection), y)
                y += p.height
            }
        }
    }
}

/** The symbol of a menu item. */
private fun MenuItem.icon(): ImageVector = when (this) {
    MenuItem.Favourites -> SearchSymbols.Favorite
    MenuItem.Sharing -> Symbols.Share
    MenuItem.SharedItems -> Symbols.FolderShared
    MenuItem.Geotags -> Symbols.LocationOn
    MenuItem.People -> Symbols.Person
    MenuItem.Tags -> SearchSymbols.Tag
    MenuItem.FaceTraining -> FaceWay.Training.icon
    MenuItem.CheckFaces -> FaceWay.Check.icon
    MenuItem.SwipeFaces -> FaceWay.Swipe.icon
    MenuItem.WhoIsIt -> Symbols.Person
    MenuItem.LogOut -> Symbols.Logout
    MenuItem.Settings -> Symbols.Settings
    MenuItem.Help -> PeopleSymbols.QuestionMark
}

/** The words of a menu item. They are not written on the button, only said by a screen reader. */
private fun MenuItem.title(): StringResource = when (this) {
    MenuItem.Favourites -> Res.string.items_favourites
    MenuItem.Sharing -> Res.string.menu_sharing
    MenuItem.SharedItems -> Res.string.menu_shared_items
    MenuItem.Geotags -> Res.string.menu_geotags
    MenuItem.People -> Res.string.menu_people
    MenuItem.Tags -> Res.string.settings_section_tags
    MenuItem.FaceTraining -> FaceWay.Training.title
    MenuItem.CheckFaces -> FaceWay.Check.title
    MenuItem.SwipeFaces -> FaceWay.Swipe.title
    MenuItem.WhoIsIt -> Res.string.who_title
    MenuItem.LogOut -> Res.string.menu_log_out
    MenuItem.Settings -> Res.string.menu_settings
    MenuItem.Help -> Res.string.menu_help
}

