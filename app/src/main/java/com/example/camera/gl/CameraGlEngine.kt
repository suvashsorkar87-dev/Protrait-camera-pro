package com.example.camera.gl

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import com.example.camera.segmentation.SegmentationResult
import com.example.model.ColorGrade
import com.example.model.PortraitLighting
import com.example.model.fStopToBlurStrength
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

data class RenderParams(
    val bokehEnabled: Boolean = true,
    val fStop: Float = 2.8f,
    val lighting: PortraitLighting = PortraitLighting.NATURAL,
    val colorGrade: ColorGrade = ColorGrade.STANDARD,
    val smartHdr: Boolean = true,
    val preserveSkin: Boolean = true,
    val nightMode: Boolean = false,
    val mirrorHorizontal: Boolean = false,
    val digitalOverflowZoom: Float = 1.0f,
)

/**
 * Real-time GPU rendering engine running on a dedicated HandlerThread.
 *
 * Drives BOTH:
 * 1. The live preview SurfaceView/TextureView (30 FPS smooth bokeh preview).
 * 2. The optional MediaCodec encoder input Surface (live blurred MP4 video recording!).
 *
 * Tuned specifically for Mali-G72 / Exynos 9611:
 * - Processing FBOs capped at 720p/1080p efficient dimensions
 * - Half-res two-pass Vogel spiral disc bokeh
 * - Temporal + edge-aware joint bilateral mask refinement
 */
