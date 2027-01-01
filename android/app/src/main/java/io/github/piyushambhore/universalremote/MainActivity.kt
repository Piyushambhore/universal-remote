package io.github.piyushambhore.universalremote

import android.Manifest
import android.app.KeyguardManager
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Bundle
import android.os.PowerManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat

// Matte near-black graphite palette matching Universal_Remote_Device_Hub.png.
private val HubCanvas = Color(0xFF0F1116)
private val CardSurface = Color(0xFF1F222A)
private val CardBorder = Color(0xFF333946)
private val PlaceholderSurface = Color(0xFF161920)
private val SheetSurface = Color(0xFF21252E)
private val SheetBorder = Color(0xFF4B5263)
private val ControlSurface = Color(0xFF2B303C)
private val ControlBorder = Color(0xFF434A59)
private val TrackpadSurface = Color(0xFF2A2F3A)
private val FloatingGlass = Color(0xD920252E)
private val FloatingBorder = Color(0x52FFFFFF)
private val SlateAccent = Color(0xFF425675)
private val SlateActive = Color(0xFF3B4D6B)
private val ActiveBlue = Color(0xFF6E8ADB)
private val LiveGreen = Color(0xFF34D399)
private val VerifyAmber = Color(0xFFF59E0B)
private val OfflineGrey = Color(0xFF6B7280)
private val DangerRed = Color(0xFFD6453A)
private val DangerSurface = Color(0xFF2A1517)
private val DangerText = Color(0xFFF87171)
private val TextPrimary = Color(0xFFF3F5F8)
private val TextSecondary = Color(0xFFA2AAB8)
private val TextTertiary = Color(0xFF727A8A)
private val HandleGrey = Color(0xFF6D7484)

private enum class SheetTab { TRACKPAD, KEYBOARD, MEDIA, PRESENT, DESKTOP }

class MainActivity : ComponentActivity() {
    private val remoteClient = RemoteClient()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Preserve secure-window safeguard against screenshots of live codes/tokens.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = HubCanvas,
                    surface = CardSurface,
                    primary = SlateAccent,
                    onPrimary = Color.White,
                    onBackground = TextPrimary,
                    onSurface = TextPrimary
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = HubCanvas) {
                    UniversalRemoteApp(remoteClient)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        remoteClient.onAppForegrounded()
    }

    override fun onStop() {
        super.onStop()
        val interactive = getSystemService(PowerManager::class.java)?.isInteractive ?: false
        val locked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked ?: true
        remoteClient.onAppBackgrounded(interactive, isLocked = locked)
    }

    override fun onDestroy() {
        super.onDestroy()
        remoteClient.shutdown()
    }
}

@Composable
private fun UniversalRemoteApp(client: RemoteClient) {
    val context = LocalContext.current
    val activity = context as? ComponentActivity
    val state by client.state.collectAsState()
    val videoState by client.videoState.collectAsState()
    val paused by client.paused.collectAsState()
    val autoKeyboardEnabled by client.autoKeyboardEnabled.collectAsState()
    val editablePromptEpoch by client.editablePromptEpoch.collectAsState()
    val keyboardDisarmEpoch by client.keyboardDisarmEpoch.collectAsState()
    val sessionEpoch = (state as? SessionState.Connected)?.epoch ?: -1

    var scanning by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf("") }
    var deviceLabel by remember { mutableStateOf("Android phone") }
    var sheetExpanded by remember { mutableStateOf(false) }
    var sheetTab by remember { mutableStateOf(SheetTab.TRACKPAD) }
    var showSettings by remember { mutableStateOf(false) }
    var desktopFullscreen by remember { mutableStateOf(false) }

    val isConnected = state is SessionState.Connected
    DisposableEffect(activity, isConnected) {
        if (isConnected) activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    LaunchedEffect(state) {
        if (state !is SessionState.Connected) {
            desktopFullscreen = false
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            localError = ""
            scanning = true
        } else {
            localError = "Camera permission is off. Enable it in Settings or use manual pairing."
        }
    }

    fun startQrScan() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            localError = ""
            scanning = true
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    fun toggleOrientation() {
        val current = activity?.resources?.configuration?.orientation
        activity?.requestedOrientation = if (current == Configuration.ORIENTATION_LANDSCAPE) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
    }

    if (scanning && state is SessionState.Offline) {
        BackHandler { scanning = false }
        QrScannerScreen(
            onQrScanned = { raw ->
                scanning = false
                try {
                    val payload = PairPayload.parseQr(raw)
                    localError = ""
                    client.connect(payload, deviceLabel)
                } catch (e: IllegalArgumentException) {
                    localError = e.message ?: "Malformed QR code."
                }
            },
            onCancel = { scanning = false }
        )
        return
    }

    val connected = state as? SessionState.Connected
    if (desktopFullscreen && connected != null && "desktop1" in connected.capabilities) {
        BackHandler {
            client.stopDesktopView()
            desktopFullscreen = false
        }
        LaunchedEffect(connected.epoch) {
            client.startDesktopView()
        }
        LiveDesktopScreen(
            state = connected,
            videoState = videoState,
            paused = paused,
            editablePromptEpoch = editablePromptEpoch,
            keyboardDisarmEpoch = keyboardDisarmEpoch,
            onBackToHub = {
                client.stopDesktopView()
                desktopFullscreen = false
            },
            onOpenTrackpad = {
                client.stopDesktopView()
                desktopFullscreen = false
                sheetTab = SheetTab.TRACKPAD
                sheetExpanded = true
            },
            onRetryStream = { client.startDesktopView() },
            onDisconnect = {
                desktopFullscreen = false
                sheetExpanded = false
                client.disconnect("Disconnected.")
            },
            onAbsMove = { nx, ny -> client.sendAbs(nx, ny) },
            onTapAt = { nx, ny -> client.tapAt(nx, ny) },
            onDragStartAt = { nx, ny -> client.dragStartAt(sessionEpoch, nx, ny) },
            onScrollSample = { d -> client.onScrollSample(d) },
            onScrollStep = { d -> client.sendScroll(d) },
            onFlushMoves = { client.flushPendingMoves() },
            onCancelMotion = { client.cancelMotion() },
            onLive = { op, v -> client.live(sessionEpoch, op, v) },
            onToggleOrientation = { toggleOrientation() }
        )
        return
    }

    BackHandler(enabled = sheetExpanded || showSettings) {
        if (showSettings) showSettings = false
        else if (sheetExpanded) sheetExpanded = false
    }

    val effectiveNotice = localError.ifEmpty { (state as? SessionState.Offline)?.notice.orEmpty() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(HubCanvas)
            .safeDrawingPadding()
            .imePadding()
    ) {
        // Screen 1: Device hub
        DeviceHubView(
            state = state,
            videoState = videoState,
            notice = effectiveNotice,
            onSettingsClick = { showSettings = true },
            onAddClick = {
                if (state is SessionState.Offline) startQrScan()
                else showSettings = true
            },
            onOpenDesktop = {
                when {
                    connected != null && "desktop1" in connected.capabilities -> {
                        sheetExpanded = false
                        desktopFullscreen = true
                    }
                    connected != null -> {
                        sheetTab = SheetTab.TRACKPAD
                        sheetExpanded = true
                    }
                    state is SessionState.Offline -> startQrScan()
                }
            },
            onCancelPairing = { client.disconnect("Pairing cancelled.") },
            onExpandController = { tab ->
                sheetTab = tab
                sheetExpanded = true
            }
        )

        // Subtle scrim when sheet or settings is open.
        AnimatedVisibility(
            visible = sheetExpanded || showSettings,
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(120))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x9908090C))
                    .clickable(role = Role.Button) {
                        sheetExpanded = false
                        showSettings = false
                    }
            )
        }

        // Screen 2: Expanded controller bottom sheet
        AnimatedVisibility(
            visible = sheetExpanded && !showSettings,
            enter = slideInVertically(tween(180)) { it / 2 } + fadeIn(tween(140)),
            exit = slideOutVertically(tween(150)) { it / 2 } + fadeOut(tween(120)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            ExpandedControllerSheet(
                state = state,
                tab = sheetTab,
                disarmEpoch = keyboardDisarmEpoch,
                onSelectTab = { next ->
                    if (next == SheetTab.DESKTOP) {
                        if (connected != null && "desktop1" in connected.capabilities) {
                            sheetExpanded = false
                            desktopFullscreen = true
                        } else if (connected != null) {
                            localError = "Enable Allow Remote Desktop on your PC before pairing."
                            sheetExpanded = false
                        } else {
                            sheetExpanded = false
                            startQrScan()
                        }
                    } else {
                        sheetTab = if (sheetTab == next) SheetTab.TRACKPAD else next
                    }
                },
                onCollapse = { sheetExpanded = false },
                onScanClick = {
                    sheetExpanded = false
                    startQrScan()
                },
                onDisconnect = {
                    sheetExpanded = false
                    client.disconnect("Disconnected.")
                },
                onMoveSample = { dx, dy, sens -> client.onMoveSample(dx, dy, sens) },
                onFlushMoves = { client.flushPendingMoves() },
                onCancelMotion = { client.cancelMotion() },
                onLeftClick = { client.sendClick() },
                onRightClick = { client.sendRightClick() },
                onScrollSample = { d -> client.onScrollSample(d) },
                onLive = { op, v -> client.live(sessionEpoch, op, v) },
                onMedia = { act -> client.sendMedia(act) },
                onCalculator = { client.launchCalculator() }
            )
        }

        // Tucked Settings / Manual Pairing sheet (no IPs, ports, or keys in default UI).
        AnimatedVisibility(
            visible = showSettings,
            enter = slideInVertically(tween(160)) { it / 2 } + fadeIn(tween(120)),
            exit = slideOutVertically(tween(140)) { it / 2 } + fadeOut(tween(120)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            SettingsSheet(
                state = state,
                deviceLabel = deviceLabel,
                onDeviceLabelChange = { deviceLabel = it.take(24) },
                autoKeyboardEnabled = autoKeyboardEnabled,
                onToggleAutoKeyboard = { client.setAutoKeyboardEnabled(it) },
                lastNotice = client.lastDisconnectReason,
                onManualConnect = { endpoint, spki, cert, ticket ->
                    try {
                        val payload = PairPayload.fromManual(endpoint, spki, cert, ticket)
                        localError = ""
                        showSettings = false
                        client.connect(payload, deviceLabel)
                        true
                    } catch (e: IllegalArgumentException) {
                        localError = e.message ?: "Invalid pairing details."
                        false
                    }
                },
                onDisconnect = {
                    showSettings = false
                    client.disconnect("Disconnected.")
                },
                onClose = { showSettings = false }
            )
        }
    }
}

