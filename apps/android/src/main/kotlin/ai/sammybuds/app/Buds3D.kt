package ai.sammybuds.app

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Procedural stem-style earbud: head, silicone tip, stem, metal stem cap. Model units, right bud. */
private class Mesh(val p: FloatArray, val n: FloatArray, val mat: IntArray, val tris: IntArray)

private const val GRAPHITE = 0; private const val SILICONE = 1; private const val METAL = 2; private const val GRILLE = 3

private val BUD: Mesh by lazy {
    val p = ArrayList<Float>(); val n = ArrayList<Float>(); val m = ArrayList<Int>(); val t = ArrayList<Int>()
    fun add(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float, mat: Int) {
        val l = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
        p += x; p += y; p += z; n += nx / l; n += ny / l; n += nz / l; m += mat
    }
    fun grid(base: Int, rows: Int, cols: Int) {
        for (i in 0 until rows) for (j in 0 until cols) {
            val a = base + i * (cols + 1) + j; val b = a + 1; val c = a + cols + 1; val d = c + 1
            t += a; t += c; t += b; t += b; t += c; t += d
        }
    }
    fun ellipsoid(cx: Float, cy: Float, cz: Float, a: Float, b: Float, c: Float, lat: Int, lon: Int, mat: (Float, Float, Float) -> Int) {
        val base = p.size / 3
        for (i in 0..lat) {
            val th = PI * i / lat
            for (j in 0..lon) {
                val ph = 2 * PI * j / lon
                val x = (sin(th) * cos(ph)).toFloat(); val y = cos(th).toFloat(); val z = (sin(th) * sin(ph)).toFloat()
                add(cx + a * x, cy + b * y, cz + c * z, x / a, y / b, z / c, mat(x, y, z))
            }
        }
        grid(base, lat, lon)
    }
    fun tube(x0: Float, y0: Float, x1: Float, y1: Float, r0: Float, r1: Float, rings: Int, seg: Int, mat: Int) {
        val base = p.size / 3
        val dx = x1 - x0; val dy = y1 - y0; val dl = sqrt(dx * dx + dy * dy)
        val ux = -dy / dl; val uy = dx / dl
        for (k in 0..rings) {
            val f = k.toFloat() / rings
            val cx = x0 + dx * f; val cy = y0 + dy * f; val r = r0 + (r1 - r0) * f
            for (s in 0..seg) {
                val a = 2 * PI * s / seg
                val ox = (ux * cos(a)).toFloat(); val oy = (uy * cos(a)).toFloat(); val oz = sin(a).toFloat()
                add(cx + r * ox, cy + r * oy, r * oz, ox, oy, oz, mat)
            }
        }
        grid(base, rings, seg)
    }
    // Head: a glossy shell with a dark grille patch on the outer face
    ellipsoid(0f, 0f, 0f, 0.95f, 0.82f, 0.78f, 18, 28) { x, y, z -> if (z > 0.55f && x > -0.1f && y > -0.2f && y < 0.5f) GRILLE else GRAPHITE }
    // Silicone ear tip pointing into the ear (−x, slightly back)
    ellipsoid(-0.78f, 0.06f, -0.32f, 0.46f, 0.44f, 0.44f, 12, 18) { _, _, _ -> SILICONE }
    // Stem and its metal cap
    tube(0.18f, -0.40f, 0.46f, -2.35f, 0.31f, 0.27f, 12, 20, GRAPHITE)
    ellipsoid(0.46f, -2.38f, 0f, 0.27f, 0.20f, 0.27f, 8, 20) { _, y, _ -> if (y < 0.3f) METAL else GRAPHITE }
    Mesh(p.toFloatArray(), n.toFloatArray(), m.toIntArray(), t.toIntArray())
}

private fun matColor(mat: Int): FloatArray = when (mat) {
    SILICONE -> floatArrayOf(0.30f, 0.30f, 0.32f)
    METAL -> floatArrayOf(0.78f, 0.78f, 0.80f)
    GRILLE -> floatArrayOf(0.06f, 0.06f, 0.07f)
    else -> floatArrayOf(0.13f, 0.13f, 0.145f)   // graphite
}
private fun matEnv(mat: Int) = when (mat) { SILICONE -> 0.12f; GRILLE -> 0.04f; METAL -> 1.5f; else -> 1.1f }
private fun matShine(mat: Int) = when (mat) { SILICONE -> 0.15f; GRILLE -> 0.05f; METAL -> 1.2f; else -> 0.9f }

/** Per-frame scratch buffers so we don't allocate while animating. */
private class Frame(nv: Int, nt: Int) {
    val sx = FloatArray(nv); val sy = FloatArray(nv); val sz = FloatArray(nv); val col = IntArray(nv)
    val keys = LongArray(nt); val verts = FloatArray(nt * 6); val cols = IntArray(nt * 3)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
}

