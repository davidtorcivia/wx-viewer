package zone.disinfo.wx.ui.rooms

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import zone.disinfo.wx.WxState
import zone.disinfo.wx.WxViewModel
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.WeatherRepository
import zone.disinfo.wx.ui.DialogBars
import zone.disinfo.wx.ui.RemovedPlace
import zone.disinfo.wx.ui.RemovedRow
import zone.disinfo.wx.ui.RenamePlace
import zone.disinfo.wx.ui.WebText
import zone.disinfo.wx.ui.Wx
import zone.disinfo.wx.ui.city.FINGER
import zone.disinfo.wx.ui.city.Numeral
import zone.disinfo.wx.ui.city.PAPER
import zone.disinfo.wx.ui.city.SUMI
import zone.disinfo.wx.ui.city.WALL
import zone.disinfo.wx.ui.city.pageName
import zone.disinfo.wx.ui.city.pageStory
import zone.disinfo.wx.ui.city.paper
import zone.disinfo.wx.ui.city.print
import zone.disinfo.wx.ui.city.rememberFibres
import zone.disinfo.wx.ui.city.steadyBars
import zone.disinfo.wx.ui.movePlace
import zone.disinfo.wx.ui.webTextStyle

private val DAY_SKY = Color(0xffa9bfca)
private val NIGHT_SKY = Color(0xff31455a)

/** A page that opens over everything: its [title] and [done] stay at its head, on a sky that goes out into the paper, and [content] is pulled under them. */
@Composable
internal fun OpenPage(title: String, done: String, onDone: () -> Unit, tag: String, doneTag: String = "page_close", content: @Composable ColumnScope.() -> Unit) {
    val fibres = rememberFibres()
    val paper = roomPaper
    val sky = if (Wx.colors.dark) NIGHT_SKY else DAY_SKY
    val sides = steadyBars().only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    Column(
        Modifier.fillMaxSize().drawBehind {
            paper(paper, fibres)
            minOf(size.height, 250.dp.toPx()).let { drawRect(wiped(sky, it), size = Size(size.width, it)) }
        }.windowInsetsPadding(sides).testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 26.dp).padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            WebText(title, 20.5f, 620, Modifier.weight(1f).semantics { heading() }, roomInk)
            SheetWord(done, doneTag, Modifier.semantics { contentDescription = if (doneTag == "settings_close") "Back" else done }, onClick = onDone)
        }
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 26.dp)) {
            content()
            // The last of it can be pulled clear of the bar of the system, and of the keys.
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.safeDrawing))
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** What hangs on the wall for one place, from what is saved of it, and what it was made of. */
private class Print(val of: Any, val image: ImageBitmap?, val width: Int, val height: Int, val luma: IntArray?, val line: String)

/** The prints that hung last, so that a wall that is opened again hangs at once. A few small pictures, and no more. */
private val hung = LruCache<String, Print>(8)

private const val QUARTER = 900_000L
private const val LUMA_GRID = 12

