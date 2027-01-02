package zone.disinfo.wx.ui.city

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntSize
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.lang.ref.SoftReference
import java.util.zip.CRC32
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import zone.disinfo.wx.BuildConfig
import zone.disinfo.wx.city.press.CityPage
import zone.disinfo.wx.city.press.Hours
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.city.press.Wish
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.dress.PageDress
import zone.disinfo.wx.print.LivingGlass
import zone.disinfo.wx.sheet.NumberSeat
import zone.disinfo.wx.sheet.PageLook
import zone.disinfo.wx.sheet.SceneInks

/*
 * A living print needs seconds until it stands, and nobody shall wait for it. So a copy of the glass is kept of every place, one for each weather and part of the day, and the next time the page
 * is opened it is there with the first picture of the screen, words and number where they belong, until the print lives under it.
 */

/** The light of a day, as far as a remembered picture may stand for another hour. */
internal enum class DayPart {
    Night, Dawn, Day, Dusk;

    companion object {
        private const val LOW = 1.0

        fun of(hours: Hours, hour: Double): DayPart = hours.light(hour).let { sun ->
            val clock = sun.near(hours.clock(hour))
            when {
                abs(clock - sun.sunrise) <= LOW -> Dawn
                abs(clock - sun.sunset) <= LOW -> Dusk
                clock > sun.sunrise && clock < sun.sunset -> Day
                else -> Night
            }
        }
    }
}

/** Which picture is meant: of a place, on a glass of [width] x [height] px, in this light and [weather]; null as long as nobody knows the weather. */
internal data class SeenKey(val lat: Double, val lon: Double, val width: Int, val height: Int, val part: DayPart, val weather: Weather?) {
    /** Says nothing of the place to whoever reads the names of files. */
    val stem = CRC32().apply { update("${(lat * 100).roundToInt()} ${(lon * 100).roundToInt()} $width $height".toByteArray()) }.value.toString(16) + "_$part"
    val name = "${stem}_$weather"
}

/** What the words on a remembered picture must know of it. */
internal class SeenLook(override val beam: Boolean, override val seat: NumberSeat?, private val inks: SceneInks, private val isTopPale: Boolean) : PageLook {
    override fun inks(hour: Float, wish: Wish?) = inks

    override fun isTopPale(hour: Float, wish: Wish?) = isTopPale

    fun write(to: DataOutputStream) = to.run {
        writeBoolean(beam)
        writeBoolean(isTopPale)
        for (ink in listOf(inks.words, inks.number, inks.top, inks.sky)) writeInt(ink)
        writeBoolean(seat != null)
        seat?.let { for (v in listOf(it.left ?: Double.NaN, it.right ?: Double.NaN, it.top, it.height)) writeDouble(v) }
    }

    companion object {
        fun of(scene: PageLook, hour: Float) = SeenLook(scene.beam, scene.seat, scene.inks(hour, null), scene.isTopPale(hour, null))

        fun read(from: DataInputStream) = from.run {
            val beam = readBoolean()
            val top = readBoolean()
            val inks = SceneInks(readInt(), readInt(), readInt(), readInt())
            fun side() = readDouble().takeIf { !it.isNaN() }
            SeenLook(beam, if (readBoolean()) NumberSeat(side(), side(), readDouble(), readDouble()) else null, inks, top)
        }
    }
}

/** The files of remembered pictures in [folder], never more than [most]; the one that was kept longest ago goes first. */
internal class SeenShelf(private val folder: File, private val most: Int = 40, private val now: () -> Long = System::currentTimeMillis) {
    private fun file(key: SeenKey) = File(folder, key.name)

    /** Without a weather the newest of that place and light. Null: there is none, it is too old, or it cannot be read, and then it is thrown away. */
    fun take(key: SeenKey): Pair<SeenLook, ByteArray>? {
        val file = if (key.weather != null) file(key) else folder.listFiles { f -> f.name.startsWith(key.stem + "_") }?.maxByOrNull { it.lastModified() } ?: return null
        if (!file.isFile) return null
        return try {
            if (now() - file.lastModified() > OLD) throw IOException("too old")
            DataInputStream(file.inputStream().buffered()).use {
                if (it.readInt() != MARK) throw IOException("not a picture")
                val look = SeenLook.read(it)
                val bytes = ByteArray(it.readInt().takeIf { n -> n in 1..MAX } ?: throw IOException("no size"))
                it.readFully(bytes)
                look to bytes
            }
        } catch (_: IOException) {
            file.delete()
            null
        }
    }

    /** Whether the picture of [key] was kept only lately. */
    fun isFresh(key: SeenKey) = file(key).run { isFile && now() - lastModified() < FRESH }

    fun keep(key: SeenKey, look: SeenLook, picture: ByteArray) {
        if (picture.isEmpty() || picture.size > MAX) return
        folder.mkdirs()
        val made = File(folder, "${key.name}.new")
        try {
            DataOutputStream(made.outputStream().buffered()).use {
                it.writeInt(MARK)
                look.write(it)
                it.writeInt(picture.size)
                it.write(picture)
            }
            if (!zone.disinfo.wx.city.CityStore.replaceFile(made, file(key))) throw IOException("cannot be renamed")
            file(key).setLastModified(now())
        } catch (_: IOException) {
            // The page can do without it.
            made.delete()
        }
        folder.listFiles()?.sortedByDescending { it.lastModified() }?.drop(most)?.forEach { it.delete() }
    }

