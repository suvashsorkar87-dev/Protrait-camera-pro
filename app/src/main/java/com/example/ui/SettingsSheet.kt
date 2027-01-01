package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.CameraSettings
import com.example.model.ColorGrade
import com.example.model.VideoResolution
import com.example.ui.theme.ChassisSurface
import com.example.ui.theme.HairlineWhite
import com.example.ui.theme.MutedLabel
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.PanelDark
import com.example.ui.theme.PillSurface
import com.example.ui.theme.ProAmber
import com.example.ui.theme.PureWhite

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsBottomSheet(
    settings: CameraSettings,
    onDismiss: () -> Unit,
    onUpdate: ((CameraSettings) -> CameraSettings) -> Unit,
    onColorGrade: (ColorGrade) -> Unit,
    onVideoResolution: (VideoResolution) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ChassisSurface,
        contentColor = PureWhite,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.titleLarge,
                color = PureWhite,
            )
            Spacer(modifier = Modifier.height(16.dp))

            SectionHeader(stringResource(R.string.settings_composition))
            SettingCard {
                SettingToggleRow(
                    title = stringResource(R.string.settings_grid),
                    checked = settings.showGrid,
                    onCheckedChange = { v -> onUpdate { it.copy(showGrid = v) } },
                    tag = "setting_grid_toggle",
                )
                HorizontalDivider(color = HairlineWhite, thickness = 0.5.dp)
                SettingToggleRow(
                    title = stringResource(R.string.settings_level),
                    checked = settings.showLevel,
                    onCheckedChange = { v -> onUpdate { it.copy(showLevel = v) } },
                    tag = "setting_level_toggle",
                )
                HorizontalDivider(color = HairlineWhite, thickness = 0.5.dp)
                SettingToggleRow(
                    title = stringResource(R.string.settings_mirror_front),
                    checked = settings.mirrorFrontCamera,
                    onCheckedChange = { v -> onUpdate { it.copy(mirrorFrontCamera = v) } },
                    tag = "setting_mirror_toggle",
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
            SectionHeader(stringResource(R.string.settings_processing))
            SettingCard {
                SettingToggleRow(
                    title = stringResource(R.string.settings_smart_hdr),
                    checked = settings.smartHdrEnabled,
                    onCheckedChange = { v -> onUpdate { it.copy(smartHdrEnabled = v) } },
                    tag = "setting_hdr_toggle",
                )
                HorizontalDivider(color = HairlineWhite, thickness = 0.5.dp)
                SettingToggleRow(
                    title = stringResource(R.string.settings_preserve_skin),
                    checked = settings.preserveSkinTexture,
                    onCheckedChange = { v -> onUpdate { it.copy(preserveSkinTexture = v) } },
                    tag = "setting_skin_toggle",
                )
                HorizontalDivider(color = HairlineWhite, thickness = 0.5.dp)
                SettingToggleRow(
                    title = stringResource(R.string.settings_save_raw_copy),
                    checked = settings.saveOriginalWithPortrait,
                    onCheckedChange = { v -> onUpdate { it.copy(saveOriginalWithPortrait = v) } },
                    tag = "setting_save_orig_toggle",
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.settings_color_grade),
                style = MaterialTheme.typography.bodySmall,
                color = MutedLabel,
                modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ColorGrade.entries.forEach { grade ->
                    val selected = grade == settings.colorGrade
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) ProAmber else PillSurface)
                            .border(0.6.dp, if (selected) ProAmber else HairlineWhite, RoundedCornerShape(12.dp))
                            .clickable { onColorGrade(grade) }
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                            .testTag("grade_${grade.name.lowercase()}"),
                    ) {
                        Text(
                            text = grade.label,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = if (selected) ObsidianBlack else PureWhite,
                            maxLines = 1,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))
            SectionHeader(stringResource(R.string.settings_video))
            SettingCard {
                SettingToggleRow(
                    title = stringResource(R.string.settings_video_audio),
                    checked = settings.recordAudio,
                    onCheckedChange = { v -> onUpdate { it.copy(recordAudio = v) } },
                    tag = "setting_audio_toggle",
                )
                HorizontalDivider(color = HairlineWhite, thickness = 0.5.dp)
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(
                        text = stringResource(R.string.settings_video_quality),
                        style = MaterialTheme.typography.bodyMedium,
                        color = PureWhite,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VideoResolution.entries.forEach { res ->
                            val selected = res == settings.videoResolution
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) ProAmber else PillSurface)
                                    .clickable { onVideoResolution(res) }
                                    .padding(vertical = 10.dp)
                                    .testTag("video_res_${res.height}p"),
                            ) {
                                Text(
                                    text = res.label,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    ),
                                    color = if (selected) ObsidianBlack else PureWhite,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.2.sp),
        color = MutedLabel,
        modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
    )
}

@Composable
private fun SettingCard(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(PanelDark)
            .border(0.5.dp, HairlineWhite, RoundedCornerShape(16.dp)),
    ) {
        content()
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = PureWhite,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = ObsidianBlack,
                checkedTrackColor = ProAmber,
                uncheckedThumbColor = PureWhite,
                uncheckedTrackColor = PillSurface,
            ),
            modifier = Modifier.testTag(tag),
        )
    }
}
