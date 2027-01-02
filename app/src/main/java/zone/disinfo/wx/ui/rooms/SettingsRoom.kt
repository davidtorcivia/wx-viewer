package zone.disinfo.wx.ui.rooms

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import zone.disinfo.wx.WxState
import zone.disinfo.wx.WxViewModel
import zone.disinfo.wx.data.*
import zone.disinfo.wx.diag.WxDiag
import zone.disinfo.wx.ui.Credits
import zone.disinfo.wx.ui.DownloadedData
import zone.disinfo.wx.ui.LocationFix
import zone.disinfo.wx.ui.LocationProblem
import zone.disinfo.wx.ui.Note
import zone.disinfo.wx.ui.PillAction
import zone.disinfo.wx.ui.ServerChoice
import zone.disinfo.wx.ui.SwitchRow
import zone.disinfo.wx.ui.Wx
import zone.disinfo.wx.ui.city.pageName
import zone.disinfo.wx.ui.degrees
import zone.disinfo.wx.ui.webTextStyle
import zone.disinfo.wx.ui.wind
import zone.disinfo.wx.wallpaper.WxWallpaperService

/** What a word on the page of Settings opens. */
internal enum class Setting(val title: String) {
    Temperature("Temperature"), Clock("The clock"), Wind("Wind"), Rain("Rain"), Dark("When the page is dark"), Here("Where I am"), Pages("Pages"), Holidays("Holidays"),
    Server("Weather server"), Data("Kept on this phone"), Credits("Privacy and credits"),
}

/** A piece of a sentence of Settings; with a [setting] it is a word that can be changed. */
internal data class SettingWord(val text: String, val setting: Setting? = null)

/** The weather as it is, told in the units that are chosen; without a forecast only the units. */
internal fun unitSentence(place: Place?, forecast: Forecast?, units: DisplayUnits, now: Long): List<SettingWord> {
    fun text(text: String) = SettingWord(text)
    val clock = SettingWord(units.timeOf(now, forecast?.timeZone), Setting.Clock)
    val temperature = forecast?.currentTemperature(now)
    val gust = forecast?.observation?.gustMph ?: forecast?.hours?.lastOrNull { it.timeMillis <= now }?.gustMph
    if (place == null || temperature == null) return listOf(
        text("Temperatures are in "), SettingWord("°${units.temperatureUnit.code}", Setting.Temperature), text(", wind in "), SettingWord(units.windLabel, Setting.Wind), text(" and rain in "),
        SettingWord(if (units.precipitationUnit == PrecipitationUnit.MM) "millimeters" else "inches", Setting.Rain), text(". The clock says "), clock, text("."),
    )
    val ahead = forecast.hours.filter { it.timeMillis >= now }
    val rain = ahead.sumOf { it.precipIn ?: 0.0 }
    val snow = ahead.sumOf { it.snowIn ?: 0.0 }
    // Snow is told as snow, and only where some is to come.
    val fall = if (snow >= .1) Subject.Snow to snow else Subject.Rain to rain
    val name = if (place.isCurrent) " here at " else " in ${pageName(place)} at "
    return listOf(
        text("It is "), SettingWord("${degrees(temperature, units)}${units.temperatureUnit.code}", Setting.Temperature), text(name), clock,
        text(if (gust == null) ". Wind is told in " else ". Gusts are at "), SettingWord(if (gust == null) units.windLabel else wind(gust, units), Setting.Wind), text(", with "),
        SettingWord(fall.first.run { says(of.convert(fall.second, units), units) }, Setting.Rain), text(" of ${fall.first.word.lowercase()} to come."),
    )
}

internal fun darkWord(mode: ThemeMode) = when (mode) {
    ThemeMode.SKY -> "when the sun sets"
    ThemeMode.SYSTEM -> "when the phone does"
    ThemeMode.DARK -> "always"
    ThemeMode.LIGHT -> "never"
}

