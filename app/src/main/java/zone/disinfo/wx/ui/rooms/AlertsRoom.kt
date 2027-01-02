package zone.disinfo.wx.ui.rooms

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import zone.disinfo.wx.WxState
import zone.disinfo.wx.WxViewModel
import zone.disinfo.wx.alerts.AlertStatusStore
import zone.disinfo.wx.alerts.RadarRainAlerts
import zone.disinfo.wx.alerts.RainWatchController
import zone.disinfo.wx.data.AlertSettings
import zone.disinfo.wx.data.AlertType
import zone.disinfo.wx.data.RainIntensity
import zone.disinfo.wx.location.LocationAccess
import zone.disinfo.wx.ui.LocationPermission
import zone.disinfo.wx.ui.Note
import zone.disinfo.wx.ui.NotificationStatus
import zone.disinfo.wx.ui.ThresholdAlert
import zone.disinfo.wx.ui.ThresholdStops
import zone.disinfo.wx.ui.ValueSlider
import zone.disinfo.wx.ui.WebText
import zone.disinfo.wx.ui.WhereSection
import zone.disinfo.wx.ui.city.FINGER
import zone.disinfo.wx.ui.city.Face
import zone.disinfo.wx.ui.city.PageDoors
import zone.disinfo.wx.ui.city.fading
import zone.disinfo.wx.ui.compactWatchSummary
import zone.disinfo.wx.ui.currentLocationNote
import zone.disinfo.wx.ui.findActivity
import zone.disinfo.wx.ui.land.rememberMotion
import zone.disinfo.wx.ui.movingLocationNote
import zone.disinfo.wx.ui.quietHour
import zone.disinfo.wx.ui.rainThreshold
import zone.disinfo.wx.ui.snowThreshold
import zone.disinfo.wx.ui.temperatureThreshold
import zone.disinfo.wx.ui.typeTag
import zone.disinfo.wx.ui.wind
import zone.disinfo.wx.unexpired