private fun DrawScope.drawBud(f: Frame, cx: Float, cy: Float, scale: Float, yaw: Float, pitch: Float, roll: Float, mirror: Boolean, rim: Color, rimAmt: Float, dim: Float) {
    val m = BUD
    val cyw = cos(yaw); val syw = sin(yaw); val cp = cos(pitch); val sp = sin(pitch); val cr = cos(roll); val sr = sin(roll)
    // light (view space), half vector with the viewer at +z
    val lx = -0.45f; val ly = 0.65f; val lz = 0.62f
    val hx = lx; val hy = ly; val hz = lz + 1f; val hl = sqrt(hx * hx + hy * hy + hz * hz)
    val rr = rim.red; val rg = rim.green; val rb = rim.blue
    val nv = m.p.size / 3
    val nz = FloatArray(nv)
    for (i in 0 until nv) {
        var x = m.p[i * 3]; var y = m.p[i * 3 + 1] + 0.9f; var z = m.p[i * 3 + 2]   // pivot near the middle of the bud
        var nx = m.n[i * 3]; var ny = m.n[i * 3 + 1]; var nzz = m.n[i * 3 + 2]
        if (mirror) { x = -x; nx = -nx }
        // yaw (Y), pitch (X), roll (Z)
        var tx = x * cyw + z * syw; var tz = -x * syw + z * cyw; x = tx; z = tz
        tx = nx * cyw + nzz * syw; tz = -nx * syw + nzz * cyw; nx = tx; nzz = tz
        var ty = y * cp - z * sp; tz = y * sp + z * cp; y = ty; z = tz
        ty = ny * cp - nzz * sp; tz = ny * sp + nzz * cp; ny = ty; nzz = tz
        tx = x * cr - y * sr; ty = x * sr + y * cr; x = tx; y = ty
        tx = nx * cr - ny * sr; ty = nx * sr + ny * cr; nx = tx; ny = ty
        val persp = 7f / (7f - z)
        f.sx[i] = cx + x * scale * persp; f.sy[i] = cy - y * scale * persp; f.sz[i] = z; nz[i] = nzz
        // Blinn-Phong + fresnel rim
        val mat = m.mat[i]; val base = matColor(mat)
        val diff = max(0f, nx * lx + ny * ly + nzz * lz)
        val spec = max(0f, (nx * hx + ny * hy + nzz * hz) / hl).pow(48) * matShine(mat)
        val fres = (1f - max(0f, nzz)).pow(3) * rimAmt
        // Studio reflection: a long top softbox, a side strip and a dark floor, seen through a fresnel term
        val nzc = max(0f, nzz); val rx = 2f * nzc * nx; val ry = 2f * nzc * ny
        fun ss(a: Float, b: Float, v: Float): Float { val q = ((v - a) / (b - a)).coerceIn(0f, 1f); return q * q * (3f - 2f * q) }
        val env = ss(0.45f, 0.85f, ry) * 0.75f + ss(0.55f, 0.9f, -rx) * 0.4f + ss(0.6f, 0.95f, rx) * 0.18f - ss(-0.3f, -0.9f, ry) * 0.1f
        val refl = max(0f, env) * (0.14f + 0.86f * (1f - nzc).pow(3)) * matEnv(mat)
        val ao = 0.78f + 0.22f * ss(-0.9f, 0.4f, ny)
        val r = (base[0] * (0.2f + 0.95f * diff) * ao + spec + refl + rr * fres) * dim
        val g = (base[1] * (0.2f + 0.95f * diff) * ao + spec + refl + rg * fres) * dim
        val b = (base[2] * (0.22f + 0.95f * diff) * ao + spec * 1.02f + refl * 1.03f + rb * fres) * dim
        f.col[i] = (0xFF shl 24) or ((min(1f, r) * 255).toInt() shl 16) or ((min(1f, g) * 255).toInt() shl 8) or (min(1f, b) * 255).toInt()
    }
    // Back-face cull with the averaged normal, then painter's sort (far to near)
    var k = 0
    val nt = m.tris.size / 3
    for (t in 0 until nt) {
        val a = m.tris[t * 3]; val b = m.tris[t * 3 + 1]; val c = m.tris[t * 3 + 2]
        if (nz[a] + nz[b] + nz[c] < -0.15f) continue
        val depth = (f.sz[a] + f.sz[b] + f.sz[c]) / 3f
        f.keys[k++] = (((depth + 50f) * 10000f).toLong() shl 20) or t.toLong()
    }
    java.util.Arrays.sort(f.keys, 0, k)
    for (q in 0 until k) {
        val t = (f.keys[q] and 0xFFFFF).toInt()
        for (v in 0..2) {
            val i = m.tris[t * 3 + v]
            f.verts[q * 6 + v * 2] = f.sx[i]; f.verts[q * 6 + v * 2 + 1] = f.sy[i]; f.cols[q * 3 + v] = f.col[i]
        }
    }
    drawIntoCanvas {
        it.nativeCanvas.drawVertices(android.graphics.Canvas.VertexMode.TRIANGLES, k * 6, f.verts, 0, null, 0, f.cols, 0, null, 0, 0, f.paint)
    }
}

