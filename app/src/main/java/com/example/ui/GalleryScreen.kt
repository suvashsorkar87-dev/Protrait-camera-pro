package com.example.ui

import android.content.Intent
import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import com.example.R
import com.example.model.CapturedMediaItem
import com.example.model.MediaExifDetails
import com.example.model.formatDurationMs
import com.example.ui.theme.ChassisSurface
import com.example.ui.theme.HairlineWhite
import com.example.ui.theme.MutedLabel
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.PanelDark
import com.example.ui.theme.ProAmber
import com.example.ui.theme.PureWhite
import com.example.ui.theme.RecordCrimson

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryScreen(
    items: List<CapturedMediaItem>,
    activeIndex: Int?,
    onSelectIndex: (Int?) -> Unit,
    onDeleteItem: (CapturedMediaItem) -> Unit,
    onLoadExif: suspend (CapturedMediaItem) -> MediaExifDetails,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var activeExif by remember { mutableStateOf<MediaExifDetails?>(null) }
    var externalPickedUri by remember { mutableStateOf<Uri?>(null) }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        externalPickedUri = uri
    }

    BackHandler {
        when {
            externalPickedUri != null -> externalPickedUri = null
            activeIndex != null -> onSelectIndex(null)
            else -> onClose()
        }
    }

    val activeItem = activeIndex?.let { items.getOrNull(it) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBlack),
    ) {
        when {
            externalPickedUri != null -> {
                ExternalPhotoPreview(
                    uri = externalPickedUri!!,
                    onBack = { externalPickedUri = null },
                )
            }
            activeItem != null -> {
                MediaDetailViewer(
                    item = activeItem,
                    onBack = { onSelectIndex(null) },
                    onShare = {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = activeItem.mimeType
                            putExtra(Intent.EXTRA_STREAM, activeItem.uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        runCatching { context.startActivity(Intent.createChooser(intent, "Share")) }
                    },
                    onShowInfo = {
                        activeExif = null
                    },
                    onRequestExif = onLoadExif,
                    onExifLoaded = { activeExif = it },
                    onDeleteClick = { showDeleteConfirm = true },
                )
            }
            else -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Top Bar
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                    ) {
                        IconButton(
                            onClick = onClose,
                            modifier = Modifier.testTag("gallery_back_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.cd_back),
                                tint = PureWhite,
                            )
                        }
                        Text(
                            text = stringResource(R.string.gallery_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = PureWhite,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = {
                                photoPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo),
                                )
                            },
                            modifier = Modifier.testTag("gallery_system_picker"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PhotoLibrary,
                                contentDescription = stringResource(R.string.cd_pick_external),
                                tint = ProAmber,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.size(6.dp))
                            Text(
                                text = stringResource(R.string.action_browse_all),
                                color = ProAmber,
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                            )
                        }
                    }

                    if (items.isEmpty()) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(32.dp),
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    imageVector = Icons.Rounded.PhotoLibrary,
                                    contentDescription = null,
                                    tint = MutedLabel,
                                    modifier = Modifier.size(56.dp),
                                )
                                Spacer(modifier = Modifier.height(14.dp))
                                Text(
                                    text = stringResource(R.string.gallery_empty_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = PureWhite,
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = stringResource(R.string.gallery_empty_body),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MutedLabel,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(3),
                            contentPadding = PaddingValues(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .navigationBarsPadding(),
                        ) {
                            itemsIndexed(items, key = { _, it -> it.id }) { idx, item ->
                                Box(
                                    modifier = Modifier
                                        .aspectRatio(1f)
                                        .background(PanelDark)
                                        .clickable { onSelectIndex(idx) }
                                        .testTag("gallery_item_$idx"),
                                ) {
                                    AsyncImage(
                                        model = item.uri,
                                        contentDescription = item.displayName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                    if (item.isVideo) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .padding(4.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(ObsidianBlack.copy(alpha = 0.72f))
                                                .padding(horizontal = 5.dp, vertical = 2.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Videocam,
                                                contentDescription = null,
                                                tint = PureWhite,
                                                modifier = Modifier.size(12.dp),
                                            )
                                            Spacer(modifier = Modifier.size(3.dp))
                                            Text(
                                                text = formatDurationMs(item.durationMs),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = PureWhite,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDeleteConfirm && activeItem != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = ChassisSurface,
            titleContentColor = PureWhite,
            textContentColor = MutedLabel,
            title = { Text(stringResource(R.string.gallery_delete_confirm_title)) },
            text = { Text(stringResource(R.string.gallery_delete_confirm_body)) },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(stringResource(R.string.action_cancel), color = PureWhite)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDeleteItem(activeItem)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RecordCrimson),
                ) {
                    Text(stringResource(R.string.action_delete), color = PureWhite)
                }
            },
        )
    }

    activeExif?.let { exif ->
        ModalBottomSheet(
            onDismissRequest = { activeExif = null },
            containerColor = ChassisSurface,
            contentColor = PureWhite,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .navigationBarsPadding()
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.gallery_details_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = PureWhite,
                )
                HorizontalDivider(color = HairlineWhite, thickness = 0.5.dp)
                exif.cameraModel?.let { ExifRow("Device", it) }
                exif.aperture?.let { ExifRow("Aperture", it, highlight = true) }
                exif.iso?.let { ExifRow("Sensitivity", it) }
                exif.shutterSpeed?.let { ExifRow("Shutter Speed", it) }
                exif.focalLength?.let { ExifRow("Focal Length", it) }
                ExifRow("Resolution", exif.resolution)
                ExifRow("File Size", exif.fileSize)
                ExifRow("Captured", exif.dateFormatted)
                exif.processingNote?.let { ExifRow("Pipeline", it) }
            }
        }
    }
}