/** Alerts: one sentence to a page, whose underlined words are its choices, and all eight in a row under it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AlertsRoom(state: WxState, model: WxViewModel, doors: PageDoors, onTop: (Boolean) -> Unit, onEnableNotifications: () -> Unit, onEnableBackgroundLocation: () -> Unit, onLocate: () -> Unit, onOpenWarnings: () -> Unit) {
    val context = LocalContext.current
    val settings = state.settings
    val units = settings.displayUnits
    fun save(change: AlertSettings.() -> AlertSettings) {
        val current = model.state.settings
        model.updateSettings(current.copy(alerts = current.alerts.change()))
    }
    var page by rememberSaveable { mutableStateOf(AlertPage.Rain) }
    var choice by rememberSaveable { mutableStateOf<AlertChoice?>(null) }
    var all by rememberSaveable { mutableStateOf(false) }
    val permission = remember(state.permissionRevision, settings) { LocationPermission(LocationAccess.foregroundGranted(context), LocationAccess.backgroundGranted(context), LocationAccess.deviceLocationEnabled(context)) }
    // The app reloads on return from Android settings, when permission may have changed.
    val blocked = remember(state.permissionRevision, settings) { !NotificationManagerCompat.from(context).areNotificationsEnabled() }
    val store = remember { AlertStatusStore(context) }
    val statusRevision by AlertStatusStore.updates.collectAsStateWithLifecycle()
    var now by remember(state.openedAt) { mutableLongStateOf(System.currentTimeMillis()) }
    var checkedAt by remember(statusRevision) { mutableLongStateOf(store.lastCheckedAt()) }
    var withoutRadar by remember(statusRevision) { mutableStateOf(store.placesWithoutRadar()) }
    val life = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(life, state.openedAt) {
        life.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Re-read on resume and tick once per minute for relative time labels instead of 2s polling.
            checkedAt = store.lastCheckedAt()
            withoutRadar = store.placesWithoutRadar()
            while (true) {
                now = System.currentTimeMillis()
                delay(60_000L - now % 60_000L)
            }
        }
    }
    val here = currentLocationNote(settings, permission, now)
    val moving = movingLocationNote(settings, permission)
    val warnings = state.warnings.unexpired(now)
    val watch by RainWatchController.state.collectAsStateWithLifecycle()
    var watchError by remember(settings) { mutableStateOf<String?>(null) }
    val motion = rememberMotion()
    val alertPages = AlertPage.entries
    val pager = rememberPagerState(page.ordinal) { alertPages.size }
    val fling = PagerDefaults.flingBehavior(pager, snapPositionalThreshold = .15f)
    val pagerScope = rememberCoroutineScope()
    LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.drop(1).collect { idx -> alertPages.getOrNull(idx)?.let { page = it } } }
    LaunchedEffect(page) {
        if (pager.currentPage != page.ordinal) {
            if (motion) pager.animateScrollToPage(page.ordinal) else pager.scrollToPage(page.ordinal)
        }
    }
    fun turnTo(target: AlertPage) {
        page = target
        pagerScope.launch { if (motion) pager.animateScrollToPage(target.ordinal) else pager.scrollToPage(target.ordinal) }
    }
    val chosen = alertPages[pager.targetPage.coerceIn(alertPages.indices)]

    Room(doors, "Alerts", onTop) { at ->
        val lie = at.lie
        // All eight are seen at once, beside the sentence or under it where it leaves room for that; else they stand in one row that can be pulled aside.
        val isBeside = at.panel > 0
        val list = alertPages.size * EACH * lie.letters + 8
        val isList = !isBeside && at.foot - lie.date - list >= SENTENCE * lie.letters
        val strip = if (isBeside) 0f else if (isList) list else 62 * lie.letters
        HorizontalPager(
            pager,
            Modifier.offset(y = lie.date.dp).width(lie.room.dp).height((at.foot - strip - lie.date).dp).testTag("alerts_screen"),
            flingBehavior = fling,
            key = { alertPages[it] },
        ) { index ->
            val current = alertPages[index]
            val isHere = index == pager.currentPage
            fun Modifier.hereTag(tag: String) = if (isHere) testTag(tag) else this
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = lie.left.dp)) {
                RoomText(alertState(current, settings, blocked, here.works, checkedAt, now), at, Face.DATE, Modifier.hereTag("alert_check_status").semantics { liveRegion = LiveRegionMode.Polite })
                val lead = lie.leadStyle(LocalDensity.current).copy(color = at.ink)
                Sentence(
                    when {
                        !settings.alerts.enabled -> listOf(Piece("Alerts are off."))
                        blocked -> listOf(Piece("Android is holding back every alert from this app."))
                        !current.isOn(settings) -> listOf(Piece(current.off))
                        else -> alertSentence(current, settings).map { word -> Piece(word.text, word.choice?.let { { choice = it } }) }
                    },
                    lead, Modifier.fillMaxWidth().padding(top = 4.dp).hereTag("alert_sentence"),
                )
                if (settings.alerts.enabled && !blocked) {
                    Under(current, at, state, withoutRadar, warnings.isNotEmpty(), now, isHere)
                    if (current == AlertPage.Warnings) {
                        for (warning in warnings) RoomWord(warning.title.substringBefore(" issued ") + warning.expiresAt?.let { " until " + units.timeOf(it, state.forecast?.timeZone) }.orEmpty(), at, if (isHere) "alerts_warning_${warning.id}" else "", face = Face.LINE, onClick = onOpenWarnings)
                    }
                    if (current == AlertPage.Rain) {
                        val status = watchError ?: compactWatchSummary(watch.summary).takeIf { it != "Off" }?.let { if (watch.active) "$it, until ${units.timeOf(watch.expiresAt)}." else it }
                        status?.let { RoomText(it, at, Face.LINE, Modifier.padding(top = 4.dp).hereTag("rain_watch_status").semantics { liveRegion = LiveRegionMode.Polite }) }
                    }
                    if (current == AlertPage.WithMe) RoomText(state.locationError ?: (if (settings.backgroundLocationEnabled) moving else here).text, at, Face.LINE, Modifier.padding(top = 4.dp))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                    when {
                        !settings.alerts.enabled -> RoomWord("Turn alerts on", at, if (isHere) "turn_alerts_on" else "", onClick = onEnableNotifications)
                        blocked -> RoomWord("Open Android settings", at, if (isHere) "alerts_blocked" else "") {
                            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                        }
                        else -> {
                            RoomWord(if (current.isOn(settings)) "Turn this off" else "Turn this on", at, if (isHere) "alert_turn" else "") {
                                val on = !current.isOn(settings)
                                // The position of the phone needs the person's word first.
                                if (current == AlertPage.WithMe && on && settings.currentPlace == null) choice = AlertChoice.Where else model.updateSettings(current.turned(model.state.settings, on))
                            }
                            if (current == AlertPage.Rain && current.isOn(settings)) {
                                if (watch.active) RoomWord("Stop watching", at, if (isHere) "stop_rain_watch" else "") {
                                    RainWatchController.stop(context)
                                    watchError = null
                                } else RoomWord("Watch closely", at, if (isHere) "start_rain_watch" else "") { watchError = context.findActivity()?.let(RainWatchController::start) }
                            }
                        }
                    }
                    RoomWord("All alerts", at, if (isHere) "alerts_all" else "") { all = true }
                }
            }
        }
        if (!isBeside) Box(Modifier.offset(y = (at.foot - strip).dp).width(lie.room.dp).height(strip.dp).drawBehind { cut(at.ink, 0f) })
        val under = Modifier.offset(y = (at.foot - strip).dp).height(strip.dp)
        if (isBeside) {
            val top = max(lie.top, 4f)
            Box(Modifier.offset(at.panel.dp, top.dp).width((lie.width - at.panel).dp).height((lie.height - top - lie.bottom).dp).verticalScroll(rememberScrollState()), Alignment.CenterStart) {
                PageList(at, Modifier.fillMaxWidth().padding(horizontal = 24.dp), chosen, { alertValue(it, settings, warnings.size) }, ::turnTo)
            }
        } else if (isList) PageList(at, under.width(lie.room.dp).padding(horizontal = lie.left.dp), chosen, { alertValue(it, settings, warnings.size) }, ::turnTo)
        else Pages(at, under, chosen, { alertValue(it, settings, warnings.size) }, ::turnTo)
    }

    if (all) RoomSheet("All alerts", { all = false }) {
        NotificationStatus(state, here, store, checkedAt, ::save, onEnableNotifications)
        for (each in alertPages) Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).selectable(each == page, role = Role.Button) {
                turnTo(each)
                all = false
            }.testTag("alerts_all_${each.name.lowercase()}"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WebText(each.word, 18f, 600, Modifier.weight(1f), roomInk)
            WebText(alertValue(each, settings, warnings.size), 16f, color = roomInk)
        }
        SheetWord("Where to watch", "alerts_where") {
            all = false
            choice = AlertChoice.Where
        }
        Note("This is not an emergency warning service. Alerts can arrive late or not at all, so don't rely on them for your safety.", Modifier.padding(top = 8.dp).testTag("alerts_info_details"))
    }
    choice?.let { open ->
        Choices(open, state, { choice = null }, ::save) { WhereSection(state, model, here, moving, withoutRadar.takeIf { AlertPage.Rain.isOn(settings) }.orEmpty(), ::save, onEnableBackgroundLocation, onLocate, isHeaded = true) }
    }
}

/** The small line under a sentence. */
@Composable
private fun Under(page: AlertPage, at: RoomLie, state: WxState, withoutRadar: Set<String>, isWarned: Boolean, now: Long, isHere: Boolean = true) {
    val watched = state.settings.alerts.run { enabledPlaceIds.map { "saved:$it" } + if (currentLocationEnabled) listOf("current") else emptyList() }
    val text = when {
        page == AlertPage.Rain && watched.any { it in withoutRadar } -> "No live radar in one of these places."
        page == AlertPage.Warnings && state.warningsUnavailable && !isWarned -> "Official warnings could not be checked. There may be some."
        page == AlertPage.Warnings && !isWarned -> "None in force now."
        !page.isOn(state.settings) -> null
        else -> alertAhead(page, state.forecast, state.settings.displayUnits, now)
    } ?: return
    RoomText(text, at, Face.LINE, Modifier.padding(top = 4.dp).then(if (isHere) Modifier.testTag("alert_line") else Modifier))
}

