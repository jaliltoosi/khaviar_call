package com.khaviar.call

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import com.khaviar.call.webrtc.MediaConnectionState
import com.khaviar.call.webrtc.WebRtcLoopback
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

private val BgTop = Color(0xFF051A1F)
private val BgDeep = Color(0xFF03151A)
private val BgBottom = Color(0xFF0A2E33)
private val CardBg = Color(0xFF0F3238)
private val Accent = Color(0xFF3CE6CE)
private val AccentDeep = Color(0xFF0E8F80)
private val AccentSoft = Color(0xFF1A5751)
private val TextMain = Color(0xFFEAFBF7)
private val TextDim = Color(0xFF93BFB9)
private val Ink = Color(0xFF04211E)
private val Coral = Color(0xFFFF7C6B)
private val Danger = Color(0xFFFF5D6C)
private val Online = Color(0xFF4CE38A)
private val Amber = Color(0xFFFFC857)

private sealed interface MicAction {
    data class Call(val username: String) : MicAction
    data class GroupCall(val usernames: List<String>) : MicAction
    object Accept : MicAction
}

/**
 * Optional launch extras used only for automated UI testing on debuggable builds
 * (`adb shell am start ... --es debug_user ...`). Ignored entirely in release builds.
 */
private data class DebugOptions(
    val user: String? = null,
    val display: String? = null,
    val lang: String? = null,
    val call: String? = null,
    val accept: Boolean = false,
    val decline: Boolean = false,
    val hangup: Boolean = false,
    val mute: Boolean = false,
    val speaker: Boolean = false,
    val audioHoldMs: Long = 0L,
    val cloud: Boolean = false,
    val cloudUser: String? = null,
    val cloudPass: String? = null,
    val cloudRegister: Boolean = false,
    val cloudSkipRecovery: Boolean = false,
    val webRtcLoopback: Boolean = false
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A call session should not stop when the screen dims.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val debug = if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            DebugOptions(
                user = intent.getStringExtra("debug_user"),
                display = intent.getStringExtra("debug_display"),
                lang = intent.getStringExtra("debug_lang"),
                call = intent.getStringExtra("debug_call")?.let(KhaviarCallManager::normalizeUsername),
                accept = intent.getBooleanExtra("debug_accept", false),
                decline = intent.getBooleanExtra("debug_decline", false),
                hangup = intent.getBooleanExtra("debug_hangup", false),
                mute = intent.getBooleanExtra("debug_mute", false),
                speaker = intent.getBooleanExtra("debug_speaker", false),
                audioHoldMs = intent.getLongExtra("debug_hold_ms", 0L),
                cloud = intent.getBooleanExtra("debug_cloud", false),
                cloudUser = intent.getStringExtra("debug_cloud_user"),
                cloudPass = intent.getStringExtra("debug_cloud_pass"),
                cloudRegister = intent.getBooleanExtra("debug_cloud_register", false),
                cloudSkipRecovery = intent.getBooleanExtra("debug_cloud_skip_recovery", false),
                webRtcLoopback = intent.getBooleanExtra("debug_webrtc_loop", false)
            )
        } else null
        setContent {
            KhaviarCallTheme {
                KhaviarCallApp(debug)
            }
        }
    }
}

@Composable
private fun KhaviarCallTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            onPrimary = Ink,
            secondary = AccentSoft,
            background = BgTop,
            surface = CardBg,
            onSurface = TextMain,
            onBackground = TextMain,
            error = Coral
        ),
        content = content
    )
}