    private companion object {
        const val MARK = 0x5345454E
        const val MAX = 4_000_000
        /** In milliseconds: after so many days the season is another one, and so long nothing newer need be kept. */
        const val OLD = 12 * 86_400_000L
        const val FRESH = 20 * 60_000L
    }
}

/** A remembered picture as it is shown. */
internal class Seen(val picture: ImageBitmap, val look: SeenLook)

internal class SeenPictures private constructor(context: Context) {
    private val app = context.applicationContext
    // Key by VERSION_CODE (zero PackageManager Binder IPC on cold start).
    private val all by lazy { File(app.cacheDir, "seen") }
    private val folder by lazy { File(all, BuildConfig.VERSION_CODE.toString()) }
    private val widgetFolder by lazy { File(folder, "widget") }
    private val shelf by lazy { SeenShelf(folder) }
    private val sizePrefs by lazy { app.getSharedPreferences("wx_seen_size", Context.MODE_PRIVATE) }
    private val memory = object : LinkedHashMap<SeenKey, SoftReference<Seen>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<SeenKey, SoftReference<Seen>>?): Boolean = size > 6
    }
    private val memoryLock = Any()

    /** Says in the log that a remembered picture is there, and [how] it came: the press lane reads it. */
    fun told(how: String) = Log.i(TAG, "a remembered picture, $how, ${SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()} ms after the start of the app")

    fun recordWindowSize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        if (sizePrefs.getInt("w", 0) == width && sizePrefs.getInt("h", 0) == height) return
        sizePrefs.edit().putInt("w", width).putInt("h", height).apply()
    }

    /** Cold-start preloader called from WxApplication on IO so frame 1 hits [peek] synchronously. */
    fun preload(place: Place, sky: Hours) {
        val w = sizePrefs.getInt("w", 0)
        val h = sizePrefs.getInt("h", 0)
        if (w <= 0 || h <= 0) return
        val part = DayPart.of(sky, 0.0)
        val weather = sky.weather(0.0)
        val exact = SeenKey(place.lat, place.lon, w, h, part, weather)
        if (take(exact) != null) return
        take(SeenKey(place.lat, place.lon, w, h, part, null))
    }

    /** Memory-only lookup safe for the main thread; never performs Binder IPC, disk I/O, or JPEG decoding. */
    fun peek(key: SeenKey): Seen? = synchronized(memoryLock) {
        memory[key]?.get()?.let { return it }
        if (key.weather == null) {
            memory.entries.lastOrNull { it.key.stem == key.stem }?.value?.get()
        } else null
    }

    /** Reads from memory or disk; call from Dispatchers.IO. */
    fun take(key: SeenKey): Seen? {
        peek(key)?.let { return it.also { told("at hand") } }
        val (look, bytes) = shelf.take(key) ?: return null
        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
        val picture = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        told("read")
        return Seen(picture.asImageBitmap(), look).also { remember(key, it) }
    }

    /** Size-independent cached woodblock print for [WxWidget] (cropped above bottom hour strip). */
    fun takeWidgetBackdrop(lat: Double, lon: Double, part: DayPart, weather: Weather?): Bitmap? {
        val stem = widgetStem(lat, lon, part)
        val file = if (weather != null) File(widgetFolder, "${stem}_$weather.jpg").takeIf { it.isFile } else null
        val chosen = file ?: widgetFolder.listFiles { f -> f.name.startsWith("${stem}_") && f.name.endsWith(".jpg") }?.maxByOrNull { it.lastModified() } ?: return null
        return try {
            if (System.currentTimeMillis() - chosen.lastModified() > 12 * 86_400_000L) {
                chosen.delete()
                return null
            }
            BitmapFactory.decodeFile(chosen.path)
        } catch (_: Exception) {
            null
        }
    }

    fun isFresh(key: SeenKey) = peek(key) != null && shelf.isFresh(key)

    /** Not for the main thread. */
    fun keep(key: SeenKey, look: SeenLook, picture: Bitmap) {
        remember(key, Seen(picture.asImageBitmap(), look))
        if (shelf.isFresh(key)) return
        val bytes = ByteArrayOutputStream()
        if (picture.compress(Bitmap.CompressFormat.JPEG, QUALITY, bytes)) shelf.keep(key, look, bytes.toByteArray())
        keepWidgetCopy(key, picture)
        all.listFiles()?.filter { it != folder }?.forEach { it.deleteRecursively() }
    }

    private fun keepWidgetCopy(key: SeenKey, picture: Bitmap) {
        val w = picture.width
        val h = (picture.height * 0.78f).roundToInt().coerceIn(1, picture.height)
        if (w <= 0 || h <= 0) return
        val targetW = minOf(w, 480)
        val targetH = maxOf(1, (h.toFloat() * targetW / w).roundToInt())
        val cropped = runCatching {
            val crop = Bitmap.createBitmap(picture, 0, 0, w, h)
            val scaled = if (targetW < w) Bitmap.createScaledBitmap(crop, targetW, targetH, true).also { if (it !== crop) crop.recycle() } else crop
            scaled
        }.getOrNull() ?: return
        try {
            widgetFolder.mkdirs()
            val out = ByteArrayOutputStream()
            if (cropped.compress(Bitmap.CompressFormat.JPEG, 86, out)) {
                val target = File(widgetFolder, "${widgetStem(key.lat, key.lon, key.part)}_${key.weather}.jpg")
                val tmp = File(target.path + ".tmp")
                tmp.writeBytes(out.toByteArray())
                if (!zone.disinfo.wx.city.CityStore.replaceFile(tmp, target)) tmp.delete()
                widgetFolder.listFiles()?.sortedByDescending { it.lastModified() }?.drop(24)?.forEach { it.delete() }
            }
        } catch (_: Exception) {
        } finally {
            cropped.recycle()
        }
    }

    private fun widgetStem(lat: Double, lon: Double, part: DayPart): String =
        CRC32().apply { update("${(lat * 100).roundToInt()} ${(lon * 100).roundToInt()}".toByteArray()) }.value.toString(16) + "_$part"

    fun clear() {
        synchronized(memoryLock) { memory.clear() }
        all.deleteRecursively()
    }

    private fun remember(key: SeenKey, seen: Seen) = synchronized(memoryLock) {
        memory[key] = SoftReference(seen)
    }

    companion object {
        const val TAG = "SeenPicture"
        /** Read twice as fast as WebP, and nobody looks at it for long. */
        private const val QUALITY = 88
        @Volatile private var made: SeenPictures? = null

        fun of(context: Context): SeenPictures = made ?: synchronized(this) { made ?: SeenPictures(context.applicationContext).also { made = it } }
    }
}

