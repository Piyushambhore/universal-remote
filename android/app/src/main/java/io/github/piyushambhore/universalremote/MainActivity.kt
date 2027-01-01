package io.github.piyushambhore.universalremote

import android.Manifest
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat

// OLED charcoal + restrained cobalt palette (no gradients, crisp contrast).
private val OledCanvas = Color(0xFF090A0D)
private val SurfaceCard = Color(0xFF12141A)
private val SurfaceRecessed = Color(0xFF0D0F14)
private val SurfaceControl = Color(0xFF1A1D26)
private val Hairline = Color(0xFF242834)
private val GridDot = Color(0xFF282D3B)
private val Cobalt = Color(0xFF2563EB)
private val CobaltBright = Color(0xFF3B82F6)
private val CobaltTint = Color(0xFF111C33)
private val LiveGreen = Color(0xFF22C55E)
private val VerifyAmber = Color(0xFFF59E0B)
private val TextPrimary = Color(0xFFF5F7FA)
private val TextSecondary = Color(0xFF9CA3AF)
private val TextTertiary = Color(0xFF6B7280)
private val DangerText = Color(0xFFF87171)
private val DangerSurface = Color(0xFF231215)
private val DangerBorder = Color(0xFF4C1D24)

class MainActivity : ComponentActivity() {
    private val remoteClient = RemoteClient()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Preserve secure-window safeguard against screenshots of live codes/tokens.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = OledCanvas,
                    surface = SurfaceCard,
                    primary = Cobalt,
                    onPrimary = Color.White,
                    onBackground = TextPrimary,
                    onSurface = TextPrimary
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = OledCanvas) {
                    UniversalRemoteApp(remoteClient)
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        remoteClient.disconnect("App backgrounded. Pair again for a fresh session.")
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
    val sessionEpoch = (state as? SessionState.Connected)?.epoch ?: -1
    var scanning by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf("") }
    var deviceLabel by remember { mutableStateOf("Android phone") }

    // Keep the phone screen awake only while actively connected so auto-lock
    // does not trigger onStop() and silently terminate an active session.
    val isConnected = state is SessionState.Connected
    DisposableEffect(activity, isConnected) {
        if (isConnected) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            localError = ""
            scanning = true
        } else {
            localError = "Camera permission is off. Enable it in Settings or use manual pairing below."
        }
    }

    if (scanning && state is SessionState.Offline) {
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

    UniversalRemoteScreen(
        state = state,
        videoState = videoState,
        deviceLabel = deviceLabel,
        onDeviceLabelChange = { deviceLabel = it.take(24) },
        notice = localError.ifEmpty { (state as? SessionState.Offline)?.notice.orEmpty() },
        onScanClick = {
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
        },
        onManualConnect = { endpoint, spki, cert, ticket ->
            try {
                val payload = PairPayload.fromManual(endpoint, spki, cert, ticket)
                localError = ""
                client.connect(payload, deviceLabel)
                true
            } catch (e: IllegalArgumentException) {
                localError = e.message ?: "Invalid pairing details."
                false
            }
        },
        onDisconnect = { msg -> client.disconnect(msg) },
        onMoveSample = { dx, dy, sens -> client.onMoveSample(dx, dy, sens) },
        onFlushMoves = { client.flushPendingMoves() },
        onCancelMotion = { client.cancelMotion() },
        onClick = { client.sendClick() },
        onScrollStep = { delta -> client.sendScroll(delta) },
        onScrollSample = { delta -> client.onScrollSample(delta) },
        onLive = { op, value -> client.live(sessionEpoch, op, value) },
        onMedia = { act -> client.sendMedia(act) },
        onCalculator = { client.launchCalculator() },
        onStartDesktop = { client.startDesktopView() },
        onStopDesktop = { client.stopDesktopView() },
        onAbsMove = { nx, ny -> client.sendAbs(nx, ny) },
        onTapAt = { nx, ny -> client.tapAt(nx, ny) },
        onDragStartAt = { nx, ny -> client.dragStartAt(sessionEpoch, nx, ny) },
        onToggleOrientation = {
            val current = activity?.resources?.configuration?.orientation
            activity?.requestedOrientation = if (current == Configuration.ORIENTATION_LANDSCAPE) {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            } else {
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            }
        }
    )
}

