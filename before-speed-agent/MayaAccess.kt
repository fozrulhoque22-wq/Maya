package com.maya.ai

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Bitmap
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class MayaAccess : AccessibilityService() {
    companion object {
        @Volatile var instance: MayaAccess? = null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    fun shotBase64(): String? {
        if (android.os.Build.VERSION.SDK_INT < 30) return null
        var out: String? = null
        val latch = CountDownLatch(1)
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                try {
                    val hw = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                    if (hw != null) {
                        val soft = hw.copy(Bitmap.Config.ARGB_8888, false)
                        val w = 720
                        val h = soft.height * w / soft.width
                        val small = Bitmap.createScaledBitmap(soft, w, h, true)
                        val bo = ByteArrayOutputStream()
                        small.compress(Bitmap.CompressFormat.JPEG, 70, bo)
                        out = Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP)
                    }
                    r.hardwareBuffer.close()
                } catch (_: Exception) {}
                latch.countDown()
            }

            override fun onFailure(errorCode: Int) {
                latch.countDown()
            }
        })
        latch.await(5, TimeUnit.SECONDS)
        return out
    }
}
