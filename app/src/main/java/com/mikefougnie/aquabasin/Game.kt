package com.mikefougnie.aquabasin

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.random.Random

/** Game rules only. No Android classes, so it can be unit tested on any computer. */

const val N = 11
const val MAXH = 5
const val HS = 0.5f
const val PER_LEVEL = 20
const val DRAIN_MAX = 45f
const val QUAKE_MAX = 220f

enum class Kind(val label: String, val hint: String, val color: Int) {
    UP("Raise", "Builds land up", 0x22d84f),
    DOWN("Lower", "Cuts land down", 0xff2f2f),
    WATER("Water", "Fills a lake", 0x37d6e8),
    FIRE("Fireball", "Aim at a lake", 0xff6a2b),
    ICE("Ice", "Freezes a lake", 0xd8f6ff),
    BOMB("Bomb", "Blows a hole", 0xff8a2b)
}

data class Cell(val x: Int, val y: Int)

class Piece(val kind: Kind, var cells: List<Cell>) {
    var x = 4
    var y = 6
    var z = 0f
    var aimed = false
    val width get() = cells.maxOf { it.x }
    val depth get() = cells.maxOf { it.y }
}

/** Things the screen and speaker react to. */
interface Events {
    fun burst(x: Float, y: Float, z: Float, color: Int, count: Int, up: Float) {}
    fun tone(freq: Float, seconds: Float, wave: Wave, volume: Float, slideTo: Float = 0f) {}
    fun say(text: String) {}
    fun spawned() {}
}

enum class Wave { SINE, SQUARE, SAW, TRIANGLE }

fun idx(x: Int, y: Int) = y * N + x
fun inBoard(x: Int, y: Int) = x in 0 until N && y in 0 until N
fun worldX(x: Float) = x - (N - 1) / 2f
fun worldX(x: Int) = worldX(x.toFloat())

fun tierName(level: Int) = when {
    level < 4 -> "Drizzle"
    level < 7 -> "Shower"
    level < 10 -> "Storm"
    else -> "Deluge"
}

private val SHAPES: List<List<Cell>> = listOf(
    listOf(0, 0, 1, 0, 2, 0), listOf(0, 0, 1, 0, 0, 1), listOf(0, 0, 1, 0, 0, 1, 1, 1),
    listOf(0, 0, 1, 0, 2, 0, 1, 1), listOf(0, 0, 1, 0, 2, 0, 2, 1), listOf(0, 0, 1, 0, 2, 0, 3, 0),
    listOf(0, 0, 1, 0, 1, 1, 2, 1), listOf(0, 0, 1, 0, 2, 0, 0, 1, 0, 2),
    listOf(0, 0, 1, 0, 2, 0, 0, 1, 2, 1, 0, 2, 1, 2, 2, 2),
    listOf(0, 0),
    listOf(0, 0, 1, 0),
    listOf(0, 0, 1, 0, 2, 0, 0, 1),
    listOf(1, 0, 2, 0, 0, 1, 1, 1),
    listOf(0, 0, 2, 0, 0, 1, 1, 1, 2, 1),
    listOf(1, 0, 0, 1, 1, 1, 2, 1, 1, 2),
    listOf(0, 0, 1, 1),
    listOf(0, 0, 1, 1, 2, 2),
    listOf(0, 0, 1, 0, 2, 0, 3, 0, 0, 1, 3, 1, 0, 2, 3, 2, 0, 3, 1, 3, 2, 3, 3, 3)
).map { s -> s.chunked(2).map { Cell(it[0], it[1]) } }