@Composable
internal fun UniversalRemoteScreen(
    state: SessionState,
    videoState: VideoUiState = VideoUiState(),
    deviceLabel: String,
    onDeviceLabelChange: (String) -> Unit,
    notice: String,
    onScanClick: () -> Unit,
    onManualConnect: (String, String, String, String) -> Boolean,
    onDisconnect: (String) -> Unit,
    onMoveSample: (Float, Float, Float) -> Unit,
    onFlushMoves: () -> Unit,
    onCancelMotion: () -> Unit,
    onClick: () -> Boolean,
    onScrollStep: (Int) -> Boolean,
    onScrollSample: (Float) -> Unit,
    onLive: (String, String) -> Boolean,
    onMedia: (String) -> Boolean,
    onCalculator: () -> Boolean,
    onStartDesktop: () -> Boolean = { false },
    onStopDesktop: () -> Boolean = { false },
    onAbsMove: (Int, Int) -> Boolean = { _, _ -> false },
    onTapAt: (Int, Int) -> Boolean = { _, _ -> false },
    onDragStartAt: (Int, Int) -> Boolean = { _, _ -> false },
    onToggleOrientation: () -> Unit = {}
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OledCanvas)
            .safeDrawingPadding()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        when (state) {
            is SessionState.Offline -> OfflineView(
                deviceLabel = deviceLabel,
                onDeviceLabelChange = onDeviceLabelChange,
                notice = notice,
                onScanClick = onScanClick,
                onManualConnect = onManualConnect
            )
            is SessionState.Pairing -> PairingView(
                origin = state.origin,
                fingerprint = state.shortFingerprint,
                onCancel = { onDisconnect("Pairing cancelled.") }
            )
            is SessionState.Verify -> VerifyView(
                digits = state.digits,
                origin = state.origin,
                fingerprint = state.shortFingerprint,
                onCancel = { onDisconnect("Approval cancelled.") }
            )
            is SessionState.Connected -> ConnectedView(
                state = state,
                videoState = videoState,
                onDisconnect = { onDisconnect("Disconnected.") },
                onMoveSample = onMoveSample,
                onFlushMoves = onFlushMoves,
                onCancelMotion = onCancelMotion,
                onClick = onClick,
                onScrollStep = onScrollStep,
                onScrollSample = onScrollSample,
                onLive = onLive,
                onMedia = onMedia,
                onCalculator = onCalculator,
                onStartDesktop = onStartDesktop,
                onStopDesktop = onStopDesktop,
                onAbsMove = onAbsMove,
                onTapAt = onTapAt,
                onDragStartAt = onDragStartAt,
                onToggleOrientation = onToggleOrientation
            )
        }
    }
}