@Composable
private fun DeviceHubView(
    state: SessionState,
    videoState: VideoUiState,
    notice: String,
    onSettingsClick: () -> Unit,
    onAddClick: () -> Unit,
    onOpenDesktop: () -> Unit,
    onCancelPairing: () -> Unit,
    onExpandController: (SheetTab) -> Unit
) {
    val connected = state as? SessionState.Connected
    val hasDesktop = connected != null && "desktop1" in connected.capabilities
    val dotColor = when (state) {
        is SessionState.Connected -> LiveGreen
        is SessionState.Pairing, is SessionState.Verify -> VerifyAmber
        is SessionState.Offline -> OfflineGrey
    }
    val deviceName = when (state) {
        is SessionState.Connected -> if (state.platform.isNotBlank()) state.platform else "My PC"
        else -> "My PC"
    }
    val statusText = when (state) {
        is SessionState.Connected -> "Connected"
        is SessionState.Pairing -> "Verifying…"
        is SessionState.Verify -> "Approval needed"
        is SessionState.Offline -> "Offline"
    }
    val subStatus = when (state) {
        is SessionState.Connected -> {
            val t = if (state.secondsLeft == 0) "Until disconnect" else "%d:%02d left".format(state.secondsLeft / 60, state.secondsLeft % 60)
            if (hasDesktop) "Remote Desktop ready · $t" else "Controller ready · $t"
        }
        is SessionState.Pairing -> "Checking pinned identity"
        is SessionState.Verify -> "Enter 6-digit code on your PC"
        is SessionState.Offline -> "Scan desktop QR to pair"
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Spacer(Modifier.height(4.dp))
            // Top bar: Universal Remote + Settings gear
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "Universal Remote",
                    color = TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.semantics { heading() }
                )
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onSettingsClick)
                        .semantics { contentDescription = "Settings and manual pairing" },
                    contentAlignment = Alignment.Center
                ) {
                    GearIcon(TextSecondary, 22.dp)
                }
            }

            // Section header: Devices + circular + button
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "Devices",
                    color = TextPrimary,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                )
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(ControlSurface)
                        .border(1.dp, ControlBorder, CircleShape)
                        .clickable(role = Role.Button, onClick = onAddClick)
                        .semantics { contentDescription = "Pair a computer with QR code" },
                    contentAlignment = Alignment.Center
                ) {
                    PlusIcon(TextPrimary, 20.dp)
                }
            }

            // Primary Device tile (matches reference card layout)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(CardSurface)
                    .border(1.dp, CardBorder, RoundedCornerShape(22.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) { onOpenDesktop() },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    LaptopIcon(TextPrimary, 40.dp)
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(deviceName, color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
                            Text(statusText, color = TextSecondary, fontSize = 13.5.sp)
                        }
                        Text(subStatus, color = TextTertiary, fontSize = 12.sp)
                    }
                    ChevronRightIcon(TextSecondary, 18.dp)
                }

                // Thumbnail: ONLY current authorized live stream, never a saved/fake screenshot!
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(PlaceholderSurface)
                        .border(1.dp, Color(0xFF2B303B), RoundedCornerShape(14.dp))
                        .clickable(role = Role.Button) { onOpenDesktop() },
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = if (videoState.streaming) videoState.bitmap else null
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Live authorized PC preview",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            MonitorIcon(TextTertiary, 28.dp)
                            Text(
                                text = when {
                                    state is SessionState.Verify -> "Waiting for approval"
                                    hasDesktop -> "Not streaming"
                                    connected != null -> "Desktop view off on PC"
                                    else -> "Not streaming"
                                },
                                color = TextTertiary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                if (state is SessionState.Verify) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(PlaceholderSurface)
                            .border(1.dp, VerifyAmber.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                            .padding(vertical = 16.dp)
                            .semantics { contentDescription = "Verification code ${state.digits.toCharArray().joinToString(" ")}" },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            state.digits,
                            color = TextPrimary,
                            fontSize = 36.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 8.sp,
                            style = TextStyle(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum")
                        )
                    }
                    Button(
                        onClick = onCancelPairing,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = DangerSurface, contentColor = DangerText)
                    ) {
                        Text("Cancel pairing", fontWeight = FontWeight.SemiBold)
                    }
                } else if (state is SessionState.Pairing) {
                    Button(
                        onClick = onCancelPairing,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = DangerSurface, contentColor = DangerText)
                    ) {
                        Text("Cancel", fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    Button(
                        onClick = onOpenDesktop,
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = SlateAccent, contentColor = Color.White)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            MonitorIcon(Color.White, 18.dp)
                            Text(
                                text = when {
                                    hasDesktop -> "Open desktop"
                                    connected != null -> "Open controller"
                                    else -> "Scan QR to connect"
                                },
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            if (notice.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(DangerSurface)
                        .border(1.dp, Color(0xFF4C1D24), RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Text(notice, color = DangerText, fontSize = 13.sp, lineHeight = 18.sp)
                }
            }

            Spacer(Modifier.height(12.dp))
        }

        // Bottom floating controller capsule with drag handle
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp, top = 4.dp)
                .pointerInput(Unit) {
                    detectVerticalDragGestures { _, dragAmount ->
                        if (dragAmount < -18f) onExpandController(SheetTab.TRACKPAD)
                    }
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(38.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(HandleGrey)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp)
                    .clip(RoundedCornerShape(30.dp))
                    .background(FloatingGlass)
                    .border(1.dp, FloatingBorder, RoundedCornerShape(30.dp))
                    .clickable(role = Role.Button) { onExpandController(SheetTab.TRACKPAD) }
                    .padding(horizontal = 18.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MouseIcon(TextPrimary, 20.dp, highlight = 0)
                Spacer(Modifier.width(12.dp))
                Text("Controller", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { onExpandController(SheetTab.KEYBOARD) }
                        .semantics { contentDescription = "Open keyboard controller" },
                    contentAlignment = Alignment.Center
                ) {
                    KeyboardIcon(TextPrimary, 20.dp)
                }
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { onExpandController(SheetTab.TRACKPAD) }
                        .semantics { contentDescription = "Expand controller sheet" },
                    contentAlignment = Alignment.Center
                ) {
                    ChevronUpIcon(TextPrimary, 18.dp)
                }
            }
        }
    }
}

