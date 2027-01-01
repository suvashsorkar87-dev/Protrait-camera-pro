package com.example.camera.gl

import android.graphics.Bitmap
import android.graphics.Matrix
import android.opengl.GLES20
import android.opengl.GLUtils
import android.util.Log
import com.example.camera.segmentation.SegmentationResult
import com.example.model.ColorGrade
import com.example.model.PortraitLighting
import com.example.model.fStopToBlurStrength
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Offscreen OpenGL ES 2.0 high-resolution still processor.
 * Applies the exact same optical Vogel spiral DSLR bokeh, joint bilateral hair/body
 * edge refinement, Portrait Lighting, Smart HDR tone recovery, natural skin clarity,
 * and cinematic color grading to full-resolution CameraX ImageCapture stills.
 */
object PortraitStillProcessor {

    private const val TAG = "PortraitStillProcessor"

    suspend fun process(
        source: Bitmap,
        mask: SegmentationResult?,
        bokehEnabled: Boolean,
        fStop: Float,
        lighting: PortraitLighting,
        colorGrade: ColorGrade,
        smartHdr: Boolean,
        preserveSkin: Boolean,
        nightMode: Boolean,
    ): Bitmap = withContext(Dispatchers.Default) {
        // Guard max texture dimension cleanly for Exynos 9611 / Mali-G72 (safe cap 2048px)
        val working = scaleDownIfNeeded(source, 2048)
        val w = working.width
        val h = working.height
        val blurStrength = if (bokehEnabled && mask != null) fStopToBlurStrength(fStop) else 0f

        var egl: EglCore? = null
        try {
            egl = EglCore(recordable = false)
            val surface = egl.createOffscreenSurface(w, h)
            egl.makeCurrent(surface)

            val srcTex = uploadBitmapTexture(working)
            val rawMaskTex = uploadMaskTexture(mask)

            val maskRefineProg = GlProgram(GlShaders.SIMPLE_VERTEX, GlShaders.MASK_REFINE_FRAGMENT)
            val dsProg = GlProgram(GlShaders.SIMPLE_VERTEX, GlShaders.BOKEH_DOWNSAMPLE_FRAGMENT)
            val vProg = GlProgram(GlShaders.SIMPLE_VERTEX, GlShaders.VOGEL_BOKEH_FRAGMENT)
            val compProg = GlProgram(GlShaders.SIMPLE_VERTEX, GlShaders.COMPOSITE_GRADE_FRAGMENT)

            val halfW = (w / 2).coerceAtLeast(160)
            val halfH = (h / 2).coerceAtLeast(160)
            val maskFbo = GlFramebuffer(halfW, halfH)
            val dummyPrevMask = GlFramebuffer(16, 16)
            val blurFboA = GlFramebuffer(halfW, halfH)
            val blurFboB = GlFramebuffer(halfW, halfH)

            if (blurStrength > 0.01f && rawMaskTex != 0) {
                // Edge-aware joint bilateral mask refinement snapped to full-res image edges
                maskFbo.bind()
                maskRefineProg.use()
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, rawMaskTex)
                GLES20.glUniform1i(maskRefineProg.uniform("uRawMaskTex"), 0)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, dummyPrevMask.textureId)
                GLES20.glUniform1i(maskRefineProg.uniform("uPrevMaskTex"), 1)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, srcTex)
                GLES20.glUniform1i(maskRefineProg.uniform("uGuideTex"), 2)
                GLES20.glUniform2f(maskRefineProg.uniform("uTexelSize"), 1f / maskFbo.width, 1f / maskFbo.height)
                GLES20.glUniform1f(maskRefineProg.uniform("uTemporalAlpha"), 1.0f)
                GLES20.glUniform1f(maskRefineProg.uniform("uResetTemporal"), 1.0f)
                val identity = floatArrayOf(
                    1f, 0f, 0f,
                    0f, 1f, 0f,
                    0f, 0f, 1f,
                )
                GLES20.glUniformMatrix3fv(maskRefineProg.uniform("uMaskUvTransform"), 1, false, identity, 0)
                drawQuad(maskRefineProg)