@Composable
private fun KhaviarCallApp(debug: DebugOptions? = null) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val prefs = remember { context.getSharedPreferences("khaviar-call", Context.MODE_PRIVATE) }
    val installSecret = remember {
        prefs.getString("install_secret", null) ?: KhaviarCallManager.randomHex(16).also {
            prefs.edit().putString("install_secret", it).apply()
        }
    }
    var lang by remember { mutableStateOf(Lang.from(debug?.lang ?: prefs.getString("lang", null))) }
    val strings = remember(lang) { Strings(lang) }

    val savedUsername = remember {
        debug?.user?.let(KhaviarCallManager::normalizeUsername)
            ?: prefs.getString("username", "").orEmpty()
    }
    val savedDisplayName = remember {
        debug?.display ?: prefs.getString("display_name", "").orEmpty()
    }
    val autoCredentials = remember {
        if (savedUsername.isNotBlank()) {
            Pair(savedUsername, savedDisplayName.ifBlank { savedUsername })
        } else null
    }
    var autoLoginPending by remember { mutableStateOf(autoCredentials != null) }

    var usernameInput by remember { mutableStateOf(savedUsername) }
    var displayInput by remember { mutableStateOf(savedDisplayName.ifBlank { savedUsername }) }

    var brokerState by remember { mutableStateOf(BrokerState.CONNECTING) }
    var loginInFlight by remember { mutableStateOf(false) }
    var loginError by remember { mutableStateOf<LoginError?>(null) }
    var loggedIn by remember { mutableStateOf(false) }
    var myUsername by remember { mutableStateOf("") }
    var myDisplayName by remember { mutableStateOf("") }
    var users by remember { mutableStateOf<List<OnlineUser>>(emptyList()) }
    var currentCall by remember { mutableStateOf<CallInfo?>(null) }
    var audioLevel by remember { mutableFloatStateOf(0f) }
    var notice by remember { mutableStateOf<Notice?>(null) }
    var showProfile by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var showCloud by remember { mutableStateOf(debug?.cloud == true) }
    var showLogoutConfirm by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var pendingMicAction by remember { mutableStateOf<MicAction?>(null) }
    var micGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val manager = remember {
        KhaviarCallManager(context.applicationContext, installSecret, object : KhaviarCallManager.Listener {
            override fun onBrokerState(state: BrokerState) {
                brokerState = state
            }

            override fun onLoginResult(
                success: Boolean,
                username: String?,
                displayName: String?,
                error: LoginError?
            ) {
                loginInFlight = false
                if (success && username != null) {
                    val name = displayName ?: username
                    loggedIn = true
                    myUsername = username
                    myDisplayName = name
                    loginError = null
                    notice = null
                    usernameInput = username
                    displayInput = name
                    searchQuery = ""
                    prefs.edit()
                        .putString("username", username)
                        .putString("display_name", name)
                        .apply()
                } else {
                    loginError = error ?: LoginError.NETWORK
                }
            }

            override fun onUsersChanged(newUsers: List<OnlineUser>) {
                users = newUsers
            }

            override fun onCallChanged(call: CallInfo?) {
                currentCall = call
            }

            override fun onAudioLevel(level: Float) {
                audioLevel = level
            }

            override fun onNotice(newNotice: Notice) {
                notice = newNotice
            }
        })
    }

    DisposableEffect(manager) {
        manager.start()
        onDispose { manager.stop() }
    }

    // Debug builds only: validates the WebRTC library/ICE/DTLS stack on this device.
    var debugLoopbackDone by remember { mutableStateOf(false) }
    LaunchedEffect(debug) {
        if (debug?.webRtcLoopback == true && !debugLoopbackDone) {
            debugLoopbackDone = true
            WebRtcLoopback.run(context) { result ->
                Toast.makeText(context, result.take(180), Toast.LENGTH_LONG).show()
            }
        }
    }

    // Auto sign-in for a username that was already registered on this installation.
    LaunchedEffect(brokerState, autoLoginPending, loginInFlight, autoCredentials) {
        if (brokerState == BrokerState.CONNECTED && autoLoginPending && !loggedIn &&
            !loginInFlight && autoCredentials != null
        ) {
            autoLoginPending = false
            loginError = null
            loginInFlight = true
            manager.login(autoCredentials.first, autoCredentials.second)
        }
    }

    LaunchedEffect(notice) {
        if (notice != null) {
            delay(4500)
            notice = null
        }
    }

    LaunchedEffect(currentCall?.callId) {
        if (currentCall != null) focusManager.clearFocus()
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    LaunchedEffect(loggedIn) {
        if (loggedIn && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        micGranted = granted
        val action = pendingMicAction
        pendingMicAction = null
        if (granted) {
            when (action) {
                is MicAction.Call -> manager.placeCall(action.username)
                is MicAction.GroupCall -> manager.placeGroupCall(action.usernames)
                MicAction.Accept -> manager.acceptCall()
                null -> {}
            }
        } else {
            if (action == MicAction.Accept) manager.declineCall()
            notice = Notice.MIC_UNAVAILABLE
        }
    }

    val requestCall: (String) -> Unit = { target ->
        notice = null
        if (micGranted) {
            manager.placeCall(target)
        } else {
            pendingMicAction = MicAction.Call(target)
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val requestGroupCall: (List<String>) -> Unit = { targets ->
        notice = null
        if (targets.size < 2) {
            notice = Notice.GROUP_NEEDS_TWO
        } else if (micGranted) {
            manager.placeGroupCall(targets)
        } else {
            pendingMicAction = MicAction.GroupCall(targets)
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val requestAccept: () -> Unit = {
        if (currentCall?.phase == CallPhase.RINGING && currentCall?.direction == CallDirection.INCOMING) {
            if (micGranted) {
                manager.acceptCall()
            } else {
                pendingMicAction = MicAction.Accept
                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    // Debug-only automation for testing on a device without shell input injection.
    var debugCallFired by remember { mutableStateOf(false) }
    var debugIncomingHandled by remember { mutableStateOf(false) }
    var debugAudioOptionsApplied by remember { mutableStateOf(false) }
    LaunchedEffect(debug, loggedIn, users, currentCall?.callId, currentCall?.phase) {
        if (debug == null) return@LaunchedEffect
        val target = debug.call
        if (target != null && loggedIn && !debugCallFired && users.any { it.username == target }) {
            debugCallFired = true
            if (micGranted) {
                manager.placeCall(target)
            } else {
                pendingMicAction = MicAction.Call(target)
                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        val call = currentCall
        if (call != null && call.phase == CallPhase.RINGING &&
            call.direction == CallDirection.INCOMING && !debugIncomingHandled
        ) {
            if (debug.accept) {
                debugIncomingHandled = true
                delay(1200)
                requestAccept()
            } else if (debug.decline) {
                debugIncomingHandled = true
                delay(1200)
                manager.declineCall()
            }
        }
        if (call != null && call.phase == CallPhase.CONNECTED && !debugAudioOptionsApplied) {
            debugAudioOptionsApplied = true
            if (debug.mute && !call.muted) manager.setMuted(true)
            if (debug.speaker && !call.speakerOn) manager.setSpeaker(true)
        }
        if (call != null && call.phase == CallPhase.CONNECTED && debug.hangup) {
            if (debug.audioHoldMs > 0) delay(debug.audioHoldMs)
            manager.hangup()
        }
    }

    val submitLogin: () -> Unit = {
        val cleanUsername = KhaviarCallManager.normalizeUsername(usernameInput)
        val cleanDisplay = KhaviarCallManager.sanitizeDisplayName(displayInput, cleanUsername)
        if (!KhaviarCallManager.USERNAME_REGEX.matches(cleanUsername)) {
            loginError = LoginError.INVALID_USERNAME
        } else if (brokerState != BrokerState.CONNECTED) {
            loginError = LoginError.NETWORK
        } else if (!loginInFlight) {
            usernameInput = cleanUsername
            displayInput = cleanDisplay
            loginError = null
            loginInFlight = true
            manager.login(cleanUsername, cleanDisplay)
        }
    }

    val performLogout: () -> Unit = {
        manager.logout()
        loggedIn = false
        myUsername = ""
        myDisplayName = ""
        users = emptyList()
        currentCall = null
        audioLevel = 0f
        notice = null
        loginError = null
        loginInFlight = false
        autoLoginPending = false
        searchQuery = ""
        usernameInput = ""
        displayInput = ""
        showLogoutConfirm = false
        showProfile = false
        prefs.edit().remove("username").remove("display_name").apply()
    }

    val switchLanguage: (Lang) -> Unit = { next ->
        if (next != lang) {
            lang = next
            prefs.edit().putString("lang", next.code).apply()
        }
    }

    BackHandler(enabled = currentCall != null) {
        manager.hangup()
    }

    CompositionLocalProvider(
        LocalLayoutDirection provides if (lang.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(BgTop, BgBottom)))
        ) {
            if (!loggedIn) {
                LoginScreen(
                    strings = strings,
                    lang = lang,
                    onLanguage = switchLanguage,
                    brokerState = brokerState,
                    username = usernameInput,
                    onUsername = { raw ->
                        usernameInput = raw.lowercase(Locale.ROOT).filter {
                            (it in 'a'..'z') || (it in '0'..'9') || it == '_'
                        }.take(20)
                        loginError = null
                    },
                    displayName = displayInput,
                    onDisplayName = { raw ->
                        displayInput = raw.filter { !it.isISOControl() }.take(32)
                        loginError = null
                    },
                    loginInFlight = loginInFlight,
                    error = loginError,
                    onLogin = submitLogin,
                    onAbout = { showAbout = true }
                )
            } else {
                HomeScreen(
                    strings = strings,
                    lang = lang,
                    onLanguage = switchLanguage,
                    username = myUsername,
                    displayName = myDisplayName,
                    users = users,
                    query = searchQuery,
                    onQuery = { searchQuery = it },
                    brokerState = brokerState,
                    notice = notice,
                    onRefresh = { manager.refreshUsers() },
                    onCall = requestCall,
                    onGroupCall = requestGroupCall,
                    onProfile = { showProfile = true }
                )
            }

            currentCall?.let { call ->
                CallOverlay(
                    call = call,
                    strings = strings,
                    myUsername = myUsername,
                    audioLevel = audioLevel,
                    onAccept = requestAccept,
                    onDecline = { manager.declineCall() },
                    onHangup = { manager.hangup() },
                    onToggleMute = { manager.setMuted(!call.muted) },
                    onToggleSpeaker = { manager.setSpeaker(!call.speakerOn) }
                )
            }
        }

        if (showProfile) {
            ProfileDialog(
                strings = strings,
                lang = lang,
                username = myUsername,
                displayName = myDisplayName,
                onLanguage = switchLanguage,
                onAbout = {
                    showProfile = false
                    showAbout = true
                },
                onCloud = {
                    showProfile = false
                    showCloud = true
                },
                onDismiss = { showProfile = false },
                onLogout = {
                    showProfile = false
                    showLogoutConfirm = true
                }
            )
        }

        if (showAbout) {
            AboutDialog(
                strings = strings,
                onDismiss = { showAbout = false }
            )
        }

        if (showCloud) {
            CloudAccountDialog(
                strings = strings,
                onDismiss = { showCloud = false },
                debugUser = debug?.cloudUser,
                debugPass = debug?.cloudPass,
                debugRegister = debug?.cloudRegister == true,
                debugSkipRecovery = debug?.cloudSkipRecovery == true
            )
        }

        if (showLogoutConfirm) {
            LogoutConfirmDialog(
                strings = strings,
                username = myUsername,
                onDismiss = { showLogoutConfirm = false },
                onConfirm = performLogout
            )
        }
    }
}

// ------------------------------------------------------------------- shared UI

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Accent,
    unfocusedBorderColor = Color.White.copy(alpha = 0.13f),
    focusedLabelColor = Accent,
    unfocusedLabelColor = TextDim,
    cursorColor = Accent,
    focusedTextColor = TextMain,
    unfocusedTextColor = TextMain,
    focusedContainerColor = Color(0xFF0B2529).copy(alpha = 0.65f),
    unfocusedContainerColor = Color(0xFF0B2529).copy(alpha = 0.65f),
    focusedPlaceholderColor = TextDim.copy(alpha = 0.55f),
    unfocusedPlaceholderColor = TextDim.copy(alpha = 0.55f),
    focusedSupportingTextColor = TextDim.copy(alpha = 0.8f),
    unfocusedSupportingTextColor = TextDim.copy(alpha = 0.8f),
    focusedLeadingIconColor = Accent,
    unfocusedLeadingIconColor = TextDim,
    focusedTrailingIconColor = TextDim,
    unfocusedTrailingIconColor = TextDim
)

@Composable
private fun BrandMark(size: Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .shadow(size * 0.22f, CircleShape)
            .clip(CircleShape)
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF7CF4E2), Accent, AccentDeep)
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.Rounded.Call,
            contentDescription = null,
            tint = Ink,
            modifier = Modifier.size(size * 0.46f)
        )
    }
}

@Composable
private fun LanguageToggle(
    lang: Lang,
    onLanguage: (Lang) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = Color(0xFF0B2529).copy(alpha = 0.78f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
                modifier = Modifier.padding(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LanguageChip("FA", lang == Lang.FA) { onLanguage(Lang.FA) }
                LanguageChip("EN", lang == Lang.EN) { onLanguage(Lang.EN) }
            }
        }
    }
}

@Composable
private fun LanguageChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) Accent else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (selected) Ink else TextDim,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
            letterSpacing = 0.6.sp
        )
    }
}

@Composable
private fun ConnectionPill(state: BrokerState, strings: Strings) {
    val color = connectionColor(state)
    val label = when (state) {
        BrokerState.CONNECTED -> strings.relayConnected
        BrokerState.CONNECTING -> strings.relayConnecting
        BrokerState.RECONNECTING -> strings.relayReconnecting
        BrokerState.DISCONNECTED -> strings.relayDisconnected
    }
    Surface(
        shape = RoundedCornerShape(50),
        color = CardBg.copy(alpha = 0.7f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.25f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(8.dp))
            Text(label, fontSize = 12.sp, color = TextDim)
        }
    }
}

