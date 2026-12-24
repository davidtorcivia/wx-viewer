package zone.disinfo.wx.city

/**
 * Unpacks what the kit's coder has packed, docs/scene-packs.md: every dot or byte is told bit by bit, and each bit is
 * guessed from what is known already. The guesses must be the same numbers as where it was packed, so nothing here may
 * be rounded another way, reordered or done in single precision. The kit's codec.js is the original; both change together.
 */
internal object PlaneCoder {
    /** Says that the bits make no sense. */
    class Nonsense(message: String) : Exception(message)

    fun interface Bits {
        /** The next bit, which is 1 with a chance of [p] in 65536. */
        fun bit(p: Int): Int
    }

    /** The packed bits from [at] to [end] of [bytes]. */
    class PackedBits(private val bytes: ByteArray, private var at: Int, private val end: Int) : Bits {
        private var low = 0L
        private var high = 0xffffffffL
        private var x = 0L
        private var over = 0

        init {
            repeat(4) { x = x shl 8 or next() }
        }

        private fun next(): Long {
            if (at < end) return bytes[at++].toLong() and 255
            // The last bits need a few bytes more than were written.
            if (++over > 8) throw Nonsense("it ends too early")
            return 0
        }

        override fun bit(p: Int): Int {
            val range = high - low
            val middle = low + (range ushr 16) * p + ((range and 65535) * p ushr 16)
            val bit = if (x <= middle) 1 else 0
            if (bit == 1) high = middle else low = middle + 1
            while (low xor high and 0xff000000L == 0L) {
                low = low shl 8 and 0xffffffffL
                high = high shl 8 and 0xffffffffL or 255
                x = x shl 8 and 0xffffffffL or next()
            }
            return bit
        }
    }

    private val SQUASH = IntArray(4096)
    private val STRETCH = IntArray(4096)
    private val RATE = IntArray(256) { (65536 / (it + 1.6)).toInt() }

    init {
        val knots = intArrayOf(
            1, 2, 3, 6, 10, 16, 27, 45, 73, 120, 194, 310, 488, 747, 1101, 1546, 2047, 2549, 2994, 3348, 3607, 3785, 3901, 3975,
            4022, 4050, 4068, 4079, 4085, 4089, 4092, 4093, 4094,
        )
        fun squash(d: Int): Int {
            if (d > 2047) return 4095
            if (d < -2047) return 0
            val part = d and 127
            val i = (d shr 7) + 16
            return knots[i] * (128 - part) + knots[i + 1] * part + 64 shr 7
        }
        for (i in 0 until 4096) SQUASH[i] = squash(i - 2048)
        var from = 0
        for (x in -2047..2047) {
            val v = squash(x)
            for (i in from..v) STRETCH[i] = x
            from = v + 1
        }
        for (i in from until 4096) STRETCH[i] = 2047
    }

    private const val PLANE_GUESSES = 7
    private const val BYTE_GUESSES = 14
    private const val TILE = 8
    private const val LEARNT = 20

    /** What has been learnt so far. Planes of one kind share it, in the order in which they were packed. */
    class Learnt private constructor(guesses: Int, contexts: Int, plane: Boolean) {
        val chance = CharArray(guesses shl 16) { '\u8000' }
        val seen = ByteArray(guesses shl 16)
        val weight = DoubleArray(guesses * contexts) { .2 }
        val flag = CharArray(if (plane) 65536 else 0) { '\u8000' }
        val flagSeen = ByteArray(flag.size)
        val last = CharArray(if (plane) 1024 * 33 else 0) { (SQUASH[((it % 33 - 16) * 128 + 2048).coerceIn(0, 4095)] * 16).toChar() }

        companion object {
            fun forPlanes() = Learnt(PLANE_GUESSES, 4096, true)
            fun forBytes() = Learnt(BYTE_GUESSES, 4096, false)
        }
    }

    private fun mix(a: Int, b: Int): Int {
        val c = (a xor b) * -0x61c8864f
        return c xor (c ushr 15)
    }

    private fun Bits.flag(t: Learnt, i: Int): Int {
        val p = t.flag[i].code
        val bit = bit(p.coerceIn(32, 65504))
        val m = t.flagSeen[i].toInt()
        t.flag[i] = (p + (((if (bit == 1) 65535 else 0) - p) * RATE[m] shr 16)).toChar()
        if (m < 50) t.flagSeen[i] = (m + 1).toByte()
        return bit
    }