@Composable
private fun ExifRow(label: String, value: String, highlight: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, style = MaterialTheme.typography.bodySmall, color = MutedLabel)
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = if (highlight) ProAmber else PureWhite,
        )
    }
}

@Composable
private fun MediaDetailViewer(
    item: CapturedMediaItem,
    onBack: () -> Unit,
    onShare: () -> Unit,
    onShowInfo: () -> Unit,
    onRequestExif: suspend (CapturedMediaItem) -> MediaExifDetails,
    onExifLoaded: (MediaExifDetails) -> Unit,
    onDeleteClick: () -> Unit,
) {
    var scale by remember(item.id) { mutableFloatStateOf(1f) }
    var offsetX by remember(item.id) { mutableFloatStateOf(0f) }
    var offsetY by remember(item.id) { mutableFloatStateOf(0f) }
    var loadInfoTrigger by remember { mutableStateOf(0) }

    LaunchedEffect(loadInfoTrigger) {
        if (loadInfoTrigger > 0) {
            onExifLoaded(onRequestExif(item))
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(ObsidianBlack)) {
        if (item.isVideo) {
            AndroidView(
                factory = { ctx ->
                    VideoView(ctx).apply {
                        val controller = MediaController(ctx)
                        controller.setAnchorView(this)
                        setMediaController(controller)
                        setVideoURI(item.uri)
                        setOnPreparedListener { mp ->
                            mp.isLooping = true
                            start()
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .align(Alignment.Center),
            )
        } else {
            AsyncImage(
                model = item.uri,
                contentDescription = item.displayName,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(item.id) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val nextScale = (scale * zoom).coerceIn(1f, 4f)
                            scale = nextScale
                            if (nextScale > 1f) {
                                offsetX += pan.x
                                offsetY += pan.y
                            } else {
                                offsetX = 0f
                                offsetY = 0f
                            }
                        }
                    }
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offsetX,
                        translationY = offsetY,
                    ),
            )
        }

        // Top Bar
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.55f))
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("viewer_back_button")) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                    tint = PureWhite,
                )
            }
            Text(
                text = item.displayName.substringBeforeLast('.'),
                style = MaterialTheme.typography.bodySmall,
                color = PureWhite,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
        }

        // Bottom Actions
        Row(
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.65f))
                .navigationBarsPadding()
                .padding(vertical = 8.dp),
        ) {
            IconButton(onClick = onShare, modifier = Modifier.testTag("viewer_share_button")) {
                Icon(
                    imageVector = Icons.Rounded.Share,
                    contentDescription = stringResource(R.string.cd_share),
                    tint = PureWhite,
                )
            }
            IconButton(
                onClick = {
                    onShowInfo()
                    loadInfoTrigger++
                },
                modifier = Modifier.testTag("viewer_info_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Info,
                    contentDescription = stringResource(R.string.cd_info),
                    tint = ProAmber,
                )
            }
            IconButton(onClick = onDeleteClick, modifier = Modifier.testTag("viewer_delete_button")) {
                Icon(
                    imageVector = Icons.Rounded.Delete,
                    contentDescription = stringResource(R.string.cd_delete),
                    tint = RecordCrimson,
                )
            }
        }
    }
}

@Composable
private fun ExternalPhotoPreview(uri: Uri, onBack: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().background(ObsidianBlack)) {
        AsyncImage(
            model = uri,
            contentDescription = "Selected photo",
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .statusBarsPadding()
                .padding(12.dp)
                .clip(CircleShape)
                .background(ObsidianBlack.copy(alpha = 0.65f)),
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                    tint = PureWhite,
                )
            }
        }
    }
}
