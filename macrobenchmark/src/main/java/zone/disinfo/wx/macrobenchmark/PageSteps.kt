package zone.disinfo.wx.macrobenchmark

import android.graphics.Point
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2

/**
 * The ways through the finished app that a person has, for every test that only sees the glass. The app opens on the
 * page of the weather, the sign of the radar leads to the painted map, and the plain radar with its layers, hours and
 * legend lies behind the © of that map. So whoever tests the plain radar goes through that door each time anew: after
 * each cold start and after each other page.
 *
 * [until] is the patience of the test itself: it asks again until its second argument is true, and fails when its time is up.
 */
internal class PageSteps(private val device: UiDevice, private val until: (what: String, seen: () -> Boolean) -> Unit) {
    /**
     * The sign of page [name]. It is a word on the pages of paper and on the plain radar; on the painted map it is a drawing
     * that only says its name. The name of a layer can stand higher up, so only the lowest quarter counts, and there the lowest.
     */
    fun tab(name: String): UiObject2? =
        (device.findObjects(By.text(name)) + device.findObjects(By.desc(name)))
            .filter { it.visibleBounds.height() > 0 && it.visibleBounds.centerY() > device.displayHeight * .75 }
            .maxByOrNull { it.visibleBounds.bottom }

    /** A word lies in the sign that is chosen, a drawing is that sign itself. */
    private fun isOpen(tab: UiObject2) = generateSequence(tab) { it.parent }.take(3).any { it.isSelected }

    /**
     * One tap and no second one: a tap that is lost is a fault of the app. It is given when the sign rests, seen twice at
     * the same place: in the first picture of a cold start the page does not know yet how high the bar of the system is,
     * the sign lies under its buttons, and the finger would press Back or Home and not the sign. A sign that stays there
     * is a fault of the app, and then this fails.
     */
    fun openTab(name: String) {
        var last: Rect? = null
        var tapped = "it was open already"
        until("the sign of the page $name, at rest and clear of the buttons of the system") {
            val tab = tab(name)
            val at = tab?.visibleBounds
            if (tab == null || at == null || at != last || underSystem(at)) {
                last = at
                return@until false
            }
            if (!isOpen(tab)) {
                tapped = "tapped at ${at.toShortString()}"
                tab.click()
            }
            true
        }
        try {
            until("the page $name to be the chosen one") { tab(name)?.let(::isOpen) == true }
        } catch (e: IllegalStateException) {
            // Which page stands there instead tells whether the tap was lost, went to a neighbour, or the next page never came.
            throw IllegalStateException("${e.message}; $tapped; in front: ${device.currentPackageName}; the foot: ${foot()}", e)
        }
    }

    private fun underSystem(sign: Rect) = listOf("Back", "Home", "Recents").any { button ->
        device.findObjects(By.desc(button).clickable(true)).any { it.applicationPackage in BARS && Rect.intersects(it.visibleBounds, sign) }
    }

    private fun foot() = SIGNS.joinToString { name ->
        val tab = runCatching { tab(name) }.getOrNull()
        if (tab == null) "no $name" else runCatching { "$name${if (isOpen(tab)) " (chosen)" else ""} ${tab.visibleBounds.toShortString()}" }.getOrDefault("$name gone")
    }

    /** From any other page to the painted map, which must be the first thing that the sign of the radar shows. */
    fun openPaintedMap() {
        openTab("Radar")
        until("the painted map with the sign of its sources and other maps") { device.hasObject(By.desc(OTHER_MAPS)) }
        check(!device.hasObject(By.res("radar_field"))) { "The plain radar stood where the painted map must come first" }
    }

    /** From any other page, or the painted map itself, to the plain radar on [layer], as a person goes. */
    fun openPlainRadar(layer: String = "Radar") {
        openPaintedMap()
        until("a tap on the sign of the other maps") { device.findObject(By.desc(OTHER_MAPS))?.click() != null }
        press("the map of $layer on the sheet", By.text(if (layer == "Radar") "Radar in colors" else layer), rests = By.text("Sources"))
        until("the plain radar") { device.hasObject(By.res("radar_field")) }
    }

    /**
     * Presses [what] on a page or sheet that is pulled up until it is there. [rests] is its head: nothing is pressed while
     * that still moves. What is looked for must lie lower than [under], for a page behind may hold the same word.
     */
    fun press(what: String, selector: BySelector, rests: BySelector, under: Boolean = false) {
        var head: Rect? = null
        until("$what: its page to come to rest") {
            val now = device.findObject(rests)?.visibleBounds
            (now != null && now == head).also { head = now }
        }
        val top = if (under) head!!.bottom else 0
        var last: Rect? = null
        until(what) {
            val at = device.findObjects(selector).map { it.visibleBounds }.firstOrNull { it.height() > 0 && it.top >= top }
            // The bar of the system lies over the lowest tenth and would take the finger.
            if (at == null || at.bottom > device.displayHeight * .9) {
                last = null
                pullUp()
                false
            } else if (at != last) {
                last = at
                false
            } else device.click(at.centerX(), at.centerY())
        }
    }

    /** A quarter of the glass, and the finger rests before it lifts, so that nothing is flung past. */
    private fun pullUp() {
        val x = device.displayWidth / 2
        val from = Point(x, (device.displayHeight * .70).toInt())
        val to = Point(x, (device.displayHeight * .45).toInt())
        check(device.swipe(arrayOf(from, to, to, to), 20)) { "The page could not be pulled" }
    }

    /** What the page of the weather says of the hour it shows, if [place] is the one that is open: "Now, 68 degrees. …". */
    fun weatherOf(place: String): String? = state { it.contentDescription?.toString() == place }

    /**
     * Whether the page of [place] is open and says that it is [temperature] now, as in "68°". The large number is drawn
     * and is no text, so it is asked of the one thing that speaks for the whole page, which must be as large as a page.
     */
    fun saysNow(place: String, temperature: String): Boolean =
        weatherOf(place)?.startsWith("Now, ${temperature.removeSuffix("°")} degrees.") == true &&
            device.findObjects(By.desc(place)).any { it.visibleBounds.height() > device.displayHeight / 2 }

    /** The state that a visible thing of the app in front says of itself; UiObject2 cannot read it. */
    fun state(isIt: (AccessibilityNodeInfo) -> Boolean): String? {
        fun visit(node: AccessibilityNodeInfo?): String? {
            if (node == null) return null
            if (node.isVisibleToUser && isIt(node)) node.stateDescription?.let { return it.toString() }
            for (index in 0 until node.childCount) visit(node.getChild(index))?.let { return it }
            return null
        }
        return visit(InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow)
    }

    companion object {
        private val SIGNS = listOf("Weather", "Now", "Ten days", "Radar", "Plumes", "Alerts")

        /** Whose buttons Back, Home and Recents are: those of the system itself, or of its home screen, by the age of Android. */
        private val BARS = setOf("com.android.systemui", "com.android.launcher3")

        /** What the © of the painted map says of itself. */
        const val OTHER_MAPS = "Sources, other maps, speed of the rain and your location"
    }
}