@Composable
private fun ExpandedControllerSheet(
    state: SessionState,
    tab: SheetTab,
    disarmEpoch: Long,
    onSelectTab: (SheetTab) -> Unit,
    onCollapse: () -> Unit,
    onScanClick: () -> Unit,
    onDisconnect: () -> Unit,
    onMoveSample: (Float, Float, Float) -> Unit,
    onFlushMoves: () -> Unit,
    onCancelMotion: () -> Unit,
    onLeftClick: () -> Boolean,
    onRightClick: () -> Boolean,
    onScrollSample: (Float) -> Unit,
    onLive: (String, String) -> Boolean,
    onMedia: (String) -> Boolean,
    onCalculator: () -> Boolean
) {
    val connected = state as? SessionState.Connected
    var sensitivity by remember { mutableFloatStateOf(1.5f) }
    var padActive by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .background(SheetSurface)
            .border(1.dp, SheetBorder, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Grab handle
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {
                    detectVerticalDragGestures { _, dragAmount ->
                        if (dragAmount > 24f) onCollapse()
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Box(Modifier.width(40.dp).height(4.dp).clip(CircleShape).background(HandleGrey))
        }

        // Sheet header: laptop icon, name, status dot, optional Disconnect, collapse v
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            LaptopIcon(TextPrimary, 32.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    connected?.platform?.ifBlank { "My PC" } ?: "My PC",
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(if (connected != null) LiveGreen else OfflineGrey))
                    Text(if (connected != null) "Connected" else "Offline", color = TextSecondary, fontSize = 12.5.sp)
                }
            }
            if (connected != null) {
                Box(
                    modifier = Modifier
                        .heightIn(min = 40.dp)
                        .clip(CircleShape)
                        .background(DangerSurface)
                        .clickable(role = Role.Button, onClick = onDisconnect)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("End", color = DangerText, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(ControlSurface)
                    .border(1.dp, ControlBorder, CircleShape)
                    .clickable(role = Role.Button, onClick = onCollapse)
                    .semantics { contentDescription = "Collapse controller" },
                contentAlignment = Alignment.Center
            ) {
                ChevronDownIcon(TextPrimary, 18.dp)
            }
        }

        if (connected == null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(TrackpadSurface)
                    .border(1.dp, ControlBorder, RoundedCornerShape(20.dp))
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Not connected to a PC yet.", color = TextSecondary, fontSize = 14.sp)
                    Button(
                        onClick = onScanClick,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = SlateAccent, contentColor = Color.White)
                    ) {
                        Text("Scan QR to connect", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        } else {
            when (tab) {
                SheetTab.TRACKPAD, SheetTab.DESKTOP -> {
                    // Large matte rounded trackpad canvas ("Move your finger")
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(210.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(TrackpadSurface)
                            .border(
                                width = if (padActive) 1.5.dp else 1.dp,
                                color = if (padActive) ActiveBlue else ControlBorder,
                                shape = RoundedCornerShape(20.dp)
                            )
                            .semantics { contentDescription = "Trackpad. Swipe to move, tap to click, hold to drag, two fingers to scroll." }
                            .pointerInput(sensitivity, "live1" in connected.capabilities) {
                                val canDrag = "live1" in connected.capabilities
                                awaitEachGesture {
                                    val first = awaitFirstDown()
                                    first.consume()
                                    var scrolling = false
                                    var moved = false
                                    var held = false
                                    var done = false
                                    var previousTime = first.uptimeMillis
                                    try {
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            if (event.changes.any { it.isConsumed }) break
                                            val fingers = event.changes.filter { it.pressed }
                                            val lead = event.changes.first()
                                            val elapsed = lead.uptimeMillis - first.uptimeMillis
                                            if (fingers.size > 1) {
                                                if (held) break
                                                if (!scrolling) onFlushMoves()
                                                scrolling = true
                                                val dy = fingers.sumOf { (it.position.y - it.previousPosition.y).toDouble() }
                                                onScrollSample(-dy.toFloat() / fingers.size / 22f)
                                            } else if (!scrolling) {
                                                val delta = lead.position - lead.previousPosition
                                                val travel = lead.position - first.position
                                                val start = !moved && travel.getDistance() >= viewConfiguration.touchSlop
                                                if (start) {
                                                    moved = true
                                                    if (elapsed >= 400 && canDrag) held = onLive("drag", "down")
                                                }
                                                if (moved) {
                                                    val d = if (start) travel else delta
                                                    val speed = d.getDistance() / (lead.uptimeMillis - previousTime).coerceAtLeast(1)
                                                    val gain = (0.72f + speed * 0.36f).coerceIn(0.72f, 1.65f)
                                                    onMoveSample(d.x, d.y, sensitivity * gain)
                                                }
                                            }
                                            previousTime = lead.uptimeMillis
                                            padActive = true
                                            event.changes.forEach { it.consume() }
                                            if (fingers.isEmpty()) {
                                                onFlushMoves()
                                                if (!moved && !scrolling && elapsed < 350) onLeftClick()
                                                done = true
                                                break
                                            }
                                        }
                                    } finally {
                                        if (!done) onCancelMotion()
                                        if (held) onLive("drag", "up")
                                        padActive = false
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (padActive) "" else "Move your finger",
                            color = TextSecondary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Normal
                        )
                    }

                    // Side-by-side Left click / Right click buttons
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ClickCard("Left click", highlight = 1, Modifier.weight(1f)) { onLeftClick() }
                        ClickCard("Right click", highlight = 2, Modifier.weight(1f)) { onRightClick() }
                    }

                    // Unified Media / Volume bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(ControlSurface)
                            .border(1.dp, ControlBorder, RoundedCornerShape(18.dp)),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BarIconButton("Volume down", Modifier.weight(1f)) { onMedia("down") }
                        BarIconButton("Play or pause", Modifier.weight(1f)) { onMedia("toggle") }
                        BarIconButton("Volume up", Modifier.weight(1f)) { onMedia("up") }
                        Box(Modifier.width(1.dp).height(26.dp).background(ControlBorder))
                        BarIconButton("Mute", Modifier.weight(0.9f)) { onMedia("mute") }
                    }
                }

                SheetTab.KEYBOARD -> {
                    Column(
                        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        KeyboardPanel(connected, onLive, disarmEpoch = disarmEpoch)
                    }
                }

                SheetTab.MEDIA -> {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TactileButton("Play / Pause", "Play or pause media", Modifier.weight(1.4f)) { onMedia("toggle") }
                            TactileButton("Mute", "Mute or unmute volume", Modifier.weight(1f)) { onMedia("mute") }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TactileButton("Vol −", "Volume down", Modifier.weight(1f)) { onMedia("down") }
                            TactileButton("Vol +", "Volume up", Modifier.weight(1f)) { onMedia("up") }
                            TactileButton("Calc", "Open Calculator", Modifier.weight(1f)) { onCalculator() }
                        }
                    }
                }

                SheetTab.PRESENT -> {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            TactileButton("← Previous", "Previous slide", Modifier.weight(1f)) { onLive("key", "previous") }
                            TactileButton("Next →", "Next slide", Modifier.weight(1f)) { onLive("key", "next") }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            TactileButton("Play / Pause", "Play or pause", Modifier.weight(1f)) { onMedia("toggle") }
                            TactileButton("Esc", "Escape key", Modifier.weight(1f)) { onLive("key", "esc") }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Pointer speed", color = TextSecondary, fontSize = 13.sp)
                            Text("%.1f×".format(sensitivity), color = TextPrimary, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                        }
                        Slider(
                            value = sensitivity,
                            onValueChange = { sensitivity = it },
                            valueRange = 0.5f..3.0f,
                            colors = SliderDefaults.colors(thumbColor = ActiveBlue, activeTrackColor = SlateAccent, inactiveTrackColor = ControlBorder)
                        )
                    }
                }
            }
        }

        // Bottom 4-icon mode bar (Keyboard | Media | Present | Desktop)
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ModeTile("Keyboard", tab == SheetTab.KEYBOARD, Modifier.weight(1f), icon = { KeyboardIcon(it, 20.dp) }) {
                onSelectTab(SheetTab.KEYBOARD)
            }
            ModeTile("Media", tab == SheetTab.MEDIA, Modifier.weight(1f), icon = { PlayIcon(it, 20.dp) }) {
                onSelectTab(SheetTab.MEDIA)
            }
            ModeTile("Present", tab == SheetTab.PRESENT, Modifier.weight(1f), icon = { PresentIcon(it, 20.dp) }) {
                onSelectTab(SheetTab.PRESENT)
            }
            ModeTile("Desktop", false, Modifier.weight(1f), icon = { MonitorIcon(it, 20.dp) }) {
                onSelectTab(SheetTab.DESKTOP)
            }
        }
    }
}

