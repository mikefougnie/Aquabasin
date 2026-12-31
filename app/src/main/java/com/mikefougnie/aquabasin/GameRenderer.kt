package com.mikefougnie.aquabasin

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** What the on-screen panels show. Sent to the UI thread only when it changes. */
data class Hud(
    val score: Int, val level: Int, val free: Boolean, val progress: Float, val multiplier: Int,
    val quake: Int, val drain: Int, val name: String, val hint: String, val next: String
)

/** All members are used on the GL thread. */
class GameRenderer(
    private val sound: Sound,
    private val onHud: (Hud) -> Unit,
    private val onMessage: (String) -> Unit,
    private val onGameOver: (score: Int, level: Int) -> Unit
) : GLSurfaceView.Renderer, Events {

    private var game = Game(free = false, startLevel = 1, events = this)
    private var running = false
    private var diamond = false
    private var width = 1
    private var height = 1
    private var topInset = 0
    private var bottomInset = 0
    private var dirtyCamera = true
    private var lastNanos = 0L
    private var time = 0f
    private var ember = 0f
    private var lastHud: Hud? = null
    private var overSent = false
    private var lastAim: Cell? = null

    private val viewProj = FloatArray(16)
    private val world = FloatArray(16)
    private val eye = FloatArray(3)
    private val home = FloatArray(3)
    private val model = FloatArray(16)
    private val local = FloatArray(16)

    // eased copies of the board, so land morphs and water looks liquid
    private val rise = FloatArray(N * N)
    private var landDirty = true
    private var duckCell = -1
    private var duckClock = 0f
    private val shown = FloatArray(N * N)
    private var shownX = 4f
    private var shownY = 6f

    private class Particle(var x: Float, var y: Float, var z: Float, var vx: Float, var vy: Float, var vz: Float, val color: Int) {
        var life = 1f
    }
    private val particles = ArrayList<Particle>()

    private lateinit var solid: Program
    private lateinit var sky: Program
    private lateinit var waterProgram: Program
    private lateinit var dropProgram: Program
    private lateinit var magmaProgram: Program
    private lateinit var flameProgram: Program

    private val box = boxMesh()
    private val disc = cylinderMesh(.42f, .005f, 20)
    private val under = cylinderMesh(1f, 1f, 4)
    private val spark = sphereMesh(.13f, 4, 2)
    private val bit = sphereMesh(.07f, 6, 4)
    private val ball = sphereMesh(1f, 16, 12)
    private val arrow = arrowMesh()
    private val drop = dropMesh()
    private val magma = sphereMesh(.33f, 32, 24)
    private val flame = sphereMesh(.38f, 32, 24)
    private val bombBody = lathe(listOf(.001f to -.5f, .09f to -.48f, .17f to -.4f, .22f to -.26f, .23f to -.02f,
        .21f to .12f, .15f to .25f, .09f to .36f, .07f to .46f, .001f to .46f), 24)
    private val bombBand = cylinderMesh(.234f, .07f, 24)
    private val bombNose = cylinderMesh(.047f, .1f, 12)
    private val bombRing = cylinderMesh(.27f, .09f, 24, caps = false)
    private val rainbow = (0 until 6).map { arcMesh(7.2f - it * .22f, .1f) }
    private val screenQuad = Mesh(6).apply {
        for ((x, y) in listOf(-1 to -1, 1 to -1, 1 to 1, -1 to -1, 1 to 1, -1 to 1)) add(x.toFloat(), y.toFloat(), 0f, 0f, 0f, 1f)
    }
    private val ring = Mesh(24).apply {
        // square outline marking where a piece will land
        val o = .33f
        val i = .23f
        val c = listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f)
        for (k in 0..3) {
            val a = c[k]
            val b = c[(k + 1) % 4]
            fun put(p: Pair<Float, Float>, r: Float) = add(p.first * r, 0f, p.second * r, 0f, 1f, 0f)
            put(a, i); put(a, o); put(b, o)
            put(a, i); put(b, o); put(b, i)
        }
    }

    private val landMesh = Mesh(N * N * 54)
    private val edgeMesh = Mesh(N * N * 8)
    private val waterMesh = Mesh(N * N * (SEG * SEG * 6 + 4 * SEG * 6))

    // ---------- commands, always called through GLSurfaceView.queueEvent ----------

    fun start(free: Boolean, level: Int) {
        game = Game(free, level, this)
        particles.clear()
        rise.fill(0f)
        landDirty = true
        duckCell = -1
        shown.fill(0f)
        overSent = false
        lastAim = null
        running = true
        onMessage(if (free) "Free play" else "Level $level: ${tierName(level)}")
    }

    fun setRunning(value: Boolean) {
        running = value && !game.over
        if (!value) game.fast = false
    }

    fun move(dx: Int, dy: Int) { if (running) game.move(dx, dy) }
    fun rotate() { if (running) game.rotate() }
    fun drop(held: Boolean) { game.fast = held && running }
    fun toggleView() { diamond = !diamond; dirtyCamera = true }
    fun setInsets(top: Int, bottom: Int) {
        topInset = top
        bottomInset = bottom
        dirtyCamera = true
    }

    /** First tap aims. A second tap on the same square drops while held. */
    fun touch(px: Float, py: Float, isDown: Boolean) {
        if (!running) return
        val cell = pick(px, py) ?: return
        if (isDown && cell == lastAim && game.piece.aimed) {
            game.fast = true
            return
        }
        if (!game.fast) {
            game.aim(cell)
            game.piece.aimed = true
            lastAim = cell
        }
    }

    // ---------- events from the rules ----------

    override fun burst(x: Float, y: Float, z: Float, color: Int, count: Int, up: Float) {
        repeat(count) {
            if (particles.size < 400) particles.add(Particle(
                x + rnd() * .7f, y, z + rnd() * .7f, rnd() * 2.5f, Random.nextFloat() * up, rnd() * 2.5f, color
            ))
        }
    }

    override fun tone(freq: Float, seconds: Float, wave: Wave, volume: Float, slideTo: Float) =
        sound.tone(freq, seconds, wave, volume, slideTo)

    override fun say(text: String) = onMessage(text)

    override fun spawned() {
        shownX = 4f
        shownY = 6f
    }

    private fun rnd() = Random.nextFloat() - .5f

    // ---------- GL ----------

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        solid = Program(SOLID_VS, SOLID_FS)
        sky = Program(SKY_VS, SKY_FS)
        waterProgram = Program(WATER_VS, WATER_FS)
        dropProgram = Program(DROP_VS, DROP_FS)
        magmaProgram = Program(MAGMA_VS, MAGMA_FS)
        flameProgram = Program(FLAME_VS, FLAME_FS)
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        width = w
        height = h
        GLES20.glViewport(0, 0, w, h)
        dirtyCamera = true
    }

    /** Fill the screen width with the board; only a short screen makes it smaller. */
    private fun fitCamera() {
        dirtyCamera = false
        Matrix.setIdentityM(world, 0)
        if (diamond) Matrix.rotateM(world, 0, 45f, 0f, 1f, 0f)
        val projection = FloatArray(16)
        Matrix.perspectiveM(projection, 0, 36f, width.toFloat() / height, 2f, 120f)
        val shift = FloatArray(16)
        Matrix.setIdentityM(shift, 0)
        Matrix.translateM(shift, 0, 0f, (bottomInset - topInset).toFloat() / height, 0f)
        val shifted = FloatArray(16)
        Matrix.multiplyMM(shifted, 0, shift, 0, projection, 0)
        val free = max(height * .25f, (height - topInset - bottomInset).toFloat())
        val len = hypot(.82f, .58f)
        val view = FloatArray(16)
        val point = FloatArray(4)
        val out = FloatArray(4)
        val e = N / 2f
        var distance = 8f
        while (distance < 90f) {
            home[0] = 0f
            home[1] = .82f / len * distance
            home[2] = .58f / len * distance
            Matrix.setLookAtM(view, 0, home[0], home[1], home[2], 0f, 0f, 0f, 0f, 1f, 0f)
            Matrix.multiplyMM(viewProj, 0, shifted, 0, view, 0)
            var x0 = 9f; var x1 = -9f; var y0 = 9f; var y1 = -9f
            for (x in floatArrayOf(-e, e)) for (z in floatArrayOf(-e, e)) for (y in floatArrayOf(-.6f, 0f)) {
                point[0] = x; point[1] = y; point[2] = z; point[3] = 1f
                Matrix.multiplyMV(out, 0, world, 0, point, 0)
                Matrix.multiplyMV(point, 0, viewProj, 0, out, 0)
                x0 = min(x0, point[0] / point[3]); x1 = max(x1, point[0] / point[3])
                y0 = min(y0, point[1] / point[3]); y1 = max(y1, point[1] / point[3])
            }
            if (x1 - x0 < 1.985f && y1 - y0 < 2 * free / height) break
            distance += .1f
        }
        shiftedProjection = shifted
    }

    private var shiftedProjection = FloatArray(16)

    private fun aimCamera() {
        val shake = if (running) game.shake else 0f
        eye[0] = home[0] + rnd() * shake * .5f
        eye[1] = home[1] + rnd() * shake * .5f
        eye[2] = home[2]
        val view = FloatArray(16)
        Matrix.setLookAtM(view, 0, eye[0], eye[1], eye[2], eye[0] - home[0], eye[1] - home[1], 0f, 0f, 1f, 0f)
        Matrix.multiplyMM(viewProj, 0, shiftedProjection, 0, view, 0)
    }

    /** Walk a ray from the finger into the board until it meets ground or water. */
    private fun pick(px: Float, py: Float): Cell? {
        val combined = FloatArray(16)
        val inverse = FloatArray(16)
        Matrix.multiplyMM(combined, 0, viewProj, 0, world, 0)
        if (!Matrix.invertM(inverse, 0, combined, 0)) return null
        fun unproject(z: Float): FloatArray {
            val v = floatArrayOf(px / width * 2 - 1, 1 - py / height * 2, z, 1f)
            val o = FloatArray(4)
            Matrix.multiplyMV(o, 0, inverse, 0, v, 0)
            return floatArrayOf(o[0] / o[3], o[1] / o[3], o[2] / o[3])
        }
        val near = unproject(-1f)
        val far = unproject(1f)
        if (abs(far[1] - near[1]) < 1e-5f) return null
        var y = MAXH * HS
        while (y >= -.01f) {
            val t = (y - near[1]) / (far[1] - near[1])
            val x = (near[0] + (far[0] - near[0]) * t + (N - 1) / 2f).roundToInt()
            val z = (near[2] + (far[2] - near[2]) * t + (N - 1) / 2f).roundToInt()
            if (inBoard(x, z) && game.height[idx(x, z)] * HS >= y - .05f) return Cell(x, z)
            y -= .05f
        }
        return null
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        val dt = if (lastNanos == 0L) .016f else min(.05f, (now - lastNanos) / 1e9f)
        lastNanos = now
        time = (time + dt) % 600f

        if (running) {
            game.update(dt)
            updateParticles(dt)
            if (game.over) {
                running = false
                if (!overSent) {
                    overSent = true
                    onGameOver(game.score, game.level)
                }
            }
        }
        if (dirtyCamera) fitCamera()
        aimCamera()
        buildLand(dt)
        buildWater(dt)
        publishHud()
        duckClock -= dt
        drawScene(dt)
    }

    private fun updateParticles(dt: Float) {
        val it = particles.iterator()
        while (it.hasNext()) {
            val q = it.next()
            q.vy -= 7 * dt
            q.x += q.vx * dt
            q.y += q.vy * dt
            q.z += q.vz * dt
            q.life -= dt
            if (q.life <= 0) it.remove()
        }
    }

    private fun publishHud() {
        val g = game
        val hud = Hud(
            g.score, g.level, g.free, (g.pieces % PER_LEVEL) / PER_LEVEL.toFloat(), g.multiplier,
            min(100, (g.quake() * 100).toInt()), min(100, (g.drain / DRAIN_MAX * 100).toInt()),
            g.piece.kind.label, g.piece.kind.hint, g.nextKind.label
        )
        if (hud != lastHud) {
            lastHud = hud
            onHud(hud)
        }
    }

    // ---------- land ----------

    private val landColors = listOf(0x56607f, 0x55b96a, 0x9fd157, 0xe6c65c, 0xd98b52, 0xb75c62).map { rgb(it) }

    private fun rgb(c: Int) = floatArrayOf((c shr 16 and 255) / 255f, (c shr 8 and 255) / 255f, (c and 255) / 255f)

    private fun colorAt(level: Float): FloatArray {
        val a = floor(level).toInt().coerceIn(0, MAXH)
        val b = min(MAXH, a + 1)
        val f = level - a
        return FloatArray(3) { landColors[a][it] + (landColors[b][it] - landColors[a][it]) * f }
    }

    /** Raised squares have a flat top and slope down to lower neighbours. */
    private fun buildLand(dt: Float) {
        val k = min(1f, dt * 9)
        for (i in 0 until N * N) {
            val target = game.height[i].toFloat()
            if (rise[i] == target) continue
            rise[i] += (target - rise[i]) * k
            if (abs(target - rise[i]) < .01f) rise[i] = target
            landDirty = true
        }
        if (!landDirty) return
        landDirty = false
        landMesh.clear()
        edgeMesh.clear()
        fun at(x: Int, y: Int) = if (inBoard(x, y)) rise[idx(x, y)] else 0f
        val cuts = floatArrayOf(0f, RAMP, 1 - RAMP, 1f)
        for (y in 0 until N) for (x in 0 until N) {
            val own = at(x, y)
            if (own < .02f) continue
            // 4 by 4 grid of points: x, height, z, plus the level used for colour
            val grid = Array(4) { r ->
                Array(4) { c ->
                    val dx = if (c == 0) -1 else if (c == 3) 1 else 0
                    val dy = if (r == 0) -1 else if (r == 3) 1 else 0
                    var z = own
                    if (dx != 0) z = min(z, at(x + dx, y))
                    if (dy != 0) z = min(z, at(x, y + dy))
                    if (dx != 0 && dy != 0) z = min(z, at(x + dx, y + dy))
                    floatArrayOf(worldX(x) - .5f + cuts[c], z * HS + .004f, worldX(y) - .5f + cuts[r], z)
                }
            }
            for (r in 0 until 3) for (c in 0 until 3) {
                val a = grid[r][c]
                val b = grid[r + 1][c]
                val d = grid[r + 1][c + 1]
                val e = grid[r][c + 1]
                if (maxOf(a[3], b[3], d[3], e[3]) < .02f) continue
                val tris = if ((r == 0 && c == 2) || (r == 2 && c == 0)) listOf(a, b, e, b, d, e) else listOf(a, b, d, a, d, e)
                for (t in 0 until 6 step 3) {
                    val p = tris[t]
                    val q = tris[t + 1]
                    val s = tris[t + 2]
                    landMesh.flat(p, q, s, colorAt(p[3]), colorAt(q[3]), colorAt(s[3]))
                }
            }
            val top = arrayOf(grid[1][1], grid[1][2], grid[2][2], grid[2][1])
            for (e in 0..3) for (p in arrayOf(top[e], top[(e + 1) % 4])) edgeMesh.add(p[0], p[1] + .006f, p[2], 0f, 1f, 0f)
        }
    }

    // ---------- water ----------

    private val control = FloatArray(9)
    private val gridX = FloatArray(POINTS * POINTS)
    private val gridY = FloatArray(POINTS * POINTS)
    private val gridZ = FloatArray(POINTS * POINTS)
    private val normalX = FloatArray(POINTS * POINTS)
    private val normalY = FloatArray(POINTS * POINTS)
    private val normalZ = FloatArray(POINTS * POINTS)

    private fun seen(i: Int) = shown[i] > .04f
    private fun level(i: Int) = (game.height[i] + shown[i]) * HS

    /** Height inside one square, curved through its nine control points. */
    private fun heightAt(u: Float, v: Float, floorY: Float): Float {
        val u0 = 2 * (u - .5f) * (u - 1); val u1 = -4 * u * (u - 1); val u2 = 2 * u * (u - .5f)
        val v0 = 2 * (v - .5f) * (v - 1); val v1 = -4 * v * (v - 1); val v2 = 2 * v * (v - .5f)
        val c = control
        val s = v0 * (c[0] * u0 + c[1] * u1 + c[2] * u2) +
            v1 * (c[3] * u0 + c[4] * u1 + c[5] * u2) +
            v2 * (c[6] * u0 + c[7] * u1 + c[8] * u2)
        return max(floorY, s)
    }

    private fun corner(cx: Int, cy: Int, surface: Float, ground: Float): Float {
        var sum = 0f
        var n = 0
        var low = 1e9f
        for (dy in -1..0) for (dx in -1..0) {
            val a = cx + dx
            val b = cy + dy
            if (!inBoard(a, b)) {
                low = min(low, ground)
                continue
            }
            val j = idx(a, b)
            if (seen(j)) {
                if (abs(level(j) - surface) < .6f) {
                    sum += level(j)
                    n++
                }
            } else if (game.height[j] * HS < surface - .02f) low = min(low, game.height[j] * HS)
        }
        return if (low < 1e9f) min(low + LIFT, surface) else sum / n
    }

    private fun edge(a: Int, b: Int, surface: Float, ground: Float): Float {
        if (inBoard(a, b)) {
            val j = idx(a, b)
            if (seen(j)) return if (abs(level(j) - surface) < .6f) (surface + level(j)) / 2 else surface
            if (game.height[j] * HS >= surface - .02f) return surface
        }
        return ground + min(.05f, surface - ground)
    }

    private fun open(a: Int, b: Int, surface: Float): Boolean {
        if (!inBoard(a, b)) return true
        val j = idx(a, b)
        return !seen(j) && game.height[j] * HS < surface - .02f
    }

    private fun bank(a: Int, b: Int, own: Int, surface: Float): Boolean {
        if (!inBoard(a, b)) return false
        val j = idx(a, b)
        return !seen(j) && game.height[j] > game.height[own] && game.height[j] * HS >= surface - .02f
    }

    /** A smooth surface with rounded shorelines. */
    private fun buildWater(dt: Float) {
        val k = min(1f, dt * 7)
        for (i in 0 until N * N) shown[i] += (game.water[i] - shown[i]) * k
        waterMesh.clear()

        for (y in 0 until N) for (x in 0 until N) {
            val i = idx(x, y)
            if (!seen(i)) continue
            val surface = level(i)
            val ground = game.height[i] * HS
            val floorY = ground + LIFT
            val frozen = if (game.ice[i] > 0) 1f else 0f

            control[0] = corner(x, y, surface, ground)
            control[1] = edge(x, y - 1, surface, ground)
            control[2] = corner(x + 1, y, surface, ground)
            control[3] = edge(x - 1, y, surface, ground)
            control[4] = surface
            control[5] = edge(x + 1, y, surface, ground)
            control[6] = corner(x, y + 1, surface, ground)
            control[7] = edge(x, y + 1, surface, ground)
            control[8] = corner(x + 1, y + 1, surface, ground)

            val left = open(x - 1, y, surface)
            val right = open(x + 1, y, surface)
            val back = open(x, y - 1, surface)
            val front = open(x, y + 1, surface)
            val bankLeft = bank(x - 1, y, i, surface)
            val bankRight = bank(x + 1, y, i, surface)
            val bankBack = bank(x, y - 1, i, surface)
            val bankFront = bank(x, y + 1, i, surface)

            for (r in 0..SEG) for (c in 0..SEG) {
                val u = c / SEG.toFloat()
                val v = r / SEG.toFloat()
                var pu = u
                var pv = v
                // round off corners that stick out onto open floor
                val lowU = u < .5f
                val lowV = v < .5f
                if ((if (lowU) left else right) && (if (lowV) back else front)) {
                    val cu = if (lowU) ROUND else 1 - ROUND
                    val cv = if (lowV) ROUND else 1 - ROUND
                    val du = pu - cu
                    val dv = pv - cv
                    if ((if (lowU) du < 0 else du > 0) && (if (lowV) dv < 0 else dv > 0)) {
                        val m = hypot(du, dv)
                        if (m > ROUND) {
                            pu = cu + du / m * ROUND
                            pv = cv + dv / m * ROUND
                        }
                    }
                }
                // tuck the water under sloping banks
                if (pu < .5f && bankLeft) pu -= RAMP * (1 - 2 * pu)
                if (pu > .5f && bankRight) pu += RAMP * (2 * pu - 1)
                if (pv < .5f && bankBack) pv -= RAMP * (1 - 2 * pv)
                if (pv > .5f && bankFront) pv += RAMP * (2 * pv - 1)

                val n = r * POINTS + c
                gridX[n] = worldX(x) - .5f + pu
                gridY[n] = heightAt(u, v, floorY)
                gridZ[n] = worldX(y) - .5f + pv
                val e = .02f
                val sx = (heightAt(u + e, v, floorY) - heightAt(u - e, v, floorY)) / (2 * e)
                val sz = (heightAt(u, v + e, floorY) - heightAt(u, v - e, floorY)) / (2 * e)
                val len = sqrt(sx * sx + 1 + sz * sz)
                normalX[n] = -sx / len
                normalY[n] = 1 / len
                normalZ[n] = -sz / len
            }

            fun top(n: Int) = waterMesh.add(
                gridX[n], gridY[n], gridZ[n], normalX[n], normalY[n], normalZ[n], frozen, gridY[n] - ground, 1f
            )
            for (r in 0 until SEG) for (c in 0 until SEG) {
                val n = r * POINTS + c
                top(n); top(n + POINTS); top(n + POINTS + 1)
                top(n); top(n + POINTS + 1); top(n + 1)
            }
            // sides where the water stands above a lower neighbour
            skirt(x - 1, y, -1f, 0f, 0, POINTS, ground, frozen)
            skirt(x + 1, y, 1f, 0f, SEG, POINTS, ground, frozen)
            skirt(x, y - 1, 0f, -1f, 0, 1, ground, frozen)
            skirt(x, y + 1, 0f, 1f, SEG * POINTS, 1, ground, frozen)
        }
    }

    private fun skirt(a: Int, b: Int, nx: Float, nz: Float, first: Int, step: Int, ground: Float, frozen: Float) {
        var base = ground
        if (inBoard(a, b)) {
            val j = idx(a, b)
            if (seen(j)) return
            base = max(ground, game.height[j] * HS)
        }
        for (c in 0 until SEG) {
            val p = first + c * step
            val q = p + step
            if (max(gridY[p], gridY[q]) <= base + .04f) continue
            val tp = max(base, gridY[p])
            val tq = max(base, gridY[q])
            side(p, base, nx, nz, frozen, base, 0f); side(q, base, nx, nz, frozen, base, 0f); side(q, tq, nx, nz, frozen, base, 1f)
            side(p, base, nx, nz, frozen, base, 0f); side(q, tq, nx, nz, frozen, base, 1f); side(p, tp, nx, nz, frozen, base, 1f)
        }
    }

    private fun side(n: Int, y: Float, nx: Float, nz: Float, frozen: Float, base: Float, wave: Float) =
        waterMesh.add(gridX[n], y, gridZ[n], nx, 0f, nz, frozen, max(.2f, y - base), wave)

    // ---------- drawing ----------

    private fun use(p: Program) {
        GLES20.glUseProgram(p.id)
        GLES20.glUniformMatrix4fv(p.loc("uViewProj"), 1, false, viewProj, 0)
        GLES20.glUniform3f(p.loc("uEye"), eye[0], eye[1], eye[2])
        GLES20.glUniform1f(p.loc("t"), time)
    }

    /** Sets the model matrix to world * translate * turn * tilt * roll * scale. */
    private fun place(
        p: Program, x: Float, y: Float, z: Float,
        sx: Float = 1f, sy: Float = sx, sz: Float = sx,
        yaw: Float = 0f, pitch: Float = 0f, roll: Float = 0f
    ) {
        Matrix.setIdentityM(local, 0)
        Matrix.translateM(local, 0, x, y, z)
        if (yaw != 0f) Matrix.rotateM(local, 0, yaw, 0f, 1f, 0f)
        if (pitch != 0f) Matrix.rotateM(local, 0, pitch, 1f, 0f, 0f)
        if (roll != 0f) Matrix.rotateM(local, 0, roll, 0f, 0f, 1f)
        Matrix.scaleM(local, 0, sx, sy, sz)
        Matrix.multiplyMM(model, 0, world, 0, local, 0)
        GLES20.glUniformMatrix4fv(p.loc("uModel"), 1, false, model, 0)
    }

    private fun color(c: Int, alpha: Float = 1f, glow: Float = 0f, unlit: Boolean = false) {
        GLES20.glUniform4f(solid.loc("uColor"), (c shr 16 and 255) / 255f, (c shr 8 and 255) / 255f, (c and 255) / 255f, alpha)
        GLES20.glUniform1f(solid.loc("uGlow"), glow)
        GLES20.glUniform1f(solid.loc("uUnlit"), if (unlit) 1f else 0f)
    }

    private fun drawScene(dt: Float) {
        GLES20.glDepthMask(true)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_BLEND)
        for (i in 1..2) GLES20.glDisableVertexAttribArray(i)
        GLES20.glUseProgram(sky.id)
        screenQuad.draw()
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)

        use(solid)
        for (y in 0 until N) for (x in 0 until N) {
            color(if ((x + y) and 1 == 1) 0x56607f else 0x4a5478)
            place(solid, worldX(x), -.3f, worldX(y), .98f, .6f, .98f)
            box.draw()
            if (game.hole[idx(x, y)]) {
                color(0x05060d, unlit = true)
                place(solid, worldX(x), .006f, worldX(y))
                disc.draw()
            }
        }
        color(0x2b2f55)
        place(solid, 0f, -2.65f, 0f, N * .45f, 4f, N * .45f, yaw = 45f)
        under.draw()
        color(0xffffff)
        place(solid, 0f, 0f, 0f)
        landMesh.draw()
        drawDuck()
        for (q in particles) {
            color(q.color, unlit = true)
            place(solid, q.x, q.y, q.z, max(.2f, q.life))
            bit.draw()
        }
        drawPiece(dt, transparent = false)

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        use(solid)
        color(0x101a33, alpha = .35f, unlit = true)
        place(solid, 0f, 0f, 0f)
        edgeMesh.draw(GLES20.GL_LINES)
        if (game.multiplier > 1) {
            val bands = intArrayOf(0xff5d7a, 0xffb547, 0xffe27a, 0x7ee36b, 0x37d6e8, 0x8b8bff)
            for (i in bands.indices) {
                color(bands[i], alpha = .55f, unlit = true)
                place(solid, 0f, 0f, -N / 2f)
                rainbow[i].draw()
            }
        }
        use(waterProgram)
        place(waterProgram, 0f, 0f, 0f)
        waterMesh.draw()
        drawPiece(dt, transparent = true)
        drawMarks()
    }

    private fun drawDuck() {
        if (duckClock <= 0f || (duckCell >= 0 && !game.wet(duckCell))) {
            duckClock = .5f
            duckCell = -1
            for (i in 0 until N * N) {
                if (game.wet(i) && game.water[i] > .5f && game.ice[i] <= 0 && game.lakeFrom(i).size > 5) {
                    duckCell = i
                    break
                }
            }
        }
        val big = duckCell
        if (big < 0) return
        val x = worldX(big % N) + sin(time) * .1f
        val y = game.surface(big) + sin(time * 3) * .03f
        val z = worldX(big / N)
        val turn = sin(time * .5f) * 29f
        fun part(r: Float, px: Float, py: Float, pz: Float, c: Int) {
            color(c)
            val angle = Math.toRadians(turn.toDouble())
            val rx = (px * Math.cos(angle) + pz * Math.sin(angle)).toFloat()
            val rz = (-px * Math.sin(angle) + pz * Math.cos(angle)).toFloat()
            place(solid, x + rx, y + py, z + rz, r)
            ball.draw()
        }
        part(.3f, 0f, .12f, 0f, 0xffd93b)
        part(.19f, .17f, .45f, 0f, 0xffd93b)
        part(.09f, .35f, .43f, 0f, 0xff8a2b)
        part(.03f, .29f, .52f, .12f, 0x111111)
        part(.03f, .29f, .52f, -.12f, 0x111111)
    }

    private fun drawPiece(dt: Float, transparent: Boolean) {
        val p = game.piece
        if (!transparent) {
            val ease = min(1f, dt * 35)
            shownX += (p.x - shownX) * ease
            shownY += (p.y - shownY) * ease
            if (running && p.kind == Kind.FIRE) {
                ember += dt
                if (ember > .07f) {
                    ember = 0f
                    burst(worldX(shownX), p.z + .3f, worldX(shownY), if (Random.nextBoolean()) 0xffc12b else 0xff5a1f, 1, 2f)
                }
            }
        }
        val facing = if (diamond) -45f else 0f
        for (c in p.cells) {
            val x = worldX(shownX + c.x)
            val z = worldX(shownY + c.y)
            val y = p.z
            when (p.kind) {
                Kind.UP, Kind.DOWN -> if (!transparent) {
                    use(solid)
                    color(p.kind.color, glow = .45f)
                    // a down arrow is the up arrow turned over
                    place(solid, x, y, z, .72f, yaw = facing, pitch = -49f, roll = if (p.kind == Kind.DOWN) 180f else 0f)
                    arrow.draw()
                    color(0xf2fbff, glow = .2f)
                    frame(x, y, z)
                } else {
                    use(solid)
                    GLES20.glDepthMask(false)
                    color(p.kind.color, alpha = .2f, glow = .3f)
                    place(solid, x, y, z, .9f, .78f, .9f)
                    box.draw()
                    GLES20.glDepthMask(true)
                }
                Kind.ICE -> if (transparent) {
                    use(solid)
                    color(p.kind.color, alpha = .8f, glow = .3f)
                    place(solid, x, y, z, .6f, yaw = time * 40f)
                    box.draw()
                }
                Kind.WATER -> if (transparent && c == p.cells[0]) {
                    // one drop for the whole piece, sized to what it holds
                    use(dropProgram)
                    val size = when (p.width) { 0 -> 1.3f; 1 -> 2.3f; else -> 3.3f }
                    place(dropProgram, worldX(shownX + p.width / 2f), y, worldX(shownY + p.depth / 2f), size, pitch = -26f)
                    drop.draw()
                }
                Kind.FIRE -> if (!transparent) {
                    use(magmaProgram)
                    place(magmaProgram, x, y, z, 1.3f)
                    magma.draw()
                } else {
                    use(flameProgram)
                    place(flameProgram, x, y, z, 1.3f)
                    GLES20.glDepthMask(false)
                    flame.draw()
                    GLES20.glDepthMask(true)
                }
                Kind.BOMB -> if (!transparent) drawBomb(x + sin(time * 5) * .02f, y, z)
            }
        }
    }

    /** The twelve edges of a hollow block. */
    private fun frame(x: Float, y: Float, z: Float) {
        val w = .9f
        val h = .78f
        val t = .055f
        val u = (w - t) / 2
        val v = (h - t) / 2
        for (a in intArrayOf(-1, 1)) for (b in intArrayOf(-1, 1)) {
            place(solid, x, y + a * v, z + b * u, w, t, t); box.draw()
            place(solid, x + a * u, y, z + b * u, t, h, t); box.draw()
            place(solid, x + a * u, y + b * v, z, t, t, w); box.draw()
        }
    }

    /** A finned bomb, nose down and leaning towards the player. */
    private fun drawBomb(x: Float, y: Float, z: Float) {
        use(solid)
        val base = FloatArray(16)
        Matrix.setIdentityM(base, 0)
        Matrix.translateM(base, 0, x, y, z)
        Matrix.rotateM(base, 0, -34f, 1f, 0f, 0f)
        Matrix.rotateM(base, 0, 20f, 0f, 0f, 1f)
        Matrix.scaleM(base, 0, 1.15f, 1.15f, 1.15f)
        val world2 = FloatArray(16)
        Matrix.multiplyMM(world2, 0, world, 0, base, 0)
        fun part(mesh: Mesh, c: Int, px: Float, py: Float, yaw: Float = 0f, sx: Float = 1f, sy: Float = 1f, sz: Float = 1f) {
            color(c)
            Matrix.setIdentityM(local, 0)
            Matrix.rotateM(local, 0, yaw, 0f, 1f, 0f)
            Matrix.translateM(local, 0, px, py, 0f)
            Matrix.scaleM(local, 0, sx, sy, sz)
            Matrix.multiplyMM(model, 0, world2, 0, local, 0)
            GLES20.glUniformMatrix4fv(solid.loc("uModel"), 1, false, model, 0)
            mesh.draw()
        }
        part(bombBody, 0x66733a, 0f, 0f)
        part(bombBand, 0xffd23b, 0f, -.17f)
        part(bombNose, 0x9aa2ad, 0f, -.52f)
        for (k in 0..3) part(box, 0x66733a, .17f, .42f, yaw = k * 90f + 23f, sx = .2f, sy = .27f, sz = .035f)
        part(bombRing, 0x525c2e, 0f, .52f)
    }

    private fun drawMarks() {
        val p = game.piece
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        use(solid)
        color(p.kind.color, alpha = .65f + .35f * sin(time * 6), unlit = true)
        for (c in p.cells) {
            val i = idx(p.x + c.x, p.y + c.y)
            place(solid, worldX(p.x + c.x), game.surface(i) + .06f, worldX(p.y + c.y))
            ring.draw()
        }
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    private companion object {
        const val SEG = 6
        const val RAMP = .27f
        const val POINTS = SEG + 1
        const val ROUND = .48f
        const val LIFT = .025f
    }
}