    /**
     * Fills [d], [w] x [h], with the numbers of [tones] tones. [under] are up to four known planes of the same size, those
     * that tell most first. Where [need] is 0 nothing was told, and the dot is 0. [goOn] is asked every few rows; it may
     * throw to end the work.
     */
    fun plane(c: Bits, t: Learnt, d: ByteArray, w: Int, h: Int, tones: Int, under: List<ByteArray>, need: ByteArray?, kind: Int, goOn: () -> Unit) {
        val bits = 32 - Integer.numberOfLeadingZeros(maxOf(1, tones - 1))
        val chance = t.chance
        val seen = t.seen
        val weight = t.weight
        val last = t.last
        val slot = IntArray(PLANE_GUESSES)
        val say = IntArray(PLANE_GUESSES)
        val about = IntArray(PLANE_GUESSES)
        val r0 = under.getOrNull(0)
        val r1 = under.getOrNull(1)
        val r2 = under.getOrNull(2)
        val r3 = under.getOrNull(3)
        fun at(r: ByteArray, x: Int, y: Int) = if (x < 0 || y < 0 || x >= w || y >= h) 0 else r[y * w + x].toInt() and 255
        fun flat(r: ByteArray?, x0: Int, y0: Int, x1: Int, y1: Int): Int {
            if (r == null) return 1
            val v = r[y0 * w + x0]
            for (y in y0 until y1) for (x in x0 until x1) if (r[y * w + x] != v) return 0
            return 1
        }
        val across = (w + TILE - 1) / TILE
        // Whether the tile is one tone, here and in the row of tiles above, with one more at each side.
        val same = IntArray(across + 2)
        val above = IntArray(across + 2)
        for (top in 0 until h step TILE) {
            goOn()
            val bottom = minOf(h, top + TILE)
            same.copyInto(above)
            for (tile in 0 until across) {
                val x0 = tile * TILE
                val x1 = minOf(w, x0 + TILE)
                val v = if (top > 0) d[(top - 1) * w + x0].toInt() and 255 else 0
                var any = need == null
                if (need != null) for (y in top until bottom) for (x in x0 until x1) if (need[y * w + x] != 0.toByte()) any = true
                if (!any) {
                    same[tile + 1] = 1
                    for (y in top until bottom) d.fill(0, y * w + x0, y * w + x1)
                    continue
                }
                var up = 1
                if (top > 0) for (x in x0 until minOf(x1 + 1, w)) if (d[(top - 1) * w + x].toInt() and 255 != v) up = 0
                val place = (kind shl 8) or (if (v != 0) 128 else 0) or (up shl 6) or (flat(r0, x0, top, x1, bottom) shl 5) or
                    (flat(r1, x0, top, x1, bottom) shl 4) or (same[tile] shl 3) or (above[tile + 1] shl 2) or (above[tile + 2] shl 1)
                val one = c.flag(t, place + 0x8000)
                same[tile + 1] = one
                if (one == 1) for (y in top until bottom) {
                    if (need == null) d.fill(v.toByte(), y * w + x0, y * w + x1)
                    else for (x in x0 until x1) d[y * w + x] = if (need[y * w + x] != 0.toByte()) v.toByte() else 0
                }
            }
            for (y in top until bottom) for (tile in 0 until across) {
                if (same[tile + 1] == 1) continue
                for (x in tile * TILE until minOf(w, tile * TILE + TILE)) {
                    val i = y * w + x
                    if (need != null && need[i] == 0.toByte()) {
                        d[i] = 0
                        continue
                    }
                    val a = if (x > 0) d[i - 1].toInt() and 255 else 0
                    val b = if (y > 0) d[i - w].toInt() and 255 else 0
                    val ab = if (x > 0 && y > 0) d[i - w - 1].toInt() and 255 else 0
                    val e = if (y > 0 && x < w - 1) d[i - w + 1].toInt() and 255 else 0
                    val aa = if (x > 1) d[i - 2].toInt() and 255 else 0
                    val bb = if (y > 1) d[i - w - w].toInt() and 255 else 0
                    val ee = if (y > 0 && x < w - 2) d[i - w + 2].toInt() and 255 else 0
                    var q = 0
                    var qe = 0
                    var qs = 0
                    var qw = 0
                    var qn = 0
                    var qse = 0
                    if (r0 != null) {
                        q = r0[i].toInt() and 255
                        qe = at(r0, x + 1, y)
                        qs = at(r0, x, y + 1)
                        qw = at(r0, x - 1, y)
                        qn = at(r0, x, y - 1)
                        qse = at(r0, x + 1, y + 1)
                    }
                    val u = if (r1 != null) r1[i].toInt() and 255 else 0
                    if (a == b && a == ab && a == e) { // Level all round: one yes or no.
                        val edge = (if (q == qw && q == qn) 0 else 1) or (if (q == qe && q == qs) 0 else 2) or
                            (if (r1 != null && (u != at(r1, x - 1, y) || u != at(r1, x, y - 1) || u != at(r1, x + 1, y) || u != at(r1, x, y + 1))) 4 else 0)
                        val near = edge or (if (aa == a) 8 else 0) or (if (bb == a) 16 else 0) or (if (ee == a) 32 else 0)
                        val place = mix(mix(kind * 31 + (if (a != 0) 1 + (a shr 1) else 0), near), (q shr 1) * 8 + (if (u != 0) 1 else 0)) and 0x7fff
                        if (c.flag(t, place) == 1) {
                            d[i] = a.toByte()
                            continue
                        }
                    }
                    // The tone, highest bit first.
                    val slope = (a + b - ab).coerceIn(0, tones - 1)
                    about[0] = mix(mix(kind * 7 + 1, a * 64 + b), ab * 64 + e)
                    about[1] = mix(mix(kind * 7 + 3, a * 64 + aa), b * 64 + bb)
                    about[2] = mix(mix(kind * 7 + 5, q * 64 + u), (if (r2 != null) r2[i].toInt() and 255 else 0) * 64 + (if (r3 != null) r3[i].toInt() and 255 else 0))
                    about[3] = mix(mix(kind * 7 + 7, b * 64 + e), ee * 64 + slope)
                    about[4] = mix(mix(kind * 7 + 8, slope * 64 + q), u)
                    about[5] = mix(mix(mix(kind * 7 + 9, (a shr 1) * 64 + (b shr 1)), (e shr 1) * 64 + (ab shr 1)), (q shr 1) * 64 + (u shr 1))
                    about[6] = mix(mix(mix(kind * 7 + 10, q * 64 + a), qs * 64 + qe), qse * 64 + b)
                    var s = 1
                    val row = ((kind shl 1) or (if (a == b) 1 else 0)) * 64
                    repeat(bits) {
                        val from = (row + (s and 63) and 4095) * PLANE_GUESSES
                        var sum = 0.0
                        for (j in 0 until PLANE_GUESSES) {
                            val z = (mix(about[j], s * 0x2F0B4C47) and 65535) + (j shl 16)
                            slot[j] = z
                            val p = STRETCH[chance[z].code ushr 4]
                            say[j] = p
                            sum += p * weight[from + j]
                        }
                        val level = round(sum)
                        val guess = SQUASH[level + 2048]
                        // A last correction by where we are in the tone.
                        val line = ((kind and 3 shl 8) or (s and 255)) * 33
                        val place = (level + 2048) * 32 / 4096.0
                        val left = place.toInt()
                        val part = place - left
                        val mended = (last[line + left].code * (1 - part) + last[line + left + 1].code * part) / 16
                        val bit = c.bit(Math.round(guess * 8 + mended * 8).toInt().coerceIn(48, 65488))
                        val miss = ((if (bit == 1) 4095 else 0) - guess) * .000000004
                        val goal = if (bit == 1) 65535 else 0
                        for (j in 0 until PLANE_GUESSES) {
                            weight[from + j] += say[j] * miss
                            val z = slot[j]
                            val m = seen[z].toInt()
                            val p = chance[z].code
                            chance[z] = (p + ((goal - p) * RATE[m] shr 16)).toChar()
                            if (m < LEARNT) seen[z] = (m + 1).toByte()
                        }
                        val k = line + if (part > .5) left + 1 else left
                        last[k] = (last[k].code + (goal - last[k].code) * .02).toInt().toChar()
                        s = s * 2 + bit
                    }
                    val tone = s - (1 shl bits)
                    if (tone >= tones) throw Nonsense("a tone that is not told")
                    d[i] = tone.toByte()
                }
            }
        }
    }

