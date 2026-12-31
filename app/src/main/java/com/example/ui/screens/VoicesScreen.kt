package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.UserPreferences
import com.example.model.DeliveryStyle
import com.example.model.PlaybackSpeeds
import com.example.model.VoiceProfile
import com.example.viewmodel.SynthesisState

@Composable
fun VoicesScreen(
    preferences: UserPreferences,
    synthesisState: SynthesisState,
    previewingVoiceId: String?,
    onSelectVoice: (VoiceProfile) -> Unit,
    onSelectStyle: (DeliveryStyle) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onPreviewVoice: (VoiceProfile) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val scrollState = rememberScrollState()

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
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Header
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.voices_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = colorScheme.onBackground,
                )
                Text(
                    text = stringResource(R.string.voices_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colorScheme.onSurfaceVariant,
                )
            }

            // Guarantee strip
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colorScheme.secondaryContainer.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, colorScheme.secondary.copy(alpha = 0.35f)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Verified,
                        contentDescription = null,
                        tint = colorScheme.secondary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.voices_male_guarantee),
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurface,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            // Voice Cards
            VoiceProfile.entries.forEach { voice ->
                val isSelected = preferences.selectedVoice == voice
                val isPreviewing = previewingVoiceId == voice.id
                val isLoadingPreview = isPreviewing && synthesisState is SynthesisState.Generating

                VoiceProfileCard(
                    voice = voice,
                    isSelected = isSelected,
                    isPreviewing = isPreviewing,
                    isLoadingPreview = isLoadingPreview,
                    onSelect = { onSelectVoice(voice) },
                    onPreview = { onPreviewVoice(voice) },
                )
            }

            // Delivery Tone Selector
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.voices_style_label),
                    style = MaterialTheme.typography.titleMedium,
                    color = colorScheme.onBackground,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DeliveryStyle.entries.forEach { style ->
                        val selected = preferences.deliveryStyle == style
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectStyle(style) },
                            label = {
                                Text(
                                    text = style.label,
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = colorScheme.primary.copy(alpha = 0.2f),
                                selectedLabelColor = colorScheme.primary,
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("style_chip_${style.id}"),
                        )
                    }
                }
            }

            // Default Speed Selector
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.voices_speed_label),
                    style = MaterialTheme.typography.titleMedium,
                    color = colorScheme.onBackground,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PlaybackSpeeds.options.forEach { speed ->
                        val selected = preferences.playbackSpeed == speed
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectSpeed(speed) },
                            label = {
                                Text(
                                    text = PlaybackSpeeds.format(speed),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = colorScheme.secondary.copy(alpha = 0.2f),
                                selectedLabelColor = colorScheme.secondary,
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("speed_chip_${PlaybackSpeeds.format(speed)}"),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun VoiceProfileCard(
    voice: VoiceProfile,
    isSelected: Boolean,
    isPreviewing: Boolean,
    isLoadingPreview: Boolean,
    onSelect: () -> Unit,
    onPreview: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val borderColor = if (isSelected) colorScheme.primary else colorScheme.outlineVariant
    val containerColor = if (isSelected) {
        colorScheme.primaryContainer.copy(alpha = 0.28f)
    } else {
        colorScheme.surfaceContainer
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .clickable { onSelect() }
            .testTag("voice_card_${voice.id}"),
        shape = RoundedCornerShape(22.dp),
        color = containerColor,
        border = BorderStroke(if (isSelected) 1.5.dp else 1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(
                            if (isSelected) colorScheme.primary.copy(alpha = 0.2f)
                            else colorScheme.surfaceContainerHighest
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = stringResource(R.string.cd_voice_icon),
                        tint = if (isSelected) colorScheme.primary else colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp),
                    )
                }

                Spacer(modifier = Modifier.width(14.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = voice.displayName,
                            style = MaterialTheme.typography.titleLarge,
                            color = colorScheme.onSurface,
                        )
                        Surface(
                            shape = CircleShape,
                            color = colorScheme.surfaceContainerHighest,
                        ) {
                            Text(
                                text = voice.tag.uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                color = colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                    Text(
                        text = voice.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isSelected) colorScheme.primary else colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Medium,
                    )
                }

                if (isSelected) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = stringResource(R.string.voice_active_badge),
                        tint = colorScheme.primary,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }

            Text(
                text = voice.description,
                style = MaterialTheme.typography.bodyMedium,
                color = colorScheme.onSurfaceVariant,
            )

            OutlinedButton(
                onClick = onPreview,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(
                    1.dp,
                    if (isPreviewing) colorScheme.primary else colorScheme.outline
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("preview_voice_${voice.id}"),
            ) {
                if (isLoadingPreview) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = colorScheme.primary,
                    )
                } else {
                    Icon(
                        imageVector = if (isPreviewing) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isPreviewing) {
                        stringResource(R.string.action_stop_preview)
                    } else {
                        stringResource(R.string.action_preview_voice)
                    },
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}