/** How high each of them is in the list, and how much the sentence and its words need over it, in dp of plain letters. */
private const val EACH = 48f
private const val SENTENCE = 235f

/** All eight, one under the other, each with what is set for it; the open one with its seal. */
@Composable
private fun PageList(at: RoomLie, modifier: Modifier, chosen: AlertPage, value: (AlertPage) -> String, onChoose: (AlertPage) -> Unit) = Column(modifier) {
    for (page in AlertPage.entries) {
        val isChosen = page == chosen
        Row(
            Modifier.fillMaxWidth().height((EACH * at.lie.letters).dp).selectable(isChosen, remember { MutableInteractionSource() }, null, role = Role.Tab) { onChoose(page) }.testTag("alert_page_${page.name.lowercase()}")
                .drawBehind {
                    if (page.ordinal > 0) cut(at.ink, 0f)
                    if (isChosen) drawRect(SEAL, Offset(-14.dp.toPx(), size.height / 2 - 3.5.dp.toPx()), Size(7.dp.toPx(), 7.dp.toPx()))
                },
            Arrangement.SpaceBetween, Alignment.CenterVertically,
        ) {
            RoomText(page.word, at, if (isChosen) Face.HERE else Face.PLACE, lines = 1)
            RoomText(value(page), at, Face.CARD, lines = 1)
        }
    }
}

