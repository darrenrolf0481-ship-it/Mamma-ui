package com.example.ui.visualization

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Unified 2D orthographic & 3D perspective camera projection for Mamma's slow-spiraling memory galaxy.
 *
 * World space is centered at the galactic core (0.5, 0.5, 0.0) with:
 * - X, Y in the galactic disk plane (stars sit roughly within radius 0.39 around 0.5)
 * - Z perpendicular to the disk (positive Z rises above the galactic plane for the bulge & vertical thickness)
 *
 * Precomputes the 3x3 rotation basis once per frame so projecting hundreds of memory stars,
 * ambient cosmic dust motes, spiral arm guides, disk textures, and hit-testing share exact
 * coordinates with zero per-star heap allocations.
 */
class GalaxyProjection(
    val width: Float,
    val height: Float,
    val zoom: Float,
    val panX: Float,
    val panY: Float,
    val rotationDegrees: Float,
    val tiltDegrees: Float = DEFAULT_TILT_DEGREES,
    val positionAngle: Float = DEFAULT_ROLL_DEGREES,
    val cameraDistance: Float = DEFAULT_CAMERA_DISTANCE,
) {
    val centerX: Float = width * 0.5f + panX
    val centerY: Float = height * 0.5f + panY
    val diameter: Float = minOf(width, height) * MemoryGalaxyEngine.GALAXY_DISK_FRACTION * zoom

    private val usePerspective: Boolean = cameraDistance.isFinite() && cameraDistance > 0f

    // 3x3 rotation components after swirl (around Z) and inclination tilt (around X)
    private val r00: Float
    private val r01: Float
    private val r10: Float
    private val r11: Float
    private val r12: Float
    private val r20: Float
    private val r21: Float
    private val r22: Float

    // Screen-plane roll (position angle)
    private val cosRoll: Float
    private val sinRoll: Float

    init {
        val rotRad = Math.toRadians(rotationDegrees.toDouble())
        val tiltRad = Math.toRadians(tiltDegrees.coerceIn(0f, 88f).toDouble())
        val rollRad = Math.toRadians(positionAngle.toDouble())

        val cR = cos(rotRad).toFloat()
        val sR = sin(rotRad).toFloat()
        val cT = cos(tiltRad).toFloat()
        val sT = sin(tiltRad).toFloat()

        // Swirl around galactic Z, then tilt around camera X:
        // tx =  gx*cR - gy*sR
        // ty = (gx*sR + gy*cR)*cT - gz*sT
        // tz = (gx*sR + gy*cR)*sT + gz*cT   (positive tz is closer to viewer)
        r00 = cR
        r01 = -sR
        r10 = sR * cT
        r11 = cR * cT
        r12 = -sT
        r20 = sR * sT
        r21 = cR * sT
        r22 = cT

        cosRoll = cos(rollRad).toFloat()
        sinRoll = sin(rollRad).toFloat()
    }

    /**
     * Projects a 3D galactic coordinate (nx, ny in [0..1], nz altitude) into [out] starting at [offset]:
     * - out[offset + 0] = screenX
     * - out[offset + 1] = screenY
     * - out[offset + 2] = cameraDepth (positive = closer to viewer, negative = further away)
     * - out[offset + 3] = perspectiveScale (>1 near side, <1 far side, 1 in 2D orthographic mode)
     */
    fun projectInto(
        nx: Float,
        ny: Float,
        nz: Float,
        out: FloatArray,
        offset: Int = 0,
    ) {
        val gx = nx - 0.5f
        val gy = ny - 0.5f

        val tx = r00 * gx + r01 * gy
        val ty = r10 * gx + r11 * gy + r12 * nz
        val tz = r20 * gx + r21 * gy + r22 * nz

        val persp = if (usePerspective) {
            val denom = (cameraDistance - tz).coerceAtLeast(MIN_CAMERA_DENOM)
            cameraDistance / denom
        } else {
            1f
        }

        val px = tx * persp
        val py = ty * persp

        out[offset] = centerX + (px * cosRoll - py * sinRoll) * diameter
        out[offset + 1] = centerY + (px * sinRoll + py * cosRoll) * diameter
        out[offset + 2] = tz
        out[offset + 3] = persp
    }

    fun screenX(nx: Float, ny: Float, nz: Float = 0f): Float {
        val gx = nx - 0.5f
        val gy = ny - 0.5f
        val tx = r00 * gx + r01 * gy
        val ty = r10 * gx + r11 * gy + r12 * nz
        val persp = perspectiveScaleFor(gx, gy, nz)
        return centerX + (tx * cosRoll - ty * sinRoll) * persp * diameter
    }

    fun screenY(nx: Float, ny: Float, nz: Float = 0f): Float {
        val gx = nx - 0.5f
        val gy = ny - 0.5f
        val tx = r00 * gx + r01 * gy
        val ty = r10 * gx + r11 * gy + r12 * nz
        val persp = perspectiveScaleFor(gx, gy, nz)
        return centerY + (tx * sinRoll + ty * cosRoll) * persp * diameter
    }

    fun depth(nx: Float, ny: Float, nz: Float = 0f): Float {
        val gx = nx - 0.5f
        val gy = ny - 0.5f
        return r20 * gx + r21 * gy + r22 * nz
    }

    private fun perspectiveScaleFor(gx: Float, gy: Float, nz: Float): Float {
        if (!usePerspective) return 1f
        val tz = r20 * gx + r21 * gy + r22 * nz
        return cameraDistance / (cameraDistance - tz).coerceAtLeast(MIN_CAMERA_DENOM)
    }

    /**
     * Projects the 4 corners of the normalized [0..1]x[0..1] galactic disk plane (z = 0)
     * into an 8-float destination quad suitable for android.graphics.Matrix.setPolyToPoly().
     */
    fun projectDiskQuad(dstQuad8: FloatArray, scratch4: FloatArray = FloatArray(4)) {
        projectInto(0f, 0f, 0f, scratch4, 0)
        dstQuad8[0] = scratch4[0]
        dstQuad8[1] = scratch4[1]

        projectInto(1f, 0f, 0f, scratch4, 0)
        dstQuad8[2] = scratch4[0]
        dstQuad8[3] = scratch4[1]

        projectInto(1f, 1f, 0f, scratch4, 0)
        dstQuad8[4] = scratch4[0]
        dstQuad8[5] = scratch4[1]

        projectInto(0f, 1f, 0f, scratch4, 0)
        dstQuad8[6] = scratch4[0]
        dstQuad8[7] = scratch4[1]
    }

    /**
     * Projects a memory node at animated [timeSeconds], adding a gentle Lin-Shu epicyclic
     * orbital wave and subtle vertical oscillation so the galaxy feels alive while keeping
     * memory stars anchored to their luminous spiral arms indefinitely.
     */
    fun projectAnimatedNodeInto(
        node: MemoryGalaxyNode,
        timeSeconds: Float,
        out: FloatArray,
        offset: Int = 0,
        animateDrift: Boolean = true,
    ) {
        if (!animateDrift || timeSeconds == 0f) {
            projectInto(node.normalizedX, node.normalizedY, node.normalizedZ, out, offset)
            return
        }

        val phase = node.phaseOffset
        val gx = node.normalizedX - 0.5f
        val gy = node.normalizedY - 0.5f

        // Subtle bounded epicyclic swirl (inner stars breathe slightly faster)
        val waveSpeed = 0.24f + (1f - node.radialFraction) * 0.22f
        val angleWobble = sin((timeSeconds * waveSpeed + phase).toDouble()).toFloat() * 0.028f
        val cW = cos(angleWobble.toDouble()).toFloat()
        val sW = sin(angleWobble.toDouble()).toFloat()

        val wx = 0.5f + gx * cW - gy * sW
        val wy = 0.5f + gx * sW + gy * cW
        val wz = node.normalizedZ +
            sin((timeSeconds * (0.35f + (1f - node.radialFraction) * 0.20f) + phase * 1.7f).toDouble()).toFloat() * 0.008f

        projectInto(wx, wy, wz, out, offset)
    }

    companion object {
        const val DEFAULT_TILT_DEGREES = 56f
        const val DEFAULT_ROLL_DEGREES = -18f
        const val DEFAULT_CAMERA_DISTANCE = 2.35f
        const val MIN_TILT_DEGREES = 10f
        const val MAX_TILT_DEGREES = 84f
        const val SWIRL_DEGREES_PER_SECOND = 3.2f
        private const val MIN_CAMERA_DENOM = 0.40f

        /**
         * Maps camera-space depth (positive = nearer viewer) to a smooth atmospheric brightness factor.
         */
        fun depthBrightness(depthTz: Float): Float =
            (0.84f + depthTz * 0.62f).coerceIn(0.46f, 1.15f)

        /**
         * Returns a face-on 2D orthographic projection that still supports smooth slow spiral orbiting.
         */
        fun faceOnOrthographic(
            width: Float,
            height: Float,
            zoom: Float,
            panX: Float,
            panY: Float,
            rotationDegrees: Float = 0f,
        ): GalaxyProjection = GalaxyProjection(
            width = width,
            height = height,
            zoom = zoom,
            panX = panX,
            panY = panY,
            rotationDegrees = rotationDegrees,
            tiltDegrees = 0f,
            positionAngle = 0f,
            cameraDistance = Float.POSITIVE_INFINITY,
        )

        /**
         * Helper for continuous slow galactic rotation angle in [0..360).
         */
        fun swirlAngleDegrees(timeSeconds: Float, userOrbitYawDegrees: Float): Float {
            val raw = (timeSeconds * SWIRL_DEGREES_PER_SECOND + userOrbitYawDegrees) % 360f
            return if (raw < 0f) raw + 360f else raw
        }

        /**
         * Computes a gentle twinkling luminance multiplier in [0.78..1.0].
         */
        fun starTwinkle(timeSeconds: Float, phaseOffset: Float): Float {
            val wave = sin(timeSeconds * 1.15 + phaseOffset * 2.0 + PI * 0.25)
            return (0.89 + 0.11 * wave).toFloat()
        }

        /**
         * Computes the pan offset needed to smoothly center [node] in the viewport for either
         * 2D face-on or 3D perspective mode.
         */
        fun computeFocusPan(
            node: MemoryGalaxyNode,
            width: Float,
            height: Float,
            targetZoom: Float,
            rotationDegrees: Float,
            is3DMode: Boolean,
            tiltDegrees: Float = DEFAULT_TILT_DEGREES,
            timeSeconds: Float = 0f,
            animateDrift: Boolean = true,
        ): Pair<Float, Float> {
            val proj = if (is3DMode) {
                GalaxyProjection(
                    width = width,
                    height = height,
                    zoom = targetZoom,
                    panX = 0f,
                    panY = 0f,
                    rotationDegrees = rotationDegrees,
                    tiltDegrees = tiltDegrees,
                )
            } else {
                faceOnOrthographic(
                    width = width,
                    height = height,
                    zoom = targetZoom,
                    panX = 0f,
                    panY = 0f,
                    rotationDegrees = rotationDegrees,
                )
            }
            val tmp = FloatArray(4)
            proj.projectAnimatedNodeInto(node, timeSeconds, tmp, 0, animateDrift = animateDrift)
            val panLimit = maxOf(width, height).coerceAtLeast(1f) * 0.95f * targetZoom
            val panX = (width * 0.5f - tmp[0]).coerceIn(-panLimit, panLimit)
            val panY = (height * 0.5f - tmp[1]).coerceIn(-panLimit, panLimit)
            return panX to panY
        }

        /**
         * Computes a user orbit yaw (degrees in [0..360)) that rotates [node] to the front/near
         * side of the 3D tilted galactic disk facing the viewer.
         */
        fun computeFocusOrbitYawDegrees(
            node: MemoryGalaxyNode,
            timeSeconds: Float,
            fallbackYawDegrees: Float = 0f,
        ): Float {
            val gx = node.normalizedX - 0.5f
            val gy = node.normalizedY - 0.5f
            if (hypot(gx.toDouble(), gy.toDouble()) < 1e-4) return fallbackYawDegrees
            val starAngleDeg = Math.toDegrees(atan2(gy.toDouble(), gx.toDouble())).toFloat()
            val targetTotalRotDeg = 90f - starAngleDeg
            val rawYaw = (targetTotalRotDeg - timeSeconds * SWIRL_DEGREES_PER_SECOND) % 360f
            return if (rawYaw < 0f) rawYaw + 360f else rawYaw
        }
    }
}

/** Back-to-front insertion sort reuses the nearly sorted order between animation frames. */
internal class GalaxyDepthOrder {
    private var indices = IntArray(0)

    fun sort(depths: FloatArray, count: Int): IntArray {
        // A filtered prefix can contain duplicates when the old tail becomes visible again.
        if (indices.size != count) indices = IntArray(count) { it }
        for (i in 1 until count) {
            val index = indices[i]
            val depth = depths[index]
            var j = i - 1
            while (j >= 0 && depths[indices[j]] > depth) {
                indices[j + 1] = indices[j]
                j--
            }
            indices[j + 1] = index
        }
        return indices
    }
}
