// language: Kotlin, file: OpticalFlowStabilizer.kt, target: Android API 26+
package cz.wolfie.drone.vision

import android.graphics.Bitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.roundToInt

data class OpticalFlowTelemetry(
    val active: Boolean = false,
    val pilotLockedOut: Boolean = false,
    val dxPixels: Float = 0f,
    val dyPixels: Float = 0f,
    val rollCorrection: Int = 0,
    val pitchCorrection: Int = 0,
    val confidencePatches: Int = 0
)

/**
 * Pure Kotlin sub-sampled Optical Flow position stabilizer for the downward camera (06 02).
 * Uses multi-patch spatial-temporal Lucas-Kanade + coarse block-matching consensus on an 80×60
 * grayscale pyramid with a damped PD regulator clamped strictly to ±25 stick units and
 * an automatic 600 ms pilot-intervention disengage window.
 */
class OpticalFlowStabilizer(
    val gridWidth: Int = 80,
    val gridHeight: Int = 60
) {
    companion object {
        const val MAX_CORRECTION = 25
        const val PILOT_OVERRIDE_LOCKOUT_MS = 600L

        private const val PATCH_RADIUS = 4          // 9×9 patch
        private const val SEARCH_RADIUS = 4         // ±4 px coarse search + LK refinement
        private const val MIN_GRADIENT_ENERGY = 900 // Reject flat/shadowed featureless floor tiles

        // Damped PD gains tuned for 80×60 QVGA/480p downward stream (~20-25 fps)
        private const val KP = 5.4f
        private const val KD = 1.6f
        private const val INTEGRAL_DRIFT_GAIN = 0.35f
        private const val VELOCITY_EMA_ALPHA = 0.45f
    }

    private val _telemetry = MutableStateFlow(OpticalFlowTelemetry())
    val telemetry: StateFlow<OpticalFlowTelemetry> = _telemetry.asStateFlow()

    private val pixelScratch = IntArray(gridWidth * gridHeight)
    private var prevLuma: IntArray? = null
    private var prevTimestampMs: Long = 0L

    @Volatile
    private var lockoutUntilMs: Long = 0L

    private var filteredDx: Float = 0f
    private var filteredDy: Float = 0f
    private var prevFilteredDx: Float = 0f
    private var prevFilteredDy: Float = 0f
    private var driftAccumX: Float = 0f
    private var driftAccumY: Float = 0f

    private val patchDxBuf = FloatArray(64)
    private val patchDyBuf = FloatArray(64)

    /**
     * Notifies the stabilizer of pilot stick deflection; any active input immediately disconnects
     * optical-flow corrections and holds them off for 600 ms after release.
     */
    @Synchronized
    fun notifyPilotInput(isPilotMoving: Boolean, nowMs: Long) {
        if (isPilotMoving) {
            lockoutUntilMs = nowMs + PILOT_OVERRIDE_LOCKOUT_MS
            resetRegulatorInternal()
            _telemetry.value = OpticalFlowTelemetry(
                active = false,
                pilotLockedOut = true
            )
        }
    }

    @Synchronized
    fun reset() {
        prevLuma = null
        prevTimestampMs = 0L
        resetRegulatorInternal()
        _telemetry.value = OpticalFlowTelemetry()
    }

    /**
     * Processes a Bitmap from the downward camera and returns (rollCorrection, pitchCorrection).
     */
    @Synchronized
    fun processBitmap(
        bitmap: Bitmap,
        nowMs: Long,
        enabled: Boolean,
        isBottomCamera: Boolean,
        isPilotMoving: Boolean
    ): Pair<Int, Int> {
        val currentLuma = extractSmoothedLuma(bitmap)
        return processLumaFrame(
            currentLuma = currentLuma,
            nowMs = nowMs,
            enabled = enabled,
            isBottomCamera = isBottomCamera,
            isPilotMoving = isPilotMoving
        )
    }

    /**
     * Core pure-Kotlin optical flow + damped PD computation (directly unit-testable without Bitmap).
     */
    @Synchronized
    fun processLumaFrame(
        currentLuma: IntArray,
        nowMs: Long,
        enabled: Boolean,
        isBottomCamera: Boolean = true,
        isPilotMoving: Boolean = false
    ): Pair<Int, Int> {
        require(currentLuma.size == gridWidth * gridHeight) {
            "Expected luma size ${gridWidth * gridHeight}, got ${currentLuma.size}"
        }

        if (!enabled || !isBottomCamera) {
            prevLuma = currentLuma.copyOf()
            prevTimestampMs = nowMs
            resetRegulatorInternal()
            _telemetry.value = OpticalFlowTelemetry(active = false)
            return 0 to 0
        }

        if (isPilotMoving) {
            lockoutUntilMs = nowMs + PILOT_OVERRIDE_LOCKOUT_MS
        }

        if (nowMs < lockoutUntilMs) {
            prevLuma = currentLuma.copyOf()
            prevTimestampMs = nowMs
            resetRegulatorInternal()
            _telemetry.value = OpticalFlowTelemetry(
                active = false,
                pilotLockedOut = true
            )
            return 0 to 0
        }

        val previous = prevLuma
        val dtMs = if (prevTimestampMs > 0L) (nowMs - prevTimestampMs) else 0L
        prevLuma = currentLuma.copyOf()
        prevTimestampMs = nowMs

        if (previous == null || dtMs <= 0L || dtMs > 500L) {
            resetRegulatorInternal()
            _telemetry.value = OpticalFlowTelemetry(active = true)
            return 0 to 0
        }

        val estimate = estimateGlobalFlow(previous, currentLuma)
        if (estimate.validPatches < 3) {
            // Insufficient floor texture: decay corrections smoothly toward zero
            filteredDx *= 0.5f
            filteredDy *= 0.5f
            val rollCorr = (-KP * filteredDx).roundToInt().coerceIn(-MAX_CORRECTION, MAX_CORRECTION)
            val pitchCorr = (KP * filteredDy).roundToInt().coerceIn(-MAX_CORRECTION, MAX_CORRECTION)
            _telemetry.value = OpticalFlowTelemetry(
                active = true,
                pilotLockedOut = false,
                dxPixels = filteredDx,
                dyPixels = filteredDy,
                rollCorrection = rollCorr,
                pitchCorrection = pitchCorr,
                confidencePatches = estimate.validPatches
            )
            return rollCorr to pitchCorr
        }

        // Normalize displacement to nominal 50 ms frame interval
        val rateScale = (50f / dtMs.coerceIn(16L, 200L).toFloat())
        val normDx = estimate.dx * rateScale
        val normDy = estimate.dy * rateScale

        filteredDx = prevFilteredDx + VELOCITY_EMA_ALPHA * (normDx - prevFilteredDx)
        filteredDy = prevFilteredDy + VELOCITY_EMA_ALPHA * (normDy - prevFilteredDy)

        val dDx = filteredDx - prevFilteredDx
        val dDy = filteredDy - prevFilteredDy
        prevFilteredDx = filteredDx
        prevFilteredDy = filteredDy

        // Bounded position anchor accumulator (prevents slow creep over 2-3 seconds)
        driftAccumX = (driftAccumX + filteredDx).coerceIn(-20f, 20f)
        driftAccumY = (driftAccumY + filteredDy).coerceIn(-20f, 20f)

        // Camera ground shift convention:
        // Floor moving right (dx > 0) means drone drifted left -> counter with +Roll (right) OR
        // floor image shifting +dx when drone moves left -> counter-steer opposite to drone motion:
        // Wait: if drone drifts RIGHT, floor features in downward camera shift LEFT (dx < 0) -> need LEFT roll (< 0):
        // rollCorrection = +KP * dx (if dx < 0 -> negative roll = left!). Wait: let's verify!
        // When drone moves RIGHT (+X), a stationary point on the floor moves LEFT in image coordinates (dx < 0).
        // To brake rightward drift, we command Roll LEFT (negative offset)! Since dx < 0, +KP * dx is NEGATIVE (Roll LEFT)!
        // When drone moves FORWARD (+Y), a stationary point on the floor moves DOWN in image coordinates (dy > 0, top-to-bottom).
        // To brake forward drift, we command Pitch BACKWARD (negative offset)! Since dy > 0, -KP * dy is NEGATIVE (Pitch BACK)!
        val rawRoll = KP * filteredDx + KD * dDx + INTEGRAL_DRIFT_GAIN * driftAccumX
        val rawPitch = -(KP * filteredDy + KD * dDy + INTEGRAL_DRIFT_GAIN * driftAccumY)

        val rollCorrection = rawRoll.roundToInt().coerceIn(-MAX_CORRECTION, MAX_CORRECTION)
        val pitchCorrection = rawPitch.roundToInt().coerceIn(-MAX_CORRECTION, MAX_CORRECTION)

        _telemetry.value = OpticalFlowTelemetry(
            active = true,
            pilotLockedOut = false,
            dxPixels = estimate.dx,
            dyPixels = estimate.dy,
            rollCorrection = rollCorrection,
            pitchCorrection = pitchCorrection,
            confidencePatches = estimate.validPatches
        )

        return rollCorrection to pitchCorrection
    }

    private data class FlowResult(
        val dx: Float,
        val dy: Float,
        val validPatches: Int
    )

    /**
     * Hybrid coarse SAD block matching + 1-step Lucas-Kanade sub-pixel optical flow
     * across an interior 6×5 grid of patches, aggregated via median filter to reject outliers.
     */
    private fun estimateGlobalFlow(prev: IntArray, curr: IntArray): FlowResult {
        val margin = PATCH_RADIUS + SEARCH_RADIUS + 2
        val cols = 6
        val rows = 5
        val usableW = gridWidth - 2 * margin
        val usableH = gridHeight - 2 * margin
        if (usableW <= cols || usableH <= rows) return FlowResult(0f, 0f, 0)

        var count = 0
        for (ry in 0 until rows) {
            val cy = margin + (ry * usableH) / (rows - 1)
            for (cxIdx in 0 until cols) {
                val cx = margin + (cxIdx * usableW) / (cols - 1)

                // Check spatial gradient energy (Shi-Tomasi / Sobel proxy) to skip flat regions
                var gradEnergy = 0
                for (py in -PATCH_RADIUS..PATCH_RADIUS) {
                    val rowBase = (cy + py) * gridWidth + cx
                    for (px in -PATCH_RADIUS..PATCH_RADIUS) {
                        val idx = rowBase + px
                        val gx = prev[idx + 1] - prev[idx - 1]
                        val gy = prev[idx + gridWidth] - prev[idx - gridWidth]
                        gradEnergy += abs(gx) + abs(gy)
                    }
                }
                if (gradEnergy < MIN_GRADIENT_ENERGY) continue

                // 1. Coarse integer SAD search within ±SEARCH_RADIUS
                var bestSad = Int.MAX_VALUE
                var bestOx = 0
                var bestOy = 0

                for (oy in -SEARCH_RADIUS..SEARCH_RADIUS) {
                    for (ox in -SEARCH_RADIUS..SEARCH_RADIUS) {
                        var sad = 0
                        for (py in -PATCH_RADIUS..PATCH_RADIUS) {
                            val pRow = (cy + py) * gridWidth + cx
                            val cRow = (cy + py + oy) * gridWidth + (cx + ox)
                            for (px in -PATCH_RADIUS..PATCH_RADIUS) {
                                sad += abs(prev[pRow + px] - curr[cRow + px])
                            }
                        }
                        // Slight center bias breaks ties cleanly on periodic textures
                        val penalty = abs(ox) + abs(oy)
                        val score = sad + penalty * 4
                        if (score < bestSad) {
                            bestSad = score
                            bestOx = ox
                            bestOy = oy
                        }
                    }
                }

                // 2. Lucas-Kanade sub-pixel refinement around (bestOx, bestOy)
                var sumIxx = 0f
                var sumIyy = 0f
                var sumIxy = 0f
                var sumIxt = 0f
                var sumIyt = 0f

                for (py in -PATCH_RADIUS..PATCH_RADIUS) {
                    val pRow = (cy + py) * gridWidth + cx
                    val cRow = (cy + py + bestOy) * gridWidth + (cx + bestOx)
                    for (px in -PATCH_RADIUS..PATCH_RADIUS) {
                        val pIdx = pRow + px
                        val ix = (prev[pIdx + 1] - prev[pIdx - 1]) * 0.5f
                        val iy = (prev[pIdx + gridWidth] - prev[pIdx - gridWidth]) * 0.5f
                        val it = (curr[cRow + px] - prev[pIdx]).toFloat()

                        sumIxx += ix * ix
                        sumIyy += iy * iy
                        sumIxy += ix * iy
                        sumIxt += ix * it
                        sumIyt += iy * it
                    }
                }

                val det = sumIxx * sumIyy - sumIxy * sumIxy
                var subX = 0f
                var subY = 0f
                if (det > 1e-2f) {
                    subX = (-(sumIyy * sumIxt - sumIxy * sumIyt) / det).coerceIn(-1f, 1f)
                    subY = (-(-sumIxy * sumIxt + sumIxx * sumIyt) / det).coerceIn(-1f, 1f)
                }

                if (count < patchDxBuf.size) {
                    patchDxBuf[count] = bestOx + subX
                    patchDyBuf[count] = bestOy + subY
                    count++
                }
            }
        }

        if (count == 0) return FlowResult(0f, 0f, 0)
        val medDx = medianInPlace(patchDxBuf, count)
        val medDy = medianInPlace(patchDyBuf, count)
        return FlowResult(medDx, medDy, count)
    }

    private fun extractSmoothedLuma(bitmap: Bitmap): IntArray {
        val scaled = if (bitmap.width == gridWidth && bitmap.height == gridHeight) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, gridWidth, gridHeight, true)
        }
        scaled.getPixels(pixelScratch, 0, gridWidth, 0, 0, gridWidth, gridHeight)
        if (scaled !== bitmap) {
            scaled.recycle()
        }

        val rawLuma = IntArray(gridWidth * gridHeight)
        for (i in pixelScratch.indices) {
            val c = pixelScratch[i]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            // ITU-R BT.601 integer luma
            rawLuma[i] = (77 * r + 150 * g + 29 * b) ushr 8
        }

        // Light 3×3 box filter suppresses MJPEG 8×8 macroblock ringing
        val smoothed = IntArray(gridWidth * gridHeight)
        for (y in 0 until gridHeight) {
            for (x in 0 until gridWidth) {
                if (x == 0 || x == gridWidth - 1 || y == 0 || y == gridHeight - 1) {
                    smoothed[y * gridWidth + x] = rawLuma[y * gridWidth + x]
                } else {
                    val idx = y * gridWidth + x
                    val sum = rawLuma[idx - gridWidth - 1] + rawLuma[idx - gridWidth] + rawLuma[idx - gridWidth + 1] +
                        rawLuma[idx - 1] + rawLuma[idx] * 2 + rawLuma[idx + 1] +
                        rawLuma[idx + gridWidth - 1] + rawLuma[idx + gridWidth] + rawLuma[idx + gridWidth + 1]
                    smoothed[idx] = sum / 10
                }
            }
        }
        return smoothed
    }

    private fun medianInPlace(values: FloatArray, count: Int): Float {
        // Insertion sort on <= 30 elements (zero heap allocation)
        for (i in 1 until count) {
            val key = values[i]
            var j = i - 1
            while (j >= 0 && values[j] > key) {
                values[j + 1] = values[j]
                j--
            }
            values[j + 1] = key
        }
        val mid = count / 2
        return if (count % 2 == 1) {
            values[mid]
        } else {
            (values[mid - 1] + values[mid]) * 0.5f
        }
    }

    private fun resetRegulatorInternal() {
        filteredDx = 0f
        filteredDy = 0f
        prevFilteredDx = 0f
        prevFilteredDy = 0f
        driftAccumX = 0f
        driftAccumY = 0f
    }
}