private fun seenKey(place: Place, size: IntSize, sky: Hours, hour: Float, told: Boolean) =
    SeenKey(place.lat, place.lon, size.width, size.height, DayPart.of(sky, hour.toDouble()), if (told) sky.weather(hour.toDouble()) else null)

/**
 * The remembered picture of [place] with which its page begins, as it looks at [hour]; null if there is none. [told]: there is a forecast. When one comes before anything is printed, the picture may
 * give way to one of the right weather. Of what [glass] shows at rest a copy is kept for the next time.
 */
@Composable
internal fun rememberSeen(place: Place, sky: Hours, told: Boolean, hour: () -> Float, page: CityPage, turn: PageTurn, glass: LivingGlass, dress: PageDress): Seen? {
    val context = LocalContext.current
    val size = LocalWindowInfo.current.containerSize
    val pictures = remember { SeenPictures.of(context) }
    LaunchedEffect(size) {
        if (size.width > 0 && size.height > 0) withContext(Dispatchers.IO) { pictures.recordWindowSize(size.width, size.height) }
    }
    val key = remember(place.id, size, told) {
        if (size.width > 0 && Snapshot.withoutReadObservation { page.printed.isNaN() })
            seenKey(place, size, sky, Snapshot.withoutReadObservation(hour), told)
        else null
    }
    var seen by remember(place.id, size) { androidx.compose.runtime.mutableStateOf(key?.let(pictures::peek)) }
    LaunchedEffect(key) {
        val target = key ?: return@LaunchedEffect
        // Over a living print nothing old is laid.
        if (!Snapshot.withoutReadObservation { page.printed.isNaN() }) return@LaunchedEffect
        val hot = pictures.peek(target)
        if (hot != null) {
            seen = hot
            pictures.told("at hand")
            return@LaunchedEffect
        }
        val loaded = withContext(Dispatchers.IO) { pictures.take(target) }
        if (loaded != null && Snapshot.withoutReadObservation { page.printed.isNaN() }) {
            seen = loaded
        }
    }
    val now by rememberUpdatedState(sky)
    LaunchedEffect(place.id, size, turn, page, told) {
        if (!told) return@LaunchedEffect
        snapshotFlow { page.printed.takeIf { !it.isNaN() && turn.rests && glass.view != null } }.collectLatest { printed ->
            printed ?: return@collectLatest
            // Everybody in the picture has come by then.
            delay(REST)
            val saveKey = seenKey(place, size, now, printed, true)
            val scene = page.scene ?: return@collectLatest
            // The edge of a storm is somewhere else the next time.
            // Nor does a kept day stay in a picture that is shown for days after it.
            if (page.wish != null || dress.isWorn(printed) || withContext(Dispatchers.IO) { pictures.isFresh(saveKey) } || scene.front(printed, null) != null) return@collectLatest
            val look = SeenLook.of(scene, printed)
            val copy = glass.copy() ?: return@collectLatest
            withContext(Dispatchers.IO + NonCancellable) { pictures.keep(saveKey, look, copy) }
        }
    }
    return seen
}

/** Milliseconds for which a print has stood when it is copied. */
private const val REST = 2500L
