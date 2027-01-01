package com.example.camera.gl

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.util.Log

/**
 * Lightweight EGL 1.4/2.0 manager supporting window preview surfaces, offscreen
 * PBuffer surfaces, and MediaCodec recordable input surfaces (for live blurred video).
 * Tuned for Mali-G72 / Exynos 9611 and Android emulator EGL stacks.
 */
class EglCore(sharedContext: EGLContext = EGL14.EGL_NO_CONTEXT, recordable: Boolean = true) {

    companion object {
        private const val TAG = "EglCore"
        private const val EGL_RECORDABLE_ANDROID = 0x3142
    }

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglConfig: EGLConfig? = null

    val isReady: Boolean
        get() = eglDisplay != EGL14.EGL_NO_DISPLAY && eglContext != EGL14.EGL_NO_CONTEXT

    init {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(eglDisplay != EGL14.EGL_NO_DISPLAY) { "Unable to get EGL14 display" }

        val version = IntArray(2)
        if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
            eglDisplay = EGL14.EGL_NO_DISPLAY
            throw IllegalStateException("Unable to initialize EGL14")
        }

        val surfaceType = if (recordable) {
            EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT
        } else {
            EGL14.EGL_PBUFFER_BIT
        }

        val configAttribs = buildList {
            add(EGL14.EGL_RED_SIZE); add(8)
            add(EGL14.EGL_GREEN_SIZE); add(8)
            add(EGL14.EGL_BLUE_SIZE); add(8)
            add(EGL14.EGL_ALPHA_SIZE); add(8)
            add(EGL14.EGL_SURFACE_TYPE); add(surfaceType)
            add(EGL14.EGL_RENDERABLE_TYPE); add(EGL14.EGL_OPENGL_ES2_BIT)
            if (recordable) {
                add(EGL_RECORDABLE_ANDROID); add(1)
            }
            add(EGL14.EGL_NONE)
        }.toIntArray()

        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        var ok = EGL14.eglChooseConfig(eglDisplay, configAttribs, 0, configs, 0, 1, numConfigs, 0)
        if (!ok || numConfigs[0] == 0) {
            // Clear any EGL error from optional EGL_RECORDABLE_ANDROID probe before fallback
            EGL14.eglGetError()
            val fallbackAttribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_SURFACE_TYPE, surfaceType,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_NONE,
            )
            ok = EGL14.eglChooseConfig(eglDisplay, fallbackAttribs, 0, configs, 0, 1, numConfigs, 0)
        }
        if (!ok || numConfigs[0] == 0) {
            EGL14.eglGetError()
            val minimalAttribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_NONE,
            )
            ok = EGL14.eglChooseConfig(eglDisplay, minimalAttribs, 0, configs, 0, 1, numConfigs, 0)
        }
        check(ok && numConfigs[0] > 0 && configs[0] != null) { "Unable to find suitable EGLConfig" }
        eglConfig = configs[0]

        val contextAttribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
            EGL14.EGL_NONE,
        )
        eglContext = EGL14.eglCreateContext(eglDisplay, eglConfig, sharedContext, contextAttribs, 0)
        check(eglContext != EGL14.EGL_NO_CONTEXT) {
            "Failed to create EGLContext: 0x${Integer.toHexString(EGL14.eglGetError())}"
        }
        // Clear any benign driver query error left in the EGL thread error slot
        EGL14.eglGetError()
    }

    fun createWindowSurface(surface: Any): EGLSurface {
        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        val eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, surface, surfaceAttribs, 0)
        check(eglSurface != null && eglSurface != EGL14.EGL_NO_SURFACE) {
            "Failed to create EGL window surface: 0x${Integer.toHexString(EGL14.eglGetError())}"
        }
        return eglSurface
    }

    fun createOffscreenSurface(width: Int, height: Int): EGLSurface {
        val surfaceAttribs = intArrayOf(
            EGL14.EGL_WIDTH, width,
            EGL14.EGL_HEIGHT, height,
            EGL14.EGL_NONE,
        )
        val eglSurface = EGL14.eglCreatePbufferSurface(eglDisplay, eglConfig, surfaceAttribs, 0)
        check(eglSurface != null && eglSurface != EGL14.EGL_NO_SURFACE) {
            "Failed to create EGL PBuffer surface: 0x${Integer.toHexString(EGL14.eglGetError())}"
        }
        return eglSurface
    }

    fun makeCurrent(surface: EGLSurface): Boolean {
        if (eglDisplay == EGL14.EGL_NO_DISPLAY || surface == EGL14.EGL_NO_SURFACE) return false
        val ok = EGL14.eglMakeCurrent(eglDisplay, surface, surface, eglContext)
        if (!ok) {
            Log.w(TAG, "eglMakeCurrent failed: 0x${Integer.toHexString(EGL14.eglGetError())}")
        }
        return ok
    }

    fun makeNothingCurrent() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(
                eglDisplay,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_CONTEXT,
            )
        }
    }

    fun swapBuffers(surface: EGLSurface): Boolean {
        if (eglDisplay == EGL14.EGL_NO_DISPLAY || surface == EGL14.EGL_NO_SURFACE) return false
        val ok = EGL14.eglSwapBuffers(eglDisplay, surface)
        if (!ok) {
            Log.w(TAG, "eglSwapBuffers failed: 0x${Integer.toHexString(EGL14.eglGetError())}")
        }
        return ok
    }

    fun setPresentationTime(surface: EGLSurface, nsecs: Long) {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY && surface != EGL14.EGL_NO_SURFACE) {
            EGLExt.eglPresentationTimeANDROID(eglDisplay, surface, nsecs)
        }
    }

    fun releaseSurface(surface: EGLSurface) {
        if (surface != EGL14.EGL_NO_SURFACE && eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglDestroySurface(eglDisplay, surface)
        }
    }

    fun release() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            makeNothingCurrent()
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext)
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            EGL14.eglReleaseThread()
            EGL14.eglTerminate(eglDisplay)
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
        eglConfig = null
    }
}