    private fun round(sum: Double): Int = if (sum < -2047) -2047 else if (sum > 2047) 2047 else Math.round(sum).toInt()

    /** Fills [d] with plain bytes: numbers and words. [goOn] as in [plane]. */
    fun bytes(c: Bits, t: Learnt, d: ByteArray, goOn: () -> Unit = {}) {
        val chance = t.chance
        val seen = t.seen
        val weight = t.weight
        val slot = IntArray(BYTE_GUESSES)
        val say = IntArray(BYTE_GUESSES)
        val about = IntArray(BYTE_GUESSES)
        val places = IntArray(1 shl 16) { -1 }
        var word = 0
        var match = 0
        var long = 0
        for (i in d.indices) {
            if (i and 4095 == 0) goOn()
            fun back(n: Int) = if (i >= n) d[i - n].toInt() and 255 else 0
            val a = back(1)
            val b = back(2)
            val e = back(3)
            val f = back(4)
            val g = back(5)
            word = if (a in 97..122 || a in 65..90 || a >= 128) mix(word, a) else 0
            if (long > 0 && match < i && d[match].toInt() and 255 == a) {
                match++
                long++
            } else long = 0
            if (i > 5) {
                val place = mix(mix(a or (b shl 8) or (e shl 16) or (f shl 24), g), back(6)) and 65535
                if (long == 0) {
                    match = places[place]
                    if (match > 0) {
                        while (long < 32 && match - 1 - long >= 0 && d[match - 1 - long] == d[i - 1 - long]) long++
                        if (long < 4) long = 0
                    }
                }
                places[place] = i
            }
            val four = (a shl 24) or (b shl 16) or (e shl 8) or f
            about[0] = mix(1, 0)
            about[1] = mix(2, a)
            about[2] = mix(3, (a shl 8) or b)
            about[3] = mix(4, (a shl 16) or (b shl 8) or e)
            about[4] = mix(5, four)
            // Bytes in columns are foreseen by the format, but no pack has any yet: one column.
            about[5] = mix(6, a shl 8)
            about[6] = mix(7, (a shl 16) or (b shl 8))
            about[7] = mix(8, word)
            about[8] = mix(9, mix(word, (a shl 8) or b))
            about[9] = mix(10, (a shl 16) or (a shl 8))
            about[10] = mix(11, (a shr 4 shl 8) or (b shr 4 shl 4) or (e shr 4))
            about[11] = mix(12, mix(four, g))
            about[12] = mix(13, if (long > 0) ((d[match].toInt() and 255) shl 8) or minOf(long, 31) else 0)
            about[13] = mix(14, a)
            val trust = if (long > 15) 3 else if (long > 7) 2 else if (long > 0) 1 else 0
            var s = 1
            repeat(8) {
                val from = (3072 + ((trust shl 8) or s and 1023)) * BYTE_GUESSES
                var sum = 0.0
                for (j in 0 until BYTE_GUESSES) {
                    val z = (mix(about[j], s * 0x2F0B4C47) and 65535) + (j shl 16)
                    slot[j] = z
                    val p = STRETCH[chance[z].code ushr 4]
                    say[j] = p
                    sum += p * weight[from + j]
                }
                val guess = SQUASH[round(sum) + 2048]
                val bit = c.bit((guess * 16).coerceIn(48, 65488))
                val miss = ((if (bit == 1) 4095 else 0) - guess) * .000000008
                val goal = if (bit == 1) 65535 else 0
                for (j in 0 until BYTE_GUESSES) {
                    weight[from + j] += say[j] * miss
                    val z = slot[j]
                    val m = seen[z].toInt()
                    val p = chance[z].code
                    chance[z] = (p + ((goal - p) * RATE[m] shr 16)).toChar()
                    if (m < LEARNT) seen[z] = (m + 1).toByte()
                }
                s = s * 2 + bit
            }
            d[i] = s.toByte()
        }
    }
}