/** Samples a coarse luminance grid off the main thread so [Hanging] never calls [Bitmap.getPixel] during draw. */
private fun sampleLuma(picture: Bitmap): IntArray {
    val grid = IntArray(LUMA_GRID * LUMA_GRID)
    val w = picture.width
    val h = picture.height
    for (gy in 0 until LUMA_GRID) {
        val py = ((gy + .5f) / LUMA_GRID * h).toInt().coerceIn(0, h - 1)
        for (gx in 0 until LUMA_GRID) {
            val px = ((gx + .5f) / LUMA_GRID * w).toInt().coerceIn(0, w - 1)
            val c = picture.getPixel(px, py)
            grid[gy * LUMA_GRID + gx] = ((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) / 10
        }
    }
    return grid
}

@Composable
private fun rememberPrint(state: WxState, place: Place): Print? {
    val context = LocalContext.current
    val units = state.settings.displayUnits
    val mine = state.forecast.takeIf { place.id == state.place?.id }
    val print by produceState(hung[place.id], place, mine, state.placeTemperatures[place.id], units) {
        value = withContext(Dispatchers.Default) {
            val forecast = mine ?: WeatherRepository(context, state.settings.serverUrl).cachedForecast(place)?.forecast
            val now = System.currentTimeMillis()
            val of = listOf(place.lat, place.lon, forecast?.fetchedAt, forecast?.observation, now / QUARTER, units)
            hung[place.id]?.takeIf { it.of == of } ?: pageStory(place, forecast, null, emptyList(), units, now).let { story ->
                val bmp = roomStill(context, place, story.sky)
                val luma = bmp?.let(::sampleLuma)
                val image = bmp?.asImageBitmap()
                Print(of, image, bmp?.width ?: 0, bmp?.height ?: 0, luma, if (forecast == null) "" else story.stops.firstOrNull()?.headline?.joinToString(" ").orEmpty()).also { hung.put(place.id, it) }
            }
        }
    }
    return print
}

/**
 * Your places: the wall on which every place hangs as a print, and the way to find another one. A tap opens a place; holding it, or a tap while the wall is being arranged, opens what can be
 * done with it.
 */
@Composable
internal fun PlacesRoom(state: WxState, model: WxViewModel, onClose: () -> Unit, onLocate: () -> Unit) {
    var searching by rememberSaveable { mutableStateOf(state.places.isEmpty()) }
    Dialog({ if (searching && state.places.isNotEmpty()) searching = false.also { model.search("") } else onClose() }, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        DialogBars(Wx.colors.dark)
        if (searching) Search(state, model, onClose, onLocate) else Hung(state, model, onClose, onLocate) { searching = true }
    }
}

@Composable
private fun Hung(state: WxState, model: WxViewModel, onClose: () -> Unit, onLocate: () -> Unit, onSearch: () -> Unit) {
    val settings = state.settings
    var arranging by rememberSaveable { mutableStateOf(false) }
    var managed by rememberSaveable { mutableStateOf<String?>(null) }
    var removed by remember { mutableStateOf<RemovedPlace?>(null) }
    val type = LocalDensity.current.fontScale
    OpenPage("Your places", "Close", onClose, "places_screen") {
        WebText(if (Wx.colors.dark) "The night\nin your places" else "The weather\nin your places", 31f, 580, Modifier.padding(top = 14.dp, bottom = 26.dp), roomInk, 35f, letterSpacing = -.012f)
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button, onClick = onSearch).testTag("places_find"), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Lens(roomInk)
            WebText(if (type > 1.3f) "Find a place" else "Find a city, ZIP or address", 17f, 460, color = roomInk)
        }
        removed?.takeIf { it.after == settings }?.let { RemovedRow(it, model) }
        BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 14.dp)) {
            val words = 50 * type
            val wall = remember(state.places.size, maxWidth, type) { wall(state.places.size, maxWidth.value, type > 1.3f || maxWidth.value < 250, words) }
            Box(Modifier.fillMaxWidth().height(wall.height.dp)) {
                state.places.forEachIndexed { i, place ->
                    val frame = wall.frames[i]
                    Hanging(state, place, frame, words, {
                        if (arranging) managed = place.id
                        else {
                            model.selectPlace(place.id)
                            onClose()
                        }
                    }) { managed = place.id }
                }
            }
        }
        Column(Modifier.padding(top = 6.dp)) {
            SheetWord(if (arranging) "Done arranging" else "Arrange the wall", "places_arrange") { arranging = !arranging }
            SheetWord(if (settings.locationEnabled) "Where I am is shown first" else "Where I am is not shown", "places_here") { if (settings.locationEnabled) model.disableLocation() else onLocate() }
        }
    }
    managed?.let { id ->
        val place = state.places.find { it.id == id } ?: return@let
        Manage(state, model, place, { managed = null }) { index -> removed = RemovedPlace(place, index, id in settings.alerts.enabledPlaceIds, model.state.settings) }
    }
}

/** The magnifier of the names' row. */
@Composable
private fun Lens(ink: Color) = Canvas(Modifier.size(22.dp)) {
    drawCircle(ink, 6.3.dp.toPx(), Offset(9.5.dp.toPx(), 9.5.dp.toPx()), style = Stroke(1.6.dp.toPx()))
    drawLine(ink, Offset(14.3.dp.toPx(), 14.3.dp.toPx()), Offset(19.5.dp.toPx(), 19.5.dp.toPx()), 1.6.dp.toPx(), StrokeCap.Round)
}