/** All eight in one row that can be pulled aside. */
@Composable
private fun Pages(at: RoomLie, modifier: Modifier, chosen: AlertPage, value: (AlertPage) -> String, onChoose: (AlertPage) -> Unit) {
    val scroll = rememberScrollState()
    val density = LocalDensity.current.density
    val ink = at.ink
    // The chosen one is brought into sight, however it was chosen.
    LaunchedEffect(chosen, scroll.maxValue) { scroll.animateScrollTo((scroll.maxValue * chosen.ordinal / (AlertPage.entries.size - 1f)).roundToInt()) }
    Row(modifier.width(at.lie.room.dp).fading({ scroll.canScrollBackward }, { scroll.canScrollForward }, 26 * density).horizontalScroll(scroll).padding(horizontal = (at.lie.left - 10).dp)) {
        for (page in AlertPage.entries) {
            val isChosen = page == chosen
            Column(
                Modifier.height(56.dp * at.lie.letters).widthIn(min = FINGER.dp).selectable(isChosen, remember { MutableInteractionSource() }, null, role = Role.Tab) { onChoose(page) }.testTag("alert_page_${page.name.lowercase()}").padding(horizontal = 10.dp)
                    .drawBehind { if (isChosen) drawRect(ink, Offset(0f, 2.dp.toPx()), Size(size.width, 2.dp.toPx())) },
                Arrangement.Center,
            ) {
                RoomText(page.word, at, if (isChosen) Face.NOW else Face.CARD, lines = 1)
                RoomText(value(page), at, Face.HOUR, lines = 1)
            }
        }
    }
}