class CameraGlEngine(
    private val onFpsUpdate: (Int) -> Unit = {},
) {
    companion object {
        private const val TAG = "CameraGlEngine"
    }

    private var thread: HandlerThread? = null
    private var handler: Handler? = null

    private var eglCore: EglCore? = null
    private var previewSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var recorderSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var recorderWidth = 0
    private var recorderHeight = 0

    private var previewWidth = 0
    private var previewHeight = 0

    private var oesTextureId = 0
    private var cameraSurfaceTexture: SurfaceTexture? = null
    private var cameraInputSurface: Surface? = null
    private var cameraBufferWidth = 1080
    private var cameraBufferHeight = 1440

    // Mask texture uploaded from ML Kit Selfie Segmentation
    private var rawMaskTextureId = 0
    private var rawMaskWidth = 0
    private var rawMaskHeight = 0
    @Volatile
    private var pendingMask: SegmentationResult? = null
    private var hasReceivedMask = false
    private var maskBuffer: ByteBuffer? = null
    private var needsTemporalReset = true

    // Shader programs
    private var oesCopyProg: GlProgram? = null
    private var nightAccumProg: GlProgram? = null
    private var maskRefineProg: GlProgram? = null
    private var downsampleProg: GlProgram? = null
    private var vogelBokehProg: GlProgram? = null
    private var compositeProg: GlProgram? = null

    // Offscreen FBOs
    private var procWidth = 0
    private var procHeight = 0
    private var inputFbo: GlFramebuffer? = null
    private var nightAccumFboA: GlFramebuffer? = null
    private var nightAccumFboB: GlFramebuffer? = null
    private var nightPing = false
    private var maskFboA: GlFramebuffer? = null
    private var maskFboB: GlFramebuffer? = null
    private var maskPing = false
    private var blurFboA: GlFramebuffer? = null
    private var blurFboB: GlFramebuffer? = null

    private val texMatrix = FloatArray(16)
    private val maskUvMatrix = FloatArray(9)

    @Volatile
    var renderParams: RenderParams = RenderParams()
        set(value) {
            if (field.mirrorHorizontal != value.mirrorHorizontal) {
                needsTemporalReset = true
            }
            field = value
        }

    // FPS tracking
    private var frameCount = 0
    private var lastFpsReportMs = System.currentTimeMillis()
    private var firstRecTimestampNs = -1L

    @Volatile
    private var running = false

    fun start(
        outputSurface: SurfaceTexture,
        width: Int,
        height: Int,
        onCameraSurfaceReady: (Surface) -> Unit,
    ) {
        if (running) {
            handler?.post {
                val egl = eglCore ?: return@post
                previewWidth = width.coerceAtLeast(2)
                previewHeight = height.coerceAtLeast(2)
                runCatching {
                    if (previewSurface != EGL14.EGL_NO_SURFACE) {
                        egl.makeNothingCurrent()
                        egl.releaseSurface(previewSurface)
                        previewSurface = EGL14.EGL_NO_SURFACE
                    }
                    previewSurface = egl.createWindowSurface(outputSurface)
                    egl.makeCurrent(previewSurface)
                    needsTemporalReset = true
                    cameraInputSurface?.let { onCameraSurfaceReady(it) }
                }.onFailure { Log.e(TAG, "Failed to reattach preview EGLSurface", it) }
            }
            return
        }
        running = true
        val t = HandlerThread("CameraGlEngine").also { it.start() }
        thread = t
        val h = Handler(t.looper)
        handler = h

        h.post {
            try {
                previewWidth = width.coerceAtLeast(2)
                previewHeight = height.coerceAtLeast(2)

                val egl = EglCore(recordable = true)
                eglCore = egl
                previewSurface = egl.createWindowSurface(outputSurface)
                egl.makeCurrent(previewSurface)

                initGlObjects()

                val st = SurfaceTexture(oesTextureId).apply {
                    setDefaultBufferSize(cameraBufferWidth, cameraBufferHeight)
                    setOnFrameAvailableListener({ onCameraFrameAvailable() }, h)
                }
                cameraSurfaceTexture = st
                val camSurface = Surface(st)
                cameraInputSurface = camSurface
                onCameraSurfaceReady(camSurface)
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to initialize CameraGlEngine", e)
            }
        }
    }

    fun detachPreviewSurface() {
        val h = handler ?: return
        val latch = CountDownLatch(1)
        h.post {
            val egl = eglCore
            if (egl != null && previewSurface != EGL14.EGL_NO_SURFACE) {
                egl.makeNothingCurrent()
                egl.releaseSurface(previewSurface)
                previewSurface = EGL14.EGL_NO_SURFACE
            }
            latch.countDown()
        }
        latch.await(500, TimeUnit.MILLISECONDS)
    }

    fun updateCameraBufferSize(width: Int, height: Int) {
        cameraBufferWidth = width.coerceAtLeast(320)
        cameraBufferHeight = height.coerceAtLeast(240)
        handler?.post {
            cameraSurfaceTexture?.setDefaultBufferSize(cameraBufferWidth, cameraBufferHeight)
            needsTemporalReset = true
        }
    }

    fun updatePreviewSize(width: Int, height: Int) {
        handler?.post {
            previewWidth = width.coerceAtLeast(2)
            previewHeight = height.coerceAtLeast(2)
        }
    }

    fun submitSegmentationMask(result: SegmentationResult) {
        pendingMask = result
    }

    fun resetTemporalMask() {
        needsTemporalReset = true
    }

    fun attachRecorderSurface(surface: Surface, width: Int, height: Int) {
        val latch = CountDownLatch(1)
        handler?.post {
            runCatching {
                val egl = eglCore ?: return@runCatching
                detachRecorderSurfaceInternal()
                recorderSurface = egl.createWindowSurface(surface)
                recorderWidth = width
                recorderHeight = height
                firstRecTimestampNs = -1L
            }.onFailure { Log.e(TAG, "attachRecorderSurface failed", it) }
            latch.countDown()
        }
        latch.await(1, TimeUnit.SECONDS)
    }

    fun detachRecorderSurface() {
        val latch = CountDownLatch(1)
        handler?.post {
            detachRecorderSurfaceInternal()
            latch.countDown()
        }
        latch.await(1, TimeUnit.SECONDS)
    }

    private fun detachRecorderSurfaceInternal() {
        val egl = eglCore ?: return
        if (recorderSurface != EGL14.EGL_NO_SURFACE) {
            egl.makeCurrent(previewSurface)
            egl.releaseSurface(recorderSurface)
            recorderSurface = EGL14.EGL_NO_SURFACE
            recorderWidth = 0
            recorderHeight = 0
            firstRecTimestampNs = -1L
        }
    }

    /**
     * Captures the exact currently-rendered GL frame (including live bokeh & grade)
     * as an upright Bitmap. Used for instant shutter response & fallback capture.
     */
    fun captureCurrentFrame(onBitmap: (Bitmap?) -> Unit) {
        val h = handler ?: run {
            onBitmap(null)
            return
        }
        h.post {
            val egl = eglCore
            if (egl == null || previewSurface == EGL14.EGL_NO_SURFACE || procWidth <= 0 || procHeight <= 0) {
                onBitmap(null)
                return@post
            }
            try {
                val w = procWidth
                val hPx = procHeight
                val offscreen = egl.createOffscreenSurface(w, hPx)
                egl.makeCurrent(offscreen)
                drawCompositeToTarget(w, hPx)
                val buf = ByteBuffer.allocateDirect(w * hPx * 4).order(ByteOrder.nativeOrder())
                GLES20.glReadPixels(0, 0, w, hPx, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
                egl.makeCurrent(previewSurface)
                egl.releaseSurface(offscreen)

                val bmp = Bitmap.createBitmap(w, hPx, Bitmap.Config.ARGB_8888)
                buf.rewind()
                bmp.copyPixelsFromBuffer(buf)
                // Flip vertically from OpenGL bottom-up origin
                val matrix = android.graphics.Matrix().apply { preScale(1f, -1f) }
                val upright = Bitmap.createBitmap(bmp, 0, 0, w, hPx, matrix, false)
                if (upright !== bmp) bmp.recycle()
                onBitmap(upright)
            } catch (t: Throwable) {
                Log.e(TAG, "captureCurrentFrame failed", t)
                onBitmap(null)
            }
        }
    }

    private fun initGlObjects() {
        oesTextureId = GlProgram.createOesTexture()
        rawMaskTextureId = createLuminanceMaskTexture(16, 16)

        oesCopyProg = GlProgram(GlShaders.FULLSCREEN_VERTEX, GlShaders.OES_COPY_FRAGMENT)
        nightAccumProg = GlProgram(GlShaders.SIMPLE_VERTEX, GlShaders.NIGHT_ACCUM_FRAGMENT)
        maskRefineProg = GlProgram(GlShaders.SIMPLE_VERTEX, GlShaders.MASK_REFINE_FRAGMENT)
        downsampleProg = GlProgram(GlShaders.SIMPLE_VERTEX, GlShaders.BOKEH_DOWNSAMPLE_FRAGMENT)
        vogelBokehProg = GlProgram(GlShaders.SIMPLE_VERTEX, GlShaders.VOGEL_BOKEH_FRAGMENT)
        compositeProg = GlProgram(GlShaders.SIMPLE_VERTEX, GlShaders.COMPOSITE_GRADE_FRAGMENT)

        ensureFramebuffers(720, 960)
    }

    private fun createLuminanceMaskTexture(width: Int, height: Int): Int {
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val empty = ByteBuffer.allocateDirect(width * height)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            GLES20.GL_LUMINANCE,
            width,
            height,
            0,
            GLES20.GL_LUMINANCE,
            GLES20.GL_UNSIGNED_BYTE,
            empty,
        )
        rawMaskWidth = width
        rawMaskHeight = height
        return tex[0]
    }

    private fun ensureFramebuffers(targetW: Int, targetH: Int) {
        // Cap internal processing resolution at 720px short edge for buttery 30 FPS on Mali-G72
        val maxShort = 720
        val aspect = targetH.toFloat() / targetW.coerceAtLeast(1).toFloat()
        val w = targetW.coerceAtMost(maxShort).coerceAtLeast(320)
        val h = (w * aspect).toInt().coerceAtLeast(320)

        if (w == procWidth && h == procHeight && inputFbo != null) return

        releaseFramebuffers()
        procWidth = w
        procHeight = h
        val halfW = (w / 2).coerceAtLeast(160)
        val halfH = (h / 2).coerceAtLeast(160)
        val maskW = (w / 2).coerceAtLeast(160)
        val maskH = (h / 2).coerceAtLeast(160)

        inputFbo = GlFramebuffer(w, h)
        nightAccumFboA = GlFramebuffer(w, h)
        nightAccumFboB = GlFramebuffer(w, h)
        maskFboA = GlFramebuffer(maskW, maskH)
        maskFboB = GlFramebuffer(maskW, maskH)
        blurFboA = GlFramebuffer(halfW, halfH)
        blurFboB = GlFramebuffer(halfW, halfH)
        needsTemporalReset = true
    }

    private fun uploadPendingMask() {
        val seg = pendingMask ?: return
        pendingMask = null
        val needed = seg.width * seg.height
        val buf = maskBuffer?.takeIf { it.capacity() >= needed }
            ?: ByteBuffer.allocateDirect(needed).also { maskBuffer = it }
        buf.clear()
        buf.put(seg.maskBytes, 0, needed)
        buf.position(0)

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, rawMaskTextureId)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        if (seg.width != rawMaskWidth || seg.height != rawMaskHeight) {
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES20.GL_LUMINANCE,
                seg.width,
                seg.height,
                0,
                GLES20.GL_LUMINANCE,
                GLES20.GL_UNSIGNED_BYTE,
                buf,
            )
            rawMaskWidth = seg.width
            rawMaskHeight = seg.height
        } else {
            GLES20.glTexSubImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                0,
                0,
                seg.width,
                seg.height,
                GLES20.GL_LUMINANCE,
                GLES20.GL_UNSIGNED_BYTE,
                buf,
            )
        }
        hasReceivedMask = true
    }

    private fun onCameraFrameAvailable() {
        val egl = eglCore ?: return
        val st = cameraSurfaceTexture ?: return
        if (!running || previewSurface == EGL14.EGL_NO_SURFACE) return

        try {
            if (!egl.makeCurrent(previewSurface)) return
            st.updateTexImage()
            st.getTransformMatrix(texMatrix)

            ensureFramebuffers(previewWidth, previewHeight)
            uploadPendingMask()

            val params = renderParams
            val blurStrength = if (params.bokehEnabled && hasReceivedMask) {
                fStopToBlurStrength(params.fStop)
            } else {
                0f
            }

            // 1. Copy OES camera frame into full-res RGB inputFbo
            renderOesCopy(params)

            // 2. Optional temporal accumulation for Night Mode
            val sourceFbo = if (params.nightMode) {
                runNightAccumulation()
            } else {
                inputFbo!!
            }

            // 3. Refine ML Kit mask & run two-pass Vogel spiral DSLR bokeh when needed
            if (blurStrength > 0.01f) {
                runMaskRefine(sourceFbo.textureId, params.mirrorHorizontal)
                runBokehPasses(sourceFbo.textureId, blurStrength)
            }

            // 4. Composite & display to live preview surface
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            drawCompositeToTarget(previewWidth, previewHeight, sourceFbo.textureId, blurStrength)
            egl.swapBuffers(previewSurface)

            // 5. Render exact same blurred & graded frame to MediaCodec recording surface
            if (recorderSurface != EGL14.EGL_NO_SURFACE && recorderWidth > 0 && recorderHeight > 0) {
                egl.makeCurrent(recorderSurface)
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                drawCompositeToTarget(recorderWidth, recorderHeight, sourceFbo.textureId, blurStrength)
                val ts = st.timestamp
                if (firstRecTimestampNs < 0L) firstRecTimestampNs = ts
                val ptsNs = (ts - firstRecTimestampNs).coerceAtLeast(0L)
                egl.setPresentationTime(recorderSurface, ptsNs)
                egl.swapBuffers(recorderSurface)
                egl.makeCurrent(previewSurface)
            }

            // Update live FPS counter once per second
            frameCount++
            val now = System.currentTimeMillis()
            if (now - lastFpsReportMs >= 1000L) {
                val fps = ((frameCount * 1000f) / (now - lastFpsReportMs)).toInt().coerceIn(1, 60)
                onFpsUpdate(fps)
                frameCount = 0
                lastFpsReportMs = now
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Frame render error", t)
        }
    }

    private fun renderOesCopy(params: RenderParams) {
        val prog = oesCopyProg ?: return
        val fbo = inputFbo ?: return
        fbo.bind()
        prog.use()

        // Compute center-crop aspect scale + optional digital overflow zoom
        val zoom = params.digitalOverflowZoom.coerceAtLeast(1.0f)
        val scaleX = 1f / zoom
        val scaleY = 1f / zoom
        val flipX = if (params.mirrorHorizontal) -1f else 1f

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES20.glUniform1i(prog.uniform("uTexture"), 0)
        GLES20.glUniformMatrix4fv(prog.uniform("uTexMatrix"), 1, false, texMatrix, 0)
        GLES20.glUniform2f(prog.uniform("uScale"), scaleX, scaleY)
        GLES20.glUniform2f(prog.uniform("uFlip"), flipX, 1f)

        drawQuad(prog, flippedY = false)
    }

    private fun runNightAccumulation(): GlFramebuffer {
        val prog = nightAccumProg ?: return inputFbo!!
        val src = inputFbo!!
        val prev = if (nightPing) nightAccumFboA!! else nightAccumFboB!!
        val dst = if (nightPing) nightAccumFboB!! else nightAccumFboA!!
        nightPing = !nightPing

        dst.bind()
        prog.use()
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, src.textureId)
        GLES20.glUniform1i(prog.uniform("uCurrentTex"), 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, prev.textureId)
        GLES20.glUniform1i(prog.uniform("uPrevAccumTex"), 1)

        GLES20.glUniform1f(prog.uniform("uBlendFactor"), 0.45f)
        drawQuad(prog, flippedY = false)
        return dst
    }

    private fun runMaskRefine(guideTexId: Int, mirrorHorizontal: Boolean) {
        val prog = maskRefineProg ?: return
        val prev = if (maskPing) maskFboA!! else maskFboB!!
        val dst = if (maskPing) maskFboB!! else maskFboA!!
        maskPing = !maskPing

        dst.bind()
        prog.use()

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, rawMaskTextureId)
        GLES20.glUniform1i(prog.uniform("uRawMaskTex"), 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, prev.textureId)
        GLES20.glUniform1i(prog.uniform("uPrevMaskTex"), 1)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, guideTexId)
        GLES20.glUniform1i(prog.uniform("uGuideTex"), 2)

        GLES20.glUniform2f(prog.uniform("uTexelSize"), 1f / dst.width, 1f / dst.height)
        GLES20.glUniform1f(prog.uniform("uTemporalAlpha"), 0.42f)
        GLES20.glUniform1f(prog.uniform("uResetTemporal"), if (needsTemporalReset) 1f else 0f)
        needsTemporalReset = false

        // Map OpenGL bottom-left UV to ML Kit upright top-left mask UV (+ optional front mirror & zoom)
        val zoom = renderParams.digitalOverflowZoom.coerceAtLeast(1.0f)
        val sx = (if (mirrorHorizontal) -1f else 1f) / zoom
        val sy = -1f / zoom
        val tx = 0.5f - 0.5f * sx
        val ty = 0.5f - 0.5f * sy
        // Column-major 3x3 matrix for GLSL
        maskUvMatrix[0] = sx; maskUvMatrix[1] = 0f; maskUvMatrix[2] = 0f
        maskUvMatrix[3] = 0f; maskUvMatrix[4] = sy; maskUvMatrix[5] = 0f
        maskUvMatrix[6] = tx; maskUvMatrix[7] = ty; maskUvMatrix[8] = 1f
        GLES20.glUniformMatrix3fv(prog.uniform("uMaskUvTransform"), 1, false, maskUvMatrix, 0)

        drawQuad(prog, flippedY = false)
    }

    private fun activeMaskTexId(): Int = if (maskPing) maskFboA!!.textureId else maskFboB!!.textureId

    private fun runBokehPasses(sourceTexId: Int, blurStrength: Float) {
        val dsProg = downsampleProg ?: return
        val vProg = vogelBokehProg ?: return
        val fboA = blurFboA ?: return
        val fboB = blurFboB ?: return

        // Pass 1: Half-res downsample with specular highlight boost
        fboA.bind()
        dsProg.use()
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sourceTexId)
        GLES20.glUniform1i(dsProg.uniform("uTexture"), 0)
        GLES20.glUniform2f(dsProg.uniform("uTexelSize"), 1f / procWidth, 1f / procHeight)
        GLES20.glUniform1f(dsProg.uniform("uHighlightBoost"), 0.85f * blurStrength)
        drawQuad(dsProg, flippedY = false)

        // Pass 2: Vogel spiral disc pass 1 (wide aperture spread)
        val radius1 = 16.0f * blurStrength
        fboB.bind()
        vProg.use()
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboA.textureId)
        GLES20.glUniform1i(vProg.uniform("uTexture"), 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, activeMaskTexId())
        GLES20.glUniform1i(vProg.uniform("uMaskTex"), 1)
        GLES20.glUniform2f(vProg.uniform("uTexelSize"), 1f / fboA.width, 1f / fboA.height)
        GLES20.glUniform1f(vProg.uniform("uRadius"), radius1)
        GLES20.glUniform1f(vProg.uniform("uAngleOffset"), 0.0f)
        drawQuad(vProg, flippedY = false)

        // Pass 3: Vogel spiral disc pass 2 (rotated angle for ultra-smooth creamy bokeh discs)
        val radius2 = 9.0f * blurStrength
        fboA.bind()
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboB.textureId)
        GLES20.glUniform1i(vProg.uniform("uTexture"), 0)
        GLES20.glUniform1f(vProg.uniform("uRadius"), radius2)
        GLES20.glUniform1f(vProg.uniform("uAngleOffset"), 1.5707963f)
        drawQuad(vProg, flippedY = false)
    }

    private fun drawCompositeToTarget(
        targetW: Int,
        targetH: Int,
        sourceTexId: Int = inputFbo!!.textureId,
        blurStrength: Float = if (renderParams.bokehEnabled && hasReceivedMask) fStopToBlurStrength(renderParams.fStop) else 0f,
    ) {
        val prog = compositeProg ?: return
        val params = renderParams
        GLES20.glViewport(0, 0, targetW, targetH)
        prog.use()

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sourceTexId)
        GLES20.glUniform1i(prog.uniform("uSharpTex"), 0)

        val blurTex = blurFboA?.textureId ?: return
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, blurTex)
        GLES20.glUniform1i(prog.uniform("uBlurTex"), 1)

        val maskTex = (if (maskPing) maskFboA?.textureId else maskFboB?.textureId) ?: return
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTex)
        GLES20.glUniform1i(prog.uniform("uMaskTex"), 2)

        GLES20.glUniform2f(prog.uniform("uTexelSize"), 1f / procWidth, 1f / procHeight)
        GLES20.glUniform1f(prog.uniform("uBokehEnabled"), if (params.bokehEnabled && hasReceivedMask) 1f else 0f)
        GLES20.glUniform1f(prog.uniform("uBlurStrength"), blurStrength)
        GLES20.glUniform1i(prog.uniform("uLightingMode"), params.lighting.index)
        GLES20.glUniform1i(prog.uniform("uColorGrade"), params.colorGrade.index)
        GLES20.glUniform1f(prog.uniform("uSmartHdr"), if (params.smartHdr) 1f else 0f)
        GLES20.glUniform1f(prog.uniform("uPreserveSkin"), if (params.preserveSkin) 1f else 0f)
        GLES20.glUniform1f(prog.uniform("uNightBoost"), if (params.nightMode) 1f else 0f)

        drawQuad(prog, flippedY = false)
    }

    private fun drawQuad(prog: GlProgram, flippedY: Boolean) {
        val posLoc = prog.attr("aPosition")
        val uvLoc = prog.attr("aTexCoord")
        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glEnableVertexAttribArray(uvLoc)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 0, GlProgram.QUAD_POSITIONS)
        GLES20.glVertexAttribPointer(
            uvLoc,
            2,
            GLES20.GL_FLOAT,
            false,
            0,
            if (flippedY) GlProgram.QUAD_TEX_COORDS_FLIPPED_Y else GlProgram.QUAD_TEX_COORDS,
        )
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(posLoc)
        GLES20.glDisableVertexAttribArray(uvLoc)
    }

    private fun releaseFramebuffers() {
        inputFbo?.release(); inputFbo = null
        nightAccumFboA?.release(); nightAccumFboA = null
        nightAccumFboB?.release(); nightAccumFboB = null
        maskFboA?.release(); maskFboA = null
        maskFboB?.release(); maskFboB = null
        blurFboA?.release(); blurFboA = null
        blurFboB?.release(); blurFboB = null
    }

    fun release() {
        running = false
        val h = handler ?: return
        val latch = CountDownLatch(1)
        h.post {
            detachRecorderSurfaceInternal()
            releaseFramebuffers()
            oesCopyProg?.release(); oesCopyProg = null
            nightAccumProg?.release(); nightAccumProg = null
            maskRefineProg?.release(); maskRefineProg = null
            downsampleProg?.release(); downsampleProg = null
            vogelBokehProg?.release(); vogelBokehProg = null
            compositeProg?.release(); compositeProg = null
            if (oesTextureId != 0) {
                GLES20.glDeleteTextures(1, intArrayOf(oesTextureId), 0)
                oesTextureId = 0
            }
            if (rawMaskTextureId != 0) {
                GLES20.glDeleteTextures(1, intArrayOf(rawMaskTextureId), 0)
                rawMaskTextureId = 0
            }
            cameraInputSurface?.release(); cameraInputSurface = null
            cameraSurfaceTexture?.setOnFrameAvailableListener(null)
            cameraSurfaceTexture?.release(); cameraSurfaceTexture = null
            eglCore?.let { egl ->
                if (previewSurface != EGL14.EGL_NO_SURFACE) {
                    egl.releaseSurface(previewSurface)
                    previewSurface = EGL14.EGL_NO_SURFACE
                }
                egl.release()
            }
            eglCore = null
            latch.countDown()
        }
        latch.await(1500, TimeUnit.MILLISECONDS)
        thread?.quitSafely()
        thread = null
        handler = null
    }
}
