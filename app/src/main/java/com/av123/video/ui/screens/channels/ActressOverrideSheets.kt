package com.av123.video.ui.screens.channels

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.data.crosssite.CrossSiteActressMatch
import com.av123.video.data.model.Video
import com.av123.video.data.repository.isValidCustomAvatarUrl
import com.av123.video.data.source.formatActressBilingualName
import com.av123.video.data.source.hasJapaneseScript
import com.av123.video.data.tpdb.TpdbPerformerCandidate
import com.av123.video.ui.components.ActressAvatar
import com.av123.video.ui.components.AppAlertDialog
import com.av123.video.ui.components.AppModalBottomSheet
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes

@Composable
internal fun CustomAvatarDialog(
    initialUrl: String,
    hasCustomAvatar: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    onCropFromUrl: (String) -> Unit,
    onRestoreDefault: () -> Unit
) {
    var draft by remember(initialUrl) { mutableStateOf(initialUrl) }
    val trimmed = draft.trim()
    val isValid = isValidCustomAvatarUrl(trimmed)
    val showFormatError = trimmed.isNotBlank() && !isValid

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.actress_custom_avatar_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ActressAvatar(
                    url = if (isValid) trimmed else "",
                    modifier = Modifier.size(76.dp),
                    iconSize = 32.dp
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.actress_custom_avatar_label)) },
                    isError = showFormatError,
                    supportingText = if (showFormatError) {
                        { Text(stringResource(R.string.actress_custom_avatar_invalid)) }
                    } else {
                        null
                    },
                    trailingIcon = if (draft.isNotBlank()) {
                        {
                            IconButton(onClick = { draft = "" }) {
                                Icon(AppIcons.Close, contentDescription = null)
                            }
                        }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                FilledTonalButton(
                    onClick = { onCropFromUrl(trimmed) },
                    enabled = isValid,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.actress_custom_avatar_crop_action))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(trimmed) },
                enabled = isValid
            ) {
                Text(stringResource(R.string.actress_custom_avatar_save_direct))
            }
        },
        dismissButton = {
            Row {
                if (hasCustomAvatar) {
                    TextButton(onClick = onRestoreDefault) {
                        Text(stringResource(R.string.actress_menu_restore_avatar))
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        }
    )
}

@Composable
internal fun ManualJapaneseNameDialog(
    initialJapaneseName: String,
    hasCustomJapaneseName: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    onClearCustom: () -> Unit
) {
    var draft by remember(initialJapaneseName) { mutableStateOf(initialJapaneseName) }
    val trimmed = draft.trim()
    val isValid = trimmed.isNotBlank() && hasJapaneseScript(trimmed)
    val showFormatError = trimmed.isNotBlank() && !isValid

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.actress_manual_ja_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.actress_manual_ja_dialog_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.actress_manual_ja_label)) },
                    placeholder = { Text(stringResource(R.string.actress_manual_ja_placeholder)) },
                    isError = showFormatError,
                    supportingText = if (showFormatError) {
                        { Text(stringResource(R.string.actress_manual_ja_invalid)) }
                    } else {
                        null
                    },
                    trailingIcon = if (draft.isNotBlank()) {
                        {
                            IconButton(onClick = { draft = "" }) {
                                Icon(AppIcons.Close, contentDescription = null)
                            }
                        }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(trimmed) },
                enabled = isValid
            ) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            Row {
                if (hasCustomJapaneseName) {
                    TextButton(onClick = onClearCustom) {
                        Text(stringResource(R.string.common_clear))
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        }
    )
}