/** One print: the picture of the place, or bare paper, with its degrees, and its name and weather under it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Hanging(state: WxState, place: Place, frame: Frame, words: Float, onOpen: () -> Unit, onHold: () -> Unit) {
    val context = LocalContext.current
    val units = state.settings.displayUnits
    val print = rememberPrint(state, place)
    val numeral = remember { Numeral.of(context) }
    val fibres = rememberFibres()
    val density = LocalDensity.current
    val dark = Wx.colors.dark
    val temperature = (if (place.id == state.place?.id) state.forecast?.observation?.tempF else null) ?: state.placeTemperatures[place.id]
    val degrees = temperature?.let { units.toTemp(it).roundToInt() }
    val highDp = if (frame.width > 200) if (frame.height > 250) 62 else 50 else if (frame.width > 136) 40 else 32
    val highPx = with(density) { highDp.dp.toPx() }
    val numeralPath = remember(numeral, degrees, highPx) { degrees?.let { numeral.path(it, highPx) } }
    // A temperature that is not of now says so, as it did beside the name.
    val line = listOfNotNull(print?.line?.takeIf { it.isNotEmpty() }, state.placeTemperatureLabels[place.id]).joinToString(", ")
    Column(
        Modifier.offset(frame.x.dp, frame.y.dp).width(frame.width.dp).height((frame.height + words).dp).combinedClickable(onLongClickLabel = "Rename, move or take down", role = Role.Button, onLongClick = onHold, onClick = onOpen)
            .semantics(mergeDescendants = true) { stateDescription = degrees?.let { "$it degrees" }.orEmpty() }.testTag("place_print_${place.id}")
    ) {
        Canvas(Modifier.fillMaxWidth().height(frame.height.dp)) {
            val rim = 6.dp.toPx()
            print(Rect(Offset.Zero, size), dark)
            val inside = Size(size.width - 2 * rim, size.height - 2 * rim)
            val image = print?.image
            if (image != null) {
                val (x, y, right, low) = crop(print.width to print.height, inside.width to inside.height)
                drawImage(image, IntOffset(x.roundToInt(), y.roundToInt()), IntSize((right - x).toInt(), (low - y).toInt()), IntOffset(rim.roundToInt(), rim.roundToInt()), IntSize(inside.width.roundToInt(), inside.height.roundToInt()), filterQuality = FilterQuality.Medium)
            } else translate(rim, rim) { paper(if (dark) NIGHT_SKY else WALL, fibres, size = inside) }
            if (degrees != null && numeralPath != null) {
                val left = inside.width - 8.dp.toPx() - numeral.width(degrees) * highPx
                val (pale, mixed) = if (image == null || print.luma == null) dark to false else behind(print.luma, print.width, print.height, inside, Rect(left, 8.dp.toPx(), inside.width - 8.dp.toPx(), 8.dp.toPx() + highPx))
                translate(rim + left, rim + 8.dp.toPx()) {
                    drawPath(numeralPath, if (pale) SUMI else PAPER, if (mixed) .6f else .2f, Stroke((if (mixed) 4 else 2).dp.toPx(), join = StrokeJoin.Round))
                    drawPath(numeralPath, if (pale) PAPER else SUMI)
                }
            }
        }
        WebText(pageName(place), 16f, 620, Modifier.padding(top = 6.dp).testTag("place_name_${place.id}"), roomInk, 20f, 1, overflow = TextOverflow.Ellipsis)
        if (line.isNotEmpty()) WebText(line, 14f, color = roomInk, lineHeight = 18f, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Whether the picture is dark behind the degrees, using its pre-sampled off-Main luminance grid. */
