package com.mikefougnie.aquabasin

import android.opengl.GLES20
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Every vertex is nine floats: position, normal, and three extra values.
 * The extra values are a colour tint for solid things and (frozen, depth, wave) for water.
 */
const val STRIDE = 9

class Mesh(capacity: Int) {
    private val data = FloatArray(capacity * STRIDE)
    private val buffer: FloatBuffer =
        ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val capacity = capacity
    var count = 0; private set
    private var dirty = true

    fun clear() {
        count = 0
        dirty = true
    }

    fun add(
        x: Float, y: Float, z: Float,
        nx: Float, ny: Float, nz: Float,
        a: Float = 1f, b: Float = 1f, c: Float = 1f
    ) {
        if (count >= capacity) return
        var o = count * STRIDE
        data[o++] = x; data[o++] = y; data[o++] = z
        data[o++] = nx; data[o++] = ny; data[o++] = nz
        data[o++] = a; data[o++] = b; data[o] = c
        count++
        dirty = true
    }

    /** Draws with the current program. Attribute locations are fixed at 0, 1 and 2. */
    fun draw(mode: Int = GLES20.GL_TRIANGLES) {
        if (count == 0) return
        if (dirty) {
            buffer.clear()
            buffer.put(data, 0, count * STRIDE)
            dirty = false
        }
        for (i in 0..2) {
            buffer.position(i * 3)
            GLES20.glVertexAttribPointer(i, 3, GLES20.GL_FLOAT, false, STRIDE * 4, buffer)
            GLES20.glEnableVertexAttribArray(i)
        }
        GLES20.glDrawArrays(mode, 0, count)
    }
}

/** Triangle with a single face normal. */
fun Mesh.flat(p: FloatArray, q: FloatArray, r: FloatArray, tintP: FloatArray, tintQ: FloatArray, tintR: FloatArray) {
    val ux = q[0] - p[0]; val uy = q[1] - p[1]; val uz = q[2] - p[2]
    val vx = r[0] - p[0]; val vy = r[1] - p[1]; val vz = r[2] - p[2]
    var nx = uy * vz - uz * vy
    var ny = uz * vx - ux * vz
    var nz = ux * vy - uy * vx
    var len = sqrt(nx * nx + ny * ny + nz * nz)
    if (len == 0f) len = 1f
    if (ny < 0) len = -len
    nx /= len; ny /= len; nz /= len
    add(p[0], p[1], p[2], nx, ny, nz, tintP[0], tintP[1], tintP[2])
    add(q[0], q[1], q[2], nx, ny, nz, tintQ[0], tintQ[1], tintQ[2])
    add(r[0], r[1], r[2], nx, ny, nz, tintR[0], tintR[1], tintR[2])
}

fun boxMesh(): Mesh {
    val m = Mesh(36)
    for (axis in 0..2) for (side in intArrayOf(-1, 1)) {
        val corners = listOf(-1 to -1, 1 to -1, 1 to 1, -1 to -1, 1 to 1, -1 to 1)
        val n = FloatArray(3).also { it[axis] = side.toFloat() }
        for ((u, v) in corners) {
            val p = FloatArray(3)
            p[axis] = side * .5f
            p[(axis + 1) % 3] = u * .5f
            p[(axis + 2) % 3] = v * .5f
            m.add(p[0], p[1], p[2], n[0], n[1], n[2])
        }
    }
    return m
}

/** Spins a (radius, height) outline, listed bottom to top, around the vertical axis. */
fun lathe(profile: List<Pair<Float, Float>>, segments: Int, smooth: Boolean = true): Mesh {
    val m = Mesh((profile.size - 1) * segments * 6)
    fun edgeNormal(i: Int): Pair<Float, Float> {
        val dr = profile[i + 1].first - profile[i].first
        val dy = profile[i + 1].second - profile[i].second
        val len = hypot(dr, dy).takeIf { it > 0 } ?: 1f
        return dy / len to -dr / len
    }
    for (i in 0 until profile.size - 1) {
        val here = edgeNormal(i)
        val low = if (smooth && i > 0) edgeNormal(i - 1).let { (it.first + here.first) / 2 to (it.second + here.second) / 2 } else here
        val high = if (smooth && i < profile.size - 2) edgeNormal(i + 1).let { (it.first + here.first) / 2 to (it.second + here.second) / 2 } else here
        for (s in 0 until segments) {
            val a0 = (s * 2 * PI / segments).toFloat()
            val a1 = ((s + 1) * 2 * PI / segments).toFloat()
            fun put(top: Boolean, a: Float) {
                val (r, y) = profile[if (top) i + 1 else i]
                val (nr, ny) = if (top) high else low
                m.add(r * cos(a), y, r * sin(a), nr * cos(a), ny, nr * sin(a))
            }
            put(false, a0); put(false, a1); put(true, a1)
            put(false, a0); put(true, a1); put(true, a0)
        }
    }
    return m
}

fun sphereMesh(radius: Float, segments: Int, rings: Int) = lathe(
    (0..rings).map { val a = (it * PI / rings).toFloat(); radius * sin(a) to -radius * cos(a) },
    segments
)

fun cylinderMesh(radius: Float, height: Float, segments: Int, caps: Boolean = true) = lathe(
    if (caps) listOf(0f to -height / 2, radius to -height / 2, radius to height / 2, 0f to height / 2)
    else listOf(radius to -height / 2, radius to height / 2),
    segments, smooth = false
)

fun dropMesh() = lathe((0..24).map {
    val a = (it / 24f * PI).toFloat()
    val y = -cos(a)
    val r = max(.001f, .36f * sin(a) * max(0f, (1 - y * .999f) / 1.3f).pow(.55f))
    r to y * .36f + max(0f, y).pow(3) * .2f
}, 32)

/** A thick arrow pointing up the Y axis. */
fun arrowMesh(): Mesh {
    val outline = listOf(0f to .46f, .43f to .03f, .19f to .03f, .19f to -.44f, -.19f to -.44f, -.19f to .03f, -.43f to .03f)
    val faces = listOf(0, 1, 6, 2, 3, 4, 2, 4, 5)
    val d = .1f
    val m = Mesh(faces.size * 2 + outline.size * 6)
    for (z in floatArrayOf(d, -d)) for (i in faces) m.add(outline[i].first, outline[i].second, z, 0f, 0f, if (z > 0) 1f else -1f)
    for (i in outline.indices) {
        val (ax, ay) = outline[i]
        val (bx, by) = outline[(i + 1) % outline.size]
        val len = hypot(bx - ax, by - ay)
        val nx = -(by - ay) / len
        val ny = (bx - ax) / len
        m.add(ax, ay, d, nx, ny, 0f); m.add(bx, by, d, nx, ny, 0f); m.add(bx, by, -d, nx, ny, 0f)
        m.add(ax, ay, d, nx, ny, 0f); m.add(bx, by, -d, nx, ny, 0f); m.add(ax, ay, -d, nx, ny, 0f)
    }
    return m
}

/** Half ring standing upright, for the rainbow. */
fun arcMesh(radius: Float, width: Float): Mesh {
    val steps = 60
    val m = Mesh(steps * 6)
    for (s in 0 until steps) {
        val a0 = (s * PI / steps).toFloat()
        val a1 = ((s + 1) * PI / steps).toFloat()
        fun put(a: Float, r: Float) = m.add(r * cos(a), r * sin(a), 0f, 0f, 0f, 1f)
        put(a0, radius - width); put(a0, radius + width); put(a1, radius + width)
        put(a0, radius - width); put(a1, radius + width); put(a1, radius - width)
    }
    return m
}