internal data class TpdbMatchSheetState(
    val isLoading: Boolean = false,
    val query: String = "",
    val candidates: List<TpdbPerformerCandidate> = emptyList(),
    val selectedCandidateId: String? = null,
    val forceUseTpdbAvatar: Boolean = false,
    val errorMessage: String? = null,
    val hasSearched: Boolean = false
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun TpdbMatchSheet(
    state: TpdbMatchSheetState,
    hasToken: Boolean,
    codeChips: List<String>,
    onSaveTokenAndSearch: (String) -> Unit,
    onQueryChange: (String) -> Unit,
    onSearch: (String) -> Unit,
    onLookupByCode: (String) -> Unit,
    onSelectCandidate: (TpdbPerformerCandidate) -> Unit,
    onForceAvatarChange: (Boolean) -> Unit,
    onConfirmApply: (TpdbPerformerCandidate, Boolean) -> Unit,
    onCropFromImages: ((TpdbPerformerCandidate) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var quickToken by remember { mutableStateOf("") }
    val selectedCandidate = remember(state.candidates, state.selectedCandidateId) {
        state.candidates.firstOrNull { it.id == state.selectedCandidateId }
            ?: state.candidates.firstOrNull()
    }

    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.actress_tpdb_sheet_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            if (!hasToken) {
                Surface(
                    shape = AppShapes.Large,
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.actress_tpdb_token_missing_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = stringResource(R.string.actress_tpdb_token_missing_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = quickToken,
                            onValueChange = { quickToken = it },
                            singleLine = true,
                            placeholder = { Text(stringResource(R.string.profile_tpdb_token_placeholder)) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            FilledTonalButton(
                                onClick = { onSaveTokenAndSearch(quickToken.trim()) },
                                enabled = quickToken.trim().isNotBlank()
                            ) {
                                Text(stringResource(R.string.actress_tpdb_save_and_search))
                            }
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = state.query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.actress_tpdb_search_hint)) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { onSearch(state.query) }),
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalButton(
                        onClick = { onSearch(state.query) },
                        enabled = !state.isLoading && state.query.isNotBlank()
                    ) {
                        Icon(AppIcons.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                }

                if (codeChips.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.actress_tpdb_code_lookup_title),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            codeChips.forEach { code ->
                                FilterChip(
                                    selected = false,
                                    enabled = !state.isLoading,
                                    onClick = { onLookupByCode(code) },
                                    label = { Text(code) }
                                )
                            }
                        }
                    }
                }

                if (state.isLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                state.errorMessage?.let { err ->
                    Surface(
                        shape = AppShapes.Medium,
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                if (!state.isLoading && state.errorMessage == null && state.hasSearched && state.candidates.isEmpty()) {
                    Text(
                        text = stringResource(R.string.actress_tpdb_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }

                if (state.candidates.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        contentPadding = PaddingValues(vertical = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(state.candidates, key = { it.id }) { candidate ->
                            val isSelected = selectedCandidate?.id == candidate.id
                            TpdbCandidateRow(
                                candidate = candidate,
                                selected = isSelected,
                                onClick = { onSelectCandidate(candidate) }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onForceAvatarChange(!state.forceUseTpdbAvatar) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = state.forceUseTpdbAvatar,
                            onCheckedChange = onForceAvatarChange
                        )
                        Spacer(Modifier.width(6.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.actress_tpdb_force_avatar),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = stringResource(R.string.actress_tpdb_force_avatar_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (onCropFromImages != null && selectedCandidate != null) {
                            OutlinedButton(
                                onClick = { onCropFromImages(selectedCandidate) },
                                enabled = !state.isLoading && (
                                    selectedCandidate.imageUrls.isNotEmpty() ||
                                        selectedCandidate.avatarUrl.isNotBlank() ||
                                        selectedCandidate.id.isNotBlank()
                                    ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.actress_tpdb_crop_from_images))
                            }
                        }
                        Button(
                            onClick = {
                                selectedCandidate?.let { onConfirmApply(it, state.forceUseTpdbAvatar) }
                            },
                            enabled = selectedCandidate != null && !state.isLoading,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.actress_tpdb_apply_confirm))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TpdbCandidateRow(
    candidate: TpdbPerformerCandidate,
    selected: Boolean,
    onClick: () -> Unit
) {
    val border = if (selected) {
        BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    }
    Surface(
        shape = AppShapes.Large,
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = border,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ActressAvatar(
                url = candidate.avatarUrl,
                modifier = Modifier.size(56.dp),
                iconSize = 24.dp
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = formatActressBilingualName(candidate.name, candidate.japaneseName),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (candidate.aliases.isNotEmpty()) {
                    Text(
                        text = candidate.aliases.take(4).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (candidate.summaryLine.isNotBlank()) {
                    Text(
                        text = candidate.summaryLine,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            RadioButton(selected = selected, onClick = onClick)
        }
    }
}

internal data class ManualBindSheetState(
    val isLoading: Boolean = false,
    val query: String = "",
    val selectedCode: String? = null,
    val candidates: List<CrossSiteActressMatch> = emptyList(),
    val errorMessage: String? = null,
    val hasSearched: Boolean = false
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ManualCrossSiteBindSheet(
    targetPeerLabel: String,
    state: ManualBindSheetState,
    codeVideos: List<Pair<String, Video>>,
    onQueryChange: (String) -> Unit,
    onSearch: (String) -> Unit,
    onLookupByVideo: (String, Video) -> Unit,
    onSelectCandidate: (CrossSiteActressMatch) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.actress_bind_sheet_title, targetPeerLabel),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            if (codeVideos.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.actress_bind_code_lookup_title),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        codeVideos.forEach { (displayCode, video) ->
                            FilterChip(
                                selected = state.selectedCode == displayCode,
                                enabled = !state.isLoading,
                                onClick = { onLookupByVideo(displayCode, video) },
                                label = { Text(displayCode) }
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = state.query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.actress_bind_search_hint)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearch(state.query) }),
                    modifier = Modifier.weight(1f)
                )
                FilledTonalButton(
                    onClick = { onSearch(state.query) },
                    enabled = !state.isLoading && state.query.isNotBlank()
                ) {
                    Icon(AppIcons.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            }

            if (state.isLoading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            state.errorMessage?.let { err ->
                Surface(
                    shape = AppShapes.Medium,
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            if (!state.isLoading && state.errorMessage == null && state.hasSearched && state.candidates.isEmpty()) {
                Text(
                    text = stringResource(R.string.actress_bind_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }

            if (state.candidates.isNotEmpty()) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp),
                    contentPadding = PaddingValues(vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(state.candidates, key = { "${it.siteId}|${it.path}" }) { candidate ->
                        Surface(
                            shape = AppShapes.Large,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !state.isLoading) {
                                    onSelectCandidate(candidate)
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ActressAvatar(
                                    url = candidate.avatarUrl,
                                    modifier = Modifier.size(52.dp),
                                    iconSize = 22.dp
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = formatActressBilingualName(candidate.name, candidate.japaneseName),
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = candidate.path,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Icon(
                                    imageVector = AppIcons.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