@Composable
private fun StatusPill(label: String, dotColor: Color, textColor: Color = TextSecondary) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(SurfaceCard)
            .border(1.dp, Hairline, CircleShape)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(dotColor))
        Text(label, color = textColor, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun OfflineView(
    deviceLabel: String,
    onDeviceLabelChange: (String) -> Unit,
    notice: String,
    onScanClick: () -> Unit,
    onManualConnect: (String, String, String, String) -> Boolean
) {
    var showOptions by remember { mutableStateOf(false) }
    var endpoint by remember { mutableStateOf("") }
    var spki by remember { mutableStateOf("") }
    var cert by remember { mutableStateOf("") }
    var ticket by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_brand),
                contentDescription = "Universal Remote logo",
                modifier = Modifier.size(34.dp).clip(RoundedCornerShape(9.dp))
            )
            Spacer(Modifier.width(10.dp))
            Text(
                "Universal Remote",
                color = TextPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            StatusPill("Not connected", TextTertiary)
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Minimal geometric pairing mark (no gradients, calm hardware aesthetic).
            Box(
                modifier = Modifier
                    .size(68.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(CobaltTint)
                    .border(1.dp, CobaltBright.copy(alpha = 0.45f), RoundedCornerShape(20.dp)),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(28.dp)) {
                    val s = size.minDimension
                    val stroke = 2.6.dp.toPx()
                    val len = s * 0.28f
                    // Four crisp QR viewfinder corners.
                    drawLine(CobaltBright, Offset(0f, 0f), Offset(len, 0f), stroke)
                    drawLine(CobaltBright, Offset(0f, 0f), Offset(0f, len), stroke)
                    drawLine(CobaltBright, Offset(s, 0f), Offset(s - len, 0f), stroke)
                    drawLine(CobaltBright, Offset(s, 0f), Offset(s, len), stroke)
                    drawLine(CobaltBright, Offset(0f, s), Offset(len, s), stroke)
                    drawLine(CobaltBright, Offset(0f, s), Offset(0f, s - len), stroke)
                    drawLine(CobaltBright, Offset(s, s), Offset(s - len, s), stroke)
                    drawLine(CobaltBright, Offset(s, s), Offset(s, s - len), stroke)
                    drawCircle(CobaltBright, radius = s * 0.10f, center = Offset(s / 2f, s / 2f))
                }
            }

            Text(
                text = "Ready to connect",
                color = TextPrimary,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = "Open Universal Remote on your computer over the same Wi-Fi, then scan its QR code.",
                color = TextSecondary,
                fontSize = 15.sp,
                lineHeight = 22.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 12.dp)
            )

            Spacer(Modifier.height(4.dp))

            Button(
                onClick = onScanClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .semantics { contentDescription = "Scan QR code to pair with your computer" },
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Cobalt,
                    contentColor = Color.White
                )
            ) {
                Text("Scan QR code", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }

            if (notice.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(DangerSurface)
                        .border(1.dp, DangerBorder, RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 11.dp)
                ) {
                    Text(notice, color = DangerText, fontSize = 13.5.sp, lineHeight = 19.sp)
                }
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(SurfaceCard)
                    .border(1.dp, Hairline, RoundedCornerShape(14.dp))
                    .clickable(role = Role.Button) { showOptions = !showOptions }
                    .heightIn(min = 50.dp)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Options & manual pairing", color = TextSecondary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(if (showOptions) "Hide" else "Open", color = CobaltBright, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            if (showOptions) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(SurfaceCard)
                        .border(1.dp, Hairline, RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CleanField(deviceLabel, onDeviceLabelChange, "Device name (max 24 chars)")
                    CleanField(endpoint, { endpoint = it }, "Host address (https://IP:8443)")
                    CleanField(spki, { spki = it }, "SPKI SHA-256 pin")
                    CleanField(cert, { cert = it }, "Certificate SHA-256 pin")
                    CleanField(ticket, { ticket = it.take(22) }, "One-time pairing key", secret = true)
                    Button(
                        onClick = {
                            if (onManualConnect(endpoint, spki, cert, ticket)) ticket = ""
                        },
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = SurfaceControl, contentColor = TextPrimary)
                    ) {
                        Text("Connect manually", fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Text(
                text = "Private Wi-Fi · Pinned TLS · v0.9.0",
                color = TextTertiary,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
            )
            Text(
                text = "Windows PC → Phone Remote Desktop (opt-in on unlocked PC), live keyboard, hold-to-drag, scroll & media.",
                color = TextTertiary,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
            )
        }
    }
}

@Composable
private fun PairingView(origin: String, fingerprint: String, onCancel: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(SurfaceCard)
                .border(1.dp, Hairline, RoundedCornerShape(20.dp))
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            StatusPill("Verifying identity", CobaltBright, CobaltBright)
            Text("Connecting securely…", color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("Checking your computer's pinned TLS identity.", color = TextSecondary, fontSize = 14.sp, textAlign = TextAlign.Center)
            DiagnosticsToggle(origin, fingerprint)
            DangerButton("Cancel", onCancel)
        }
    }
}

@Composable
private fun VerifyView(digits: String, origin: String, fingerprint: String, onCancel: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(SurfaceCard)
                .border(1.dp, Hairline, RoundedCornerShape(22.dp))
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            StatusPill("Waiting for approval", VerifyAmber, VerifyAmber)
            Text("Enter on your computer", color = TextPrimary, fontSize = 23.sp, fontWeight = FontWeight.Bold)
            Text(
                "Type this 6-digit code in the visible desktop window within 45 seconds.",
                color = TextSecondary,
                fontSize = 14.sp,
                textAlign = TextAlign.Center
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(SurfaceRecessed)
                    .border(1.dp, Hairline, RoundedCornerShape(16.dp))
                    .padding(vertical = 24.dp)
                    .semantics { contentDescription = "Verification code ${digits.toCharArray().joinToString(" ")}" },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = digits,
                    color = TextPrimary,
                    fontSize = 44.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 8.sp,
                    style = TextStyle(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum")
                )
            }
            DiagnosticsToggle(origin, fingerprint)
            DangerButton("Cancel pairing", onCancel)
        }
    }
}