@Composable
private fun LiveDesktopScreen(
    state: SessionState.Connected,
    videoState: VideoUiState,
    paused: Boolean,
    editablePromptEpoch: Long,
    keyboardDisarmEpoch: Long,
    onBackToHub: () -> Unit,
    onOpenTrackpad: () -> Unit,
    onRetryStream: () -> Unit,
    onDisconnect: () -> Unit,
    onAbsMove: (Int, Int) -> Boolean,
    onTapAt: (Int, Int) -> Boolean,
    onDragStartAt: (Int, Int) -> Boolean,
    onScrollSample: (Float) -> Unit,
    onScrollStep: (Int) -> Boolean,
    onFlushMoves: () -> Boolean,
    onCancelMotion: () -> Unit,
    onLive: (String, String) -> Boolean,
    onToggleOrientation: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val window = (context as? ComponentActivity)?.window

    // True immersive system bars while viewing Live Desktop; restore cleanly on exit.
    DisposableEffect(window, view) {
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    var zoom by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var fillMode by remember { mutableStateOf(false) }
    var controls by remember { mutableStateOf(OverlayControlsState(visible = true)) }
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    var showKeyboard by remember { mutableStateOf(false) }
    var pendingAutoArmEpoch by remember { mutableStateOf(0L) }
    val arbitrator = remember { GestureArbitrator() }

    LaunchedEffect(editablePromptEpoch) {
        if (editablePromptEpoch > 0L) {
            pendingAutoArmEpoch = editablePromptEpoch
            showKeyboard = true
        }
    }

    LaunchedEffect(keyboardDisarmEpoch) {
        if (keyboardDisarmEpoch > 0L) {
            pendingAutoArmEpoch = 0L
        }
    }

    LaunchedEffect(viewSize, videoState.width, videoState.height, fillMode, zoom) {
        val (maxX, maxY) = CoordinateMapper.maxPan(
            viewSize.width.toFloat(), viewSize.height.toFloat(),
            videoState.width, videoState.height, zoom, fillMode
        )
        panX = panX.coerceIn(-maxX, maxX)
        panY = panY.coerceIn(-maxY, maxY)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { viewSize = it }
            .pointerInput(videoState.width, videoState.height, fillMode) {
                awaitEachGesture {
                    val first = awaitFirstDown()
                    first.consume()
                    var moved = false
                    var multiTouch = false
                    var dragging = false
                    var finished = false
                    val startPos = first.position
                    val startTime = first.uptimeMillis
                    arbitrator.reset()
                    arbitrator.onPointerUpdate(1, first.position.y, 0f)
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.size >= 2) {
                                multiTouch = true
                                moved = true
                                if (dragging) { onLive("drag", "up"); dragging = false }
                                val centroidY = pressed.sumOf { it.position.y.toDouble() }.toFloat() / pressed.size
                                val p0 = pressed[0].position
                                val p1 = pressed[1].position
                                val spread = (p0 - p1).getDistance()
                                val scrollDelta = arbitrator.onPointerUpdate(pressed.size, centroidY, spread)
                                when (arbitrator.mode) {
                                    GestureArbitrator.Mode.TWO_FINGER_SCROLL -> {
                                        if (scrollDelta != 0f) onScrollSample(scrollDelta)
                                    }
                                    GestureArbitrator.Mode.TWO_FINGER_ZOOM -> {
                                        val zChange = event.calculateZoom()
                                        val pan = event.calculatePan()
                                        val nextZoom = (zoom * zChange).coerceIn(1f, 4f)
                                        val (maxX, maxY) = CoordinateMapper.maxPan(
                                            viewSize.width.toFloat(), viewSize.height.toFloat(),
                                            videoState.width, videoState.height, nextZoom, fillMode
                                        )
                                        zoom = nextZoom
                                        panX = (panX + pan.x).coerceIn(-maxX, maxX)
                                        panY = (panY + pan.y).coerceIn(-maxY, maxY)
                                    }
                                    else -> Unit
                                }
                            } else if (!multiTouch && pressed.size == 1) {
                                val lead = pressed.first()
                                val travel = (lead.position - startPos).getDistance()
                                val elapsed = lead.uptimeMillis - startTime
                                if (!moved && travel >= viewConfiguration.touchSlop) {
                                    moved = true
                                    val mapped = CoordinateMapper.mapTouchToNormalized(
                                        startPos.x, startPos.y,
                                        viewSize.width.toFloat(), viewSize.height.toFloat(),
                                        videoState.width, videoState.height, zoom, panX, panY, fillMode
                                    )
                                    if (mapped != null && elapsed >= 350L) {
                                        dragging = onDragStartAt(mapped.first, mapped.second)
                                    }
                                }
                                if (moved) {
                                    val (maxX, maxY) = CoordinateMapper.maxPan(
                                        viewSize.width.toFloat(), viewSize.height.toFloat(),
                                        videoState.width, videoState.height, zoom, fillMode
                                    )
                                    val canPan = maxX > 1f || maxY > 1f
                                    if (dragging) {
                                        CoordinateMapper.mapTouchToNormalized(
                                            lead.position.x, lead.position.y,
                                            viewSize.width.toFloat(), viewSize.height.toFloat(),
                                            videoState.width, videoState.height, zoom, panX, panY, fillMode
                                        )?.let { onAbsMove(it.first, it.second) }
                                    } else if (canPan) {
                                        val delta = lead.position - lead.previousPosition
                                        panX = (panX + delta.x).coerceIn(-maxX, maxX)
                                        panY = (panY + delta.y).coerceIn(-maxY, maxY)
                                    } else {
                                        CoordinateMapper.mapTouchToNormalized(
                                            lead.position.x, lead.position.y,
                                            viewSize.width.toFloat(), viewSize.height.toFloat(),
                                            videoState.width, videoState.height, zoom, panX, panY, fillMode
                                        )?.let { onAbsMove(it.first, it.second) }
                                    }
                                }
                            }
                            event.changes.forEach { it.consume() }
                            if (pressed.isEmpty()) {
                                if (arbitrator.mode == GestureArbitrator.Mode.TWO_FINGER_SCROLL) {
                                    onFlushMoves()
                                } else if (!moved && !multiTouch) {
                                    CoordinateMapper.mapTouchToNormalized(
                                        startPos.x, startPos.y,
                                        viewSize.width.toFloat(), viewSize.height.toFloat(),
                                        videoState.width, videoState.height, zoom, panX, panY, fillMode
                                    )?.let { onTapAt(it.first, it.second) }
                                }
                                finished = true
                                break
                            }
                        }
                    } finally {
                        if (!finished) onCancelMotion()
                        if (dragging) onLive("drag", "up")
                        arbitrator.reset()
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val bmp = videoState.bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Live Windows desktop",
                contentScale = if (fillMode) ContentScale.Crop else ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        translationX = panX
                        translationY = panY
                    }
            )
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    if (videoState.connecting) "Starting Windows screen stream…"
                    else videoState.notice.ifEmpty { "Waiting for live desktop…" },
                    color = TextSecondary,
                    fontSize = 14.sp
                )
                if (!videoState.connecting) {
                    Button(
                        onClick = onRetryStream,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = SlateAccent, contentColor = Color.White)
                    ) {
                        Text("Start streaming", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        if (paused) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(FloatingGlass)
                    .border(1.dp, VerifyAmber.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 18.dp, vertical = 12.dp)
            ) {
                Text(
                    "Session paused while in background",
                    color = TextPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // Hidden-controls minimal handle (non-blocking, safe-area aware, quick restore & disconnect).
        if (!controls.visible) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .safeDrawingPadding()
                    .padding(top = 6.dp, end = 8.dp)
                    .clip(CircleShape)
                    .background(Color(0x991A1E26))
                    .border(1.dp, Color(0x38FFFFFF), CircleShape)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier
                        .heightIn(min = 38.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { controls = controls.show() }
                        .padding(horizontal = 10.dp)
                        .semantics { contentDescription = "Show desktop controls" },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(if (videoState.streaming) LiveGreen else VerifyAmber))
                    Text("Controls", color = Color(0xE6FFFFFF), fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                }
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Color(0xCCB8382F))
                        .clickable(role = Role.Button, onClick = onDisconnect)
                        .semantics { contentDescription = "Quick disconnect" },
                    contentAlignment = Alignment.Center
                ) {
                    Text("×", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Full floating overlays (hidden completely when user taps Hide Controls).
        if (controls.visible) {
            // Top floating translucent status pill ("Windows · Live")
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .safeDrawingPadding()
                    .padding(top = 10.dp)
                    .clip(CircleShape)
                    .background(FloatingGlass)
                    .border(1.dp, FloatingBorder, CircleShape)
                    .clickable(role = Role.Button, onClick = onBackToHub)
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(if (videoState.streaming) LiveGreen else VerifyAmber))
                Text(
                    text = if (videoState.streaming) "${state.platform} · Live" else "${state.platform} · Connecting",
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = if (fillMode) "Fill" else "Fit",
                    color = TextSecondary,
                    fontSize = 11.sp
                )
            }

            // Top-right landscape/portrait toggle
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .safeDrawingPadding()
                    .padding(top = 6.dp, end = 12.dp)
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(FloatingGlass)
                    .border(1.dp, FloatingBorder, CircleShape)
                    .clickable(role = Role.Button, onClick = onToggleOrientation)
                    .semantics { contentDescription = "Rotate screen" },
                contentAlignment = Alignment.Center
            ) {
                RotateIcon(TextPrimary, 18.dp)
            }

            // Right-edge accessible scroll fallback pill (hidden cleanly with Hide controls).
            Column(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .safeDrawingPadding()
                    .padding(end = 10.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(FloatingGlass)
                    .border(1.dp, FloatingBorder, RoundedCornerShape(24.dp))
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { onScrollStep(3) }
                        .semantics { contentDescription = "Scroll desktop up" },
                    contentAlignment = Alignment.Center
                ) {
                    Text("↑", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                }
                Box(Modifier.width(24.dp).height(1.dp).background(FloatingBorder))
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { onScrollStep(-3) }
                        .semantics { contentDescription = "Scroll desktop down" },
                    contentAlignment = Alignment.Center
                ) {
                    Text("↓", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                }
            }

            // Optional compact keyboard drawer above the floating toolbar (imePadding keeps it above soft keyboard).
            if (showKeyboard) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .safeDrawingPadding()
                        .imePadding()
                        .padding(start = 16.dp, end = 16.dp, bottom = 84.dp)
                        .fillMaxWidth()
                        .heightIn(max = 250.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(FloatingGlass)
                        .border(1.dp, FloatingBorder, RoundedCornerShape(20.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    KeyboardPanel(
                        state = state,
                        live = onLive,
                        autoArmEpoch = pendingAutoArmEpoch,
                        disarmEpoch = keyboardDisarmEpoch
                    )
                }
            }

            // Bottom floating translucent pill toolbar
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .safeDrawingPadding()
                    .imePadding()
                    .padding(bottom = 14.dp)
                    .clip(CircleShape)
                    .background(FloatingGlass)
                    .border(1.dp, FloatingBorder, CircleShape)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ToolbarIconButton("Toggle keyboard", active = showKeyboard) {
                    pendingAutoArmEpoch = 0L
                    showKeyboard = !showKeyboard
                }
                ToolbarIconButton("Switch to trackpad cursor", active = !showKeyboard, tintActive = ActiveBlue) {
                    onOpenTrackpad()
                }
                ToolbarIconButton(
                    if (fillMode) "Switch to Fit view" else "Switch to Fill view",
                    active = fillMode
                ) {
                    fillMode = !fillMode
                    zoom = 1f; panX = 0f; panY = 0f
                }
                ToolbarIconButton("Zoom in", active = zoom > 1.05f) {
                    zoom = when {
                        zoom < 1.4f -> 1.5f
                        zoom < 1.9f -> 2f
                        zoom < 2.9f -> 3f
                        else -> 1f
                    }
                    if (zoom <= 1.01f) { panX = 0f; panY = 0f }
                }
                ToolbarIconButton("Hide controls", active = false) {
                    pendingAutoArmEpoch = 0L
                    showKeyboard = false
                    controls = controls.hide()
                }
                Box(Modifier.width(1.dp).height(26.dp).background(FloatingBorder))
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(DangerRed)
                        .clickable(role = Role.Button, onClick = onDisconnect)
                        .semantics { contentDescription = "Disconnect from desktop" },
                    contentAlignment = Alignment.Center
                ) {
                    HangupIcon(Color.White, 20.dp)
                }
            }
        }
    }
}

