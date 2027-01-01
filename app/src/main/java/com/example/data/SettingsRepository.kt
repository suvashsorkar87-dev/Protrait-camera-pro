package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.CameraSettings
import com.example.model.ColorGrade
import com.example.model.VideoResolution
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.cameraDataStore by preferencesDataStore(name = "camera_pro_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val SHOW_GRID = booleanPreferencesKey("show_grid")
        val SHOW_LEVEL = booleanPreferencesKey("show_level")
        val MIRROR_FRONT = booleanPreferencesKey("mirror_front")
        val SMART_HDR = booleanPreferencesKey("smart_hdr")
        val PRESERVE_SKIN = booleanPreferencesKey("preserve_skin")
        val SAVE_ORIGINAL = booleanPreferencesKey("save_original_with_portrait")
        val RECORD_AUDIO = booleanPreferencesKey("record_audio")
        val COLOR_GRADE = stringPreferencesKey("color_grade")
        val VIDEO_RESOLUTION = stringPreferencesKey("video_resolution")
        val LAST_FSTOP = floatPreferencesKey("last_aperture_fstop")
    }

    val settingsFlow: Flow<CameraSettings> = context.cameraDataStore.data.map { prefs ->
        val grade = runCatching {
            ColorGrade.valueOf(prefs[Keys.COLOR_GRADE] ?: ColorGrade.STANDARD.name)
        }.getOrDefault(ColorGrade.STANDARD)

        val res = runCatching {
            VideoResolution.valueOf(prefs[Keys.VIDEO_RESOLUTION] ?: VideoResolution.FHD_1080P.name)
        }.getOrDefault(VideoResolution.FHD_1080P)

        CameraSettings(
            showGrid = prefs[Keys.SHOW_GRID] ?: true,
            showLevel = prefs[Keys.SHOW_LEVEL] ?: true,
            mirrorFrontCamera = prefs[Keys.MIRROR_FRONT] ?: true,
            smartHdrEnabled = prefs[Keys.SMART_HDR] ?: true,
            preserveSkinTexture = prefs[Keys.PRESERVE_SKIN] ?: true,
            saveOriginalWithPortrait = prefs[Keys.SAVE_ORIGINAL] ?: false,
            recordAudio = prefs[Keys.RECORD_AUDIO] ?: true,
            colorGrade = grade,
            videoResolution = res,
            lastApertureFStop = prefs[Keys.LAST_FSTOP] ?: 2.8f,
        )
    }

    suspend fun update(transform: (CameraSettings) -> CameraSettings) {
        context.cameraDataStore.edit { prefs ->
            val current = CameraSettings(
                showGrid = prefs[Keys.SHOW_GRID] ?: true,
                showLevel = prefs[Keys.SHOW_LEVEL] ?: true,
                mirrorFrontCamera = prefs[Keys.MIRROR_FRONT] ?: true,
                smartHdrEnabled = prefs[Keys.SMART_HDR] ?: true,
                preserveSkinTexture = prefs[Keys.PRESERVE_SKIN] ?: true,
                saveOriginalWithPortrait = prefs[Keys.SAVE_ORIGINAL] ?: false,
                recordAudio = prefs[Keys.RECORD_AUDIO] ?: true,
                colorGrade = runCatching {
                    ColorGrade.valueOf(prefs[Keys.COLOR_GRADE] ?: ColorGrade.STANDARD.name)
                }.getOrDefault(ColorGrade.STANDARD),
                videoResolution = runCatching {
                    VideoResolution.valueOf(prefs[Keys.VIDEO_RESOLUTION] ?: VideoResolution.FHD_1080P.name)
                }.getOrDefault(VideoResolution.FHD_1080P),
                lastApertureFStop = prefs[Keys.LAST_FSTOP] ?: 2.8f,
            )
            val next = transform(current)
            prefs[Keys.SHOW_GRID] = next.showGrid
            prefs[Keys.SHOW_LEVEL] = next.showLevel
            prefs[Keys.MIRROR_FRONT] = next.mirrorFrontCamera
            prefs[Keys.SMART_HDR] = next.smartHdrEnabled
            prefs[Keys.PRESERVE_SKIN] = next.preserveSkinTexture
            prefs[Keys.SAVE_ORIGINAL] = next.saveOriginalWithPortrait
            prefs[Keys.RECORD_AUDIO] = next.recordAudio
            prefs[Keys.COLOR_GRADE] = next.colorGrade.name
            prefs[Keys.VIDEO_RESOLUTION] = next.videoResolution.name
            prefs[Keys.LAST_FSTOP] = next.lastApertureFStop
        }
    }
}