/** The sheet of one word: a few things to choose from, or a number to move. */
@Composable
private fun Choices(choice: AlertChoice, state: WxState, onClose: () -> Unit, save: (AlertSettings.() -> AlertSettings) -> Unit, where: @Composable () -> Unit) {
    val alerts = state.settings.alerts
    val units = state.settings.displayUnits
    fun turn(type: AlertType, on: Boolean) = save { copy(types = if (on) types + type else types - type) }
    RoomSheet(choice.title, onClose, "alert_choice", "Done") {
        when (choice) {
            AlertChoice.Lead -> ValueSlider("Warn me up to", alerts.radarLeadMinutes.toDouble(), remember { (5..60 step 5).map { it.toDouble() } }, { "${it.roundToInt()} minutes before" }) { save { copy(radarLeadMinutes = it.roundToInt()) } }
            AlertChoice.Intensity ->
                if (state.rainNowcast?.hasTypedRates == false) ValueSlider("Radar strength at least", alerts.liveRainMinDbz, remember { (20..45).map { it.toDouble() } }, { "${it.roundToInt()} dBZ" }) { save { copy(liveRainMinDbz = it) } }
                else for ((intensity, word) in listOf(RainIntensity.LIGHT to "Any", RainIntensity.MODERATE to "Steady or heavier", RainIntensity.HEAVY to "Heavy only"))
                    Choice(word, alerts.liveRainIntensity == intensity, "live_intensity_${intensity.name.lowercase()}") {
                        save { copy(liveRainIntensity = intensity) }
                        onClose()
                    }
            AlertChoice.Kinds -> for ((type, word) in listOf(AlertType.RADAR_RAIN to "Rain", AlertType.RADAR_SNOW to "Snow", AlertType.RADAR_WET_SNOW to "Wet snow", AlertType.RADAR_SLEET to "Sleet", AlertType.RADAR_FREEZING_RAIN to "Freezing rain"))
                // One of them stays: to hear of none the whole alert is turned off.
                Choice(word, type in alerts.types, typeTag(type), several = true) { on -> if (on || alerts.types.count { it in RadarRainAlerts.types } > 1) turn(type, on) }
            AlertChoice.Where -> where()
            AlertChoice.Ahead -> ValueSlider("Within the next", alerts.lookaheadHours.toDouble(), remember { (1..24).map { it.toDouble() } }, { if (it.roundToInt() == 1) "1 hour" else "${it.roundToInt()} hours" }, description = "How far ahead") { save { copy(lookaheadHours = it.roundToInt()) } }
            AlertChoice.Quiet -> {
                val hours = remember { (0..23).map { it.toDouble() } }
                ValueSlider("From", alerts.quietStartHour.toDouble(), hours, { quietHour(it.roundToInt(), units) }, description = "Quiet from") { save { copy(quietStartHour = it.roundToInt()) } }
                ValueSlider("Until", alerts.quietEndHour.toDouble(), hours, { quietHour(it.roundToInt(), units) }, description = "Quiet until") { save { copy(quietEndHour = it.roundToInt()) } }
            }
            AlertChoice.Wind -> ThresholdAlert(AlertType.WIND, "Strong wind", "Wind or gusts reach", alerts, alerts.windThresholdMph, remember(units) { ThresholdStops.wind(units) }, { wind(it, units) }, ::turn) { save { copy(windThresholdMph = it) } }
            AlertChoice.Heat -> ThresholdAlert(AlertType.HEAT, "Heat", "Temperature reaches", alerts, alerts.heatThresholdF, remember(units) { ThresholdStops.heat(units) }, { temperatureThreshold(it, units) }, ::turn) { save { copy(heatThresholdF = it) } }
            AlertChoice.Cold -> ThresholdAlert(AlertType.COLD, "Cold", "Temperature drops to", alerts, alerts.coldThresholdF, remember(units) { ThresholdStops.cold(units) }, { temperatureThreshold(it, units) }, ::turn) { save { copy(coldThresholdF = it) } }
            AlertChoice.Amount -> {
                ThresholdAlert(AlertType.RAIN, "Rain", "At least", alerts, alerts.rainThresholdIn, remember(units) { ThresholdStops.rain(units) }, { rainThreshold(it, units) }, ::turn) { save { copy(rainThresholdIn = it) } }
                ThresholdAlert(AlertType.SNOW, "Snow", "At least", alerts, alerts.snowThresholdIn, remember(units) { ThresholdStops.snow(units) }, { snowThreshold(it, units) }, ::turn) { save { copy(snowThresholdIn = it) } }
            }
        }
    }
}