@Composable
private fun SettingsSheet(
    state: SessionState,
    deviceLabel: String,
    onDeviceLabelChange: (String) -> Unit,
    autoKeyboardEnabled: Boolean,
    onToggleAutoKeyboard: (Boolean) -> Unit,
    lastNotice: String,
    onManualConnect: (String, String, String, String) -> Boolean,
    onDisconnect: () -> Unit,
    onClose: () -> Unit
) {
    var endpoint by remember { mutableStateOf("") }
    var spki by remember { mutableStateOf("") }
    var cert by remember { mutableStateOf("") }
    var ticket by remember { mutableStateOf("") }
    var showManual by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .background(SheetSurface)
            .border(1.dp, SheetBorder, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Settings", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            TactileButton("Done", "Close settings") { onClose() }
        }
        CleanField(deviceLabel, onDeviceLabelChange, "Phone display name")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(ControlSurface)
                .border(1.dp, ControlBorder, RoundedCornerShape(12.dp))
                .clickable(role = Role.Switch) { onToggleAutoKeyboard(!autoKeyboardEnabled) }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                Text("Auto keyboard", color = TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                Text(
                    "Open phone keyboard after tapping a normal text field on PC (never reads text or passwords).",
                    color = TextTertiary,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp
                )
            }
            Text(
                if (autoKeyboardEnabled) "ON" else "OFF",
                color = if (autoKeyboardEnabled) LiveGreen else TextSecondary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Text(
            "Version 0.9.4 · Private Wi-Fi or owner-managed VPN · Pinned TLS. Each session requires fresh QR scan and 6-digit approval on the unlocked PC.",
            color = TextTertiary,
            fontSize = 12.sp,
            lineHeight = 17.sp
        )
        if (lastNotice.isNotEmpty()) {
            Text("Last disconnect: $lastNotice", color = TextSecondary, fontSize = 12.sp)
        }
        if (state is SessionState.Connected) {
            Button(
                onClick = onDisconnect,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = DangerSurface, contentColor = DangerText)
            ) {
                Text("Disconnect", fontWeight = FontWeight.SemiBold)
            }
        }
        TactileButton(if (showManual) "Hide manual pairing" else "Manual pairing", "Toggle manual pairing", Modifier.fillMaxWidth()) {
            showManual = !showManual
        }
        if (showManual) {
            CleanField(endpoint, { endpoint = it }, "Host address")
            CleanField(spki, { spki = it }, "SPKI SHA-256 pin")
            CleanField(cert, { cert = it }, "Certificate SHA-256 pin")
            CleanField(ticket, { ticket = it.take(22) }, "One-time pairing key", secret = true)
            Button(
                onClick = { if (onManualConnect(endpoint, spki, cert, ticket)) ticket = "" },
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = SlateAccent, contentColor = Color.White)
            ) {
                Text("Connect", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun ClickCard(label: String, highlight: Int, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier
            .heightIn(min = 74.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(ControlSurface)
            .border(1.dp, ControlBorder, RoundedCornerShape(18.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        MouseIcon(TextPrimary, 22.dp, highlight = highlight)
        Text(label, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ModeTile(label: String, selected: Boolean, modifier: Modifier, icon: @Composable (Color) -> Unit, onClick: () -> Unit) {
    val bg = if (selected) SlateActive else ControlSurface
    val border = if (selected) ActiveBlue.copy(alpha = 0.7f) else ControlBorder
    val ink = if (selected) Color.White else TextSecondary
    Column(
        modifier = modifier
            .heightIn(min = 60.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(16.dp))
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        icon(ink)
        Text(label, color = ink, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun BarIconButton(a11y: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = a11y },
        contentAlignment = Alignment.Center
    ) {
        when (a11y) {
            "Volume down" -> Text("Vol −", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            "Play or pause" -> PlayIcon(TextPrimary, 20.dp)
            "Volume up" -> Text("Vol +", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            else -> SpeakerIcon(TextPrimary, 20.dp)
        }
    }
}

@Composable
private fun ToolbarIconButton(a11y: String, active: Boolean, tintActive: Color = SlateActive, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(if (active) tintActive else Color.Transparent)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = a11y },
        contentAlignment = Alignment.Center
    ) {
        when (a11y) {
            "Toggle keyboard" -> KeyboardIcon(Color.White, 20.dp)
            "Switch to trackpad cursor" -> CursorIcon(Color.White, 20.dp)
            "Switch to Fit view", "Switch to Fill view" -> FitIcon(Color.White, 19.dp)
            "Hide controls" -> EyeOffIcon(Color.White, 19.dp)
            else -> ZoomIcon(Color.White, 19.dp)
        }
    }
}

@Composable
private fun KeyboardPanel(
    state: SessionState.Connected,
    live: (String, String) -> Boolean,
    autoArmEpoch: Long = 0L,
    disarmEpoch: Long = 0L
) {
    var editor by remember { mutableStateOf<LiveEditor?>(null) }
    var issue by remember { mutableStateOf(false) }
    var shift by remember { mutableStateOf(false) }
    LaunchedEffect(disarmEpoch) {
        if (disarmEpoch > 0L) editor?.disarm()
    }
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text("Tap a text field on PC, then tap Type. Never type passwords.", color = TextSecondary, fontSize = 11.5.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
        TactileButton("Type", "Open phone keyboard") {
            issue = false
            editor?.armAndShow(retryIfWindowSettling = true)
        }
    }
    Box(
        Modifier.fillMaxWidth().heightIn(min = 50.dp)
            .clip(RoundedCornerShape(14.dp)).background(PlaceholderSurface).border(1.dp, ControlBorder, RoundedCornerShape(14.dp)),
        contentAlignment = Alignment.Center
    ) {
        Text(if (issue) "Edit stopped. Tap to start again." else state.keyboard, color = if (issue) DangerText else TextPrimary, fontSize = 13.5.sp)
        AndroidView(
            factory = { context ->
                LiveEditor(context, { op, value ->
                    if (op == "key" && value == "arm") issue = false
                    live(op, value)
                }, { issue = true }).also { editor = it }
            },
            update = { view -> view.applyAutoArm(autoArmEpoch) },
            modifier = Modifier.fillMaxWidth().height(50.dp)
        )
    }
    val rows = listOf(
        listOf("Esc" to "esc", "Bksp" to "backspace", "Enter" to "enter", "Tab" to "tab"),
        listOf("Shift" to "shift", "←" to "left", "↑" to "up", "↓" to "down", "→" to "right"),
        listOf("Copy" to "copy", "Paste" to "paste", "Undo" to "undo")
    )
    for (row in rows) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        for ((label, key) in row) {
            TactileButton(if (key == "shift" && shift) "Shift ✓" else label, key, Modifier.weight(if (key == "shift") 1.3f else 1f)) {
                if (key == "shift") shift = !shift
                else {
                    val shifted = shift && key in listOf("tab", "left", "right", "up", "down")
                    editor?.shortcut(if (shifted) "shift" + key.replaceFirstChar { it.uppercase() } else key)
                    shift = false
                }
            }
        }
    }
}

@Composable
private fun TactileButton(label: String, a11y: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp).semantics { contentDescription = a11y },
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(containerColor = ControlSurface, contentColor = TextPrimary),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
    ) {
        Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun CleanField(value: String, onValueChange: (String) -> Unit, label: String, secret: Boolean = false) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, fontSize = 13.sp) },
        singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = ActiveBlue,
            unfocusedBorderColor = ControlBorder,
            focusedLabelColor = ActiveBlue,
            unfocusedLabelColor = TextTertiary,
            focusedTextColor = TextPrimary,
            unfocusedTextColor = TextPrimary,
            cursorColor = ActiveBlue
        )
    )
}

// Crisp minimalist vector icons drawn via Compose Canvas (zero extra assets).
@Composable
private fun LaptopIcon(color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(Modifier.size(size)) {
        val sw = this.size.minDimension * 0.065f
        val w = this.size.width; val h = this.size.height
        drawRoundRect(color, topLeft = Offset(w * 0.14f, h * 0.22f), size = Size(w * 0.72f, h * 0.48f), cornerRadius = CornerRadius(sw * 1.4f, sw * 1.4f), style = Stroke(sw))
        drawLine(color, Offset(w * 0.05f, h * 0.76f), Offset(w * 0.95f, h * 0.76f), strokeWidth = sw * 1.3f, cap = StrokeCap.Round)
    }
}

@Composable
private fun MonitorIcon(color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(Modifier.size(size)) {
        val sw = this.size.minDimension * 0.085f
        val w = this.size.width; val h = this.size.height
        drawRoundRect(color, topLeft = Offset(w * 0.12f, h * 0.18f), size = Size(w * 0.76f, h * 0.50f), cornerRadius = CornerRadius(sw * 1.2f, sw * 1.2f), style = Stroke(sw))
        drawLine(color, Offset(w * 0.5f, h * 0.68f), Offset(w * 0.5f, h * 0.84f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.30f, h * 0.84f), Offset(w * 0.70f, h * 0.84f), sw, StrokeCap.Round)
    }
}

@Composable
private fun MouseIcon(color: Color, size: androidx.compose.ui.unit.Dp, highlight: Int) {
    Canvas(Modifier.size(size)) {
        val sw = this.size.minDimension * 0.08f
        val w = this.size.width; val h = this.size.height
        drawRoundRect(color, topLeft = Offset(w * 0.24f, h * 0.10f), size = Size(w * 0.52f, h * 0.80f), cornerRadius = CornerRadius(w * 0.26f, w * 0.26f), style = Stroke(sw))
        if (highlight == 1) drawRoundRect(ActiveBlue, Offset(w * 0.28f, h * 0.15f), Size(w * 0.21f, h * 0.25f), CornerRadius(w * 0.12f, w * 0.12f))
        if (highlight == 2) drawRoundRect(ActiveBlue, Offset(w * 0.51f, h * 0.15f), Size(w * 0.21f, h * 0.25f), CornerRadius(w * 0.12f, w * 0.12f))
        drawLine(color, Offset(w * 0.5f, h * 0.10f), Offset(w * 0.5f, h * 0.42f), sw)
        drawLine(color, Offset(w * 0.24f, h * 0.42f), Offset(w * 0.76f, h * 0.42f), sw)
    }
}

@Composable
private fun KeyboardIcon(color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(Modifier.size(size)) {
        val sw = this.size.minDimension * 0.08f
        val w = this.size.width; val h = this.size.height
        drawRoundRect(color, Offset(w * 0.08f, h * 0.24f), Size(w * 0.84f, h * 0.52f), CornerRadius(sw, sw), style = Stroke(sw))
        for (i in 0..3) {
            drawCircle(color, sw * 0.65f, Offset(w * (0.24f + i * 0.17f), h * 0.42f))
        }
        drawLine(color, Offset(w * 0.28f, h * 0.60f), Offset(w * 0.72f, h * 0.60f), sw, StrokeCap.Round)
    }
}

@Composable
private fun PlayIcon(color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        val path = Path().apply {
            moveTo(w * 0.26f, h * 0.18f)
            lineTo(w * 0.82f, h * 0.50f)
            lineTo(w * 0.26f, h * 0.82f)
            close()
        }
        drawPath(path, color, style = Stroke(w * 0.09f, join = StrokeJoin.Round))
    }
}

@Composable
private fun PresentIcon(color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(Modifier.size(size)) {
        val sw = this.size.minDimension * 0.085f
        val w = this.size.width; val h = this.size.height
        drawLine(color, Offset(w * 0.10f, h * 0.20f), Offset(w * 0.90f, h * 0.20f), sw, StrokeCap.Round)
        drawRect(color, Offset(w * 0.18f, h * 0.20f), Size(w * 0.64f, h * 0.46f), style = Stroke(sw))
        drawLine(color, Offset(w * 0.50f, h * 0.66f), Offset(w * 0.34f, h * 0.88f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.50f, h * 0.66f), Offset(w * 0.66f, h * 0.88f), sw, StrokeCap.Round)
    }
}

@Composable
private fun SpeakerIcon(color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height; val sw = w * 0.09f
        val path = Path().apply {
            moveTo(w * 0.16f, h * 0.38f); lineTo(w * 0.34f, h * 0.38f)
            lineTo(w * 0.54f, h * 0.20f); lineTo(w * 0.54f, h * 0.80f)
            lineTo(w * 0.34f, h * 0.62f); lineTo(w * 0.16f, h * 0.62f); close()
        }
        drawPath(path, color, style = Stroke(sw, join = StrokeJoin.Round))
        drawArc(color, -45f, 90f, false, Offset(w * 0.46f, h * 0.32f), Size(w * 0.28f, h * 0.36f), style = Stroke(sw, cap = StrokeCap.Round))
    }
}

@Composable
private fun CursorIcon(color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        val path = Path().apply {
            moveTo(w * 0.26f, h * 0.16f)
            lineTo(w * 0.78f, h * 0.54f)
            lineTo(w * 0.52f, h * 0.60f)
            lineTo(w * 0.40f, h * 0.84f)
            close()
        }
        drawPath(path, color)
    }
}