private fun behind(luma: IntArray, width: Int, height: Int, inside: Size, place: Rect): Pair<Boolean, Boolean> {
    if (width <= 0 || height <= 0 || inside.width <= 0f) return false to false
    val (x, y, right) = crop(width to height, inside.width to inside.height)
    val scale = (right - x) / inside.width
    var sum = 0
    var minL = 255
    var maxL = 0
    var count = 0
    for (i in 0 until 6) for (j in 0 until 4) {
        val px = (x + (place.left + place.width * (i + .5f) / 6) * scale) / width
        val py = (y + (place.top + place.height * (j + .5f) / 4) * scale) / height
        val gx = (px * LUMA_GRID).toInt().coerceIn(0, LUMA_GRID - 1)
        val gy = (py * LUMA_GRID).toInt().coerceIn(0, LUMA_GRID - 1)
        val v = luma[gy * LUMA_GRID + gx]
        sum += v
        if (v < minL) minL = v
        if (v > maxL) maxL = v
        count++
    }
    return (sum.toDouble() / count < MIDDLE) to (minL < MIDDLE - 40 && maxL > MIDDLE + 40)
}

/** Dark letters and pale ones are read equally well on a grey as light as this. */
private const val MIDDLE = 118

/** What can be done with a print. */
@Composable
private fun Manage(state: WxState, model: WxViewModel, place: Place, onClose: () -> Unit, onRemoved: (Int) -> Unit) {
    val index = state.settings.places.indexOfFirst { it.id == place.id }
    var renaming by rememberSaveable { mutableStateOf(false) }
    RoomSheet(pageName(place), onClose, "place_sheet", "Done") {
        if (index < 0) SheetWord("Do not show where I am", "hide_here") {
            onClose()
            model.disableLocation()
        } else {
            SheetWord("Rename", "rename_${place.id}") { renaming = true }
            if (index > 0) SheetWord("Move earlier", "move_up_${place.id}") { model.movePlace(place.id, -1) }
            if (index < state.settings.places.lastIndex) SheetWord("Move later", "move_down_${place.id}") { model.movePlace(place.id, 1) }
            SheetWord("Take down", "remove_${place.id}") {
                onClose()
                model.removePlace(place.id)
                onRemoved(index)
            }
        }
    }
    if (renaming) RenamePlace(model, place.id, place.name) { renaming = false }
}

@Composable
private fun Search(state: WxState, model: WxViewModel, onClose: () -> Unit, onLocate: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val ink = roomInk
    OpenPage("Your places", "Close", onClose, "search_screen") {
        WebText("Which place\nshall be printed?", 31f, 580, Modifier.padding(top = 14.dp), ink, 35f, letterSpacing = -.012f)
        BasicTextField(
            query,
            {
                query = it
                model.search(it)
            },
            Modifier.fillMaxWidth().padding(top = 14.dp).heightIn(min = FINGER.dp).focusRequester(focus).semantics { contentDescription = "City, ZIP or address" }.testTag("place_search")
                .drawBehind { drawRect(ink, Offset(0f, size.height - 1.4.dp.toPx()), Size(size.width, 1.4.dp.toPx())) },
            textStyle = webTextStyle(20f, 460).copy(color = ink), singleLine = true, cursorBrush = SolidColor(ink),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Search),
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) WebText("A city, a ZIP or an address", 20f, color = ink.copy(alpha = .75f), maxLines = 1)
                    field()
                }
            },
        )
        LaunchedEffect(Unit) { focus.requestFocus() }
        SheetWord("Use my location", "search_here") { onLocate() }
        searchSays(query, state)?.let { WebText(it, 16f, 460, Modifier.padding(vertical = 14.dp).testTag("search_says").semantics { liveRegion = LiveRegionMode.Polite }, ink) }
        for (place in state.searchResults) Column(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(role = Role.Button) {
                model.addPlace(place)
                onClose()
            }.testTag("search_result").padding(vertical = 9.dp),
        ) {
            WebText(place.name.substringBefore(','), 19f, 600, color = ink)
            val region = place.name.substringAfter(',', "").trim()
            if (region.isNotEmpty()) WebText(region, 14.5f, color = ink)
        }
    }
}

/** What the search says beside its results; null while there are some, or nothing has been asked. */
internal fun searchSays(query: String, state: WxState): String? = when {
    state.searchError != null -> state.searchError
    query.trim().length < 2 -> null
    state.searching -> "Looking"
    state.searchResults.isEmpty() -> "No place is called \u201c${query.trim()}\u201d. Try a city near it, or a ZIP."
    else -> null
}