/**
 * Two lit, rotatable 3D earbuds. Drag to spin; tilts with the phone; spins when [spinKey] changes.
 * [leftOn]/[rightOn] light a rim glow (in ear).
 */
@Composable
internal fun Buds3D(modifier: Modifier, leftOn: Boolean, rightOn: Boolean, live: Boolean, glow: Color, spinKey: Any?) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val frameL = remember { Frame(BUD.p.size / 3, BUD.tris.size / 3) }
    val frameR = remember { Frame(BUD.p.size / 3, BUD.tris.size / 3) }
    val spin = remember { Animatable(0f) }
    val drag = remember { Animatable(0f) }
    val intro = remember { Animatable(0f) }
    LaunchedEffect(Unit) { intro.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 60f)) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(spinKey) { if (first) first = false else spin.animateTo(spin.value + 2 * PI.toFloat(), spring(dampingRatio = 0.75f, stiffness = 40f)) }
    val idle by rememberInfiniteTransition(label = "idle").animateFloat(0f, 2 * PI.toFloat(), infiniteRepeatable(tween(9000, easing = LinearEasing)), label = "t")
    val tilt = rememberTilt(ctx)
    val rimL by animateFloatAsState(if (leftOn && live) 1f else 0.25f, tween(600), label = "rl")
    val rimR by animateFloatAsState(if (rightOn && live) 1f else 0.25f, tween(600), label = "rr")
    val dim by animateFloatAsState(if (live) 1f else 0.55f, tween(600), label = "dim")

    Canvas(modifier.pointerInput(Unit) {
        detectDragGestures(onDragEnd = { scope.launch { drag.animateTo(0f, spring(dampingRatio = 0.5f, stiffness = 50f)) } }) { ch, d ->
            ch.consume(); scope.launch { drag.snapTo(drag.value + d.x / 160f) }
        }
    }) {
        val s = min(size.width / 7.4f, size.height / 6.0f) * (0.6f + 0.4f * intro.value)
        val y = size.height * 0.44f
        val baseYaw = 0.55f + sin(idle) * 0.18f + spin.value + drag.value + tilt.value.x * 0.5f + (1f - intro.value) * 2.5f
        val pitch = -0.12f + cos(idle) * 0.06f + tilt.value.y * 0.35f
        val bob = sin(idle * 2) * 6f
        // soft contact shadows
        listOf(0.27f, 0.73f).forEach { fx ->
            val c = Offset(size.width * fx, y + s * 2.25f)
            drawOval(Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.75f), Color.Transparent), c, s * 0.9f), Offset(c.x - s * 0.9f, c.y - s * 0.18f), Size(s * 1.8f, s * 0.36f))
        }
        drawBud(frameL, size.width * 0.27f, y + bob, s, -baseYaw, pitch, 0.12f, true, glow, rimL, dim)
        drawBud(frameR, size.width * 0.73f, y - bob, s, baseYaw, pitch, -0.12f, false, glow, rimR, dim)
    }
}

/** Smoothed phone tilt in about −1..1 on each axis, from the game rotation vector (no magnetometer). */
@Composable
private fun rememberTilt(ctx: Context): State<Offset> {
    val st = remember { mutableStateOf(Offset.Zero) }
    DisposableEffect(Unit) {
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val sensor = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        val rot = FloatArray(9); val ori = FloatArray(3)
        var ref: FloatArray? = null
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(rot, e.values); SensorManager.getOrientation(rot, ori)
                val r0 = ref ?: ori.copyOf().also { ref = it }
                val tx = ((ori[2] - r0[2]) / 0.6f).coerceIn(-1f, 1f); val ty = ((ori[1] - r0[1]) / 0.6f).coerceIn(-1f, 1f)
                val o = st.value
                st.value = Offset(o.x + (tx - o.x) * 0.12f, o.y + (ty - o.y) * 0.12f)
                // drift the reference slowly so the resting pose is "straight"
                r0[1] += (ori[1] - r0[1]) * 0.005f; r0[2] += (ori[2] - r0[2]) * 0.005f
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        if (sensor != null) sm.registerListener(l, sensor, SensorManager.SENSOR_DELAY_GAME)
        onDispose { sm.unregisterListener(l) }
    }
    return st
}

@Suppress("unused") private fun Float.absf() = abs(this)
