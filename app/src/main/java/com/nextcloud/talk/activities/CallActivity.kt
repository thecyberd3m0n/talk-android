/*
 * Nextcloud Talk - Android Client
 *
 * SPDX-FileCopyrightText: 2025 Julius Linus <juliuslinus1@gmail.com>
 * SPDX-FileCopyrightText: 2023 Marcel Hibbe <dev@mhibbe.de>
 * SPDX-FileCopyrightText: 2022 Tim Krüger <t@timkrueger.me>
 * SPDX-FileCopyrightText: 2017-2018 Mario Danic <mario@lovelyhq.com>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.nextcloud.talk.activities

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.PendingIntent
import android.app.RemoteAction
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.format.DateUtils
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.View.OnTouchListener
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AlertDialog
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import autodagger.AutoInjector
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.nextcloud.talk.R
import com.nextcloud.talk.application.NextcloudTalkApplication
import com.nextcloud.talk.application.NextcloudTalkApplication.Companion.sharedApplication
import com.nextcloud.talk.call.ReactionAnimator
import com.nextcloud.talk.call.components.CALL_VIEW_MODE_BUTTON_SIZE
import com.nextcloud.talk.call.components.CallViewMode
import com.nextcloud.talk.call.components.CallViewModeButton
import com.nextcloud.talk.call.components.ParticipantGrid
import com.nextcloud.talk.call.components.ParticipantSpeakerView
import com.nextcloud.talk.call.components.SelfVideoView
import com.nextcloud.talk.call.components.screenshare.ScreenShareComponent
import com.nextcloud.talk.callnotification.CallNotificationActivity
import com.nextcloud.talk.chat.ChatActivity
import com.nextcloud.talk.conversationlist.ConversationsListActivity
import com.nextcloud.talk.data.user.model.User
import com.nextcloud.talk.databinding.CallActivityBinding
import com.nextcloud.talk.events.ConfigurationChangeEvent
import com.nextcloud.talk.raisehand.viewmodel.RaiseHandViewModel
import com.nextcloud.talk.raisehand.viewmodel.RaiseHandViewModel.LoweredHandState
import com.nextcloud.talk.raisehand.viewmodel.RaiseHandViewModel.RaisedHandState
import com.nextcloud.talk.services.CallForegroundService
import com.nextcloud.talk.ui.LocalImageAuthHeader
import com.nextcloud.talk.ui.dialog.AudioOutputDialog
import com.nextcloud.talk.ui.dialog.MoreCallActionsDialog
import com.nextcloud.talk.utils.AppTasks
import com.nextcloud.talk.utils.CapabilitiesUtil.hasSpreedFeatureCapability
import com.nextcloud.talk.utils.ReceiverFlag
import com.nextcloud.talk.utils.SpreedFeatures
import com.nextcloud.talk.utils.VibrationUtils.vibrateShort
import com.nextcloud.talk.utils.animations.PulseAnimation
import com.nextcloud.talk.utils.bundle.BundleKeys.KEY_CALL_VOICE_ONLY
import com.nextcloud.talk.utils.bundle.BundleKeys.KEY_INTERNAL_USER_ID
import com.nextcloud.talk.utils.bundle.BundleKeys.KEY_ROOM_TOKEN
import com.nextcloud.talk.utils.bundle.BundleKeys.KEY_START_CALL_AFTER_ROOM_SWITCH
import com.nextcloud.talk.utils.bundle.BundleKeys.KEY_SWITCH_TO_ROOM
import com.nextcloud.talk.utils.finishAndRemoveTaskIfPresent
import com.nextcloud.talk.utils.isShareTask
import com.nextcloud.talk.utils.moveToFrontIfPresent
import com.nextcloud.talk.utils.permissions.LocalNetworkPermission
import com.nextcloud.talk.utils.permissions.PlatformPermissionUtil
import com.nextcloud.talk.utils.registerPermissionHandlerBroadcastReceiver
import com.nextcloud.talk.utils.singletons.ApplicationWideCurrentRoomHolder
import com.nextcloud.talk.utils.startActivityIfPresent
import com.nextcloud.talk.utils.taskIdCompat
import com.nextcloud.talk.utils.taskInfoOrNull
import com.nextcloud.talk.viewmodels.CallRecordingViewModel
import com.nextcloud.talk.viewmodels.CallRecordingViewModel.RecordingConfirmStopState
import com.nextcloud.talk.viewmodels.CallRecordingViewModel.RecordingErrorState
import com.nextcloud.talk.viewmodels.CallRecordingViewModel.RecordingStartedState
import com.nextcloud.talk.viewmodels.CallRecordingViewModel.RecordingStartingState
import com.nextcloud.talk.webrtc.WebRtcAudioManager.AudioDevice
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Cache
import org.greenrobot.eventbus.Subscribe
import org.greenrobot.eventbus.ThreadMode
import org.webrtc.RendererCommon
import java.io.IOException
import java.util.Objects
import javax.inject.Inject

@AutoInjector(NextcloudTalkApplication::class)
@Suppress("TooManyFunctions", "ReturnCount", "LargeClass")
class CallActivity : CallBaseActivity() {
    @JvmField
    @Inject
    var cache: Cache? = null

    @JvmField
    @Inject
    var permissionUtil: PlatformPermissionUtil? = null

    @Inject
    lateinit var viewModelFactory: ViewModelProvider.Factory
    var callViewModel: CallViewModel = CallViewModel()
        internal set

    var callRecordingViewModel: CallRecordingViewModel? = null
    var raiseHandViewModel: RaiseHandViewModel? = null
    private var mReceiver: BroadcastReceiver? = null
    lateinit var conversationUser: User
    private val callTimeHandler = Handler(Looper.getMainLooper())

    @Volatile
    internal var callForegroundService: CallForegroundService? = null
    private var isBoundToService = false
    private var hasAttachedSession = false
    private var pendingNewIntent: Intent? = null
    private var pendingRestartIntent: Intent? = null
    private var recordingConsentDialog: AlertDialog? = null

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val boundService = (service as? CallForegroundService.LocalBinder)?.getService() ?: return
            if (isFinishing || isDestroyed) {
                boundService.endUnattachedCall(intent.getStringExtra(KEY_ROOM_TOKEN))
                unbindFromCallForegroundService()
                return
            }
            callForegroundService = boundService
            attachToService(boundService)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            callForegroundService = null
            isBoundToService = false
        }
    }

    private var pulseAnimation: PulseAnimation? = null

    private val localNetworkPermission = LocalNetworkPermission(this, { viewThemeUtils }) {
        callForegroundService?.onLocalNetworkPermissionChecked()
    }

    private var binding: CallActivityBinding? = null
    private var audioOutputDialog: AudioOutputDialog? = null
    private var moreCallActionsDialog: MoreCallActionsDialog? = null
    private var elapsedSeconds: Long = 0

    private val screenSharingPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result: ActivityResult ->
        callForegroundService?.onScreenSharingPermissionResult(result.resultCode == RESULT_OK, result.data)
    }

    private var requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissionMap: Map<String, Boolean> ->
        Log.d(TAG, "Permission request completed with results: $permissionMap")

        val rationaleList: MutableList<String> = ArrayList()
        val audioPermission = permissionMap[Manifest.permission.RECORD_AUDIO]
        if (audioPermission != null) {
            if (java.lang.Boolean.TRUE == audioPermission) {
                Log.d(TAG, "Microphone permission was granted")
            } else {
                Log.d(TAG, "Microphone permission is not yet granted. Request will be made for permission.")
                rationaleList.add(resources.getString(R.string.nc_microphone_permission_hint))
            }
        }
        val cameraPermission = permissionMap[Manifest.permission.CAMERA]
        if (cameraPermission != null) {
            if (java.lang.Boolean.TRUE == cameraPermission) {
                Log.d(TAG, "Camera permission was granted")
            } else {
                Log.d(TAG, "Camera permission is not yet granted. Request will be made for permission.")
                rationaleList.add(resources.getString(R.string.nc_camera_permission_hint))
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val bluetoothPermission = permissionMap[Manifest.permission.BLUETOOTH_CONNECT]
            if (bluetoothPermission != null && java.lang.Boolean.TRUE != bluetoothPermission) {
                Log.d(TAG, "Bluetooth permission is not yet granted. Request will be made for permission.")
                // Only ask for bluetooth when already asking to grant microphone or camera access. Asking
                // for bluetooth solely is not important enough here and would most likely annoy the user.
                if (rationaleList.isNotEmpty()) {
                    rationaleList.add(resources.getString(R.string.nc_bluetooth_permission_hint))
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val notificationPermission = permissionMap[Manifest.permission.POST_NOTIFICATIONS]
            if (notificationPermission != null) {
                if (java.lang.Boolean.TRUE == notificationPermission) {
                    Log.d(TAG, "Notification permission was granted")
                } else {
                    Log.d(TAG, "Notification permission is not yet granted. Request will be made for permission.")
                    rationaleList.add(resources.getString(R.string.nc_notification_permission_hint))
                }
            }
        }
        if (rationaleList.isNotEmpty()) {
            showRationaleDialogForSettings(rationaleList)
        }

        if (!callViewModel.isConnectionEstablished) {
            initViews()
            callForegroundService?.startCallPrimitives()
        }
    }
    private var reactionAnimator: ReactionAnimator? = null

    @SuppressLint("ClickableViewAccessibility", "Detekt.LongMethod")
    override fun onCreate(savedInstanceState: Bundle?) {
        Log.d(TAG, "onCreate")
        super.onCreate(savedInstanceState)
        sharedApplication!!.componentApplication.inject(this)
        conversationUser = setUpBoundUserOrFinish() ?: return
        val extras = intent.extras
        if (extras == null) {
            Log.d(TAG, "extras is null")
            finish()
            return
        }

        if (collectInitialPermissions(extras.getBoolean(KEY_CALL_VOICE_ONLY, false)).first.isEmpty()) {
            ContextCompat.startForegroundService(
                applicationContext,
                Intent(applicationContext, CallForegroundService::class.java).apply {
                    action = CallForegroundService.ACTION_START_CALL
                    putExtra(CallForegroundService.EXTRA_CALL_INTENT_EXTRAS, Bundle(extras))
                    putExtra(KEY_INTERNAL_USER_ID, conversationUser.id ?: -1L)
                }
            )
        }

        binding = CallActivityBinding.inflate(layoutInflater)
        setContentView(binding!!.root)

        applyDarkSystemBarStyle()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            ViewCompat.setOnApplyWindowInsetsListener(binding!!.callLayout) { view, insets ->
                val systemBarInsets = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or
                        WindowInsetsCompat.Type.displayCutout()
                )
                view.setPadding(
                    systemBarInsets.left,
                    systemBarInsets.top,
                    systemBarInsets.right,
                    systemBarInsets.bottom
                )
                WindowInsetsCompat.CONSUMED
            }
        }

        hideNavigationIfNoPipAvailable()

        binding!!.microphoneButton.setOnTouchListener(MicrophoneButtonTouchListener())
        pulseAnimation = PulseAnimation.create().with(binding!!.microphoneButton)
            .setDuration(PULSE_ANIMATION_DURATION)
            .setRepeatCount(PulseAnimation.INFINITE)
            .setRepeatMode(PulseAnimation.REVERSE)
        reactionAnimator = ReactionAnimator(context, binding!!.reactionAnimationWrapper, viewThemeUtils)

        isBoundToService = applicationContext.bindService(
            Intent(applicationContext, CallForegroundService::class.java),
            serviceConnection,
            Context.BIND_AUTO_CREATE
        )
    }

    @Suppress("LongMethod", "CyclomaticComplexMethod")
    private fun attachToService(service: CallForegroundService) {
        val extras = intent.extras
        if (extras == null) {
            service.endUnattachedCall(intent.getStringExtra(KEY_ROOM_TOKEN))
            unbindFromCallForegroundService()
            finish()
            return
        }

        callViewModel = service.callViewModel
        val hasLiveSession = callViewModel.isSessionAttached && !callViewModel.isLeaving
        val isReattachingSameSession = hasLiveSession && service.isSessionFor(intent, conversationUser.id ?: -1L)

        if (hasLiveSession && !isReattachingSameSession) {
            hasAttachedSession = true
            lifecycleScope.launch(start = CoroutineStart.UNDISPATCHED) {
                callViewModel.uiEffects.collect { handleUiEffect(it) }
            }
            service.onNewIntent(intent)
            return
        }

        if (!isReattachingSameSession) {
            service.attachSession(extras, conversationUser)
        }
        hasAttachedSession = true
        service.isActivityAttached = true

        if (!callViewModel.hasViewMode) {
            lifecycleScope.launch {
                val viewMode = withContext(Dispatchers.IO) {
                    CallViewMode.fromPreferenceValue(appPreferences.callViewMode)
                }
                callViewModel.restoreViewMode(viewMode)
            }
        }

        val colorScheme = viewThemeUtils.getColorScheme(this)
        binding!!.callViewModeButton.setContent {
            MaterialTheme(colorScheme = colorScheme) {
                val participantUiStates by callViewModel.participants.collectAsState()
                val viewMode by callViewModel.viewMode.collectAsState()

                // A single participant is shown fullscreen in all view modes
                if (participantUiStates.size > 1) {
                    CallViewModeButton(viewMode = viewMode) { selectedViewMode ->
                        callViewModel.setViewMode(selectedViewMode)
                        lifecycleScope.launch(Dispatchers.IO) {
                            appPreferences.callViewMode = selectedViewMode.preferenceValue
                        }
                    }
                } else {
                    // Keeps the height of the header, so the participants do not move when the button is shown
                    Spacer(modifier = Modifier.height(CALL_VIEW_MODE_BUTTON_SIZE))
                }
            }
        }

        initRaiseHandViewModel()
        initCallRecordingViewModel(callViewModel.recordingState.value)

        lifecycleScope.launch(start = CoroutineStart.UNDISPATCHED) {
            launch(start = CoroutineStart.UNDISPATCHED) { callViewModel.uiEffects.collect { handleUiEffect(it) } }
            launch {
                callViewModel.recordingState.collect { state ->
                    if (!callViewModel.isSessionAttached || isDestroyed) return@collect
                    callRecordingViewModel?.setRecordingState(state)
                }
            }
            launch {
                callViewModel.callStartTime.collect { startTime ->
                    if (!callViewModel.isSessionAttached || isDestroyed) return@collect
                    startCallTimeCounter(startTime)
                }
            }
            launch {
                callViewModel.conversationName.collect { name ->
                    if (!callViewModel.isSessionAttached || isDestroyed) return@collect
                    binding?.callConversationNameTextView?.text = name
                    binding?.pipCallConversationNameTextView?.text = name
                }
            }
            launch {
                callViewModel.audio.map { it.deviceForUi }.distinctUntilChanged().collect { device ->
                    if (!callViewModel.isSessionAttached || isDestroyed) return@collect
                    if (device != AudioDevice.NONE) {
                        updateAudioOutputButton(device)
                    }
                }
            }
            launch {
                callViewModel.audio.collect {
                    if (!callViewModel.isSessionAttached || isDestroyed) return@collect
                    audioOutputDialog?.takeIf { it.isShowing }?.updateOutputDeviceList()
                }
            }
            launch {
                combine(callViewModel.microphoneOn, callViewModel.isPushToTalkActive) { mic, ptt -> mic || ptt }
                    .distinctUntilChanged()
                    .collect { micActive ->
                        if (!callViewModel.isSessionAttached || isDestroyed) return@collect
                        binding?.microphoneButton?.setImageResource(
                            if (micActive) R.drawable.ic_mic_white_24px else R.drawable.ic_mic_off_white_24px
                        )
                        binding?.microphoneButton?.alpha = if (micActive) OPACITY_ENABLED else OPACITY_DISABLED
                    }
            }
            launch {
                callViewModel.microphoneOn.collect { micOn ->
                    if (!callViewModel.isSessionAttached || isDestroyed) return@collect
                    if (micOn) {
                        updatePictureInPictureActions(
                            R.drawable.ic_mic_white_24px,
                            resources.getString(R.string.nc_pip_microphone_mute),
                            MICROPHONE_PIP_REQUEST_MUTE
                        )
                    } else {
                        updatePictureInPictureActions(
                            R.drawable.ic_mic_off_white_24px,
                            resources.getString(R.string.nc_pip_microphone_unmute),
                            MICROPHONE_PIP_REQUEST_UNMUTE
                        )
                    }
                }
            }
            launch {
                callViewModel.isPushToTalkActive.collect { active ->
                    if (!callViewModel.isSessionAttached || isDestroyed) return@collect
                    if (active) pulseAnimation?.start() else pulseAnimation?.stop()
                }
            }
            launch {
                callViewModel.hasCamera.collect { hasCam ->
                    if (!callViewModel.isSessionAttached || isDestroyed) return@collect
                    binding?.cameraButton?.visibility =
                        if (callViewModel.isVoiceOnlyCall || !hasCam) View.GONE else View.VISIBLE
                }
            }
            launch {
                combine(callViewModel.videoOn, callViewModel.isLocalVideoEnabled) { video, localEnabled ->
                    video to localEnabled
                }.collect { (videoOn, isLocalVideoEnabled) ->
                    if (!callViewModel.isSessionAttached || isDestroyed) return@collect
                    binding?.cameraButton?.setImageResource(
                        if (videoOn) R.drawable.ic_videocam_white_24px else R.drawable.ic_videocam_off_white_24px
                    )
                    binding?.cameraButton?.alpha = if (isLocalVideoEnabled) OPACITY_ENABLED else OPACITY_DISABLED
                }
            }
            launch {
                combine(callViewModel.isLocalVideoEnabled, callViewModel.isWebRtcReady) { enabled, ready ->
                    enabled to (isInPipMode && ready)
                }.distinctUntilChanged().collect { (isLocalVideoEnabled, _) ->
                    val currentBinding = binding ?: return@collect
                    if (!callViewModel.isSessionAttached || isDestroyed) return@collect
                    if (callViewModel.isVoiceOnlyCall) {
                        currentBinding.selfVideoViewWrapper.visibility = View.GONE
                    } else if (isLocalVideoEnabled) {
                        if (isInPipMode) {
                            pipUiInitialized = false
                            updateUiForPipMode()
                        } else if (callViewModel.activeScreenShareSession.value == null) {
                            currentBinding.selfVideoViewWrapper.visibility = View.VISIBLE
                            currentBinding.pipSelfVideoRenderer.visibility = View.VISIBLE
                        }
                    } else {
                        currentBinding.selfVideoViewWrapper.visibility = View.INVISIBLE
                        currentBinding.pipSelfVideoRenderer.visibility = View.INVISIBLE
                        callForegroundService?.localVideoTrack?.removeSink(currentBinding.pipSelfVideoRenderer)
                        currentBinding.pipSelfVideoRenderer.clearImage()
                        currentBinding.pipSelfVideoRenderer.release()
                    }
                }
            }
            launch {
                combine(callViewModel.isLocalScreenSharing, callViewModel.isScreenSharingPending) { sharing, pending ->
                    sharing to pending
                }.collect { (isSharing, _) ->
                    if (!callViewModel.isSessionAttached || isDestroyed) return@collect
                    binding?.callScreenSharingIndicator?.visibility = if (isSharing) View.VISIBLE else View.GONE
                    updatePipAutoEnter()
                }
            }
            launch {
                combine(callViewModel.isScreenSharingAllowed, callViewModel.currentConversation) { _, _ ->
                    callViewModel.showMoreCallActions
                }.distinctUntilChanged().collect { show ->
                    if (!callViewModel.isSessionAttached || isDestroyed) return@collect
                    binding?.moreCallActions?.visibility = if (show) View.VISIBLE else View.GONE
                }
            }
            launch {
                callViewModel.status.collect { status ->
                    if (status == null || isDestroyed) return@collect
                    if (!isInPipMode || status == CallStatus.LEAVING) {
                        renderOverlay(callViewModel.overlay)
                    }
                }
            }
            launch {
                callViewModel.showRecordingConsentDialog.collect { show ->
                    if (!callViewModel.isSessionAttached || isDestroyed) return@collect
                    if (!show) {
                        recordingConsentDialog?.dismiss()
                        recordingConsentDialog = null
                    } else if (recordingConsentDialog?.isShowing != true && !isFinishing) {
                        val dialogBuilder = MaterialAlertDialogBuilder(this@CallActivity)
                            .setTitle(R.string.recording_consent_title)
                            .setMessage(R.string.recording_consent_description)
                            .setCancelable(false)
                            .setPositiveButton(R.string.nc_yes) { _, _ ->
                                callForegroundService?.onRecordingConsentDecision(true)
                            }
                            .setNegativeButton(R.string.nc_no) { _, _ ->
                                callForegroundService?.onRecordingConsentDecision(false)
                            }
                        viewThemeUtils.dialog.colorMaterialAlertDialogBackground(this@CallActivity, dialogBuilder)
                        val dialog = dialogBuilder.show()
                        viewThemeUtils.platform.colorTextButtons(
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE),
                            dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
                        )
                        recordingConsentDialog = dialog
                    }
                }
            }
        }

        binding!!.screenShareFullscreenView.setContent {
            MaterialTheme {
                val isWebRtcReady by callViewModel.isWebRtcReady.collectAsState()
                val screenShareParticipantUiState by callViewModel.activeScreenShareSession.collectAsState()
                val eglBase = if (isWebRtcReady) service.rootEglBase else null
                if (screenShareParticipantUiState != null && eglBase != null) {
                    binding!!.selfVideoViewWrapper.visibility = View.GONE
                    ScreenShareComponent(
                        participantUiState = screenShareParticipantUiState!!,
                        eglBase = eglBase,
                        onCloseIconClick = {
                            callViewModel.setActiveScreenShareSession(null)
                            initViews()
                        }
                    )
                }
            }
        }

        binding!!.composeParticipantGrid.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalImageAuthHeader provides conversationUser.getCredentials()) {
                    val isWebRtcReady by callViewModel.isWebRtcReady.collectAsState()
                    val screenShareParticipantUiState by callViewModel.activeScreenShareSession.collectAsState()
                    val participantUiStates by callViewModel.participants.collectAsState(initial = emptyList())
                    val speakers by callViewModel.speakers.collectAsState()
                    val viewMode by callViewModel.viewMode.collectAsState()
                    val speakerViewOrder by callViewModel.speakerViewOrder.collectAsState()
                    val eglBase = if (isWebRtcReady) service.rootEglBase else null

                    if (screenShareParticipantUiState == null && eglBase != null) {
                        if (viewMode.isSpeakerView) {
                            ParticipantSpeakerView(
                                eglBase = eglBase,
                                participantUiStates = participantUiStates,
                                speakerViewOrder = speakerViewOrder,
                                isParticipantBarVisible = viewMode == CallViewMode.SPEAKER_WITH_PARTICIPANT_BAR,
                                isVoiceOnlyCall = callViewModel.isVoiceOnlyCall,
                                onVisibleSessionKeysChanged = callViewModel::setVisibleSessionKeys,
                                onScreenShareIconClick = { callViewModel.setActiveScreenShareSession(it) }
                            )
                        } else {
                            ParticipantGrid(
                                participantUiStates = participantUiStates,
                                eglBase = eglBase,
                                isVoiceOnlyCall = callViewModel.isVoiceOnlyCall,
                                speakers = speakers,
                                onVisibleSessionKeysChanged = callViewModel::setVisibleSessionKeys,
                                onClick = {},
                                onScreenShareIconClick = { callViewModel.setActiveScreenShareSession(it) }
                            )
                        }
                    }
                }
            }
        }

        if (!callViewModel.isVoiceOnlyCall) {
            binding!!.selfVideoComposeView.setContent {
                val isWebRtcReady by callViewModel.isWebRtcReady.collectAsState()
                val isFrontCamera by callViewModel.isFrontCamera.collectAsState()
                val isLocalVideoEnabled by callViewModel.isLocalVideoEnabled.collectAsState()
                val canSwitchCamera by callViewModel.canSwitchCamera.collectAsState()
                val eglBase = if (isWebRtcReady) service.rootEglBase else null
                if (eglBase != null) {
                    SelfVideoView(
                        eglBase = eglBase.eglBaseContext,
                        videoTrack = service.localVideoTrack,
                        isFrontCamera = isFrontCamera,
                        isVideoEnabled = isLocalVideoEnabled,
                        onSwitchCamera = if (canSwitchCamera) {
                            { onSwitched -> service.switchCamera(onSwitched) }
                        } else {
                            null
                        }
                    )
                }
            }
        }

        observeParticipantCountForPip()
        binding!!.callScreenSharingIndicator.setOnClickListener { showStopScreenSharingDialog() }
        initClickListeners()
        if (isReattachingSameSession && service.webRtcEngineStarted) {
            initViews()
        } else {
            checkInitialDevicePermissions()
        }

        pendingNewIntent?.let { queuedIntent ->
            pendingNewIntent = null
            onNewIntent(queuedIntent)
        }
    }

    private fun renderOverlay(overlay: CallOverlayUiState) {
        val currentBinding = binding ?: return
        overlay.statusTextRes?.let { currentBinding.callStates.callStateTextView.setText(it) }
        currentBinding.callStates.callStateRelativeLayout.visibility =
            if (overlay.showOverlay) View.VISIBLE else View.INVISIBLE
        currentBinding.callStates.callStateProgressBar.visibility =
            if (overlay.showProgress) View.VISIBLE else View.GONE
        currentBinding.composeParticipantGrid.visibility =
            if (overlay.showParticipantGrid) View.VISIBLE else View.INVISIBLE
        if (overlay.errorIconRes != null) {
            currentBinding.callStates.errorImageView.setImageResource(overlay.errorIconRes)
            currentBinding.callStates.errorImageView.visibility = View.VISIBLE
        } else {
            currentBinding.callStates.errorImageView.visibility = View.GONE
        }
    }

    private fun handleUiEffect(effect: CallUiEffect) {
        when (effect) {
            is CallUiEffect.EnsureLocalNetworkPermission -> localNetworkPermission.ensure(effect.urls)

            is CallUiEffect.ShowNotificationPermissionHint -> binding?.let {
                Snackbar.make(it.root, resources.getString(R.string.nc_notification_permission_hint), SEC_10)
                    .setAnchorView(it.callControls)
                    .show()
            }

            is CallUiEffect.ShowErrorSnackbar ->
                binding?.root?.let { Snackbar.make(it, effect.messageRes, Snackbar.LENGTH_LONG).show() }

            is CallUiEffect.ShowToast -> Toast.makeText(context, effect.messageRes, Toast.LENGTH_LONG).show()

            is CallUiEffect.ShowReaction -> reactionAnimator?.addReaction(effect.emoji, effect.displayName)

            is CallUiEffect.ShowRaisedHand -> binding?.root?.let {
                Snackbar.make(it, getString(R.string.nc_call_raised_hand, effect.displayName), Snackbar.LENGTH_LONG)
                    .show()
            }

            is CallUiEffect.OpenConversationListAndFinish -> {
                openConversationListInPrimaryTask(effect.userId)
                unbindFromCallForegroundService()
                finishAndRemoveTask()
            }

            is CallUiEffect.SwitchToBreakoutChatAndFinish -> {
                val bundle = Bundle().apply {
                    putBoolean(KEY_SWITCH_TO_ROOM, true)
                    putBoolean(KEY_START_CALL_AFTER_ROOM_SWITCH, true)
                    putBoolean(KEY_CALL_VOICE_ONLY, effect.isVoiceOnly)
                }
                startActivity(
                    ChatActivity.createIntent(context, effect.userId, effect.roomToken, bundle)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                )
                unbindFromCallForegroundService()
                finish()
            }

            is CallUiEffect.FinishAndRemoveTask -> {
                effect.pendingCallIntent?.let { pendingRestartIntent = it }
                unbindFromCallForegroundService()
                finishAndRemoveTask()
            }
        }
    }

    private fun unbindFromCallForegroundService() {
        callForegroundService?.isActivityAttached = false
        if (isBoundToService) {
            isBoundToService = false
            try {
                applicationContext.unbindService(serviceConnection)
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "Failed to unbind CallForegroundService", e)
            }
        }
        callForegroundService = null
    }

    private fun initCallRecordingViewModel(recordingState: Int) {
        callRecordingViewModel = ViewModelProvider(this, viewModelFactory).get(
            CallRecordingViewModel::class.java
        )
        callRecordingViewModel!!.setData(conversationUser, callViewModel.roomToken)
        callRecordingViewModel!!.setRecordingState(recordingState)
        callRecordingViewModel!!.viewState.observe(this) { viewState: CallRecordingViewModel.ViewState? ->
            if (viewState is RecordingStartedState) {
                binding!!.callRecordingIndicator.setImageResource(R.drawable.record_stop)
                binding!!.callRecordingIndicator.visibility = View.VISIBLE
                if (viewState.showStartedInfo) {
                    vibrateShort(context)
                    Snackbar.make(
                        binding!!.root,
                        context.resources.getString(R.string.record_active_info),
                        Snackbar.LENGTH_LONG
                    ).show()
                }
            } else if (viewState is RecordingStartingState) {
                if (callViewModel.isAllowedToStartOrStopRecording) {
                    binding!!.callRecordingIndicator.setImageResource(R.drawable.record_starting)
                    binding!!.callRecordingIndicator.visibility = View.VISIBLE
                } else {
                    binding!!.callRecordingIndicator.visibility = View.GONE
                }
            } else if (viewState is RecordingConfirmStopState) {
                if (callViewModel.isAllowedToStartOrStopRecording) {
                    val dialogBuilder = MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.record_stop_confirm_title)
                        .setMessage(R.string.record_stop_confirm_message)
                        .setPositiveButton(R.string.record_stop_description) { _: DialogInterface?, _: Int ->
                            callRecordingViewModel!!.stopRecording()
                        }
                        .setNegativeButton(R.string.nc_common_dismiss) { _: DialogInterface?, _: Int ->
                            callRecordingViewModel!!.dismissStopRecording()
                        }
                    viewThemeUtils.dialog.colorMaterialAlertDialogBackground(this, dialogBuilder)
                    val dialog = dialogBuilder.show()
                    viewThemeUtils.platform.colorTextButtons(
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE),
                        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
                    )
                } else {
                    Log.e(TAG, "Being in RecordingConfirmStopState as non moderator. This should not happen!")
                }
            } else if (viewState is RecordingErrorState) {
                if (callViewModel.isAllowedToStartOrStopRecording) {
                    Snackbar.make(
                        binding!!.root,
                        context.resources.getString(R.string.record_failed_info),
                        Snackbar.LENGTH_LONG
                    ).show()
                }
                binding!!.callRecordingIndicator.visibility = View.GONE
            } else {
                binding!!.callRecordingIndicator.visibility = View.GONE
            }
        }
    }

    private fun showStopScreenSharingDialog() {
        val dialogBuilder = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.nc_stop_screen_sharing)
            .setMessage(R.string.nc_stop_screen_sharing_confirm_message)
            .setPositiveButton(R.string.nc_stop_screen_sharing) { _: DialogInterface?, _: Int ->
                callForegroundService?.stopScreenSharing()
            }
            .setNegativeButton(R.string.nc_common_dismiss, null)
        viewThemeUtils.dialog.colorMaterialAlertDialogBackground(this, dialogBuilder)
        val dialog = dialogBuilder.show()
        viewThemeUtils.platform.colorTextButtons(
            dialog.getButton(AlertDialog.BUTTON_POSITIVE),
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
        )
    }

    private fun initRaiseHandViewModel() {
        raiseHandViewModel = ViewModelProvider(this, viewModelFactory).get(RaiseHandViewModel::class.java)
        raiseHandViewModel!!.setData(conversationUser, callViewModel.roomToken, callViewModel.isBreakoutRoom)
        raiseHandViewModel!!.viewState.observe(this) { viewState: RaiseHandViewModel.ViewState? ->
            var raised = false
            if (viewState is RaisedHandState) {
                binding!!.lowerHandButton.visibility = View.VISIBLE
                raised = true
            } else if (viewState is LoweredHandState) {
                binding!!.lowerHandButton.visibility = View.GONE
                raised = false
            }
            if (callViewModel.isConnectionEstablished) {
                callForegroundService?.peerConnectionWrappers?.forEach { it.raiseHand(raised) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val service = callForegroundService ?: run {
            pendingNewIntent = Intent(intent)
            return
        }
        if (service.onNewIntent(intent) == NewIntentDecision.UPDATE_CURRENT_INTENT) {
            setIntent(intent)
        }
    }

    override fun onResume() {
        super.onResume()
        if (hasSpreedFeatureCapability(
                conversationUser.capabilities!!.spreedCapability!!,
                SpreedFeatures.RECORDING_V1
            ) &&
            callViewModel.othersInCall.value &&
            elapsedSeconds.toInt() >= CALL_TIME_ONE_HOUR
        ) {
            showCallRunningSinceOneHourOrMoreInfo()
        }
    }

    fun sendReaction(emoji: String?) {
        reactionAnimator?.addReaction(emoji!!, conversationUser.displayName!!)
        if (callViewModel.isConnectionEstablished) {
            callForegroundService?.peerConnectionWrappers?.forEach { it.sendReaction(emoji) }
        }
    }

    override fun onStart() {
        super.onStart()
        active = true
        updateExcludeFromRecents(true)
        if (callViewModel.isSessionAttached) {
            binding?.moreCallActions?.visibility = if (callViewModel.showMoreCallActions) View.VISIBLE else View.GONE
        }
        try {
            cache!!.evictAll()
        } catch (e: IOException) {
            Log.e(TAG, "Failed to evict cache")
        }
    }

    /**
     * The call task is excluded from recents, so it is not shown there next to the conversations while the call is on
     * screen or in picture in picture. Once in background, for example, when sharing the screen or when picture in
     * picture is not possible or was closed, the system removes background tasks excluded from recents as soon as
     * another task is used, which destroys the activity and ends the call. Therefore the call is shown in recents while
     * in background, so it keeps running until it is ended or removed from recents.
     */
    private fun updateExcludeFromRecents(isExcluded: Boolean) {
        if (isFinishing || isDestroyed) {
            return
        }
        try {
            getSystemService(ActivityManager::class.java).appTasks
                .firstOrNull { it.taskInfo?.taskIdCompat == taskId }
                ?.setExcludeFromRecents(isExcluded)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Failed to update whether the call is excluded from recents", e)
        }
    }

    override fun onStop() {
        super.onStop()
        Log.d(
            TAG,
            "CallActivity.onStop: isInPipMode=$isInPipMode currentCallStatus=${callViewModel.status.value}" +
                " isFinishing=$isFinishing isChangingConfigurations=$isChangingConfigurations"
        )
        active = false
        updateExcludeFromRecents(false)
    }

    @SuppressLint("ClickableViewAccessibility", "Detekt.LongMethod")
    private fun initClickListeners() {
        binding!!.audioOutputButton.setOnClickListener {
            audioOutputDialog = AudioOutputDialog(this)
            audioOutputDialog!!.show()
        }
        binding!!.moreCallActions.setOnClickListener {
            moreCallActionsDialog = MoreCallActionsDialog(this)
            moreCallActionsDialog!!.show()
        }

        callViewModel.hangupPopupTextRes?.let { popupTextRes ->
            binding!!.hangupButton.setOnLongClickListener {
                binding!!.endCallPopupMenu.visibility = View.VISIBLE
                binding!!.endCallPopupMenu.setText(popupTextRes)
                true
            }
        }
        binding!!.hangupButton.setOnClickListener {
            callForegroundService?.hangup(
                shutDownView = true,
                endCallForAll = callViewModel.resolveEndCallForAll(HangupTrigger.PRIMARY_BUTTON)
            )
        }
        binding!!.endCallPopupMenu.setOnClickListener {
            callForegroundService?.hangup(
                shutDownView = true,
                endCallForAll = callViewModel.resolveEndCallForAll(HangupTrigger.SECONDARY_POPUP)
            )
            binding!!.endCallPopupMenu.visibility = View.GONE
        }
        binding!!.lowerHandButton.setOnClickListener { raiseHandViewModel!!.lowerHand() }
        binding!!.pictureInPictureButton.setOnClickListener { enterPipMode() }

        if (callViewModel.canPublishAudioStream) {
            binding!!.microphoneButton.setOnClickListener { onMicrophoneClick() }
            binding!!.microphoneButton.setOnLongClickListener {
                if (!callViewModel.microphoneOn.value) {
                    if (permissionUtil!!.isMicrophonePermissionGranted()) {
                        binding!!.callControls.visibility = View.VISIBLE
                        callForegroundService?.startPushToTalk()
                    } else {
                        onMicrophoneClick()
                    }
                } else {
                    onMicrophoneClick()
                }
                true
            }
        } else {
            binding!!.microphoneButton.setOnClickListener {
                Snackbar.make(binding!!.root, R.string.nc_not_allowed_to_activate_audio, Snackbar.LENGTH_SHORT).show()
            }
        }

        if (callViewModel.canPublishVideoStream) {
            binding!!.cameraButton.setOnClickListener { onCameraClick() }
        } else {
            binding!!.cameraButton.setOnClickListener {
                Snackbar.make(binding!!.root, R.string.nc_not_allowed_to_activate_video, Snackbar.LENGTH_SHORT).show()
            }
        }

        binding!!.callStates.callStateRelativeLayout.setOnClickListener {
            if (callViewModel.status.value == CallStatus.CALLING_TIMEOUT) {
                callForegroundService?.transitionCallStatus(CallStatus.RECONNECTING)
                callForegroundService?.hangup(shutDownView = false, endCallForAll = false)
            }
        }
        binding!!.callRecordingIndicator.setOnClickListener {
            if (callViewModel.isAllowedToStartOrStopRecording) {
                if (callRecordingViewModel!!.viewState.value is RecordingStartingState) {
                    // A fresh instance is created every time, as the dialog's lifecycle is destroyed on dismiss and
                    // reusing the instance would leave its lifecycle-scoped observers inactive.
                    moreCallActionsDialog = MoreCallActionsDialog(this)
                    moreCallActionsDialog!!.show()
                } else {
                    callRecordingViewModel!!.clickRecordButton()
                }
            } else {
                Snackbar.make(
                    binding!!.root,
                    context.resources.getString(R.string.record_active_info),
                    Snackbar.LENGTH_LONG
                ).show()
            }
        }
    }

    fun setAudioOutputChannel(selectedAudioDevice: AudioDevice?): Boolean {
        val device = selectedAudioDevice ?: return false
        return callForegroundService?.selectAudioOutputChannel(device) == true
    }

    private fun updateAudioOutputButton(activeAudioDevice: AudioDevice) {
        when (activeAudioDevice) {
            AudioDevice.BLUETOOTH -> binding!!.audioOutputButton.setImageResource(
                R.drawable.ic_baseline_bluetooth_audio_24
            )

            AudioDevice.SPEAKER_PHONE -> binding!!.audioOutputButton.setImageResource(
                R.drawable.ic_volume_up_white_24dp
            )

            AudioDevice.EARPIECE -> binding!!.audioOutputButton.setImageResource(
                R.drawable.ic_baseline_phone_in_talk_24
            )

            AudioDevice.WIRED_HEADSET -> binding!!.audioOutputButton.setImageResource(
                R.drawable.ic_baseline_headset_mic_24
            )

            else -> Log.e(TAG, "Icon for audio output not available")
        }
        DrawableCompat.setTint(binding!!.audioOutputButton.drawable, Color.WHITE)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            hideEndCallPopupMenuOnTouchOutside(event)
        }
        return super.dispatchTouchEvent(event)
    }

    private fun hideEndCallPopupMenuOnTouchOutside(event: MotionEvent) {
        val endCallPopupMenu = binding?.endCallPopupMenu ?: return
        if (endCallPopupMenu.isVisible) {
            val location = IntArray(2)
            endCallPopupMenu.getLocationOnScreen(location)
            val popupMenuBounds = Rect(
                location[0],
                location[1],
                location[0] + endCallPopupMenu.width,
                location[1] + endCallPopupMenu.height
            )
            if (!popupMenuBounds.contains(event.rawX.toInt(), event.rawY.toInt())) {
                endCallPopupMenu.visibility = View.GONE
            }
        }
    }

    private fun initViews() {
        Log.d(TAG, "initViews")
        if (!isPipModePossible) {
            binding!!.pictureInPictureButton.visibility = View.GONE
        }

        if (callViewModel.isVoiceOnlyCall) {
            binding!!.cameraButton.visibility = View.GONE
            binding!!.selfVideoViewWrapper.visibility = View.GONE
        } else {
            binding!!.cameraButton.visibility = if (callViewModel.hasCamera.value) View.VISIBLE else View.GONE
            binding!!.selfVideoViewWrapper.visibility =
                if (callViewModel.isLocalVideoEnabled.value) View.VISIBLE else View.INVISIBLE
            if (!isInPipMode) {
                callForegroundService?.localVideoTrack?.removeSink(binding?.pipSelfVideoRenderer)
                binding!!.pipSelfVideoRenderer.clearImage()
                binding!!.pipSelfVideoRenderer.release()
            }
        }
        initPipMode()
        binding!!.composeParticipantGrid.z = 0f
    }

    private fun initPipMode() {
        if (isInPipMode) {
            updateUiForPipMode()
        }
    }

    private fun collectInitialPermissions(isVoiceOnly: Boolean): Pair<List<String>, List<String>> {
        val permissionsToRequest: MutableList<String> = ArrayList()
        val rationaleList: MutableList<String> = ArrayList()
        if (!permissionUtil!!.isMicrophonePermissionGranted()) {
            permissionsToRequest.add(Manifest.permission.RECORD_AUDIO)
            if (shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
                rationaleList.add(resources.getString(R.string.nc_microphone_permission_hint))
            }
        }
        if (!isVoiceOnly && !permissionUtil!!.isCameraPermissionGranted()) {
            permissionsToRequest.add(Manifest.permission.CAMERA)
            if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
                rationaleList.add(resources.getString(R.string.nc_camera_permission_hint))
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !permissionUtil!!.isBluetoothPermissionGranted()) {
            permissionsToRequest.add(Manifest.permission.BLUETOOTH_CONNECT)
            if (shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT)) {
                rationaleList.add(resources.getString(R.string.nc_bluetooth_permission_hint))
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !permissionUtil!!.isPostNotificationsPermissionGranted()
        ) {
            permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
            if (shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
                rationaleList.add(resources.getString(R.string.nc_notification_permission_hint))
            }
        }
        // Peers on the same local network only connect directly with the local network permission. Without it the call
        // still works through the TURN server, so don't ask again after a denial.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN &&
            !permissionUtil!!.isLocalNetworkPermissionGranted() &&
            !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_LOCAL_NETWORK)
        ) {
            permissionsToRequest.add(Manifest.permission.ACCESS_LOCAL_NETWORK)
        }
        return permissionsToRequest to rationaleList
    }

    private fun checkInitialDevicePermissions() {
        val (permissionsToRequest, rationaleList) = collectInitialPermissions(callViewModel.isVoiceOnlyCall)
        if (permissionsToRequest.isNotEmpty()) {
            if (rationaleList.isNotEmpty()) {
                showRationaleDialog(permissionsToRequest, rationaleList)
            } else {
                requestPermissionLauncher.launch(permissionsToRequest.toTypedArray())
            }
        } else if (!callViewModel.isConnectionEstablished) {
            initViews()
            callForegroundService?.startCallPrimitives()
        }
    }

    private fun showRationaleDialog(permissionToRequest: String, rationale: String) {
        val rationaleList: MutableList<String> = ArrayList()
        val permissionsToRequest: MutableList<String> = ArrayList()
        rationaleList.add(rationale)
        permissionsToRequest.add(permissionToRequest)
        showRationaleDialog(permissionsToRequest, rationaleList)
    }

    private fun showRationaleDialog(permissionsToRequest: List<String>, rationaleList: List<String>) {
        val rationalesWithLineBreaks = StringBuilder()
        for (rationale in rationaleList) {
            rationalesWithLineBreaks.append(rationale).append("\n\n")
        }

        val dialogBuilder = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.nc_permissions_rationale_dialog_title)
            .setMessage(rationalesWithLineBreaks)
            .setPositiveButton(R.string.nc_permissions_ask) { _, _ ->
                requestPermissionLauncher.launch(permissionsToRequest.toTypedArray())
            }
            .setNegativeButton(R.string.nc_common_dismiss) { _, _ ->
                // Proceed with the call even when permissions (e.g. notifications) are dismissed
                if (!callViewModel.isConnectionEstablished) {
                    initViews()
                    callForegroundService?.startCallPrimitives()
                }
            }
        viewThemeUtils.dialog.colorMaterialAlertDialogBackground(this, dialogBuilder)
        dialogBuilder.show()
    }

    private fun showRationaleDialogForSettings(rationaleList: List<String>) {
        val rationalesWithLineBreaks = StringBuilder()
        rationalesWithLineBreaks.append(resources.getString(R.string.nc_permissions_denied))
        rationalesWithLineBreaks.append('\n')
        rationalesWithLineBreaks.append(resources.getString(R.string.nc_permissions_settings_hint))
        rationalesWithLineBreaks.append("\n\n")
        for (rationale in rationaleList) {
            rationalesWithLineBreaks.append(rationale).append("\n\n")
        }
        val dialogBuilder = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.nc_permissions_rationale_dialog_title)
            .setMessage(rationalesWithLineBreaks)
            .setPositiveButton(R.string.nc_permissions_settings) { _, _ ->
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                intent.data = Uri.fromParts("package", packageName, null)
                startActivity(intent)
            }
            .setNegativeButton(R.string.nc_common_dismiss, null)
        viewThemeUtils.dialog.colorMaterialAlertDialogBackground(this, dialogBuilder)
        dialogBuilder.show()
    }

    fun onMicrophoneClick() {
        if (!callViewModel.canPublishAudioStream) {
            callForegroundService?.setMicrophoneOn(false)
            return
        }
        if (permissionUtil!!.isMicrophonePermissionGranted()) {
            callForegroundService?.toggleMicrophone()
        } else if (shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            showRationaleDialog(
                Manifest.permission.RECORD_AUDIO,
                resources.getString(R.string.nc_microphone_permission_hint)
            )
        } else {
            requestPermissionLauncher.launch(PERMISSIONS_MICROPHONE)
        }
    }

    private fun onCameraClick() {
        if (!callViewModel.canPublishVideoStream) {
            callForegroundService?.setCameraOn(false)
            return
        }
        if (permissionUtil!!.isCameraPermissionGranted()) {
            callForegroundService?.toggleCamera()
        } else if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            showRationaleDialog(
                Manifest.permission.CAMERA,
                resources.getString(R.string.nc_camera_permission_hint)
            )
        } else {
            requestPermissionLauncher.launch(PERMISSIONS_CAMERA)
        }
    }

    fun clickRaiseOrLowerHandButton() {
        raiseHandViewModel!!.clickHandButton()
    }

    public override fun onDestroy() {
        Log.d(TAG, "onDestroy: currentCallStatus=${callViewModel.status.value}")

        callTimeHandler.removeCallbacksAndMessages(null)
        recordingConsentDialog?.dismiss()
        recordingConsentDialog = null
        audioOutputDialog?.dismiss()
        audioOutputDialog = null
        moreCallActionsDialog?.dismiss()
        moreCallActionsDialog = null

        if (hasAttachedSession) {
            callForegroundService?.localVideoTrack?.removeSink(binding?.pipSelfVideoRenderer)
            binding?.pipSelfVideoRenderer?.clearImage()
            binding?.pipSelfVideoRenderer?.release()
            binding?.selfVideoComposeView?.disposeComposition()
            binding?.composeParticipantGrid?.disposeComposition()
            binding?.screenShareFullscreenView?.disposeComposition()
            unbindFromCallForegroundService()

            pendingRestartIntent?.let {
                Log.d(TAG, "onDestroy: starting CallActivity for pending call intent")
                startActivity(it)
            }
        } else {
            val roomToken = intent.getStringExtra(KEY_ROOM_TOKEN)
            val boundService = callForegroundService
            unbindFromCallForegroundService()
            // The screen that started the call marked it as dialing, which hangup() would reset. Without resetting
            // it here, chats would keep treating the app as being in a call.
            ApplicationWideCurrentRoomHolder.getInstance().isDialing = false
            if (boundService != null) {
                boundService.endUnattachedCall(roomToken)
            } else if (!roomToken.isNullOrBlank()) {
                try {
                    applicationContext.startService(
                        Intent(applicationContext, CallForegroundService::class.java)
                            .setAction(CallForegroundService.ACTION_END_UNATTACHED_CALL)
                            .putExtra(KEY_ROOM_TOKEN, roomToken)
                    )
                } catch (e: IllegalStateException) {
                    Log.w(TAG, "Unable to start CallForegroundService to end unattached Telecom call", e)
                }
            }
        }

        super.onDestroy()
    }

    private fun startCallTimeCounter(callStartTime: Long) {
        val currentBinding = binding ?: return
        if (callStartTime != 0L &&
            hasSpreedFeatureCapability(
                conversationUser.capabilities!!.spreedCapability!!,
                SpreedFeatures.RECORDING_V1
            )
        ) {
            currentBinding.callDuration.visibility = View.VISIBLE
            callTimeHandler.removeCallbacksAndMessages(null)
            elapsedSeconds = System.currentTimeMillis() / SECOND_IN_MILLIS - callStartTime

            val callTimeTask = object : Runnable {
                override fun run() {
                    if (callViewModel.othersInCall.value) {
                        currentBinding.callDuration.text = DateUtils.formatElapsedTime(elapsedSeconds)
                        if (elapsedSeconds.toInt() == CALL_TIME_ONE_HOUR) {
                            showCallRunningSinceOneHourOrMoreInfo()
                        }
                    } else {
                        currentBinding.callDuration.text = CALL_DURATION_EMPTY
                    }

                    elapsedSeconds += 1
                    callTimeHandler.postDelayed(this, CALL_TIME_COUNTER_DELAY)
                }
            }
            callTimeHandler.post(callTimeTask)
        } else {
            currentBinding.callDuration.visibility = View.GONE
        }
    }

    private fun showCallRunningSinceOneHourOrMoreInfo() {
        binding!!.callDuration.setTypeface(null, Typeface.BOLD)
        vibrateShort(context)
        Snackbar.make(
            binding!!.root,
            context.resources.getString(R.string.call_running_since_one_hour),
            Snackbar.LENGTH_LONG
        ).show()
    }

    private fun openConversationListInPrimaryTask(userId: Long) {
        val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val appTasks = activityManager
            ?.appTasks
            ?.filter { appTask -> appTask.taskInfoOrNull()?.baseActivity?.packageName == packageName }
            .orEmpty()

        // the task of the app, also when it was started through the internal entry point, e.g. from a notification
        val primaryTask = AppTasks.findRunningAppTask(this, appTasks) { it.taskIdCompat != taskId }
            ?: appTasks.firstOrNull { appTask ->
                val taskInfo = appTask.taskInfoOrNull()
                taskInfo != null && taskInfo.taskIdCompat != taskId && !isCallOrShareTask(taskInfo)
            }

        val listIntent = ConversationsListActivity.createInPlaceAccountSwitchIntent(context, userId)
        val isShownInPrimaryTask = primaryTask != null &&
            primaryTask.startActivityIfPresent(context, listIntent) &&
            primaryTask.moveToFrontIfPresent()
        if (isShownInPrimaryTask) {
            val primaryTaskId = primaryTask.taskInfoOrNull()?.taskIdCompat
            appTasks
                .filter { appTask ->
                    val taskInfo = appTask.taskInfoOrNull()
                    taskInfo != null &&
                        !isCallOrShareTask(taskInfo) &&
                        taskInfo.taskIdCompat != primaryTaskId &&
                        taskInfo.taskIdCompat != taskId
                }
                .forEach { it.finishAndRemoveTaskIfPresent() }
        } else {
            startActivity(AppTasks.createRestartIntent(context, userId))
        }
    }

    /**
     * Whether [taskInfo] is the task of a call, or of a share (see ShareActivity), whose list would lose the shared
     * content if the conversation list of the call was opened in it, or the task was removed.
     */
    private fun isCallOrShareTask(taskInfo: ActivityManager.RecentTaskInfo): Boolean {
        val baseActivityName = taskInfo.baseActivity?.className
        return baseActivityName == CallActivity::class.java.name ||
            baseActivityName == CallNotificationActivity::class.java.name ||
            taskInfo.isShareTask
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    fun onMessageEvent(configurationChangeEvent: ConfigurationChangeEvent?) {
        callForegroundService?.powerManagerUtils?.setOrientation(
            Objects.requireNonNull(resources).configuration.orientation
        )
        initPipMode()
    }

    private inner class MicrophoneButtonTouchListener : OnTouchListener {
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, event: MotionEvent): Boolean {
            v.onTouchEvent(event)
            if (isPushToTalkRelease(event.action)) {
                callForegroundService?.stopPushToTalk()
            }
            return true
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        Log.d(
            TAG,
            "onPictureInPictureModeChanged: isInPictureInPictureMode=$isInPictureInPictureMode" +
                " currentCallStatus=${callViewModel.status.value}"
        )
        isInPipMode = isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            mReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (MICROPHONE_PIP_INTENT_NAME != intent.action) {
                        return
                    }
                    when (intent.getIntExtra(MICROPHONE_PIP_INTENT_EXTRA_ACTION, 0)) {
                        MICROPHONE_PIP_REQUEST_MUTE, MICROPHONE_PIP_REQUEST_UNMUTE -> onMicrophoneClick()
                    }
                }
            }
            registerPermissionHandlerBroadcastReceiver(
                mReceiver,
                IntentFilter(MICROPHONE_PIP_INTENT_NAME),
                permissionUtil!!.privateBroadcastPermission,
                null,
                ReceiverFlag.NotExported
            )
            updateUiForPipMode()
        } else {
            unregisterReceiver(mReceiver)
            mReceiver = null
            updateUiForNormalMode()
        }
    }

    private fun updatePictureInPictureActions(@DrawableRes iconId: Int, title: String?, requestCode: Int) {
        if (isPipModePossible) {
            val actions = ArrayList<RemoteAction>()
            val icon = Icon.createWithResource(this, iconId)
            // immutable also before Android 12, where it was mutable by default
            val intent = PendingIntent.getBroadcast(
                this,
                requestCode,
                Intent(MICROPHONE_PIP_INTENT_NAME).putExtra(MICROPHONE_PIP_INTENT_EXTRA_ACTION, requestCode),
                PendingIntent.FLAG_IMMUTABLE
            )
            actions.add(RemoteAction(icon, title!!, title, intent))
            mPictureInPictureParamsBuilder.setActions(actions)
            setPictureInPictureParams(mPictureInPictureParamsBuilder.build())
        }
    }

    private var pipUiInitialized = false

    // The PIP layout depends on whether exactly one remote participant is shown, so it is redone when that changes
    private fun observeParticipantCountForPip() {
        lifecycleScope.launch {
            callViewModel.participants.map { it.size }.distinctUntilChanged().collect {
                if (isInPipMode) {
                    pipUiInitialized = false
                    updateUiForPipMode()
                }
            }
        }
    }

    override fun updateUiForPipMode() {
        Log.d(TAG, "updateUiForPipMode: pipUiInitialized=$pipUiInitialized")
        if (pipUiInitialized) {
            return
        }
        pipUiInitialized = true

        binding!!.callControls.visibility = View.GONE
        binding!!.selfVideoViewWrapper.visibility = View.GONE
        binding!!.callStates.callStateRelativeLayout.visibility = View.GONE
        binding!!.pipCallConversationNameTextView.text = callViewModel.conversationName.value

        if (callViewModel.participants.value.size == 1) {
            binding!!.pipOverlay.visibility = View.GONE
            binding!!.composeParticipantGrid.visibility = View.VISIBLE
        } else {
            binding!!.composeParticipantGrid.visibility = View.GONE
            val videoTrack = callForegroundService?.localVideoTrack
            val eglBase = callForegroundService?.rootEglBase
            if (callViewModel.isLocalVideoEnabled.value && videoTrack != null && eglBase != null) {
                binding!!.pipOverlay.visibility = View.VISIBLE
                binding!!.pipSelfVideoRenderer.visibility = View.VISIBLE

                try {
                    binding!!.pipSelfVideoRenderer.init(eglBase.eglBaseContext, null)
                } catch (e: IllegalStateException) {
                    Log.d(TAG, "pipSelfVideoRenderer already initialized", e)
                }
                binding!!.pipSelfVideoRenderer.setZOrderMediaOverlay(true)
                // disabled because it causes some devices to crash
                binding!!.pipSelfVideoRenderer.setEnableHardwareScaler(false)
                binding!!.pipSelfVideoRenderer.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)

                videoTrack.addSink(binding?.pipSelfVideoRenderer)
            } else {
                binding!!.pipOverlay.visibility = View.VISIBLE
                binding!!.pipSelfVideoRenderer.visibility = View.GONE
            }
        }
    }

    override fun updateUiForNormalMode() {
        Log.d(TAG, "updateUiForNormalMode")
        pipUiInitialized = false
        binding!!.pipOverlay.visibility = View.GONE
        renderOverlay(callViewModel.overlay)

        binding!!.callControls.visibility = View.VISIBLE
        initViews()

        // returning from PIP resets the system bar appearance, so it must be re-applied
        applyDarkSystemBarStyle()
    }

    override fun suppressFitsSystemWindows() {
        binding!!.callLayout.fitsSystemWindows = false
    }

    /**
     * The call screen background is always dark, regardless of the system light/dark theme, so
     * status/navigation bar icons must always be light rather than following the system theme.
     * Must be re-applied after returning from PIP, since exiting PIP resets it to the system default.
     */
    private fun applyDarkSystemBarStyle() {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        eventBus.post(ConfigurationChangeEvent())
    }

    fun toggleScreenSharing() {
        val service = callForegroundService ?: return
        if (callViewModel.isLocalScreenSharing.value) {
            service.stopScreenSharing()
            return
        }
        // The permission dialog moves the call to the background, which must not enter picture in picture.
        if (!service.requestStartScreenSharing()) {
            return
        }
        val mediaProjectionManager = getSystemService(MediaProjectionManager::class.java)
        try {
            screenSharingPermissionLauncher.launch(mediaProjectionManager.createScreenCaptureIntent())
        } catch (e: ActivityNotFoundException) {
            Log.e(TAG, "Screen capture is not supported on this device", e)
            service.onScreenSharingPermissionResult(granted = false, data = null)
            binding?.root?.let {
                Snackbar.make(it, R.string.nc_screen_sharing_failed, Snackbar.LENGTH_LONG).show()
            }
        }
    }

    /**
     * Picture in picture would be shown on top of the shared screen, so the call is just moved to the background
     * while sharing; the call notification shows that the screen is being shared.
     */
    override fun isAutomaticPipModeSuppressed(): Boolean =
        callViewModel.isLocalScreenSharing.value || callViewModel.isScreenSharingPending.value

    companion object {
        var active = false

        const val VIDEO_STREAM_TYPE_VIDEO = "video"
        const val VIDEO_STREAM_TYPE_SCREEN = "screen"
        private val TAG = CallActivity::class.java.simpleName
        private val PERMISSIONS_CAMERA = arrayOf(
            Manifest.permission.CAMERA
        )
        private val PERMISSIONS_MICROPHONE = arrayOf(
            Manifest.permission.RECORD_AUDIO
        )
        private const val MICROPHONE_PIP_INTENT_NAME = "microphone_pip_intent"
        private const val MICROPHONE_PIP_INTENT_EXTRA_ACTION = "microphone_pip_action"
        private const val MICROPHONE_PIP_REQUEST_MUTE = 1
        private const val MICROPHONE_PIP_REQUEST_UNMUTE = 2

        const val OPACITY_ENABLED = 1.0f
        const val OPACITY_DISABLED = 0.7f
        const val OPACITY_INVISIBLE = 0.0f

        const val SECOND_IN_MILLIS: Long = 1000
        const val CALL_TIME_COUNTER_DELAY: Long = 1000
        const val CALL_TIME_ONE_HOUR = 3600
        const val CALL_DURATION_EMPTY = "--:--"

        private const val PULSE_ANIMATION_DURATION: Int = 310
        private const val SEC_10 = 10000

        internal fun isPushToTalkRelease(action: Int): Boolean =
            action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
    }
}
