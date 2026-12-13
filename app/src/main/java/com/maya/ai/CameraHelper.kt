package com.maya.ai

import android.content.ContentValues
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.view.Surface
import java.io.File
import java.io.FileOutputStream

class CameraHelper(private val ctx: Context) {

    fun capture(front: Boolean, done: (String) -> Unit) {
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val want = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == want
        }
        if (id == null) { done("Ye camera nahi mila."); return }
        val chars = cm.getCameraCharacteristics(id)
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val size = map?.getOutputSizes(ImageFormat.JPEG)
            ?.filter { it.width <= 2560 }
            ?.maxByOrNull { it.width * it.height }
        if (size == null) { done("Photo ka size nahi mila."); return }

        val thread = HandlerThread("maya-cam")
        thread.start()
        val h = Handler(thread.looper)
        val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 1)
        val tex = SurfaceTexture(10)
        tex.setDefaultBufferSize(640, 480)
        val preview = Surface(tex)
        var finished = false
        var device: CameraDevice? = null

        fun finish(msg: String) {
            if (finished) return
            finished = true
            try { device?.close() } catch (_: Exception) {}
            try { reader.close() } catch (_: Exception) {}
            try { preview.release(); tex.release() } catch (_: Exception) {}
            thread.quitSafely()
            done(msg)
        }

        reader.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage()
            if (img != null) {
                val buf = img.planes[0].buffer
                val bytes = ByteArray(buf.remaining())
                buf.get(bytes)
                img.close()
                finish(save(bytes))
            }
        }, h)

        try {
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(cam: CameraDevice) {
                    device = cam
                    try {
                        cam.createCaptureSession(listOf(preview, reader.surface), object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(s: CameraCaptureSession) {
                                try {
                                    val pr = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                                    pr.addTarget(preview)
                                    pr.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
                                    s.setRepeatingRequest(pr.build(), null, h)
                                    h.postDelayed({
                                        try {
                                            val cr = cam.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
                                            cr.addTarget(reader.surface)
                                            val orient = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
                                            cr.set(CaptureRequest.JPEG_ORIENTATION, orient)
                                            s.capture(cr.build(), null, h)
                                        } catch (e: Exception) {
                                            finish("Photo nahi kheench paayi.")
                                        }
                                    }, 1500)
                                } catch (e: Exception) {
                                    finish("Camera shuru nahi hua.")
                                }
                            }
                            override fun onConfigureFailed(s: CameraCaptureSession) {
                                finish("Camera shuru nahi hua.")
                            }
                        }, h)
                    } catch (e: Exception) {
                        finish("Camera shuru nahi hua.")
                    }
                }
                override fun onDisconnected(cam: CameraDevice) { finish("Camera band ho gaya.") }
                override fun onError(cam: CameraDevice, error: Int) { finish("Camera busy hai ya error aaya.") }
            }, h)
        } catch (e: SecurityException) {
            finish("Camera ki permission do.")
        } catch (e: Exception) {
            finish("Camera nahi khul paaya.")
        }
    }

    private fun save(bytes: ByteArray): String {
        return try {
            val name = "Maya_" + System.currentTimeMillis() + ".jpg"
            if (Build.VERSION.SDK_INT >= 29) {
                val v = ContentValues()
                v.put(MediaStore.Images.Media.DISPLAY_NAME, name)
                v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                v.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Maya")
                val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)
                    ?: return "Photo save nahi hui."
                ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            } else {
                val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "Maya")
                dir.mkdirs()
                FileOutputStream(File(dir, name)).use { it.write(bytes) }
            }
            "Photo kheench li. Gallery mein Pictures, Maya folder mein dekho."
        } catch (e: Exception) {
            "Photo save nahi hui."
        }
    }
}
