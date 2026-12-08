package com.taekyeong.phonelink

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.hardware.HardwareBuffer
import android.os.Build
import android.util.Base64
import android.view.Display
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** One captured frame, already shrunk and JPEG-encoded for Gemini `inlineData`. */
class ScreenShot(val base64: String, val width: Int, val height: Int) {
    /** Real screen pixels per image pixel along x, so a viewed point maps back. */
    fun scaleX(screenW: Int): Double = if (width <= 0) 1.0 else screenW.toDouble() / width
    fun scaleY(screenH: Int): Double = if (height <= 0) 1.0 else screenH.toDouble() / height
}

/**
 * Real pixels from `AccessibilityService.takeScreenshot` (Android 11+, and this
 * app's minSdk is 30). The node tree alone loses image buttons, canvases, web
 * views and anything drawn without a label; a JPEG of the same screen lets the
 * model place a `tap_xy` on what it can actually see.
 *
 * Three rules keep it cheap and honest:
 *  - the long side is capped at [MAX_LONG_SIDE] and the JPEG quality at
 *    [QUALITY], so one frame costs a small fraction of the context,
 *  - the platform refuses a capture within 333 ms of the previous one, so
 *    requests are spaced by [MIN_INTERVAL_MS],
 *  - a password, OTP or security-keypad screen is never photographed at all:
 *    the check runs before a frame is requested, and the refusal is reported so
 *    the conversation can say why there is no picture. Any failure (secure
 *    window, rate limit, no accessibility access) returns null instead;
 *    vision is an improvement, never a requirement.
 */
object ScreenShotter {
    /**
     * A 640px long side and 50% JPEG: another ~30% smaller than the 768/60 pair,
     * so each frame uploads and is read by the model sooner. The node listing
     * still carries exact labels and boxes; the picture is for what has no
     * label, and a tap is placed from the picture's own scale note.
     */
    private const val MAX_LONG_SIDE = 640
    private const val QUALITY = 50

    /**
     * 340 ms, just past the platform's 333 ms floor: the shortest gap Android
     * 11+ allows, so a read after a press gets its frame a third of a second
     * after the last one instead of half a second.
     */
    private const val MIN_INTERVAL_MS = 340L
    private const val ERROR_INTERVAL_SHORT = 3
    private const val WAIT_MS = 2500L

    private val io = Executors.newSingleThreadExecutor()
    @Volatile private var lastAt = 0L

    /** Why the last capture was refused for privacy, or "" when it was not. */
    @Volatile var blockedReason: String = ""
        private set

    fun capture(svc: AccessibilityService): ScreenShot? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        // The lens closes before the shutter: a secret screen is not turned
        // into an image, not even one that is thrown away afterwards.
        if (isSecretScreen(svc)) {
            blockedReason = "비밀번호·OTP·보안키패드 화면이라 스크린샷을 찍지 않았습니다."
            return null
        }
        blockedReason = ""
        waitForSlot()
        var grabbed = grab(svc)
        if (grabbed.shot == null && grabbed.error == ERROR_INTERVAL_SHORT) {
            // The platform's own floor was hit anyway; one spaced retry.
            try {
                Thread.sleep(MIN_INTERVAL_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return null
            }
            grabbed = grab(svc)
        }
        lastAt = System.currentTimeMillis()
        return grabbed.shot
    }

    /** The platform's own answer to "is a password field in front of the owner". */
    private fun isSecretScreen(svc: AccessibilityService): Boolean {
        return try {
            ScreenReader.isSensitive(svc.rootInActiveWindow)
        } catch (e: Throwable) {
            // If the screen cannot be inspected, nothing is captured.
            true
        }
    }

    private fun waitForSlot() {
        val gap = System.currentTimeMillis() - lastAt
        if (gap < MIN_INTERVAL_MS) {
            try {
                Thread.sleep(MIN_INTERVAL_MS - gap + 10L)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        lastAt = System.currentTimeMillis()
    }

    private class Grab(val shot: ScreenShot?, val error: Int)

    private fun grab(svc: AccessibilityService): Grab {
        val latch = CountDownLatch(1)
        var buffer: HardwareBuffer? = null
        var space: ColorSpace? = null
        var error = -1
        try {
            svc.takeScreenshot(Display.DEFAULT_DISPLAY, io, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                    buffer = result.hardwareBuffer
                    space = result.colorSpace
                    error = 0
                    latch.countDown()
                }

                override fun onFailure(err: Int) {
                    error = err
                    latch.countDown()
                }
            })
        } catch (e: Throwable) {
            return Grab(null, -1)
        }
        try {
            if (!latch.await(WAIT_MS, TimeUnit.MILLISECONDS)) return Grab(null, -1)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            return Grab(null, -1)
        }
        val hw = buffer ?: return Grab(null, error)
        return try {
            Grab(encode(hw, space), 0)
        } catch (e: Throwable) {
            Grab(null, -1)
        } finally {
            try {
                hw.close()
            } catch (e: Throwable) {
                // already released by the system
            }
        }
    }

    private fun encode(hw: HardwareBuffer, space: ColorSpace?): ScreenShot? {
        val wrapped = Bitmap.wrapHardwareBuffer(hw, space) ?: return null
        val src = wrapped.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        val w = src.width
        val h = src.height
        if (w <= 0 || h <= 0) return null

        val longest = maxOf(w, h).toFloat()
        val factor = if (longest > MAX_LONG_SIDE) MAX_LONG_SIDE / longest else 1f
        val outW = (w * factor).toInt().coerceAtLeast(1)
        val outH = (h * factor).toInt().coerceAtLeast(1)
        val scaled = if (factor < 1f) {
            Bitmap.createScaledBitmap(src, outW, outH, true)
        } else {
            src
        }

        val bytes = ByteArrayOutputStream(192 * 1024)
        scaled.compress(Bitmap.CompressFormat.JPEG, QUALITY, bytes)
        val b64 = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
        if (b64.isEmpty()) return null
        return ScreenShot(b64, outW, outH)
    }

    /** Where a point of the image sits on the real screen, for the model's own arithmetic. */
    fun mapNote(shot: ScreenShot, screenW: Int, screenH: Int): String =
        "사진은 실제 화면 ${screenW}x${screenH}을 ${shot.width}x${shot.height}로 줄인 것이다. " +
            "사진에서 잰 x에 " + fmt(shot.scaleX(screenW)) +
            ", y에 " + fmt(shot.scaleY(screenH)) + "를 곱하면 tap_xy 좌표다."

    fun fmt(v: Double): String = String.format(java.util.Locale.US, "%.3f", v)
}