                // Downsample with highlight preservation
                blurFboA.bind()
                dsProg.use()
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, srcTex)
                GLES20.glUniform1i(dsProg.uniform("uTexture"), 0)
                GLES20.glUniform2f(dsProg.uniform("uTexelSize"), 1f / w, 1f / h)
                GLES20.glUniform1f(dsProg.uniform("uHighlightBoost"), 0.9f * blurStrength)
                drawQuad(dsProg)

                // Double Vogel spiral bokeh scaled for high-res output
                blurFboB.bind()
                vProg.use()
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, blurFboA.textureId)
                GLES20.glUniform1i(vProg.uniform("uTexture"), 0)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskFbo.textureId)
                GLES20.glUniform1i(vProg.uniform("uMaskTex"), 1)
                GLES20.glUniform2f(vProg.uniform("uTexelSize"), 1f / blurFboA.width, 1f / blurFboA.height)
                val hiResScale = (w / 720f).coerceIn(1f, 2.5f)
                GLES20.glUniform1f(vProg.uniform("uRadius"), 17f * blurStrength * hiResScale)
                GLES20.glUniform1f(vProg.uniform("uAngleOffset"), 0f)
                drawQuad(vProg)

                blurFboA.bind()
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, blurFboB.textureId)
                GLES20.glUniform1i(vProg.uniform("uTexture"), 0)
                GLES20.glUniform1f(vProg.uniform("uRadius"), 10f * blurStrength * hiResScale)
                GLES20.glUniform1f(vProg.uniform("uAngleOffset"), 1.5707963f)
                drawQuad(vProg)
            }

            // Final composite & grade onto PBuffer surface
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, w, h)
            compProg.use()
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, srcTex)
            GLES20.glUniform1i(compProg.uniform("uSharpTex"), 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, blurFboA.textureId)
            GLES20.glUniform1i(compProg.uniform("uBlurTex"), 1)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskFbo.textureId)
            GLES20.glUniform1i(compProg.uniform("uMaskTex"), 2)
            GLES20.glUniform2f(compProg.uniform("uTexelSize"), 1f / w, 1f / h)
            GLES20.glUniform1f(compProg.uniform("uBokehEnabled"), if (bokehEnabled && mask != null) 1f else 0f)
            GLES20.glUniform1f(compProg.uniform("uBlurStrength"), blurStrength)
            GLES20.glUniform1i(compProg.uniform("uLightingMode"), lighting.index)
            GLES20.glUniform1i(compProg.uniform("uColorGrade"), colorGrade.index)
            GLES20.glUniform1f(compProg.uniform("uSmartHdr"), if (smartHdr) 1f else 0f)
            GLES20.glUniform1f(compProg.uniform("uPreserveSkin"), if (preserveSkin) 1f else 0f)
            GLES20.glUniform1f(compProg.uniform("uNightBoost"), if (nightMode) 1f else 0f)
            drawQuad(compProg)

            val pixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
            pixels.rewind()
            val outBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            outBmp.copyPixelsFromBuffer(pixels)

            // Cleanup GL objects
            maskFbo.release()
            dummyPrevMask.release()
            blurFboA.release()
            blurFboB.release()
            maskRefineProg.release()
            dsProg.release()
            vProg.release()
            compProg.release()
            GLES20.glDeleteTextures(1, intArrayOf(srcTex), 0)
            if (rawMaskTex != 0) GLES20.glDeleteTextures(1, intArrayOf(rawMaskTex), 0)
            egl.releaseSurface(surface)
            egl.release()
            egl = null

            if (working !== source) working.recycle()
            outBmp
        } catch (t: Throwable) {
            Log.e(TAG, "Offscreen still processing failed, returning original", t)
            runCatching { egl?.release() }
            if (working !== source) working.recycle()
            source
        }
    }

    private fun scaleDownIfNeeded(bmp: Bitmap, maxEdge: Int): Bitmap {
        val longest = maxOf(bmp.width, bmp.height)
        if (longest <= maxEdge) return bmp
        val scale = maxEdge.toFloat() / longest.toFloat()
        val m = Matrix().apply { postScale(scale, scale) }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }

    private fun uploadBitmapTexture(bitmap: Bitmap): Int {
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        return tex[0]
    }

    private fun uploadMaskTexture(mask: SegmentationResult?): Int {
        if (mask == null) return 0
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val buf = ByteBuffer.allocateDirect(mask.maskBytes.size).apply {
            put(mask.maskBytes)
            position(0)
        }
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            GLES20.GL_LUMINANCE,
            mask.width,
            mask.height,
            0,
            GLES20.GL_LUMINANCE,
            GLES20.GL_UNSIGNED_BYTE,
            buf,
        )
        return tex[0]
    }

    private fun drawQuad(prog: GlProgram) {
        val posLoc = prog.attr("aPosition")
        val uvLoc = prog.attr("aTexCoord")
        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glEnableVertexAttribArray(uvLoc)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 0, GlProgram.QUAD_POSITIONS)
        GLES20.glVertexAttribPointer(uvLoc, 2, GLES20.GL_FLOAT, false, 0, GlProgram.QUAD_TEX_COORDS)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(posLoc)
        GLES20.glDisableVertexAttribArray(uvLoc)
    }
}