private fun connectionColor(state: BrokerState): Color = when (state) {
    BrokerState.CONNECTED -> Online
    BrokerState.CONNECTING -> Amber
    BrokerState.RECONNECTING -> Amber
    BrokerState.DISCONNECTED -> Coral
}

@Composable
private fun Footnote(icon: ImageVector, text: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = TextDim.copy(alpha = 0.7f),
            modifier = Modifier.size(14.dp).padding(top = 2.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text,
            fontSize = 11.sp,
            color = TextDim.copy(alpha = 0.85f),
            lineHeight = 16.sp
        )
    }
}

@Composable
private fun NoticeBanner(text: String, tint: Color = Amber) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = tint.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.3f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(text, color = TextMain, fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
}

// ------------------------------------------------------------------- login

@Composable
private fun LoginScreen(
    strings: Strings,
    lang: Lang,
    onLanguage: (Lang) -> Unit,
    brokerState: BrokerState,
    username: String,
    onUsername: (String) -> Unit,
    displayName: String,
    onDisplayName: (String) -> Unit,
    loginInFlight: Boolean,
    error: LoginError?,
    onLogin: () -> Unit,
    onAbout: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        LanguageToggle(
            lang = lang,
            onLanguage = onLanguage,
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 12.dp, end = 16.dp)
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(top = 58.dp, bottom = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            BrandMark(86.dp)
            Spacer(Modifier.height(14.dp))
            Text(
                strings.appName,
                fontSize = 30.sp,
                fontWeight = FontWeight.ExtraBold,
                color = TextMain,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Text(
                strings.tagline,
                fontSize = 13.5.sp,
                color = TextDim,
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.height(24.dp))

            Surface(
                shape = RoundedCornerShape(26.dp),
                color = CardBg.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.07f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(18.dp)) {
                    Text(
                        strings.loginTitle,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextMain
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        strings.loginSubtitle,
                        fontSize = 12.5.sp,
                        color = TextDim,
                        lineHeight = 19.sp
                    )
                    Spacer(Modifier.height(16.dp))

                    OutlinedTextField(
                        value = username,
                        onValueChange = onUsername,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(strings.usernameLabel) },
                        placeholder = { Text(strings.usernameHint) },
                        leadingIcon = { Icon(Icons.Rounded.Person, contentDescription = null) },
                        supportingText = {
                            Text(strings.usernameHelp, fontSize = 10.5.sp, lineHeight = 15.sp)
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Ascii,
                            imeAction = ImeAction.Next
                        ),
                        textStyle = LocalTextStyle.current.copy(
                            color = TextMain,
                            textDirection = TextDirection.Ltr,
                            textAlign = TextAlign.Start
                        ),
                        colors = fieldColors()
                    )

                    Spacer(Modifier.height(6.dp))

                    OutlinedTextField(
                        value = displayName,
                        onValueChange = onDisplayName,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(strings.displayNameLabel) },
                        placeholder = { Text(strings.displayNameHint) },
                        leadingIcon = { Icon(Icons.Rounded.Public, contentDescription = null) },
                        supportingText = {
                            Text(strings.displayNameHelp, fontSize = 10.5.sp, lineHeight = 15.sp)
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { onLogin() }),
                        textStyle = LocalTextStyle.current.copy(color = TextMain),
                        colors = fieldColors()
                    )

                    if (error != null) {
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.Top) {
                            Icon(
                                Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = Coral,
                                modifier = Modifier.size(18.dp).padding(top = 1.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                strings.loginError(error),
                                color = Coral,
                                fontSize = 12.sp,
                                lineHeight = 18.sp
                            )
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    Button(
                        onClick = onLogin,
                        enabled = brokerState == BrokerState.CONNECTED && !loginInFlight,
                        modifier = Modifier.fillMaxWidth().height(54.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Accent,
                            contentColor = Ink,
                            disabledContainerColor = AccentSoft.copy(alpha = 0.45f),
                            disabledContentColor = TextDim
                        )
                    ) {
                        if (loginInFlight) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = Ink,
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                strings.checkingUsername,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                        } else {
                            Text(
                                strings.loginButton,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            ConnectionPill(brokerState, strings)

            Spacer(Modifier.height(18.dp))
            Footnote(Icons.Rounded.Public, strings.loginFootnoteRelay)
            Spacer(Modifier.height(8.dp))
            Footnote(Icons.Rounded.Lock, strings.loginFootnotePrivacy)

            Spacer(Modifier.height(10.dp))
            Text(
                strings.versionLabel,
                fontSize = 10.sp,
                color = TextDim.copy(alpha = 0.55f)
            )
            Spacer(Modifier.height(2.dp))
            TextButton(onClick = onAbout) {
                Icon(
                    Icons.Rounded.Info,
                    contentDescription = null,
                    tint = Accent,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    strings.about,
                    color = Accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

// -------------------------------------------------------------------- home

@Composable
private fun HomeScreen(
    strings: Strings,
    lang: Lang,
    onLanguage: (Lang) -> Unit,
    username: String,
    displayName: String,
    users: List<OnlineUser>,
    query: String,
    onQuery: (String) -> Unit,
    brokerState: BrokerState,
    notice: Notice?,
    onRefresh: () -> Unit,
    onCall: (String) -> Unit,
    onGroupCall: (List<String>) -> Unit,
    onProfile: () -> Unit
) {
    val filtered = remember(users, query) {
        val q = query.trim()
        if (q.isEmpty()) users
        else users.filter {
            it.username.contains(q, ignoreCase = true) || it.displayName.contains(q, ignoreCase = true)
        }
    }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    val onlineUsernames = remember(users) { users.map { it.username }.toSet() }
    val maxSelectable = KhaviarCallManager.MAX_GROUP_MEMBERS - 1
    LaunchedEffect(onlineUsernames) {
        val kept = selected.filter { it in onlineUsernames }.toSet()
        if (kept.size != selected.size) selected = kept
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 18.dp)
            .padding(top = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BrandMark(40.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    strings.appName,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = TextMain,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "@$username",
                    fontSize = 11.sp,
                    color = Accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)
                )
            }
            LanguageToggle(lang, onLanguage)
            Spacer(Modifier.width(6.dp))
            IconButton(
                onClick = onProfile,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(CardBg.copy(alpha = 0.72f))
            ) {
                Icon(
                    Icons.Rounded.Person,
                    contentDescription = strings.profileDesc,
                    tint = TextMain,
                    modifier = Modifier.size(21.dp)
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    strings.usersTitle,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = TextMain
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    strings.onlineCount(users.size),
                    fontSize = 12.5.sp,
                    color = Accent
                )
            }
            IconButton(
                onClick = {
                    if (selecting) {
                        selecting = false
                        selected = emptySet()
                    } else {
                        selecting = true
                        selected = emptySet()
                    }
                },
                enabled = users.isNotEmpty(),
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(if (selecting) Accent else CardBg.copy(alpha = 0.72f))
            ) {
                Icon(
                    Icons.Rounded.Groups,
                    contentDescription = strings.groupCallIconDesc,
                    tint = when {
                        selecting -> Ink
                        users.isNotEmpty() -> Accent
                        else -> TextDim
                    },
                    modifier = Modifier.size(21.dp)
                )
            }
            Spacer(Modifier.width(8.dp))
            IconButton(
                onClick = onRefresh,
                enabled = brokerState == BrokerState.CONNECTED,
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(CardBg.copy(alpha = 0.72f))
            ) {
                Icon(
                    Icons.Rounded.Refresh,
                    contentDescription = strings.refresh,
                    tint = if (brokerState == BrokerState.CONNECTED) Accent else TextDim,
                    modifier = Modifier.size(21.dp)
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(strings.searchPlaceholder, fontSize = 14.sp) },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    IconButton(onClick = { onQuery("") }) {
                        Icon(Icons.Rounded.Close, contentDescription = strings.searchClear)
                    }
                }
            } else null,
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            textStyle = LocalTextStyle.current.copy(color = TextMain, fontSize = 14.sp),
            colors = fieldColors()
        )

        if (notice != null) {
            Spacer(Modifier.height(10.dp))
            NoticeBanner(strings.notice(notice))
        }

        if (brokerState != BrokerState.CONNECTED) {
            Spacer(Modifier.height(10.dp))
            val label = if (brokerState == BrokerState.RECONNECTING) strings.relayReconnecting else strings.relayConnecting
            NoticeBanner(label, Amber)
        }

        if (selecting) {
            Spacer(Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Accent.copy(alpha = 0.10f),
                border = BorderStroke(1.dp, Accent.copy(alpha = 0.30f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Rounded.Groups,
                        contentDescription = null,
                        tint = Accent,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        strings.selectedCount(selected.size),
                        color = TextMain,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = {
                        selecting = false
                        selected = emptySet()
                    }) {
                        Text(strings.cancel, color = Accent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        if (filtered.isEmpty()) {
            EmptyUsers(
                strings = strings,
                searching = users.isNotEmpty(),
                onRefresh = onRefresh,
                modifier = Modifier.weight(1f)
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 12.dp)
            ) {
                items(filtered, key = { it.username }) { user ->
                    UserCard(
                        strings = strings,
                        user = user,
                        selectable = selecting,
                        selected = user.username in selected,
                        onToggleSelect = {
                            selected = if (user.username in selected) {
                                selected - user.username
                            } else if (selected.size < maxSelectable) {
                                selected + user.username
                            } else {
                                selected
                            }
                        },
                        onCall = { onCall(user.username) }
                    )
                }
            }
        }

        if (selecting) {
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = {
                    val targets = selected.toList()
                    selecting = false
                    selected = emptySet()
                    onGroupCall(targets)
                },
                enabled = selected.size >= 2,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Accent,
                    contentColor = Ink,
                    disabledContainerColor = AccentSoft.copy(alpha = 0.45f),
                    disabledContentColor = TextDim
                )
            ) {
                Icon(Icons.Rounded.Groups, contentDescription = null, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(8.dp))
                Text(strings.startGroupCall(selected.size), fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
            if (selected.size < 2) {
                Spacer(Modifier.height(6.dp))
                Text(
                    strings.groupNeedTwo,
                    fontSize = 11.sp,
                    color = TextDim,
                    textAlign = TextAlign.Center
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(connectionColor(brokerState)))
            Spacer(Modifier.width(7.dp))
            Text(
                "${strings.shortConnection(brokerState)}  •  Khaviar Call 1.3.0",
                fontSize = 10.5.sp,
                color = TextDim.copy(alpha = 0.75f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun EmptyUsers(
    strings: Strings,
    searching: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(78.dp)
                .clip(CircleShape)
                .background(CardBg.copy(alpha = 0.65f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                if (searching) Icons.Rounded.Search else Icons.Rounded.Call,
                contentDescription = null,
                tint = Accent.copy(alpha = 0.78f),
                modifier = Modifier.size(34.dp)
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            if (searching) strings.noSearchTitle else strings.noUsersTitle,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = TextMain,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(6.dp))
        Text(
            if (searching) strings.noSearchBody else strings.noUsersBody,
            fontSize = 12.5.sp,
            color = TextDim,
            textAlign = TextAlign.Center,
            lineHeight = 19.sp
        )
        if (!searching) {
            Spacer(Modifier.height(12.dp))
            TextButton(onClick = onRefresh) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, tint = Accent, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text(strings.refresh, color = Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun UserCard(
    strings: Strings,
    user: OnlineUser,
    selectable: Boolean,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onCall: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = if (selected) Accent.copy(alpha = 0.14f) else CardBg.copy(alpha = 0.92f),
        border = BorderStroke(
            1.dp,
            if (selected) Accent.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.06f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .then(if (selectable) Modifier.clickable(onClick = onToggleSelect) else Modifier)
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(avatarColors(user.username))),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    initialOf(user.displayName, user.username),
                    color = Ink,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        user.displayName,
                        color = TextMain,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(Modifier.width(6.dp))
                    Box(Modifier.size(8.dp).clip(CircleShape).background(Online))
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    "@${user.username}",
                    color = TextDim,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)
                )
            }
            Spacer(Modifier.width(8.dp))
            if (selectable) {
                Icon(
                    if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                    contentDescription = strings.groupCallIconDesc,
                    tint = if (selected) Accent else TextDim,
                    modifier = Modifier.size(26.dp)
                )
            } else {
                Button(
                    onClick = onCall,
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Ink),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    modifier = Modifier.height(40.dp)
                ) {
                    Icon(Icons.Rounded.Call, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(strings.call, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

// ------------------------------------------------------------------ overlays

@Composable
private fun CallOverlay(
    call: CallInfo,
    strings: Strings,
    myUsername: String,
    audioLevel: Float,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onHangup: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit
) {
    val incomingRinging = call.direction == CallDirection.INCOMING && call.phase == CallPhase.RINGING
    val ending = call.phase == CallPhase.ENDED
    val gradient = when {
        incomingRinging -> listOf(Color(0xFF062A24), Color(0xFF0B3A33), BgDeep)
        ending -> listOf(Color(0xFF0A1C20), Color(0xFF0C2A2F), BgDeep)
        else -> listOf(Color(0xFF071E27), Color(0xFF0C343D), BgDeep)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(gradient))
            .pointerInput(call.callId) { detectTapGestures { } }
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 18.dp)
    ) {
        if (call.isGroup) {
            GroupCallBody(
                call = call,
                strings = strings,
                myUsername = myUsername,
                onAccept = onAccept,
                onDecline = onDecline,
                onHangup = onHangup,
                onToggleMute = onToggleMute,
                onToggleSpeaker = onToggleSpeaker
            )
        } else {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(Modifier.height(10.dp))
                CallTopLabel(call = call, strings = strings)
                Spacer(Modifier.weight(1f))
                PulseAvatar(call = call, audioLevel = audioLevel)
                Spacer(Modifier.height(20.dp))
                Text(
                    call.peerName,
                    fontSize = 27.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = TextMain,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(5.dp))
                Text(
                    "@${call.peerUsername}",
                    fontSize = 13.5.sp,
                    color = TextDim,
                    textAlign = TextAlign.Center,
                    style = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)
                )
                Spacer(Modifier.height(16.dp))
                CallStatusBlock(call = call, strings = strings)
                Spacer(Modifier.weight(1f))
                CallControls(
                    call = call,
                    strings = strings,
                    onAccept = onAccept,
                    onDecline = onDecline,
                    onHangup = onHangup,
                    onToggleMute = onToggleMute,
                    onToggleSpeaker = onToggleSpeaker
                )
                Spacer(Modifier.height(10.dp))
            }
        }
    }
}

@Composable
private fun GroupCallBody(
    call: CallInfo,
    strings: Strings,
    myUsername: String,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onHangup: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit
) {
    val incomingRinging = call.direction == CallDirection.INCOMING && call.phase == CallPhase.RINGING
    val hostUsername = if (call.direction == CallDirection.INCOMING) call.peerUsername else myUsername
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(10.dp))
        GroupCallTopLabel(call = call, strings = strings)
        Spacer(Modifier.height(16.dp))

        Box(
            modifier = Modifier
                .size(76.dp)
                .shadow(18.dp, CircleShape)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(Color(0xFF7CF4E2), Accent, AccentDeep))),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.Groups,
                contentDescription = null,
                tint = Ink,
                modifier = Modifier.size(38.dp)
            )
        }
        Spacer(Modifier.height(12.dp))

        when (call.phase) {
            CallPhase.ENDED -> {
                Text(
                    strings.endReason(call.endReason),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = Coral,
                    textAlign = TextAlign.Center,
                    lineHeight = 24.sp
                )
                if (call.endReason == EndReason.DIRECT_CONNECTION_FAILED && call.mediaError != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        strings.mediaError(call.mediaError),
                        fontSize = 11.5.sp,
                        color = TextDim,
                        textAlign = TextAlign.Center,
                        lineHeight = 17.sp
                    )
                }
            }
            CallPhase.RINGING -> {
                if (incomingRinging) {
                    Text(
                        strings.groupInviteSubtitle(call.peerName),
                        fontSize = 14.5.sp,
                        color = TextMain,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        lineHeight = 22.sp
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            color = Accent,
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            strings.groupRingingCount(call.pendingInvites),
                            fontSize = 14.sp,
                            color = TextMain,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    strings.groupMemberCount(call.members.size),
                    fontSize = 12.sp,
                    color = TextDim
                )
            }
            CallPhase.CONNECTED -> {
                CallTimer(call)
                Spacer(Modifier.height(2.dp))
                Text(
                    strings.groupConnectedCount(call.joinedCount),
                    fontSize = 12.5.sp,
                    color = Accent,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(3.dp))
                MediaStateLine(call = call, strings = strings)
                if (call.muted) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        strings.mute,
                        fontSize = 11.5.sp,
                        color = Amber,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            call.members.chunked(2).forEach { rowMembers ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowMembers.forEach { member ->
                        GroupMemberCard(
                            member = member,
                            strings = strings,
                            isSelf = member.username == myUsername,
                            isHost = member.username == hostUsername,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (rowMembers.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }

        if (call.phase == CallPhase.CONNECTED) {
            Spacer(Modifier.height(8.dp))
            Text(
                strings.webrtcConnectedHint,
                fontSize = 10.sp,
                color = TextDim.copy(alpha = 0.75f),
                textAlign = TextAlign.Center,
                lineHeight = 14.sp
            )
        }
        Spacer(Modifier.height(10.dp))
        CallControls(
            call = call,
            strings = strings,
            onAccept = onAccept,
            onDecline = onDecline,
            onHangup = onHangup,
            onToggleMute = onToggleMute,
            onToggleSpeaker = onToggleSpeaker
        )
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun GroupCallTopLabel(call: CallInfo, strings: Strings) {
    val incomingRinging = call.direction == CallDirection.INCOMING && call.phase == CallPhase.RINGING
    val color = when {
        incomingRinging -> Amber
        call.phase == CallPhase.ENDED -> TextDim
        else -> Accent
    }
    val label = when {
        call.phase == CallPhase.ENDED -> strings.groupCallEnded
        incomingRinging -> strings.groupIncomingTitle
        call.phase == CallPhase.RINGING -> strings.groupOutgoingTitle
        else -> strings.groupCall
    }
    Surface(
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.25f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(8.dp))
            Text(label, color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun GroupMemberCard(
    member: CallMember,
    strings: Strings,
    isSelf: Boolean,
    isHost: Boolean,
    modifier: Modifier = Modifier
) {
    val joined = member.state == GroupMemberState.JOINED
    val dimmed = member.state == GroupMemberState.DECLINED ||
        member.state == GroupMemberState.BUSY ||
        member.state == GroupMemberState.LEFT ||
        member.state == GroupMemberState.MISSED
    val stateColor = when (member.state) {
        GroupMemberState.JOINED -> Online
        GroupMemberState.INVITED -> Amber
        GroupMemberState.DECLINED, GroupMemberState.BUSY -> Coral
        GroupMemberState.LEFT, GroupMemberState.MISSED -> TextDim
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = if (joined) Accent.copy(alpha = 0.10f) else CardBg.copy(alpha = 0.88f),
        border = BorderStroke(
            1.dp,
            if (joined) Accent.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.06f)
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .graphicsLayer { alpha = if (dimmed) 0.45f else 1f }
                    .clip(CircleShape)
                    .background(Brush.linearGradient(avatarColors(member.username))),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    initialOf(member.displayName, member.username),
                    color = Ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (isSelf) "${member.displayName} (${strings.you})" else member.displayName,
                    color = TextMain,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(stateColor))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        if (isHost) {
                            "${strings.groupHost} • ${strings.memberState(member.state)}"
                        } else {
                            strings.memberState(member.state)
                        },
                        color = stateColor,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun CallTopLabel(call: CallInfo, strings: Strings) {
    val incomingRinging = call.direction == CallDirection.INCOMING && call.phase == CallPhase.RINGING
    val color = when {
        incomingRinging -> Amber
        call.phase == CallPhase.ENDED -> TextDim
        else -> Accent
    }
    val label = when {
        call.phase == CallPhase.ENDED -> strings.callEnded
        incomingRinging -> strings.incomingCallTitle
        call.phase == CallPhase.RINGING -> strings.outgoingCallTitle
        else -> strings.connectedTitle
    }
    Surface(
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.25f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(8.dp))
            Text(label, color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun PulseAvatar(call: CallInfo, audioLevel: Float) {
    val incomingRinging = call.direction == CallDirection.INCOMING && call.phase == CallPhase.RINGING
    val ringColor = if (incomingRinging) Amber else Accent
    val transition = rememberInfiniteTransition(label = "callPulse")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse"
    )
    val breath by transition.animateFloat(
        initialValue = 0.98f,
        targetValue = 1.025f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1300, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breath"
    )
    val level = if (call.muted) 0f else audioLevel.coerceIn(0f, 1f)
    val active = call.phase != CallPhase.ENDED

    Box(modifier = Modifier.size(248.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (active) {
                for (k in 0..2) {
                    val p = (pulse + k / 3f) % 1f
                    val radius = size.minDimension * (0.30f + 0.20f * p)
                    val baseAlpha = if (call.phase == CallPhase.CONNECTED) 0.34f else 0.5f
                    drawCircle(
                        color = ringColor.copy(alpha = (1f - p) * baseAlpha),
                        radius = radius,
                        style = Stroke(width = 2.dp.toPx() * (1f - p * 0.5f))
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .size(118.dp)
                .graphicsLayer {
                    val scale = if (call.phase == CallPhase.CONNECTED) breath * (1f + level * 0.08f) else 1f
                    scaleX = scale
                    scaleY = scale
                    alpha = if (call.phase == CallPhase.ENDED) 0.55f else 1f
                }
                .shadow(24.dp, CircleShape)
                .clip(CircleShape)
                .background(Brush.linearGradient(avatarColors(call.peerUsername))),
            contentAlignment = Alignment.Center
        ) {
            Text(
                initialOf(call.peerName, call.peerUsername),
                color = Ink,
                fontSize = 46.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }
    }
}

@Composable
private fun CallStatusBlock(call: CallInfo, strings: Strings) {
    when (call.phase) {
        CallPhase.ENDED -> {
            Text(
                strings.endReason(call.endReason),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = Coral,
                textAlign = TextAlign.Center,
                lineHeight = 24.sp
            )
        }
        CallPhase.RINGING -> {
            if (call.direction == CallDirection.INCOMING) {
                Text(
                    strings.incomingSubtitle(call.peerName),
                    fontSize = 15.sp,
                    color = TextMain.copy(alpha = 0.92f),
                    textAlign = TextAlign.Center,
                    lineHeight = 23.sp
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    strings.tagline,
                    fontSize = 12.sp,
                    color = TextDim,
                    textAlign = TextAlign.Center
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = Accent,
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(9.dp))
                    Text(
                        strings.outgoingCallTitle,
                        fontSize = 15.sp,
                        color = TextMain,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(strings.outgoingCallHint, fontSize = 12.5.sp, color = TextDim)
            }
        }
        CallPhase.CONNECTED -> {
            CallTimer(call)
            Spacer(Modifier.height(4.dp))
            MediaStateLine(call = call, strings = strings)
            Spacer(Modifier.height(4.dp))
            if (call.muted) {
                Text(strings.mute, fontSize = 12.sp, color = Amber, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(3.dp))
            }
            Text(
                strings.callingTimerHint,
                fontSize = 10.5.sp,
                color = TextDim.copy(alpha = 0.75f),
                textAlign = TextAlign.Center,
                lineHeight = 15.sp
            )
        }
    }
}

@Composable
private fun MediaStateLine(call: CallInfo, strings: Strings) {
    val text: String
    val color: Color
    when (call.mediaState) {
        MediaConnectionState.CONNECTED -> {
            text = strings.webrtcPath(call.mediaPath)
            color = Online
        }
        MediaConnectionState.RECONNECTING -> {
            text = strings.webrtcReconnecting
            color = Amber
        }
        MediaConnectionState.FAILED -> {
            text = strings.mediaError(call.mediaError)
            color = Coral
        }
        else -> {
            text = strings.webrtcConnecting
            color = Amber
        }
    }
    Text(
        text,
        fontSize = 11.5.sp,
        color = color,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        lineHeight = 16.sp
    )
}

@Composable
private fun CallTimer(call: CallInfo) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(call.callId, call.phase) {
        while (true) {
            now = System.currentTimeMillis()
            delay(500)
        }
    }
    val elapsedSeconds = ((now - call.connectedAt).coerceAtLeast(0L)) / 1000L
    val text = String.format(Locale.US, "%02d:%02d", elapsedSeconds / 60L, elapsedSeconds % 60L)
    Text(
        text,
        fontSize = 34.sp,
        fontWeight = FontWeight.ExtraBold,
        color = TextMain,
        letterSpacing = 1.5.sp,
        style = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)
    )
}

@Composable
private fun CallControls(
    call: CallInfo,
    strings: Strings,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onHangup: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit
) {
    when {
        call.phase == CallPhase.ENDED -> {
            Spacer(Modifier.height(92.dp))
        }
        call.phase == CallPhase.RINGING && call.direction == CallDirection.INCOMING -> {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CallControlButton(
                    icon = Icons.Rounded.CallEnd,
                    label = strings.decline,
                    contentDesc = strings.decline,
                    background = Danger,
                    iconTint = Color.White,
                    size = 68.dp,
                    onClick = onDecline
                )
                CallControlButton(
                    icon = Icons.Rounded.Call,
                    label = strings.accept,
                    contentDesc = strings.accept,
                    background = Online,
                    iconTint = Ink,
                    size = 68.dp,
                    onClick = onAccept
                )
            }
        }
        call.phase == CallPhase.RINGING -> {
            CallControlButton(
                icon = Icons.Rounded.CallEnd,
                label = strings.endCall,
                contentDesc = strings.endCall,
                background = Danger,
                iconTint = Color.White,
                size = 70.dp,
                onClick = onHangup
            )
        }
        else -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CallControlButton(
                    icon = if (call.muted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                    label = if (call.muted) strings.unmute else strings.mute,
                    contentDesc = strings.muteDesc,
                    background = if (call.muted) TextMain else Color.White.copy(alpha = 0.09f),
                    iconTint = if (call.muted) Ink else TextMain,
                    size = 60.dp,
                    onClick = onToggleMute
                )
                CallControlButton(
                    icon = Icons.Rounded.CallEnd,
                    label = strings.endCall,
                    contentDesc = strings.endCall,
                    background = Danger,
                    iconTint = Color.White,
                    size = 70.dp,
                    onClick = onHangup
                )
                CallControlButton(
                    icon = Icons.Rounded.VolumeUp,
                    label = if (call.speakerOn) strings.speakerStateOn() else strings.speakerStateOff(),
                    contentDesc = strings.speakerDesc,
                    background = if (call.speakerOn) Accent else Color.White.copy(alpha = 0.09f),
                    iconTint = if (call.speakerOn) Ink else TextMain,
                    size = 60.dp,
                    onClick = onToggleSpeaker
                )
            }
        }
    }
}

@Composable
private fun CallControlButton(
    icon: ImageVector,
    label: String,
    contentDesc: String,
    background: Color,
    iconTint: Color,
    size: Dp,
    onClick: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(background)
                .border(1.dp, Color.White.copy(alpha = 0.08f), CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon,
                contentDescription = contentDesc,
                tint = iconTint,
                modifier = Modifier.size(size * 0.42f)
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            label,
            color = TextDim,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

// ------------------------------------------------------------------ dialogs

private const val DEVELOPER_EMAIL = "sarbazvatan1136@gmail.com"

@Composable
private fun ProfileDialog(
    strings: Strings,
    lang: Lang,
    username: String,
    displayName: String,
    onLanguage: (Lang) -> Unit,
    onAbout: () -> Unit,
    onCloud: () -> Unit,
    onDismiss: () -> Unit,
    onLogout: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardBg,
        shape = RoundedCornerShape(26.dp),
        title = {
            Text(strings.profileTitle, color = TextMain, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp)
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(70.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(avatarColors(username))),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        initialOf(displayName, username),
                        color = Ink,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    displayName,
                    color = TextMain,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    "@$username",
                    color = Accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    style = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)
                )
                Spacer(Modifier.height(14.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = BgTop.copy(alpha = 0.6f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.06f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            strings.profileReserved(username),
                            color = TextDim,
                            fontSize = 11.5.sp,
                            textAlign = TextAlign.Center,
                            lineHeight = 17.sp
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(strings.languageLabel, color = TextDim, fontSize = 11.sp)
                        Spacer(Modifier.height(6.dp))
                        LanguageToggle(lang, onLanguage)
                    }
                }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onCloud) {
                    Icon(
                        Icons.Rounded.Cloud,
                        contentDescription = null,
                        tint = Accent,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(strings.cloudAccount, color = Accent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
                TextButton(onClick = onAbout) {
                    Icon(
                        Icons.Rounded.Info,
                        contentDescription = null,
                        tint = Accent,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(strings.about, color = Accent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onLogout) {
                Icon(Icons.Rounded.Logout, contentDescription = null, tint = Coral, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text(strings.logout, color = Coral, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.close, color = Accent, fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
private fun AboutDialog(
    strings: Strings,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardBg,
        shape = RoundedCornerShape(26.dp),
        title = {
            Text(strings.aboutTitle, color = TextMain, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp)
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                BrandMark(64.dp)
                Spacer(Modifier.height(10.dp))
                Text(
                    strings.appName,
                    color = TextMain,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(2.dp))
                Text(strings.versionLabel, color = TextDim, fontSize = 12.sp)
                Spacer(Modifier.height(12.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = BgTop.copy(alpha = 0.6f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.06f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        strings.aboutBody,
                        color = TextDim,
                        fontSize = 12.5.sp,
                        lineHeight = 20.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(12.dp)
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(strings.aboutDeveloperLabel, color = TextDim, fontSize = 11.sp)
                Spacer(Modifier.height(6.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Accent.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, Accent.copy(alpha = 0.30f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    try {
                                        val intent = Intent(
                                            Intent.ACTION_SENDTO,
                                            Uri.parse("mailto:$DEVELOPER_EMAIL")
                                        ).apply {
                                            putExtra(Intent.EXTRA_SUBJECT, strings.appName)
                                        }
                                        context.startActivity(intent)
                                    } catch (_: Throwable) {
                                        Toast.makeText(
                                            context,
                                            strings.aboutNoEmailApp,
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                                .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Rounded.Email,
                                contentDescription = null,
                                tint = Accent,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                DEVELOPER_EMAIL,
                                color = TextMain,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)
                            )
                            IconButton(onClick = {
                                try {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    clipboard?.setPrimaryClip(ClipData.newPlainText("email", DEVELOPER_EMAIL))
                                    Toast.makeText(context, strings.aboutEmailCopied, Toast.LENGTH_SHORT).show()
                                } catch (_: Throwable) {
                                }
                            }) {
                                Icon(
                                    Icons.Rounded.ContentCopy,
                                    contentDescription = strings.aboutCopyEmail,
                                    tint = Accent,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    strings.aboutEmailHint,
                    color = TextDim.copy(alpha = 0.8f),
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center,
                    lineHeight = 16.sp
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.close, color = Accent, fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
private fun CloudTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    isPassword: Boolean = false,
    imeAction: ImeAction = ImeAction.Next
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        label = { Text(label, fontSize = 12.sp) },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (isPassword) KeyboardType.Password else KeyboardType.Ascii,
            imeAction = imeAction
        ),
        textStyle = LocalTextStyle.current.copy(color = TextMain, fontSize = 13.5.sp),
        colors = fieldColors()
    )
}

@Composable
private fun CloudUserRow(
    strings: Strings,
    user: CloudUser,
    trailing: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = BgTop.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.06f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(avatarColors(user.username))),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    initialOf(user.displayName, user.username),
                    color = Ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    user.displayName,
                    color = TextMain,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (user.online) Online else TextDim)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        "@${user.username}",
                        color = TextDim,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (user.online) strings.cloudOnline else strings.cloudOffline,
                        color = if (user.online) Online else TextDim,
                        fontSize = 10.sp
                    )
                }
                Text(
                    user.uuid,
                    color = TextDim.copy(alpha = 0.65f),
                    fontSize = 9.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)
                )
            }
            Spacer(Modifier.width(4.dp))
            trailing()
        }
    }
}

@Composable
private fun CloudAccountDialog(
    strings: Strings,
    onDismiss: () -> Unit,
    debugUser: String? = null,
    debugPass: String? = null,
    debugRegister: Boolean = false,
    debugSkipRecovery: Boolean = false
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val api = remember { CloudApiClient() }
    val tokenStore = remember { CloudTokenStore(context) }
    val deviceUuid = remember { CloudDeviceIdentity.deviceUuid(context) }
    val deviceName = remember { CloudDeviceIdentity.deviceName() }

    var token by remember { mutableStateOf<String?>(tokenStore.loadToken()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var user by remember { mutableStateOf<CloudUser?>(null) }
    var devices by remember { mutableStateOf<List<CloudDevice>>(emptyList()) }
    var contacts by remember { mutableStateOf<List<CloudContact>>(emptyList()) }
    var blocks by remember { mutableStateOf<List<CloudBlock>>(emptyList()) }
    var recoveryCodes by remember { mutableStateOf<List<String>?>(null) }

    var authMode by remember { mutableStateOf(0) } // 0 login, 1 register, 2 recover
    var username by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var recoveryCode by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<CloudUser>?>(null) }

    fun launchCloud(work: suspend () -> Unit) {
        if (loading) return
        loading = true
        error = null
        scope.launch {
            try {
                work()
            } catch (e: CloudApiException) {
                error = e.message ?: strings.cloudNetworkError
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                error = strings.cloudNetworkError
            } finally {
                loading = false
            }
        }
    }

    suspend fun refreshAll(t: String) {
        val (u, d) = api.me(t)
        user = u
        devices = d
        contacts = api.contacts(t)
        blocks = api.blocks(t)
    }

    val copyText: (String) -> Unit = { value ->
        try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("khaviar", value))
            Toast.makeText(context, strings.cloudCopied, Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
        }
    }

    LaunchedEffect(token) {
        val t = token
        if (t != null) {
            launchCloud {
                try {
                    refreshAll(t)
                } catch (e: CloudApiException) {
                    if (e.statusCode == 401) {
                        tokenStore.clear()
                        token = null
                        error = null
                        return@launchCloud
                    }
                    throw e
                }
            }
        } else {
            user = null
            devices = emptyList()
            contacts = emptyList()
            blocks = emptyList()
            results = null
        }
    }

    LaunchedEffect(token) {
        val t = token ?: return@LaunchedEffect
        while (true) {
            try {
                api.heartbeat(t, deviceUuid)
            } catch (_: Exception) {
            }
            delay(20_000)
        }
    }

    // Debug-build-only automation for on-device end-to-end checks of the cloud API.
    var debugAutoHandled by remember { mutableStateOf(false) }
    LaunchedEffect(debugUser, debugPass) {
        if (debugAutoHandled || token != null || debugUser.isNullOrBlank() || debugPass.isNullOrBlank()) {
            return@LaunchedEffect
        }
        debugAutoHandled = true
        val uname = KhaviarCallManager.normalizeUsername(debugUser)
        launchCloud {
            val session = try {
                api.login(uname, debugPass, deviceUuid, deviceName)
            } catch (e: CloudApiException) {
                if (debugRegister && e.statusCode == 422) {
                    api.register(uname, "Debug User", debugPass, deviceUuid, deviceName)
                } else {
                    throw e
                }
            }
            tokenStore.saveToken(session.token)
            user = session.user
            recoveryCodes = if (debugSkipRecovery) null else session.recoveryCodes.ifEmpty { null }
            token = session.token
            refreshAll(session.token)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardBg,
        shape = RoundedCornerShape(26.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.Cloud,
                    contentDescription = null,
                    tint = Accent,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    strings.cloudTitle,
                    color = TextMain,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 18.sp
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 500.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    strings.cloudSubtitle,
                    color = TextDim,
                    fontSize = 11.5.sp,
                    lineHeight = 17.sp
                )
                Spacer(Modifier.height(10.dp))

                when {
                    recoveryCodes != null -> {
                        val codes = recoveryCodes.orEmpty()
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = Amber.copy(alpha = 0.10f),
                            border = BorderStroke(1.dp, Amber.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text(
                                    strings.cloudRecoveryTitle,
                                    color = Amber,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.5.sp
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    strings.cloudRecoveryWarning,
                                    color = TextDim,
                                    fontSize = 11.sp,
                                    lineHeight = 16.sp
                                )
                                Spacer(Modifier.height(8.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    codes.forEach { code ->
                                        Text(
                                            code,
                                            color = TextMain,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            style = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)
                                        )
                                    }
                                }
                                TextButton(onClick = { copyText(codes.joinToString("\n")) }) {
                                    Icon(
                                        Icons.Rounded.ContentCopy,
                                        contentDescription = null,
                                        tint = Accent,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        strings.cloudCopy,
                                        color = Accent,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = { recoveryCodes = null },
                            modifier = Modifier.fillMaxWidth().height(46.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Ink)
                        ) {
                            Text(strings.cloudRecoveryConfirm, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                        }
                    }

                    token == null -> {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            listOf(strings.cloudLoginTab, strings.cloudRegisterTab, strings.cloudRecoverTab)
                                .forEachIndexed { idx, label ->
                                    val active = authMode == idx
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = if (active) Accent else BgTop.copy(alpha = 0.6f),
                                        border = BorderStroke(
                                            1.dp,
                                            if (active) Accent else Color.White.copy(alpha = 0.08f)
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(50))
                                            .clickable {
                                                authMode = idx
                                                error = null
                                            }
                                    ) {
                                        Text(
                                            label,
                                            color = if (active) Ink else TextDim,
                                            fontSize = 11.5.sp,
                                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.padding(vertical = 8.dp)
                                        )
                                    }
                                }
                        }
                        Spacer(Modifier.height(10.dp))
                        if (authMode == 2) {
                            CloudTextField(
                                value = recoveryCode,
                                onValueChange = { recoveryCode = it.take(64) },
                                label = strings.cloudRecoveryCode
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                        CloudTextField(
                            value = username,
                            onValueChange = { raw ->
                                username = KhaviarCallManager.normalizeUsername(raw).filter {
                                    (it in 'a'..'z') || (it in '0'..'9') || it == '_'
                                }.take(20)
                            },
                            label = strings.cloudUsername
                        )
                        if (authMode == 1) {
                            Spacer(Modifier.height(6.dp))
                            CloudTextField(
                                value = displayName,
                                onValueChange = { raw ->
                                    displayName = raw.filter { !it.isISOControl() }.take(32)
                                },
                                label = strings.cloudDisplayName
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        CloudTextField(
                            value = password,
                            onValueChange = { password = it.take(128) },
                            label = if (authMode == 2) strings.cloudNewPassword else strings.cloudPassword,
                            isPassword = true
                        )
                        if (authMode != 0) {
                            Spacer(Modifier.height(6.dp))
                            CloudTextField(
                                value = confirmPassword,
                                onValueChange = { confirmPassword = it.take(128) },
                                label = strings.cloudConfirmPassword,
                                isPassword = true,
                                imeAction = ImeAction.Done
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = {
                                if (loading) return@Button
                                val uname = KhaviarCallManager.normalizeUsername(username)
                                if (!KhaviarCallManager.USERNAME_REGEX.matches(uname)) {
                                    error = strings.loginError(LoginError.INVALID_USERNAME)
                                    return@Button
                                }
                                if (authMode == 0) {
                                    if (password.isEmpty()) {
                                        error = strings.cloudFillRequired
                                        return@Button
                                    }
                                    launchCloud {
                                        val session = api.login(uname, password, deviceUuid, deviceName)
                                        tokenStore.saveToken(session.token)
                                        username = ""
                                        password = ""
                                        user = session.user
                                        token = session.token
                                        refreshAll(session.token)
                                    }
                                } else {
                                    if (authMode == 2 && recoveryCode.isBlank()) {
                                        error = strings.cloudFillRequired
                                        return@Button
                                    }
                                    if (password.length < 8) {
                                        error = strings.cloudPasswordTooShort
                                        return@Button
                                    }
                                    if (password != confirmPassword) {
                                        error = strings.cloudPasswordMismatch
                                        return@Button
                                    }
                                    launchCloud {
                                        val session = if (authMode == 1) {
                                            api.register(
                                                uname,
                                                displayName.trim().ifBlank { uname },
                                                password,
                                                deviceUuid,
                                                deviceName
                                            )
                                        } else {
                                            api.recover(
                                                uname,
                                                recoveryCode.trim(),
                                                password,
                                                deviceUuid,
                                                deviceName
                                            )
                                        }
                                        tokenStore.saveToken(session.token)
                                        username = ""
                                        displayName = ""
                                        password = ""
                                        confirmPassword = ""
                                        recoveryCode = ""
                                        user = session.user
                                        recoveryCodes = session.recoveryCodes.ifEmpty { null }
                                        token = session.token
                                        refreshAll(session.token)
                                    }
                                }
                            },
                            enabled = !loading,
                            modifier = Modifier.fillMaxWidth().height(50.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Accent,
                                contentColor = Ink,
                                disabledContainerColor = AccentSoft.copy(alpha = 0.45f),
                                disabledContentColor = TextDim
                            )
                        ) {
                            Text(
                                when (authMode) {
                                    0 -> strings.cloudLoginButton
                                    1 -> strings.cloudRegisterButton
                                    else -> strings.cloudRecoverButton
                                },
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.5.sp
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            strings.cloudAuthHint,
                            color = TextDim.copy(alpha = 0.8f),
                            fontSize = 10.5.sp,
                            lineHeight = 15.sp
                        )
                    }

                    user != null -> {
                        val me = user!!
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = BgTop.copy(alpha = 0.55f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.06f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(CircleShape)
                                            .background(Brush.linearGradient(avatarColors(me.username))),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            initialOf(me.displayName, me.username),
                                            color = Ink,
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.ExtraBold
                                        )
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            me.displayName,
                                            color = TextMain,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                "@${me.username}",
                                                color = Accent,
                                                fontSize = 12.sp,
                                                style = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Box(
                                                Modifier
                                                    .size(6.dp)
                                                    .clip(CircleShape)
                                                    .background(if (me.online) Online else TextDim)
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text(
                                                if (me.online) strings.cloudOnline else strings.cloudOffline,
                                                color = if (me.online) Online else TextDim,
                                                fontSize = 10.5.sp
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                CloudIdLine(strings.cloudUserId, me.uuid, strings, copyText)
                                Spacer(Modifier.height(4.dp))
                                CloudIdLine(strings.cloudDeviceId, deviceUuid, strings, copyText)
                                Spacer(Modifier.height(8.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(onClick = {
                                        val t = token ?: return@TextButton
                                        launchCloud { refreshAll(t) }
                                    }) {
                                        Icon(
                                            Icons.Rounded.Refresh,
                                            contentDescription = null,
                                            tint = Accent,
                                            modifier = Modifier.size(17.dp)
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        Text(strings.cloudRefresh, color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                    Spacer(Modifier.weight(1f))
                                    TextButton(onClick = {
                                        val t = token
                                        launchCloud {
                                            if (t != null) {
                                                try {
                                                    api.logout(t)
                                                } catch (_: Throwable) {
                                                }
                                            }
                                            tokenStore.clear()
                                            token = null
                                            user = null
                                            devices = emptyList()
                                            contacts = emptyList()
                                            blocks = emptyList()
                                            results = null
                                        }
                                    }) {
                                        Icon(
                                            Icons.Rounded.Logout,
                                            contentDescription = null,
                                            tint = Coral,
                                            modifier = Modifier.size(17.dp)
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        Text(strings.cloudLogout, color = Coral, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))

                        CloudSectionTitle(Icons.Rounded.Devices, "${strings.cloudDevices} (${devices.size})")
                        Spacer(Modifier.height(6.dp))
                        devices.forEach { device ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = BgTop.copy(alpha = 0.45f),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.05f)),
                                modifier = Modifier.fillMaxWidth().padding(bottom = 5.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            device.name + if (device.isCurrent) " (${strings.cloudThisDevice})" else "",
                                            color = TextMain,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            "${device.platform} • ${device.uuid}",
                                            color = TextDim.copy(alpha = 0.8f),
                                            fontSize = 9.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)
                                        )
                                    }
                                    Box(
                                        Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(if (device.online) Online else TextDim)
                                    )
                                    if (!device.isCurrent) {
                                        Spacer(Modifier.width(4.dp))
                                        IconButton(
                                            onClick = {
                                                val t = token ?: return@IconButton
                                                launchCloud {
                                                    api.revokeDevice(t, device.uuid)
                                                    devices = api.devices(t)
                                                }
                                            },
                                            modifier = Modifier.size(34.dp)
                                        ) {
                                            Icon(
                                                Icons.Rounded.Delete,
                                                contentDescription = strings.cloudRevoke,
                                                tint = Coral,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(8.dp))
                        CloudSectionTitle(Icons.Rounded.Search, strings.cloudSearchTitle)
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CloudTextField(
                                value = query,
                                onValueChange = { query = it.take(64) },
                                label = strings.cloudSearchHint,
                                modifier = Modifier.weight(1f),
                                imeAction = ImeAction.Search
                            )
                            Spacer(Modifier.width(6.dp))
                            Button(
                                onClick = {
                                    val t = token ?: return@Button
                                    launchCloud { results = api.search(t, query.trim()) }
                                },
                                enabled = query.trim().length >= 2 && !loading,
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Ink),
                                modifier = Modifier.height(52.dp)
                            ) {
                                Text(strings.cloudSearchButton, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        results?.let { list ->
                            Spacer(Modifier.height(6.dp))
                            if (list.isEmpty()) {
                                Text(strings.cloudNoResults, color = TextDim, fontSize = 11.5.sp)
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    list.forEach { found ->
                                        val already = contacts.any { it.user.uuid == found.uuid }
                                        CloudUserRow(strings, found) {
                                            if (!already) {
                                                IconButton(
                                                    onClick = {
                                                        val t = token ?: return@IconButton
                                                        launchCloud {
                                                            api.addContact(t, found.uuid)
                                                            contacts = api.contacts(t)
                                                        }
                                                    },
                                                    modifier = Modifier.size(36.dp)
                                                ) {
                                                    Icon(
                                                        Icons.Rounded.PersonAdd,
                                                        contentDescription = strings.cloudAddContact,
                                                        tint = Accent,
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                }
                                            }
                                            IconButton(
                                                onClick = {
                                                    val t = token ?: return@IconButton
                                                    launchCloud {
                                                        api.block(t, found.uuid)
                                                        contacts = api.contacts(t)
                                                        blocks = api.blocks(t)
                                                        results = results?.filter { it.uuid != found.uuid }
                                                    }
                                                },
                                                modifier = Modifier.size(36.dp)
                                            ) {
                                                Icon(
                                                    Icons.Rounded.Block,
                                                    contentDescription = strings.cloudBlock,
                                                    tint = Coral,
                                                    modifier = Modifier.size(19.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        CloudSectionTitle(Icons.Rounded.Groups, "${strings.cloudContacts} (${contacts.size})")
                        Spacer(Modifier.height(6.dp))
                        if (contacts.isEmpty()) {
                            Text(strings.cloudNoContacts, color = TextDim, fontSize = 11.5.sp)
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                contacts.forEach { contact ->
                                    CloudUserRow(
                                        strings,
                                        contact.user.copy(displayName = contact.alias ?: contact.user.displayName)
                                    ) {
                                        IconButton(
                                            onClick = {
                                                val t = token ?: return@IconButton
                                                launchCloud {
                                                    api.block(t, contact.user.uuid)
                                                    contacts = api.contacts(t)
                                                    blocks = api.blocks(t)
                                                }
                                            },
                                            modifier = Modifier.size(36.dp)
                                        ) {
                                            Icon(
                                                Icons.Rounded.Block,
                                                contentDescription = strings.cloudBlock,
                                                tint = Coral,
                                                modifier = Modifier.size(19.dp)
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                val t = token ?: return@IconButton
                                                launchCloud {
                                                    api.removeContact(t, contact.user.uuid)
                                                    contacts = api.contacts(t)
                                                }
                                            },
                                            modifier = Modifier.size(36.dp)
                                        ) {
                                            Icon(
                                                Icons.Rounded.Delete,
                                                contentDescription = strings.cloudRemoveContact,
                                                tint = TextDim,
                                                modifier = Modifier.size(19.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        CloudSectionTitle(Icons.Rounded.Block, "${strings.cloudBlocked} (${blocks.size})")
                        Spacer(Modifier.height(6.dp))
                        if (blocks.isEmpty()) {
                            Text(strings.cloudNoBlocked, color = TextDim, fontSize = 11.5.sp)
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                blocks.forEach { block ->
                                    CloudUserRow(strings, block.user) {
                                        TextButton(onClick = {
                                            val t = token ?: return@TextButton
                                            launchCloud {
                                                api.unblock(t, block.user.uuid)
                                                blocks = api.blocks(t)
                                            }
                                        }) {
                                            Text(
                                                strings.cloudUnblock,
                                                color = Accent,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        Text(
                            if (loading) strings.cloudLoading else strings.cloudAuthHint,
                            color = TextDim,
                            fontSize = 12.sp
                        )
                    }
                }

                if (error != null) {
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Coral.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, Coral.copy(alpha = 0.3f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = Coral,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(Modifier.width(7.dp))
                            Text(
                                error.orEmpty(),
                                color = TextMain,
                                fontSize = 11.5.sp,
                                lineHeight = 17.sp
                            )
                        }
                    }
                }

                if (loading) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            color = Accent,
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(strings.cloudLoading, color = TextDim, fontSize = 11.5.sp)
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    "${strings.cloudServerLabel}: ${BuildConfig.API_BASE_URL}",
                    color = TextDim.copy(alpha = 0.65f),
                    fontSize = 9.5.sp,
                    style = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.close, color = Accent, fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
private fun CloudSectionTitle(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = Accent, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun CloudIdLine(
    label: String,
    value: String,
    strings: Strings,
    onCopy: (String) -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, color = TextDim, fontSize = 10.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                value,
                color = TextMain,
                fontSize = 11.sp,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)
            )
            IconButton(
                onClick = { onCopy(value) },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    Icons.Rounded.ContentCopy,
                    contentDescription = strings.cloudCopy,
                    tint = Accent,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun LogoutConfirmDialog(
    strings: Strings,
    username: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardBg,
        shape = RoundedCornerShape(26.dp),
        title = {
            Text(strings.logoutTitle, color = TextMain, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
        },
        text = {
            Text(
                strings.logoutBody(username),
                color = TextDim,
                fontSize = 13.sp,
                lineHeight = 20.sp
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(strings.confirmLogout, color = Coral, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.cancel, color = Accent, fontWeight = FontWeight.Bold)
            }
        }
    )
}

// ------------------------------------------------------------------ helpers

private val AvatarPalette = listOf(
    listOf(Color(0xFF7CF4E2), Color(0xFF2EC4B6)),
    listOf(Color(0xFF9AD7FF), Color(0xFF4A90E2)),
    listOf(Color(0xFFFFD08F), Color(0xFFFF9F68)),
    listOf(Color(0xFFBDF29A), Color(0xFF6ECF6A)),
    listOf(Color(0xFFE7C2FF), Color(0xFFA77BF3)),
    listOf(Color(0xFFFFB9C7), Color(0xFFFF7C99))
)

private fun avatarColors(seed: String): List<Color> {
    val index = (seed.hashCode() and 0x7fffffff) % AvatarPalette.size
    return AvatarPalette[index]
}

private fun initialOf(displayName: String, username: String): String {
    val source = displayName.trim().ifEmpty { username.trim() }
    val ch = source.firstOrNull() ?: 'K'
    return ch.toString().uppercase(Locale.ROOT)
}
