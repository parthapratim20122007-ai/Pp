package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.BuildConfig
import com.example.R
import com.example.audio.PlayerState
import com.example.data.UserPreferences
import com.example.model.TextUtils
import com.example.ui.components.StudioPlayerCard
import com.example.viewmodel.SynthesisState

@Composable
fun ReaderScreen(
    inputText: String,
    preferences: UserPreferences,
    synthesisState: SynthesisState,
    playerState: PlayerState,
    onInputChange: (String) -> Unit,
    onPasteFromClipboard: () -> Unit,
    onClearInput: () -> Unit,
    onLoadSample: () -> Unit,
    onReadAloud: () -> Unit,
    onStopAll: () -> Unit,
    onOpenVoices: () -> Unit,
    onDismissError: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSkipBy: (Long) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onShareAudio: () -> Unit,
    onCopyDebugToken: (() -> Unit)? = null,
    onPasteDebugToken: (() -> Unit)? = null,
    onEnableFloatingMode: (() -> Unit)? = null,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val scrollState = rememberScrollState()
    val wordCount = remember(inputText) { TextUtils.countWords(inputText) }
    val estSeconds = remember(inputText) { TextUtils.estimateDurationSeconds(inputText) }
    val estDurationLabel = remember(estSeconds) {
        TextUtils.formatDurationMs(estSeconds * 1000L)
    }
    val isGenerating = synthesisState is SynthesisState.Generating && !synthesisState.isPreview

    val previewPainter = if (LocalInspectionMode.current) {
        painterResource(R.drawable.img_studio_wave_1798709474873)
    } else {
        null
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(contentPadding),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Atmospheric Hero Banner Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, colorScheme.outlineVariant),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(148.dp)
                ) {
                    AsyncImage(
                        model = R.drawable.img_studio_wave_1798709474873,
                        contentDescription = stringResource(R.string.cd_studio_banner),
                        placeholder = previewPainter,
                        error = previewPainter,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    // High-contrast dark scrim for crisp foreground legibility
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(
                                        Color(0xF00E1015),
                                        Color(0xC0121620),
                                        Color(0x45121620),
                                    )
                                )
                            )
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 20.dp, vertical = 18.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = Color(0x33FFB547),
                            border = BorderStroke(1.dp, Color(0x66FFB547)),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Verified,
                                    contentDescription = null,
                                    tint = Color(0xFFFFCA73),
                                    modifier = Modifier.size(13.dp),
                                )
                                Text(
                                    text = stringResource(R.string.verbatim_badge),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFFFDFB0),
                                )
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = stringResource(R.string.reader_hero_title),
                                style = MaterialTheme.typography.headlineMedium,
                                color = Color(0xFFF5F1EB),
                            )
                            Text(
                                text = stringResource(R.string.reader_hero_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFD5D9E4),
                                maxLines = 2,
                            )
                        }
                    }
                }
            }

            // Generating status card
            AnimatedVisibility(
                visible = isGenerating,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                val gen = synthesisState as? SynthesisState.Generating
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = colorScheme.primaryContainer.copy(alpha = 0.5f),
                    border = BorderStroke(1.dp, colorScheme.primary.copy(alpha = 0.4f)),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(26.dp),
                            strokeWidth = 3.dp,
                            color = colorScheme.primary,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            val title = if (gen != null && gen.totalParts > 1) {
                                stringResource(R.string.status_preparing_part, gen.currentPart, gen.totalParts)
                            } else {
                                stringResource(R.string.status_synthesizing)
                            }
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall,
                                color = colorScheme.onSurface,
                            )
                            Text(
                                text = "${preferences.selectedVoice.displayName} • ${preferences.deliveryStyle.label} • Male Hinglish",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(
                            onClick = onStopAll,
                            modifier = Modifier.testTag("cancel_synthesis_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = stringResource(R.string.action_stop),
                                tint = colorScheme.onSurface,
                            )
                        }
                    }
                }
            }

            // Transparent error card
            AnimatedVisibility(
                visible = synthesisState is SynthesisState.Error,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                val err = (synthesisState as? SynthesisState.Error)?.message.orEmpty()
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = colorScheme.errorContainer,
                    border = BorderStroke(1.dp, colorScheme.error.copy(alpha = 0.45f)),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = colorScheme.onErrorContainer,
                            )
                            Text(
                                text = stringResource(R.string.status_error_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = colorScheme.onErrorContainer,
                            )
                        }
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onErrorContainer,
                        )
                        val isAppCheckError = err.contains("app check", ignoreCase = true)
                        if (BuildConfig.DEBUG && isAppCheckError && (onCopyDebugToken != null || onPasteDebugToken != null)) {
                            Text(
                                text = "Phone APK setup: agar token pehle se saved hai to Paste Token tap karein, warna Copy Token karke Firebase Console → App Check mein add karein.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onErrorContainer.copy(alpha = 0.88f),
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Button(
                                onClick = onReadAloud,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colorScheme.error,
                                    contentColor = colorScheme.onError,
                                ),
                                modifier = Modifier.testTag("retry_synthesis_button"),
                            ) {
                                Text(stringResource(R.string.action_retry))
                            }
                            if (BuildConfig.DEBUG && isAppCheckError && onPasteDebugToken != null) {
                                OutlinedButton(
                                    onClick = onPasteDebugToken,
                                    border = BorderStroke(1.dp, colorScheme.onErrorContainer.copy(alpha = 0.7f)),
                                    modifier = Modifier.testTag("paste_debug_token_button"),
                                ) {
                                    Text(
                                        text = "Paste Token",
                                        color = colorScheme.onErrorContainer,
                                    )
                                }
                            }
                            if (BuildConfig.DEBUG && isAppCheckError && onCopyDebugToken != null) {
                                TextButton(
                                    onClick = onCopyDebugToken,
                                    modifier = Modifier.testTag("copy_debug_token_button"),
                                ) {
                                    Text(
                                        text = "Copy",
                                        color = colorScheme.onErrorContainer,
                                    )
                                }
                            }
                            TextButton(onClick = onDismissError) {
                                Text(
                                    text = stringResource(R.string.action_cancel),
                                    color = colorScheme.onErrorContainer,
                                )
                            }
                        }
                    }
                }
            }

            // Full Studio Player card when audio is prepared
            AnimatedVisibility(
                visible = playerState.isPrepared,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                StudioPlayerCard(
                    playerState = playerState,
                    onTogglePlayPause = onTogglePlayPause,
                    onSeekTo = onSeekTo,
                    onSkipBy = onSkipBy,
                    onSelectSpeed = onSelectSpeed,
                    onShareAudio = onShareAudio,
                    onStop = onStopAll,
                )
            }

            // Text Input Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Quick toolbar row: Paste | Sample | Clear
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = colorScheme.primary.copy(alpha = 0.14f),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onPasteFromClipboard() }
                                .testTag("paste_button"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentPaste,
                                    contentDescription = null,
                                    tint = colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = stringResource(R.string.action_paste),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colorScheme.primary,
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = onLoadSample,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, colorScheme.outline),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("sample_text_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.action_sample_text),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }

                        Spacer(modifier = Modifier.weight(1f))

                        if (inputText.isNotEmpty()) {
                            IconButton(
                                onClick = onClearInput,
                                modifier = Modifier.testTag("clear_text_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Clear,
                                    contentDescription = stringResource(R.string.action_clear),
                                    tint = colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = inputText,
                        onValueChange = onInputChange,
                        placeholder = {
                            Text(
                                text = stringResource(R.string.reader_input_placeholder),
                                style = MaterialTheme.typography.bodyLarge,
                                color = colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                            )
                        },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = colorScheme.onSurface,
                        ),
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colorScheme.primary,
                            unfocusedBorderColor = colorScheme.outlineVariant,
                            focusedContainerColor = colorScheme.surface,
                            unfocusedContainerColor = colorScheme.surface.copy(alpha = 0.65f),
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 172.dp, max = 320.dp)
                            .testTag("reader_text_input"),
                    )

                    // Bottom metadata + active voice pill
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = if (wordCount > 0) {
                                stringResource(R.string.word_count_format, wordCount, estDurationLabel)
                            } else {
                                "0 words"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = colorScheme.onSurfaceVariant,
                        )

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = colorScheme.surfaceContainerHighest,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onOpenVoices() }
                                .testTag("active_voice_chip"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.GraphicEq,
                                    contentDescription = null,
                                    tint = colorScheme.secondary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = "${preferences.selectedVoice.displayName} • ${preferences.deliveryStyle.label}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colorScheme.onSurface,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }

                    // Primary Read Aloud Button
                    Button(
                        onClick = onReadAloud,
                        enabled = !isGenerating && inputText.isNotBlank(),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colorScheme.primary,
                            contentColor = colorScheme.onPrimary,
                            disabledContainerColor = colorScheme.surfaceContainerHighest,
                            disabledContentColor = colorScheme.onSurfaceVariant,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .testTag("read_aloud_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.RecordVoiceOver,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = if (isGenerating) {
                                stringResource(R.string.status_synthesizing)
                            } else {
                                stringResource(R.string.action_read_aloud)
                            },
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                }
            }

            // Helpful direct share tip card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, colorScheme.outlineVariant),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(colorScheme.secondary.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = null,
                            tint = colorScheme.secondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.share_tip_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.share_tip_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant,
                        )
                        if (onEnableFloatingMode != null) {
                            Spacer(modifier = Modifier.height(4.dp))
                            OutlinedButton(
                                onClick = onEnableFloatingMode,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, colorScheme.secondary.copy(alpha = 0.6f)),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .heightIn(min = 40.dp)
                                    .testTag("enable_floating_overlay_button"),
                            ) {
                                Text(
                                    text = "Enable Draggable Float Over Apps",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colorScheme.secondary,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}
