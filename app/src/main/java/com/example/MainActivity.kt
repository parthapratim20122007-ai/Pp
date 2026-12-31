package com.example

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.CompactMiniPlayerBar
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.ReaderScreen
import com.example.ui.screens.VoicesScreen
import com.example.ui.theme.SunoVoiceTheme
import com.example.viewmodel.AppTab
import com.example.viewmodel.SunoViewModel

class MainActivity : ComponentActivity() {
    private val viewModel: SunoViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure Firebase App Check with launch intent before UI, ViewModels, or AI calls.
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        handleIncomingTextIntent(intent)

        setContent {
            SunoVoiceTheme {
                SunoVoiceApp(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingTextIntent(intent)
    }

    private fun handleIncomingTextIntent(intent: Intent?) {
        if (intent == null) return
        val extractedText = when (intent.action) {
            Intent.ACTION_SEND -> {
                if (intent.type?.startsWith("text/") == true) {
                    intent.getStringExtra(Intent.EXTRA_TEXT)
                } else {
                    null
                }
            }
            Intent.ACTION_PROCESS_TEXT -> {
                intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            }
            else -> null
        }

        if (!extractedText.isNullOrBlank()) {
            viewModel.loadIncomingSharedText(
                text = extractedText,
                banner = getString(R.string.shared_text_loaded),
            )
            // Prevent re-loading on configuration changes
            intent.removeExtra(Intent.EXTRA_TEXT)
            intent.removeExtra(Intent.EXTRA_PROCESS_TEXT)
        }
    }
}

private data class NavDestination(
    val tab: AppTab,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SunoVoiceApp(viewModel: SunoViewModel) {
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val snackbarHostState = remember { SnackbarHostState() }

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val playerState by viewModel.playerState.collectAsStateWithLifecycle()
    val deviceTtsState by viewModel.deviceTtsState.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val savedClips by viewModel.savedClips.collectAsStateWithLifecycle()
    var showPasteTokenDialog by remember { mutableStateOf(false) }
    var tokenInput by remember { mutableStateOf("") }

    val emptyClipboardMessage = stringResource(R.string.clipboard_empty_message)
    val sampleText = stringResource(R.string.sample_hinglish_clip)

    val destinations = remember {
        listOf(
            NavDestination(
                tab = AppTab.READER,
                labelRes = R.string.nav_reader,
                selectedIcon = Icons.Rounded.RecordVoiceOver,
                unselectedIcon = Icons.Outlined.RecordVoiceOver,
                testTag = "nav_tab_reader",
            ),
            NavDestination(
                tab = AppTab.VOICES,
                labelRes = R.string.nav_voices,
                selectedIcon = Icons.Rounded.GraphicEq,
                unselectedIcon = Icons.Outlined.GraphicEq,
                testTag = "nav_tab_voices",
            ),
            NavDestination(
                tab = AppTab.LIBRARY,
                labelRes = R.string.nav_library,
                selectedIcon = Icons.Rounded.LibraryMusic,
                unselectedIcon = Icons.Outlined.LibraryMusic,
                testTag = "nav_tab_library",
            ),
        )
    }

    LaunchedEffect(uiState.bannerMessage) {
        val msg = uiState.bannerMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearBanner()
        }
    }

    if (uiState.activeTab != AppTab.READER) {
        BackHandler {
            viewModel.selectTab(AppTab.READER)
        }
    }

    val onShareAudio: () -> Unit = {
        val shareIntent = viewModel.createShareAudioIntent()
        if (shareIntent != null) {
            context.startActivity(Intent.createChooser(shareIntent, context.getString(R.string.action_share_audio)))
        }
    }

    val startBackgroundService: () -> Unit = {
        val textToRead = uiState.inputText.trim()
        if (textToRead.isNotEmpty()) {
            viewModel.stopPlaybackAndGeneration()
            val svcIntent = Intent(context, FloatingReaderService::class.java).apply {
                putExtra(EXTRA_READ_TEXT, textToRead)
                putExtra(EXTRA_SHOW_OVERLAY, false)
            }
            ContextCompat.startForegroundService(context, svcIntent)
            viewModel.showMessage("Background playback started! Upar notification se Pause/Play/Stop karein.")
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        // Start background playback regardless; user still sees audio even if notification denied
        startBackgroundService()
    }

    val onPlayInBackground: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startBackgroundService()
        }
    }

    val onPasteClipboard: () -> Unit = {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clipText = clipboard?.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(context)
            ?.toString()
            ?.trim()
        if (!clipText.isNullOrEmpty()) {
            viewModel.updateInputText(clipText)
        } else {
            viewModel.showMessage(emptyClipboardMessage)
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 700.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                                color = colorScheme.onBackground,
                            )
                        }
                    },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                        containerColor = colorScheme.background,
                    ),
                )
            },
            bottomBar = {
                if (!useRail) {
                    Column {
                        if (playerState.isPrepared && uiState.activeTab != AppTab.READER) {
                            CompactMiniPlayerBar(
                                playerState = playerState,
                                onTogglePlayPause = viewModel::togglePlayPause,
                                onOpenReader = { viewModel.selectTab(AppTab.READER) },
                                onStop = viewModel::stopPlaybackAndGeneration,
                            )
                        }
                        NavigationBar(
                            containerColor = colorScheme.surface,
                            tonalElevation = 4.dp,
                        ) {
                            destinations.forEach { dest ->
                                val selected = uiState.activeTab == dest.tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { viewModel.selectTab(dest.tab) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = stringResource(dest.labelRes),
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = stringResource(dest.labelRes),
                                            style = MaterialTheme.typography.labelLarge,
                                        )
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = colorScheme.primary,
                                        selectedTextColor = colorScheme.primary,
                                        indicatorColor = colorScheme.primary.copy(alpha = 0.16f),
                                        unselectedIconColor = colorScheme.onSurfaceVariant,
                                        unselectedTextColor = colorScheme.onSurfaceVariant,
                                    ),
                                    modifier = Modifier.testTag(dest.testTag),
                                )
                            }
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(if (useRail) innerPadding else PaddingValues(0.dp)),
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = colorScheme.surface,
                    ) {
                        Spacer(modifier = Modifier.height(12.dp))
                        destinations.forEach { dest ->
                            val selected = uiState.activeTab == dest.tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(dest.tab) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes),
                                    )
                                },
                                label = {
                                    Text(stringResource(dest.labelRes))
                                },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = colorScheme.primary,
                                    selectedTextColor = colorScheme.primary,
                                    indicatorColor = colorScheme.primary.copy(alpha = 0.16f),
                                ),
                                modifier = Modifier.testTag(dest.testTag),
                            )
                        }
                    }
                }

                val screenPadding = if (useRail) PaddingValues(0.dp) else innerPadding

                when (uiState.activeTab) {
                    AppTab.READER -> ReaderScreen(
                        inputText = uiState.inputText,
                        preferences = preferences,
                        synthesisState = uiState.synthesisState,
                        playerState = playerState,
                        deviceTtsState = deviceTtsState,
                        onInputChange = viewModel::updateInputText,
                        onPasteFromClipboard = onPasteClipboard,
                        onClearInput = viewModel::clearInput,
                        onLoadSample = { viewModel.updateInputText(sampleText) },
                        onReadAloud = viewModel::readCurrentText,
                        onStopAll = viewModel::stopPlaybackAndGeneration,
                        onOpenVoices = { viewModel.selectTab(AppTab.VOICES) },
                        onDismissError = viewModel::dismissError,
                        onTogglePlayPause = viewModel::togglePlayPause,
                        onSeekTo = viewModel::seekTo,
                        onSkipBy = viewModel::skipBy,
                        onSelectSpeed = viewModel::setPlaybackSpeed,
                        onSelectEngineMode = viewModel::selectEngineMode,
                        onSwitchToUnlimitedAndRead = viewModel::switchToUnlimitedAndRead,
                        onPlayInBackground = onPlayInBackground,
                        onShareAudio = onShareAudio,
                        onCopyDebugToken = if (BuildConfig.DEBUG) {
                            {
                                val token = getLocalDebugAppCheckToken(context)
                                if (!token.isNullOrBlank()) {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    clipboard?.setPrimaryClip(ClipData.newPlainText("App Check Debug Token", token))
                                    viewModel.showMessage("Debug token copied! Firebase Console → App Check mein add karein.")
                                } else {
                                    viewModel.showMessage("Debug token unavailable.")
                                }
                            }
                        } else null,
                        onPasteDebugToken = if (BuildConfig.DEBUG) {
                            {
                                tokenInput = ""
                                showPasteTokenDialog = true
                            }
                        } else null,
                        onEnableFloatingMode = {
                            if (!Settings.canDrawOverlays(context)) {
                                val overlayIntent = Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}"),
                                )
                                runCatching { context.startActivity(overlayIntent) }
                            } else {
                                viewModel.showMessage("Draggable floating mode already enabled! Kisi bhi app se text select karke SunoVoice tap karein.")
                            }
                        },
                        contentPadding = screenPadding,
                    )

                    AppTab.VOICES -> VoicesScreen(
                        preferences = preferences,
                        synthesisState = uiState.synthesisState,
                        previewingVoiceId = uiState.previewingVoiceId,
                        onSelectVoice = viewModel::selectVoice,
                        onSelectStyle = viewModel::selectStyle,
                        onSelectSpeed = viewModel::setPlaybackSpeed,
                        onPreviewVoice = viewModel::previewVoice,
                        contentPadding = screenPadding,
                    )

                    AppTab.LIBRARY -> LibraryScreen(
                        clips = savedClips,
                        playerState = playerState,
                        searchQuery = uiState.searchQuery,
                        showPinnedOnly = uiState.showPinnedOnly,
                        clipPendingDelete = uiState.clipPendingDelete,
                        onSearchChange = viewModel::updateSearchQuery,
                        onSetShowPinnedOnly = viewModel::setShowPinnedOnly,
                        onPlayClip = viewModel::playSavedClip,
                        onOpenInReader = viewModel::openClipInReader,
                        onTogglePin = viewModel::togglePin,
                        onRequestDelete = viewModel::requestDeleteClip,
                        onCancelDelete = viewModel::cancelDeleteClip,
                        onConfirmDelete = viewModel::confirmDeleteClip,
                        contentPadding = screenPadding,
                    )
                }
            }
        }
    }

    if (showPasteTokenDialog && BuildConfig.DEBUG) {
        AlertDialog(
            onDismissRequest = { showPasteTokenDialog = false },
            title = { Text("Paste Saved Debug Token") },
            text = {
                Column(
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Apna already-registered Firebase App Check debug token yahan paste karein. Save karne par app restart hoke turant connect ho jayega.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = tokenInput,
                        onValueChange = { tokenInput = it },
                        placeholder = { Text("xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx") },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val saved = saveCustomDebugAppCheckToken(context, tokenInput)
                        showPasteTokenDialog = false
                        if (saved) {
                            val restartIntent = Intent(context, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                            }
                            context.startActivity(restartIntent)
                            Runtime.getRuntime().exit(0)
                        } else {
                            viewModel.showMessage("Invalid token. Poora debug token paste karein.")
                        }
                    },
                ) {
                    Text("Save & Restart")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPasteTokenDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}