/** Settings: the weather in one sentence whose words are the units, and a few more sentences under it for all the rest. */
@Composable
internal fun SettingsRoom(state: WxState, model: WxViewModel, onClose: () -> Unit, onTop: (Boolean) -> Unit, onLocate: () -> Unit, cannotPaint: Boolean, onPaint: () -> Unit) {
    val settings = state.settings
    val units = settings.displayUnits.asPreferences()
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf<Setting?>(null) }
    val dark = Wx.colors.dark
    LaunchedEffect(dark) { onTop(dark) }
    val ink = roomInk
    fun piece(word: SettingWord) = Piece(word.text, word.setting?.let { { open = it } })
    OpenPage("Settings", "Close", onClose, "settings_screen", "settings_close") {
        Sentence(unitSentence(state.place, state.forecast, units, System.currentTimeMillis()).map(::piece), webTextStyle(31f, 580, 37f, -.012f).copy(color = ink), Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 34.dp).testTag("settings_sentence"))
        val style = webTextStyle(19f, 460, 30f).copy(color = ink)
        /** One choice in one sentence; not only its word but the whole line answers a finger. */
        @Composable
        fun line(tag: String, before: String, word: String, setting: Setting, after: String = ".") {
            Box(
                Modifier.fillMaxWidth().heightIn(min = 60.dp).pointerInput(setting) { detectTapGestures { open = setting } }.drawBehind { cut(ink, 0f) },
                Alignment.CenterStart,
            ) { Sentence(listOf(Piece(before), Piece(word) { open = setting }, Piece(after)), style, Modifier.fillMaxWidth().padding(vertical = 12.dp).testTag(tag)) }
        }
        line("settings_dark", "The page turns dark ", darkWord(settings.themeMode), Setting.Dark)
        line("settings_here", "Where I am is ", if (state.locating) "being looked for" else if (settings.locationEnabled) "shown" else "not shown", Setting.Here)
        Box(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).pointerInput(Unit) { detectTapGestures { launchLiveWallpaper(context) } }.drawBehind { cut(ink, 0f) },
            Alignment.CenterStart,
        ) {
            Sentence(
                listOf(Piece("Live wallpaper — "), Piece("set as wallpaper") { launchLiveWallpaper(context) }, Piece(".")),
                style,
                Modifier.fillMaxWidth().padding(vertical = 12.dp).testTag("settings_wallpaper"),
            )
        }
        line("settings_holidays", "Holidays are ", if (settings.holidays) "kept" else "not kept", Setting.Holidays)
        if (cannotPaint) line("settings_pages", "The radar could not be painted — ", "try again", Setting.Pages)
        line("settings_source", "The weather comes from ", settings.serverUrl.substringAfter("://").trimEnd('/'), Setting.Server)
        line("settings_kept", "Offline packs and ", "kept data", Setting.Data, " on this phone.")
        line("settings_credits", "Read about ", "privacy and credits", Setting.Credits)
        if (WxDiag.enabled) {
            Box(
                Modifier.fillMaxWidth().heightIn(min = 60.dp).pointerInput(Unit) { detectTapGestures { WxDiag.flush("manual_tap", includeThreads = true) } }.drawBehind { cut(ink, 0f) },
                Alignment.CenterStart,
            ) {
                Sentence(
                    listOf(Piece("Diagnostic log (${WxDiag.sessionId}) — "), Piece("send now") { WxDiag.flush("manual_tap", includeThreads = true) }, Piece(".")),
                    style,
                    Modifier.fillMaxWidth().padding(vertical = 12.dp).testTag("settings_diag"),
                )
            }
            if (WxDiag.lastStatus.isNotEmpty()) Note(WxDiag.lastStatus)
        }
        // What came of clearing is said where it was asked for, and here when the sheet is gone.
        state.cacheClearStatus?.let { Note(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
    }
    val shut = { open = null }
    fun save(value: UnitPreferences) {
        model.updateSettings(model.state.settings.copy(unitPreferences = value, units = if (value.temperatureUnit == TemperatureUnit.C) Units.METRIC else Units.IMPERIAL))
        shut()
    }
    open?.let { setting ->
        RoomSheet(setting.title, shut, "setting_sheet") {
            when (setting) {
                Setting.Temperature -> for ((unit, word) in listOf(TemperatureUnit.F to "Fahrenheit", TemperatureUnit.C to "Celsius")) Choice(word, units.temperatureUnit == unit, if (unit == TemperatureUnit.C) "units_metric" else "units_imperial") { save(units.copy(temperatureUnit = unit)) }
                Setting.Clock -> for ((clock, word) in listOf(ClockFormat.H12 to "12 hours", ClockFormat.H24 to "24 hours")) Choice(word, units.clockFormat == clock, "units_clock_${clock.code}") { save(units.copy(clockFormat = clock)) }
                Setting.Wind -> for ((unit, word) in listOf(WindUnit.MPH to "Miles per hour", WindUnit.KMH to "Kilometers per hour", WindUnit.KNOTS to "Knots")) Choice(word, units.windUnit == unit, "units_wind_${unit.code}") { save(units.copy(windUnit = unit)) }
                Setting.Rain -> for ((unit, word) in listOf(PrecipitationUnit.IN to "Inches", PrecipitationUnit.MM to "Millimeters")) Choice(word, units.precipitationUnit == unit, "units_precip_${unit.code}") { save(units.copy(precipitationUnit = unit)) }
                Setting.Dark -> for ((mode, word) in listOf(ThemeMode.SKY to "When the sun sets", ThemeMode.SYSTEM to "When the phone does", ThemeMode.DARK to "Always", ThemeMode.LIGHT to "Never")) Choice(word, settings.themeMode == mode, "theme_${mode.name.lowercase()}") {
                    model.updateSettings(model.state.settings.copy(themeMode = mode))
                    shut()
                }
                Setting.Here -> {
                    val place = settings.currentPlace
                    SwitchRow(
                        "Show where I am",
                        if (state.locating) "Finding your position" else if (!settings.locationEnabled) "" else if (place == null) "No position yet" else "${place.name}, at ${units.timeOf(place.updatedAt)}",
                        settings.locationEnabled, { if (it) onLocate() else model.disableLocation() }, tag = "my_location",
                    )
                    if (state.locationError != null) LocationProblem(state, onLocate) else if (settings.locationEnabled) PillAction(LocationFix.REFRESH.label, enabled = !state.locating, onClick = onLocate)
                }
                Setting.Pages -> {
                    Note("This phone could not draw the painted radar, so the Radar page fell back to plain radar.")
                    PillAction("Try painted radar again") {
                        onPaint()
                        shut()
                    }
                }
                Setting.Holidays -> SwitchRow("Keep holidays", "On some evenings the picture keeps the day.", settings.holidays, { model.updateSettings(model.state.settings.copy(holidays = it)) }, tag = "holidays")
                Setting.Server -> ServerChoice(state, model)
                Setting.Data -> DownloadedData(state, model)
                Setting.Credits -> Credits()
            }
        }
    }
}

private fun launchLiveWallpaper(context: Context) {
    val direct = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
        putExtra(
            WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
            ComponentName(context, WxWallpaperService::class.java),
        )
    }
    val launched = runCatching { context.startActivity(direct) }.isSuccess
    if (!launched) {
        runCatching { context.startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)) }
    }
}