class Game(
    val free: Boolean,
    val startLevel: Int,
    private val events: Events = object : Events {},
    private val random: Random = Random.Default
) {
    val height = IntArray(N * N)
    val water = FloatArray(N * N)
    val ice = FloatArray(N * N)
    val hole = BooleanArray(N * N)

    var score = 0; private set
    var pieces = 0; private set
    var level = startLevel; private set
    var drain = 0f
    var multiplier = 1; private set
    var over = false; private set
    var shake = 0f; private set
    var fast = false

    private var coolDown = 0f
    private var flowClock = 0f
    private var secondClock = 0f
    private var next: Piece
    lateinit var piece: Piece; private set
    val nextKind get() = next.kind

    init {
        next = draw()
        spawn()
    }

    fun quake() = height.sum() / QUAKE_MAX
    fun wet(i: Int) = water[i] > 0.04f
    fun surface(i: Int) = (height[i] + water[i]) * HS

    private fun draw(): Piece {
        val r = random.nextFloat()
        val kind = when {
            pieces < 3 -> Kind.UP
            pieces < 5 -> Kind.WATER
            else -> {
                val q = min(1f, quake())
                val k = when {
                    r < .40f -> Kind.UP
                    r < .55f + q * .1f -> Kind.DOWN
                    r < .76f + q * .05f -> Kind.WATER
                    r < .90f -> Kind.FIRE
                    r < .95f -> Kind.ICE
                    else -> Kind.BOMB
                }
                if (k == Kind.BOMB && pieces < 20) Kind.WATER else k
            }
        }
        var cells = listOf(Cell(0, 0))
        if (kind == Kind.UP || kind == Kind.DOWN) {
            cells = SHAPES[if (pieces < 3) intArrayOf(0, 1, 4)[pieces] else random.nextInt(SHAPES.size)]
        }
        if (kind == Kind.WATER && pieces > 8) {
            // drops come 1, 2 or 3 squares wide
            val s = random.nextFloat()
            val size = if (s < .1f && pieces > 30) 3 else if (s < .4f) 2 else 1
            cells = (0 until size * size).map { Cell(it % size, it / size) }
        }
        return Piece(kind, cells)
    }

    private fun spawn() {
        piece = next
        next = draw()
        piece.x = 4
        piece.y = 6
        piece.z = MAXH * HS + 6.5f
        fast = false
        coolDown = .15f
        clamp()
        events.spawned()
    }

    private fun clamp() {
        piece.x = piece.x.coerceIn(0, N - 1 - piece.width)
        piece.y = piece.y.coerceIn(0, N - 1 - piece.depth)
    }

    fun move(dx: Int, dy: Int) {
        piece.x += dx
        piece.y += dy
        clamp()
        events.tone(300f, .03f, Wave.TRIANGLE, .05f)
    }

    /** Centre the piece on a tapped square. */
    fun aim(c: Cell) {
        piece.x = c.x - (piece.width / 2f - .1f).roundToInt()
        piece.y = c.y - (piece.depth / 2f - .1f).roundToInt()
        clamp()
    }

    fun rotate() {
        val turned = piece.cells.map { Cell(-it.y, it.x) }
        val minX = turned.minOf { it.x }
        val minY = turned.minOf { it.y }
        piece.cells = turned.map { Cell(it.x - minX, it.y - minY) }
        clamp()
        events.tone(520f, .06f, Wave.TRIANGLE, .12f)
    }

    fun lakeFrom(start: Int): List<Int> {
        if (!wet(start)) return emptyList()
        val seen = linkedSetOf(start)
        val queue = ArrayDeque<Int>()
        queue.add(start)
        while (queue.isNotEmpty()) {
            val i = queue.removeLast()
            val x = i % N
            val y = i / N
            for ((a, b) in listOf(x + 1 to y, x - 1 to y, x to y + 1, x to y - 1)) {
                if (!inBoard(a, b)) continue
                val j = idx(a, b)
                if (wet(j) && seen.add(j)) queue.add(j)
            }
        }
        return seen.toList()
    }

    private fun lakeCount(): Int {
        val done = HashSet<Int>()
        var count = 0
        for (i in 0 until N * N) {
            if (i in done || !wet(i)) continue
            val lake = lakeFrom(i)
            done.addAll(lake)
            if (lake.sumOf { water[it].toDouble() } >= 1.5) count++
        }
        return count
    }

    private fun add(points: Float) {
        score += points.roundToInt() * multiplier
    }

    private fun punch(i: Int) {
        height[i] = 0
        hole[i] = true
        water[i] = 0f
        ice[i] = 0f
    }

    fun land() {
        val p = piece
        val color = p.kind.color
        for (c in p.cells) {
            val x = p.x + c.x
            val y = p.y + c.y
            val i = idx(x, y)
            val wx = worldX(x)
            val wz = worldX(y)
            val top = surface(i)
            when (p.kind) {
                Kind.UP -> {
                    if (hole[i]) hole[i] = false else height[i] = min(MAXH, height[i] + 1)
                    ice[i] = 0f
                    events.burst(wx, top + .4f, wz, color, 4, 2f)
                }
                Kind.DOWN -> {
                    if (height[i] > 0) height[i]--
                    events.burst(wx, top + .3f, wz, color, 5, 2f)
                }
                Kind.WATER -> {
                    if (hole[i]) {
                        drain += 2f
                    } else {
                        water[i] += if (p.cells.size > 1) 1.3f else 2f
                    }
                    events.burst(wx, top + .3f, wz, color, 12, 3f)
                }
                Kind.FIRE -> {
                    val lake = lakeFrom(i)
                    if (lake.isNotEmpty()) {
                        val volume = lake.sumOf { water[it].toDouble() }.toFloat()
                        for (j in lake) {
                            events.burst(worldX(j % N), surface(j), worldX(j / N), 0xeaf6ff, 5, 4f)
                            water[j] = 0f
                            ice[j] = 0f
                        }
                        val points = volume * lake.size * 10 + 100
                        add(points)
                        drain = max(0f, drain - volume * 1.5f)
                        events.say("Lake boiled +${points.roundToInt() * multiplier}")
                    } else {
                        if (height[i] > 0) height[i] = max(0, height[i] - 2) else punch(i)
                        events.say("Scorched the ground")
                        shake = .3f
                    }
                    events.burst(wx, top + .3f, wz, color, 18, 4f)
                    events.tone(180f, .5f, Wave.SAW, .1f, 40f)
                }
                Kind.ICE -> {
                    val lake = lakeFrom(i)
                    if (lake.isNotEmpty()) {
                        lake.forEach { ice[it] = 18f }
                        add(lake.size * 25f)
                        events.say("Frozen solid")
                    } else events.say("Ice needs water")
                    events.burst(wx, top + .3f, wz, color, 16, 3f)
                }
                Kind.BOMB -> {
                    punch(i)
                    for (dx in -1..1) for (dy in -1..1) {
                        if ((dx != 0 || dy != 0) && inBoard(x + dx, y + dy)) {
                            val j = idx(x + dx, y + dy)
                            height[j] = max(0, height[j] - 1)
                        }
                    }
                    events.burst(wx, top + .3f, wz, color, 30, 5f)
                    shake = .5f
                    events.say("Boom")
                    events.tone(90f, .6f, Wave.SQUARE, .14f, 30f)
                }
            }
        }
        when (p.kind) {
            Kind.UP -> events.tone(220f, .1f, Wave.SQUARE, .07f, 330f)
            Kind.DOWN -> events.tone(330f, .12f, Wave.SQUARE, .07f, 160f)
            Kind.WATER -> events.tone(700f, .25f, Wave.SINE, .14f, 180f)
            Kind.ICE -> events.tone(1500f, .3f, Wave.TRIANGLE, .1f, 2400f)
            else -> {}
        }
        add(10f)
        pieces++
        val reached = startLevel + pieces / PER_LEVEL
        if (!free && reached > level) {
            level = reached
            events.say("Level $reached: ${tierName(reached)}")
            events.tone(523f, .35f, Wave.TRIANGLE, .14f, 1046f)
        }
        if (!free && quake() >= 1f) earthquake()
        spawn()
    }

    private fun earthquake() {
        shake = 1.6f
        events.say("Earthquake!")
        events.tone(70f, 1.6f, Wave.SAW, .18f, 35f)
        val raised = (0 until N * N).filter { height[it] > 0 }.toMutableList()
        for (i in raised) {
            if (random.nextFloat() < .45f) {
                height[i] = max(0, height[i] - 1 - random.nextInt(2))
                events.burst(worldX(i % N), height[i] * HS + .3f, worldX(i / N), 0xffb547, 3, 3f)
            }
        }
        repeat(3) { if (raised.isNotEmpty()) punch(raised.removeAt(random.nextInt(raised.size))) }
    }

    /** One step of water moving downhill, off the open edge and into holes. */
    fun flow() {
        val delta = FloatArray(N * N)
        val to = IntArray(4)
        val diff = FloatArray(4)
        for (i in 0 until N * N) {
            if (!wet(i) || ice[i] > 0) continue
            val x = i % N
            val y = i / N
            val own = height[i] + water[i]
            if (hole[i]) {
                val out = min(water[i], .3f)
                delta[i] -= out
                drain += out
                continue
            }
            var n = 0
            var total = 0f
            var biggest = 0f
            for (side in 0 until 4) {
                val a = x + intArrayOf(1, -1, 0, 0)[side]
                val b = y + intArrayOf(0, 0, 1, -1)[side]
                var j = -1
                var level = 0f
                if (inBoard(a, b)) {
                    j = idx(a, b)
                    if (ice[j] > 0) continue
                    level = if (hole[j]) -1f else height[j] + water[j]
                }
                val d = min(own - level, water[i])
                if (d > .001f) {
                    to[n] = j
                    diff[n] = d
                    n++
                    total += d
                    biggest = max(biggest, d)
                }
            }
            if (total == 0f) continue
            val amount = min(water[i], biggest) * .4f
            for (k in 0 until n) {
                val moved = amount * diff[k] / total
                delta[i] -= moved
                if (to[k] < 0) drain += moved else delta[to[k]] += moved
            }
        }
        for (i in 0 until N * N) {
            water[i] = max(0f, water[i] + delta[i])
            if (water[i] < .04f && water[i] > 0f && delta[i] == 0f) water[i] = 0f
        }
    }

    private fun speed() = if (free) .45f else min(3f, .45f * 1.11f.pow(level - 1))

    fun update(dt: Float) {
        if (over) return
        coolDown -= dt
        shake = max(0f, shake - dt)
        piece.z -= (if (fast && coolDown < 0) 14f else speed()) * dt
        flowClock += dt
        while (flowClock > .05f) {
            flowClock -= .05f
            flow()
        }
        for (i in 0 until N * N) if (ice[i] > 0) ice[i] = max(0f, ice[i] - dt)
        secondClock += dt
        if (secondClock > 1f) {
            secondClock = 0f
            val m = lakeCount().coerceIn(1, 5)
            if (m > multiplier) {
                events.say("Rainbow ×$m")
                events.tone(660f, .5f, Wave.TRIANGLE, .1f, 1320f)
            }
            multiplier = m
            add(water.sum() * .5f)
        }
        var ground = 0f
        for (c in piece.cells) ground = max(ground, surface(idx(piece.x + c.x, piece.y + c.y)))
        if (piece.z <= ground + .25f) land()
        if (free) drain = 0f
        if (drain >= DRAIN_MAX) {
            drain = DRAIN_MAX
            over = true
        }
    }
}

data class Score(var name: String, val points: Int, val level: Int)

/** Returns the new top ten and the entry's rank, or 0 if it did not make the list. */
fun rankScore(list: List<Score>, entry: Score): Pair<List<Score>, Int> {
    if (entry.points <= 0) return list to 0
    val top = (list + entry).sortedByDescending { it.points }.take(10)
    return top to top.indexOfFirst { it === entry } + 1
}
