package com.example.camera.gl

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.Surface
import com.example.data.MediaStoreRepository
import com.example.data.PendingVideoOutput
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardware-accelerated H.264 + AAC video recorder fed directly from the OpenGL ES
 * blurred portrait output surface. Every recorded frame contains the live AI bokeh
 * blur, portrait lighting, and real-time aperture f-stop adjustments!
 */
class BlurredVideoRecorder(
    private val context: Context,
    private val mediaStoreRepository: MediaStoreRepository,
) {
    companion object {
        private const val TAG = "BlurredVideoRecorder"
        private const val VIDEO_MIME = MediaFormat.MIMETYPE_VIDEO_AVC
        private const val AUDIO_MIME = MediaFormat.MIMETYPE_AUDIO_AAC
        private const val AUDIO_SAMPLE_RATE = 44100
        private const val AUDIO_BITRATE = 128_000
        private const val IFRAME_INTERVAL_SEC = 1
        private const val DRAIN_TIMEOUT_US = 10_000L
    }

    data class StartResult(
        val inputSurface: Surface,
        val width: Int,
        val height: Int,
        val fps: Int,
    )

    private var videoEncoder: MediaCodec? = null
    private var audioEncoder: MediaCodec? = null
    private var audioRecord: AudioRecord? = null
    private var muxer: MediaMuxer? = null
    private var pfd: ParcelFileDescriptor? = null
    private var pendingOutput: PendingVideoOutput? = null

    private var inputSurface: Surface? = null
    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    private var muxerStarted = false
    private val muxerLock = Any()

    private val isRecording = AtomicBoolean(false)
    private var audioThread: Thread? = null
    private var videoDrainThread: Thread? = null
    private var startTimeMs = 0L
    private var recordedWidth = 1080
    private var recordedHeight = 1920
    private var hasAudioTrack = false
    private var firstVideoPtsUs = -1L

    fun start(
        targetWidth: Int,
        targetHeight: Int,
        fps: Int,
        isCinematic: Boolean,
        enableAudio: Boolean,
    ): StartResult? {
        if (isRecording.get()) return null

        val chosen = pickSupportedSize(targetWidth, targetHeight)
        recordedWidth = chosen.first
        recordedHeight = chosen.second
        val bitrate = if (recordedWidth * recordedHeight >= 1920 * 1080) 10_000_000 else 5_500_000

        return try {
            val output = mediaStoreRepository.createPendingVideoOutput(isCinematic)
            pendingOutput = output
            muxer = createMuxer(output) ?: run {
                mediaStoreRepository.discardPendingVideo(output)
                return null
            }

            // Configure H.264 encoder with Surface input
            val videoFormat = MediaFormat.createVideoFormat(VIDEO_MIME, recordedWidth, recordedHeight).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
                )
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, IFRAME_INTERVAL_SEC)
            }
            val vEncoder = MediaCodec.createEncoderByType(VIDEO_MIME)
            vEncoder.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = vEncoder.createInputSurface()
            vEncoder.start()
            videoEncoder = vEncoder
            inputSurface = surface

            // Optional AAC audio track
            hasAudioTrack = enableAudio && setupAudioEncoder()

            videoTrackIndex = -1
            audioTrackIndex = -1
            muxerStarted = false
            firstVideoPtsUs = -1L
            startTimeMs = System.currentTimeMillis()
            isRecording.set(true)

            videoDrainThread = Thread({ drainVideoLoop() }, "VideoDrainThread").apply { start() }
            if (hasAudioTrack) {
                audioThread = Thread({ recordAudioLoop() }, "AudioRecordThread").apply { start() }
            }

            StartResult(surface, recordedWidth, recordedHeight, fps)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to start blurred video recorder", t)
            abort()
            null
        }
    }

    private fun createMuxer(output: PendingVideoOutput): MediaMuxer? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && output.uri != null) {
                val fd = context.contentResolver.openFileDescriptor(output.uri, "rw") ?: return null
                pfd = fd
                MediaMuxer(fd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            } else if (output.legacyFile != null) {
                MediaMuxer(output.legacyFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            } else {
                null
            }
        } catch (e: IOException) {
            Log.e(TAG, "Unable to create MediaMuxer", e)
            null
        }
    }

    private fun pickSupportedSize(reqW: Int, reqH: Int): Pair<Int, Int> {
        val portrait = reqH >= reqW
        val candidates = if (portrait) {
            listOf(
                1080 to 1920,
                720 to 1280,
                540 to 960,
            )
        } else {
            listOf(
                1920 to 1080,
                1280 to 720,
                960 to 540,
            )
        }
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        val desired = if (reqW * reqH >= 1920 * 1080) candidates else candidates.drop(1)
        for ((w, h) in desired) {
            val fmt = MediaFormat.createVideoFormat(VIDEO_MIME, w, h)
            val codecName = list.findEncoderForFormat(fmt)
            if (codecName != null) {
                return w to h
            }
        }
        return if (portrait) 720 to 1280 else 1280 to 720
    }

    @SuppressLint("MissingPermission")
    private fun setupAudioEncoder(): Boolean {
        return try {
            val minBuf = AudioRecord.getMinBufferSize(
                AUDIO_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuf <= 0) return false

            val recorder = AudioRecord(
                MediaRecorder.AudioSource.CAMCORDER,
                AUDIO_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2,
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                return false
            }

            val aFormat = MediaFormat.createAudioFormat(AUDIO_MIME, AUDIO_SAMPLE_RATE, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BITRATE)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, minBuf * 2)
            }
            val aEncoder = MediaCodec.createEncoderByType(AUDIO_MIME)
            aEncoder.configure(aFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            aEncoder.start()
            recorder.startRecording()

            audioRecord = recorder
            audioEncoder = aEncoder
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Audio disabled for this recording: ${t.message}")
            runCatching { audioRecord?.release() }
            runCatching { audioEncoder?.release() }
            audioRecord = null
            audioEncoder = null
            false
        }
    }

    private fun drainVideoLoop() {
        val encoder = videoEncoder ?: return
        val info = MediaCodec.BufferInfo()
        while (true) {
            val outIdx = try {
                encoder.dequeueOutputBuffer(info, DRAIN_TIMEOUT_US)
            } catch (t: Throwable) {
                Log.w(TAG, "Video dequeue error: ${t.message}")
                break
            }
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!isRecording.get()) continue
                }
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    synchronized(muxerLock) {
                        val m = muxer ?: return
                        if (videoTrackIndex < 0) {
                            videoTrackIndex = m.addTrack(encoder.outputFormat)
                            maybeStartMuxerLocked()
                        }
                    }
                }
                outIdx >= 0 -> {
                    val encodedData = encoder.getOutputBuffer(outIdx)
                    if (encodedData != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        synchronized(muxerLock) {
                            if (muxerStarted) {
                                encodedData.position(info.offset)
                                encodedData.limit(info.offset + info.size)
                                if (firstVideoPtsUs < 0L) firstVideoPtsUs = info.presentationTimeUs
                                info.presentationTimeUs = (info.presentationTimeUs - firstVideoPtsUs).coerceAtLeast(0L)
                                runCatching { muxer?.writeSampleData(videoTrackIndex, encodedData, info) }
                            }
                        }
                    }
                    encoder.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        break
                    }
                }
            }
        }
    }

    private fun recordAudioLoop() {
        val recorder = audioRecord ?: return
        val encoder = audioEncoder ?: return
        val pcmBuffer = ByteArray(2048)
        val info = MediaCodec.BufferInfo()
        val audioStartNs = System.nanoTime()

        while (isRecording.get()) {
            val read = recorder.read(pcmBuffer, 0, pcmBuffer.size)
            if (read > 0) {
                val inIdx = try {
                    encoder.dequeueInputBuffer(DRAIN_TIMEOUT_US)
                } catch (_: Throwable) {
                    -1
                }
                if (inIdx >= 0) {
                    val inputBuf = encoder.getInputBuffer(inIdx)
                    inputBuf?.clear()
                    inputBuf?.put(pcmBuffer, 0, read)
                    val ptsUs = ((System.nanoTime() - audioStartNs) / 1000L).coerceAtLeast(0L)
                    encoder.queueInputBuffer(inIdx, 0, read, ptsUs, 0)
                }
            }
            drainAudioEncoder(encoder, info, endOfStream = false)
        }

        // Send EOS to audio encoder
        val eosIdx = runCatching { encoder.dequeueInputBuffer(DRAIN_TIMEOUT_US) }.getOrDefault(-1)
        if (eosIdx >= 0) {
            val ptsUs = ((System.nanoTime() - audioStartNs) / 1000L).coerceAtLeast(0L)
            runCatching { encoder.queueInputBuffer(eosIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM) }
        }
        drainAudioEncoder(encoder, info, endOfStream = true)
    }

    private fun drainAudioEncoder(encoder: MediaCodec, info: MediaCodec.BufferInfo, endOfStream: Boolean) {
        var attempts = 0
        while (attempts < 40) {
            attempts++
            val outIdx = try {
                encoder.dequeueOutputBuffer(info, if (endOfStream) DRAIN_TIMEOUT_US else 0L)
            } catch (_: Throwable) {
                break
            }
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream) return
                }
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    synchronized(muxerLock) {
                        val m = muxer ?: return
                        if (audioTrackIndex < 0) {
                            audioTrackIndex = m.addTrack(encoder.outputFormat)
                            maybeStartMuxerLocked()
                        }
                    }
                }
                outIdx >= 0 -> {
                    val encodedData = encoder.getOutputBuffer(outIdx)
                    if (encodedData != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        synchronized(muxerLock) {
                            if (muxerStarted) {
                                encodedData.position(info.offset)
                                encodedData.limit(info.offset + info.size)
                                runCatching { muxer?.writeSampleData(audioTrackIndex, encodedData, info) }
                            }
                        }
                    }
                    encoder.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return
                }
            }
        }
    }

    private fun maybeStartMuxerLocked() {
        val videoReady = videoTrackIndex >= 0
        val audioReady = !hasAudioTrack || audioTrackIndex >= 0
        if (videoReady && audioReady && !muxerStarted) {
            muxer?.start()
            muxerStarted = true
        }
    }

    fun stop(): Uri? {
        if (!isRecording.compareAndSet(true, false)) return null

        val durationMs = (System.currentTimeMillis() - startTimeMs).coerceAtLeast(100L)

        // Signal end of video stream
        runCatching { videoEncoder?.signalEndOfInputStream() }
        runCatching { videoDrainThread?.join(2500L) }
        runCatching { audioThread?.join(1500L) }

        val savedUri = try {
            synchronized(muxerLock) {
                if (muxerStarted) {
                    runCatching { muxer?.stop() }
                }
                runCatching { muxer?.release() }
                muxer = null
                muxerStarted = false
            }
            val output = pendingOutput
            pendingOutput = null
            if (output != null) {
                mediaStoreRepository.finalizePendingVideo(output, recordedWidth, recordedHeight, durationMs)
            } else {
                null
            }
        } finally {
            cleanupResources()
        }
        return savedUri
    }

    fun abort() {
        isRecording.set(false)
        runCatching { videoDrainThread?.join(1000L) }
        runCatching { audioThread?.join(1000L) }
        synchronized(muxerLock) {
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            muxer = null
            muxerStarted = false
        }
        pendingOutput?.let { mediaStoreRepository.discardPendingVideo(it) }
        pendingOutput = null
        cleanupResources()
    }

    private fun cleanupResources() {
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null

        runCatching { audioEncoder?.stop() }
        runCatching { audioEncoder?.release() }
        audioEncoder = null

        runCatching { videoEncoder?.stop() }
        runCatching { videoEncoder?.release() }
        videoEncoder = null

        runCatching { inputSurface?.release() }
        inputSurface = null

        runCatching { pfd?.close() }
        pfd = null

        videoDrainThread = null
        audioThread = null
    }
}