@Composable
private fun RotateIcon(color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(Modifier.size(size)) {
        val sw = this.size.minDimension * 0.095f; val w = this.size.width; val h = this.size.height
        drawArc(color, -60f, 260f, false, Offset(w * 0.16f, h * 0.16f), Size(w * 0.68f, h * 0.68f), style = Stroke(sw, cap = StrokeCap.Round))
        drawLine(color, Offset(w * 0.68f, h * 0.12f), Offset(w * 0.72f, h * 0.30f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.68f, h * 0.12f), Offset(w * 0.50f, h * 0.18f), sw, StrokeCap.Round)
    }
}

@Composable
private fun EyeOffIcon(color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(Modifier.size(size)) {
        val sw = this.size.minDimension * 0.095f; val w = this.size.width; val h = this.size.height
        val top = Path().apply {
            moveTo(w * 0.12f, h * 0.50f)
            quadraticTo(w * 0.50f, h * 0.16f, w * 0.88f, h * 0.50f)
            quadraticTo(w * 0.50f, h * 0.84f, w * 0.12f, h * 0.50f)
        }
        drawPath(top, color, style = Stroke(sw, join = StrokeJoin.Round))
        drawLine(color, Offset(w * 0.18f, h * 0.18f), Offset(w * 0.82f, h * 0.82f), sw * 1.1f, StrokeCap.Round)
    }
}