@Composable
private fun ConnectedView(
    state: SessionState.Connected,
    videoState: VideoUiState,
    onDisconnect: () -> Unit,
    onMoveSample: (Float, Float, Float) -> Unit,
    onFlushMoves: () -> Unit,
    onCancelMotion: () -> Unit,
    onClick: () -> Boolean,
    onScrollStep: (Int) -> Boolean,
    onScrollSample: (Float) -> Unit,
    onLive: (String, String) -> Boolean,
    onMedia: (String) -> Boolean,
    onCalculator: () -> Boolean,
    onStartDesktop: () -> Boolean,
    onStopDesktop: () -> Boolean,
    onAbsMove: (Int, Int) -> Boolean,
    onTapAt: (Int, Int) -> Boolean,
    onDragStartAt: (Int, Int) -> Boolean,
    onToggleOrientation: () -> Unit
) {
    val hasDesktop = "desktop1" in state.capabilities
    var desktopMode by remember(state.epoch, hasDesktop) { mutableStateOf(hasDesktop) }
    val config = LocalConfiguration.current
    val isLandscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
    var showMedia by remember { mutableStateOf(true) }
    var showType by remember { mutableStateOf(false) }
    val sensitivity = remember { mutableFloatStateOf(1.5f) }
    val minutes = state.secondsLeft / 60
    val seconds = state.secondsLeft % 60
    val timerLabel = if (state.secondsLeft == 0) "Until disconnect" else "%d:%02d".format(minutes, seconds)

    if (hasDesktop && desktopMode) {
        androidx.compose.runtime.LaunchedEffect(state.epoch) {
            onStartDesktop()
        }
        RemoteDesktopView(
            state = state,
            videoState = videoState,
            timerLabel = timerLabel,
            onSwitchToTrackpad = { onStopDesktop(); desktopMode = false },
            onRetryStream = { onStartDesktop() },
            onStopStream = { onStopDesktop() },
            onDisconnect = onDisconnect,
            onAbsMove = onAbsMove,
            onTapAt = onTapAt,
            onDragStartAt = onDragStartAt,
            onScrollStep = onScrollStep,
            onLive = onLive,
            onToggleOrientation = onToggleOrientation
        )
        return
    }

    // Persistent compact connected header with always-visible Disconnect.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(CircleShape)
                .background(SurfaceCard)
                .border(1.dp, Hairline, CircleShape)
                .padding(horizontal = 13.dp, vertical = 9.dp)
                .semantics { contentDescription = "Connected to ${state.platform}, $timerLabel remaining" },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(LiveGreen))
            Text(
                state.platform,
                color = TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.weight(1f))
            Text(
                timerLabel,
                color = TextSecondary,
                fontSize = 13.sp,
                style = TextStyle(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum")
            )
        }

        Button(
            onClick = onDisconnect,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .semantics { contentDescription = "Disconnect from ${state.platform}" },
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = DangerSurface,
                contentColor = DangerText
            ),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 0.dp)
        ) {
            Text("Disconnect", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }

    val controlsContent: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if ("pointer" in state.capabilities) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { onClick() },
                        modifier = Modifier
                            .weight(1.7f)
                            .height(52.dp)
                            .semantics { contentDescription = "Left click" },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Cobalt, contentColor = Color.White)
                    ) {
                        Text("Click", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                    TactileButton("↑", "Scroll up", Modifier.weight(0.9f)) { onScrollStep(1) }
                    TactileButton("↓", "Scroll down", Modifier.weight(0.9f)) { onScrollStep(-1) }
                }
            }

            // Visible capability strip so implemented 0.9 features are immediately discoverable.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (hasDesktop) {
                    TabChip("Desktop", false, Modifier) { desktopMode = true }
                }
                if ("live1" in state.capabilities) CapabilityBadge("Live keys")
                if ("pointer" in state.capabilities) CapabilityBadge("Drag")
                if ("pointer" in state.capabilities) CapabilityBadge("Scroll")
                if ("media" in state.capabilities) CapabilityBadge("Media")
                if ("calculator" in state.capabilities) CapabilityBadge("Calc")
            }

            // Cohesive secondary tool toggle bar (keeps default screen calm & uncluttered).
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .background(SurfaceCard)
                    .border(1.dp, Hairline, RoundedCornerShape(13.dp))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if ("media" in state.capabilities) {
                    TabChip("Media", showMedia, Modifier.weight(1f)) {
                        showMedia = true; showType = false
                    }
                }
                if ("text" in state.capabilities) {
                    TabChip("Type", showType, Modifier.weight(1f)) {
                        showType = true; showMedia = false
                    }
                }
                if ("pointer" in state.capabilities) {
                    TabChip("Speed", !showMedia && !showType, Modifier.weight(1f)) {
                        showMedia = false; showType = false
                    }
                }
            }

            if (showMedia && "media" in state.capabilities) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TactileButton("Play/Pause", "Play or pause media", Modifier.weight(1.35f)) { onMedia("toggle") }
                    TactileButton("Vol −", "Volume down", Modifier.weight(1f)) { onMedia("down") }
                    TactileButton("Vol +", "Volume up", Modifier.weight(1f)) { onMedia("up") }
                    TactileButton("Mute", "Mute or unmute volume", Modifier.weight(1f)) { onMedia("mute") }
                }
            } else if (showType && "text" in state.capabilities) {
                if ("live1" in state.capabilities) {
                    androidx.compose.runtime.key(state.epoch) { KeyboardPanel(state, onLive) }
                } else Text("Update the computer app to use live typing.", color = TextSecondary)
            } else if ("pointer" in state.capabilities) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(SurfaceCard)
                        .border(1.dp, Hairline, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Pointer speed", color = TextSecondary, fontSize = 13.sp)
                        Text(
                            "%.1f×".format(sensitivity.floatValue),
                            color = TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum")
                        )
                    }
                    Slider(
                        value = sensitivity.floatValue,
                        onValueChange = { sensitivity.floatValue = it },
                        valueRange = 0.5f..3.0f,
                        modifier = Modifier.semantics { contentDescription = "Pointer speed multiplier" },
                        colors = SliderDefaults.colors(
                            thumbColor = CobaltBright,
                            activeTrackColor = Cobalt,
                            inactiveTrackColor = Hairline
                        )
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if ("calculator" in state.capabilities) {
                    TactileButton("Calculator", "Open Calculator on desktop", Modifier.weight(1f)) { onCalculator() }
                }
            }

            if (state.notice.isNotEmpty()) {
                Text(state.notice, color = DangerText, fontSize = 13.sp)
            }

            DiagnosticsToggle("", state.shortFingerprint)
        }
    }

    if (isLandscape && "pointer" in state.capabilities) {
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            TrackpadRow(
                modifier = Modifier.weight(1.45f).fillMaxHeight(),
                sensitivity = sensitivity.floatValue,
                onMoveSample = onMoveSample,
                onFlushMoves = onFlushMoves,
                onCancelMotion = onCancelMotion,
                onClick = onClick,
                onScrollSample = onScrollSample,
                drag = if ("live1" in state.capabilities) { value -> onLive("drag", value) } else null
            )
            Column(
                modifier = Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.Top
            ) {
                controlsContent()
            }
        }
    } else {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if ("pointer" in state.capabilities) {
                val padHeight = (config.screenHeightDp * 0.44f).dp.coerceIn(260.dp, 460.dp)
                TrackpadRow(
                    modifier = Modifier.fillMaxWidth().height(padHeight),
                    sensitivity = sensitivity.floatValue,
                    onMoveSample = onMoveSample,
                    onFlushMoves = onFlushMoves,
                    onCancelMotion = onCancelMotion,
                    onClick = onClick,
                    onScrollSample = onScrollSample,
                drag = if ("live1" in state.capabilities) { value -> onLive("drag", value) } else null
                )
            }
            controlsContent()
        }
    }
}