@Composable
private fun FitIcon(color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(Modifier.size(size)) {
        val sw = this.size.minDimension * 0.095f; val w = this.size.width; val h = this.size.height; val l = w * 0.22f
        drawLine(color, Offset(w * 0.16f, h * 0.16f), Offset(w * 0.16f + l, h * 0.16f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.16f, h * 0.16f), Offset(w * 0.16f, h * 0.16f + l), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.84f, h * 0.16f), Offset(w * 0.84f - l, h * 0.16f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.84f, h * 0.16f), Offset(w * 0.84f, h * 0.16f + l), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.16f, h * 0.84f), Offset(w * 0.16f + l, h * 0.84f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.16f, h * 0.84f), Offset(w * 0.16f, h * 0.84f - l), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.84f, h * 0.84f), Offset(w * 0.84f - l, h * 0.84f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.84f, h * 0.84f), Offset(w * 0.84f, h * 0.84f - l), sw, StrokeCap.Round)
    }
}

@Composable
private fun ZoomIcon(color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(Modifier.size(size)) {
        val sw = this.size.minDimension * 0.095f; val w = this.size.width; val h = this.size.height
        val r = w * 0.28f; val c = Offset(w * 0.44f, h * 0.44f)
        drawCircle(color, r, c, style = Stroke(sw))
        drawLine(color, Offset(c.x - r * 0.45f, c.y), Offset(c.x + r * 0.45f, c.y), sw, StrokeCap.Round)
        drawLine(color, Offset(c.x, c.y - r * 0.45f), Offset(c.x, c.y + r * 0.45f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.64f, h * 0.64f), Offset(w * 0.86f, h * 0.86f), sw * 1.15f, StrokeCap.Round)
    }
}

@Composable
private fun HangupIcon(color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        drawArc(color, 200f, 140f, false, Offset(w * 0.10f, h * 0.36f), Size(w * 0.80f, h * 0.56f), style = Stroke(w * 0.15f, cap = StrokeCap.Round))
    }
}

@Composable
private fun GearIcon(color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height; val sw = w * 0.085f
        val c = Offset(w / 2f, h / 2f)
        drawCircle(color, w * 0.16f, c, style = Stroke(sw))
        drawCircle(color, w * 0.33f, c, style = Stroke(sw))
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0)
            val dx = kotlin.math.cos(a).toFloat()
            val dy = kotlin.math.sin(a).toFloat()
            drawLine(color, Offset(c.x + dx * w * 0.33f, c.y + dy * h * 0.33f), Offset(c.x + dx * w * 0.44f, c.y + dy * h * 0.44f), sw * 1.1f, StrokeCap.Round)
        }
    }
}

@Composable
private fun PlusIcon(color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(Modifier.size(size)) {
        val sw = this.size.minDimension * 0.11f; val w = this.size.width; val h = this.size.height
        drawLine(color, Offset(w * 0.22f, h / 2f), Offset(w * 0.78f, h / 2f), sw, StrokeCap.Round)
        drawLine(color, Offset(w / 2f, h * 0.22f), Offset(w / 2f, h * 0.78f), sw, StrokeCap.Round)
    }
}

@Composable
private fun ChevronRightIcon(color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(Modifier.size(size)) {
        val sw = this.size.minDimension * 0.11f; val w = this.size.width; val h = this.size.height
        drawLine(color, Offset(w * 0.36f, h * 0.22f), Offset(w * 0.66f, h * 0.50f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.66f, h * 0.50f), Offset(w * 0.36f, h * 0.78f), sw, StrokeCap.Round)
    }
}

@Composable
private fun ChevronUpIcon(color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(Modifier.size(size)) {
        val sw = this.size.minDimension * 0.11f; val w = this.size.width; val h = this.size.height
        drawLine(color, Offset(w * 0.22f, h * 0.64f), Offset(w * 0.50f, h * 0.36f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.50f, h * 0.36f), Offset(w * 0.78f, h * 0.64f), sw, StrokeCap.Round)
    }
}

@Composable
private fun ChevronDownIcon(color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(Modifier.size(size)) {
        val sw = this.size.minDimension * 0.11f; val w = this.size.width; val h = this.size.height
        drawLine(color, Offset(w * 0.22f, h * 0.36f), Offset(w * 0.50f, h * 0.64f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.50f, h * 0.64f), Offset(w * 0.78f, h * 0.36f), sw, StrokeCap.Round)
    }
}