@Composable
private fun KeyboardPanel(state: SessionState.Connected, live: (String, String) -> Boolean) {
    var editor by remember { mutableStateOf<LiveEditor?>(null) }
    var issue by remember { mutableStateOf(false) }
    var shift by remember { mutableStateOf(false) }
    Text("Select a field on the computer. Tap below. Do not type passwords.", color = TextSecondary, fontSize = 13.sp)
    Box(Modifier.fillMaxWidth().heightIn(min = 54.dp)
        .clip(RoundedCornerShape(14.dp)).background(SurfaceRecessed), contentAlignment = Alignment.Center) {
        Text(if (issue) "Edit stopped. Tap to start again." else state.keyboard,
            color = if (issue) DangerText else TextPrimary)
        AndroidView(factory = { context ->
            LiveEditor(context, { op, value ->
                if (op == "key" && value == "arm") issue = false
                live(op, value)
            }, { issue = true }).also { editor = it }
        }, modifier = Modifier.fillMaxWidth().height(54.dp))
    }
    val rows = listOf(
        listOf("Esc" to "esc", "Backspace" to "backspace", "Enter" to "enter", "Tab" to "tab"),
        listOf("Shift" to "shift", "←" to "left", "↑" to "up", "↓" to "down", "→" to "right"),
        listOf("Copy" to "copy", "Paste" to "paste", "Undo" to "undo"),
        listOf("Previous slide" to "previous", "Next slide" to "next")
    )
    for (row in rows) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((label, key) in row) {
            TactileButton(if (key == "shift" && shift) "Shift ✓" else label, key,
                Modifier.weight(if (key == "backspace" || key == "shift") 1.5f else 1f)) {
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
private fun TrackpadRow(
    modifier: Modifier,
    sensitivity: Float,
    onMoveSample: (Float, Float, Float) -> Unit,
    onFlushMoves: () -> Unit,
    onCancelMotion: () -> Unit,
    onClick: () -> Boolean,
    onScrollSample: (Float) -> Unit,
    drag: ((String) -> Boolean)?
) {
    var padActive by remember { mutableStateOf(false) }
    var railActive by remember { mutableStateOf(false) }

    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(22.dp))
                .background(SurfaceRecessed)
                .border(
                    width = if (padActive) 1.5.dp else 1.dp,
                    color = if (padActive) CobaltBright else Hairline,
                    shape = RoundedCornerShape(22.dp)
                )
                .semantics { contentDescription = "Trackpad. Swipe to move, tap to click. Scroll with two fingers." }
                .pointerInput(sensitivity, drag != null) {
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
                                        if (elapsed >= 400 && drag != null) held = drag("down")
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
                                    if (!moved && !scrolling && elapsed < 350) onClick()
                                    done = true
                                    break
                                }
                            }
                        } finally {
                            if (!done) onCancelMotion()
                            if (held) drag?.invoke("up")
                            padActive = false
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            // Subtle tactile hardware dot-grid surface.
            Canvas(modifier = Modifier.fillMaxSize()) {
                val step = 22.dp.toPx()
                val radius = 1.15.dp.toPx()
                var y = step
                while (y < size.height - step * 0.5f) {
                    var x = step
                    while (x < size.width - step * 0.5f) {
                        drawCircle(color = GridDot, radius = radius, center = Offset(x, y))
                        x += step
                    }
                    y += step
                }
            }
            Text(
                text = if (drag == null) "Move · Tap · Two fingers to scroll" else "Tap · Hold to drag · Two fingers to scroll",
                color = if (padActive) TextSecondary else TextTertiary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
        }

        // Tactile vertical scroll rail with discrete grip marks.
        Box(
            modifier = Modifier
                .width(54.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(22.dp))
                .background(SurfaceRecessed)
                .border(
                    width = if (railActive) 1.5.dp else 1.dp,
                    color = if (railActive) CobaltBright else Hairline,
                    shape = RoundedCornerShape(22.dp)
                )
                .semantics { contentDescription = "Vertical scroll strip. Drag up or down to scroll." }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { railActive = true },
                        onDragEnd = { railActive = false; onFlushMoves() },
                        onDragCancel = { railActive = false; onCancelMotion() }
                    ) { change, dragAmount ->
                        change.consume()
                        onScrollSample(-dragAmount.y / 22f)
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = size.width / 2f
                val half = 8.dp.toPx()
                val step = 18.dp.toPx()
                var y = step * 1.4f
                while (y < size.height - step * 1.2f) {
                    drawLine(
                        color = if (railActive) CobaltBright else GridDot,
                        start = Offset(cx - half, y),
                        end = Offset(cx + half, y),
                        strokeWidth = 1.6.dp.toPx()
                    )
                    y += step
                }
            }
        }
    }
}

@Composable
private fun CapabilityBadge(label: String) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(SurfaceCard)
            .border(1.dp, Hairline, CircleShape)
            .padding(horizontal = 9.dp, vertical = 4.dp)
    ) {
        Text(label, color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun TabChip(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .heightIn(min = 42.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) CobaltTint else Color.Transparent)
            .border(1.dp, if (selected) CobaltBright.copy(alpha = 0.5f) else Color.Transparent, RoundedCornerShape(9.dp))
            .clickable(role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (selected) Color.White else TextSecondary,
            fontSize = 13.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
        )
    }
}

@Composable
private fun TactileButton(label: String, a11y: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier
            .heightIn(min = 48.dp)
            .semantics { contentDescription = a11y },
        shape = RoundedCornerShape(13.dp),
        colors = ButtonDefaults.buttonColors(containerColor = SurfaceControl, contentColor = TextPrimary),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 0.dp)
    ) {
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun DangerButton(label: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(50.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = DangerSurface, contentColor = DangerText)
    ) {
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun DiagnosticsToggle(origin: String, fingerprint: String) {
    var open by remember { mutableStateOf(false) }
    val lines = listOfNotNull(
        origin.takeIf { it.isNotBlank() }?.let { "Host: $it" },
        fingerprint.takeIf { it.isNotBlank() }?.let { "Fingerprint: $it" }
    )
    if (lines.isEmpty()) return
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button) { open = !open }
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                if (open) "Hide connection details" else "Connection details",
                color = TextTertiary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium
            )
        }
        if (open) {
            Text(
                text = lines.joinToString("\n"),
                color = TextSecondary,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(SurfaceRecessed)
                    .border(1.dp, Hairline, RoundedCornerShape(10.dp))
                    .padding(12.dp)
            )
        }
    }
}

@Composable
private fun CleanField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    secret: Boolean = false
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, fontSize = 13.sp) },
        singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = CobaltBright,
            unfocusedBorderColor = Hairline,
            focusedLabelColor = CobaltBright,
            unfocusedLabelColor = TextTertiary,
            focusedTextColor = TextPrimary,
            unfocusedTextColor = TextPrimary,
            cursorColor = CobaltBright
        )
    )
}

@Composable
private fun RemoteDesktopView(
    state: SessionState.Connected,
    videoState: VideoUiState,
    timerLabel: String,
    onSwitchToTrackpad: () -> Unit,
    onRetryStream: () -> Unit,
    onStopStream: () -> Unit,
    onDisconnect: () -> Unit,
    onAbsMove: (Int, Int) -> Boolean,
    onTapAt: (Int, Int) -> Boolean,
    onDragStartAt: (Int, Int) -> Boolean,
    onScrollStep: (Int) -> Boolean,
    onLive: (String, String) -> Boolean,
    onToggleOrientation: () -> Unit
) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    var showKeyboard by remember { mutableStateOf(false) }

    val statsText = when {
        videoState.streaming -> "${videoState.width}×${videoState.height} · %.0f fps · ${videoState.lastKb} KB".format(videoState.fps)
        videoState.connecting -> "Connecting stream…"
        videoState.notice.isNotEmpty() -> videoState.notice
        else -> "Stream stopped"
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Compact top bar with honest measured stream telemetry and clear Disconnect.
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(SurfaceCard)
                    .border(1.dp, Hairline, CircleShape)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier.size(7.dp).clip(CircleShape)
                        .background(if (videoState.streaming) LiveGreen else VerifyAmber)
                )
                Text(
                    statsText,
                    color = TextPrimary,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    timerLabel,
                    color = TextSecondary,
                    fontSize = 11.sp,
                    style = TextStyle(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum")
                )
            }
            TactileButton("Rotate", "Toggle landscape or portrait") { onToggleOrientation() }
            Button(
                onClick = onDisconnect,
                modifier = Modifier.heightIn(min = 42.dp),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = DangerSurface, contentColor = DangerText),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 0.dp)
            ) {
                Text("Stop", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        // Live Windows desktop canvas with zoom, pan, and exact normalized touch mapping.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .background(Color.Black)
                .border(1.dp, Hairline, RoundedCornerShape(14.dp))
                .onSizeChanged { viewSize = it }
                .pointerInput(videoState.width, videoState.height) {
                    awaitEachGesture {
                        val first = awaitFirstDown()
                        first.consume()
                        var moved = false
                        var pinched = false
                        var dragging = false
                        val startPos = first.position
                        val startTime = first.uptimeMillis
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.size >= 2) {
                                    pinched = true
                                    if (dragging) { onLive("drag", "up"); dragging = false }
                                    val zChange = event.calculateZoom()
                                    val pan = event.calculatePan()
                                    val nextZoom = (zoom * zChange).coerceIn(1f, 4f)
                                    val maxX = ((viewSize.width * (nextZoom - 1f)) / 2f).coerceAtLeast(0f)
                                    val maxY = ((viewSize.height * (nextZoom - 1f)) / 2f).coerceAtLeast(0f)
                                    zoom = nextZoom
                                    panX = (panX + pan.x).coerceIn(-maxX, maxX)
                                    panY = (panY + pan.y).coerceIn(-maxY, maxY)
                                } else if (!pinched && pressed.size == 1) {
                                    val lead = pressed.first()
                                    val travel = (lead.position - startPos).getDistance()
                                    val elapsed = lead.uptimeMillis - startTime
                                    if (!moved && travel >= viewConfiguration.touchSlop) {
                                        moved = true
                                        val mapped = CoordinateMapper.mapTouchToNormalized(
                                            startPos.x, startPos.y,
                                            viewSize.width.toFloat(), viewSize.height.toFloat(),
                                            videoState.width, videoState.height,
                                            zoom, panX, panY
                                        )
                                        if (mapped != null && elapsed >= 350L) {
                                            dragging = onDragStartAt(mapped.first, mapped.second)
                                        }
                                    }
                                    if (moved) {
                                        val mapped = CoordinateMapper.mapTouchToNormalized(
                                            lead.position.x, lead.position.y,
                                            viewSize.width.toFloat(), viewSize.height.toFloat(),
                                            videoState.width, videoState.height,
                                            zoom, panX, panY
                                        )
                                        if (mapped != null) {
                                            if (dragging) onAbsMove(mapped.first, mapped.second)
                                            else if (zoom > 1.01f) {
                                                val delta = lead.position - lead.previousPosition
                                                val maxX = ((viewSize.width * (zoom - 1f)) / 2f).coerceAtLeast(0f)
                                                val maxY = ((viewSize.height * (zoom - 1f)) / 2f).coerceAtLeast(0f)
                                                panX = (panX + delta.x).coerceIn(-maxX, maxX)
                                                panY = (panY + delta.y).coerceIn(-maxY, maxY)
                                            } else {
                                                onAbsMove(mapped.first, mapped.second)
                                            }
                                        }
                                    }
                                }
                                event.changes.forEach { it.consume() }
                                if (pressed.isEmpty()) {
                                    if (!moved && !pinched) {
                                        val mapped = CoordinateMapper.mapTouchToNormalized(
                                            startPos.x, startPos.y,
                                            viewSize.width.toFloat(), viewSize.height.toFloat(),
                                            videoState.width, videoState.height,
                                            zoom, panX, panY
                                        )
                                        if (mapped != null) onTapAt(mapped.first, mapped.second)
                                    }
                                    break
                                }
                            }
                        } finally {
                            if (dragging) onLive("drag", "up")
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
                    contentScale = ContentScale.Fit,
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
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        if (videoState.connecting) "Starting Windows screen stream…"
                        else videoState.notice.ifEmpty { "Waiting for desktop stream…" },
                        color = TextSecondary,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center
                    )
                    if (!videoState.connecting) {
                        Button(
                            onClick = onRetryStream,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Cobalt, contentColor = Color.White)
                        ) {
                            Text("Start Viewing", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        if (showKeyboard) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                KeyboardPanel(state, onLive)
            }
        }

        // Bottom control strip: zoom, scroll, keyboard toggle, stream toggle, trackpad mode.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TactileButton("−", "Zoom out", Modifier.weight(0.7f)) {
                zoom = (zoom - 0.5f).coerceAtLeast(1f)
                if (zoom <= 1.01f) { panX = 0f; panY = 0f }
            }
            TactileButton("%.1f×".format(zoom), "Reset zoom", Modifier.weight(0.8f)) {
                zoom = 1f; panX = 0f; panY = 0f
            }
            TactileButton("+", "Zoom in", Modifier.weight(0.7f)) {
                zoom = (zoom + 0.5f).coerceAtMost(4f)
            }
            TactileButton("↑", "Scroll up", Modifier.weight(0.7f)) { onScrollStep(1) }
            TactileButton("↓", "Scroll down", Modifier.weight(0.7f)) { onScrollStep(-1) }
            TactileButton(if (showKeyboard) "Hide" else "Type", "Toggle keyboard and shortcuts", Modifier.weight(1f)) {
                showKeyboard = !showKeyboard
            }
            TactileButton("Pad", "Switch to Trackpad mode", Modifier.weight(0.85f)) { onSwitchToTrackpad() }
            if (videoState.streaming) {
                TactileButton("Pause", "Stop screen streaming", Modifier.weight(0.9f)) { onStopStream() }
            }
        }
    }
}
