package io.github.piyushambhore.universalremote

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlin.math.abs
import kotlin.math.sign

private val BgDark = Color(0xFF070D18)
private val CardDark = Color(0xFF12223B)
private val CardBorder = Color(0xFF284166)
private val ButtonDark = Color(0xFF203554)
private val AccentBlue = Color(0xFF8EC8FF)
private val StatusTeal = Color(0xFF79F0DF)
private val TextLight = Color(0xFFF4F7FF)
private val TextMuted = Color(0xFFB3C5DF)
private val DangerRed = Color(0xFFFF9AA2)
private val DangerBg = Color(0xFF462330)

class MainActivity : ComponentActivity() {
    private val remoteClient = RemoteClient()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = BgDark,
                    surface = CardDark,
                    primary = AccentBlue,
                    onPrimary = Color(0xFF061327),
                    onBackground = TextLight,
                    onSurface = TextLight
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = BgDark) {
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
    val state by client.state.collectAsState()
    var scanning by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf("") }
    var deviceLabel by remember { mutableStateOf("Android phone") }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            localError = ""
            scanning = true
        } else {
            localError = "Camera permission denied. Enable it in Settings or use manual details below."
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF0C1830), BgDark)
                )
            )
            .verticalScroll(rememberScrollState())
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        HeaderRow(state)

        when (val current = state) {
            is SessionState.Offline -> OfflineScreen(
                deviceLabel = deviceLabel,
                onDeviceLabelChange = { deviceLabel = it.take(24) },
                notice = localError.ifEmpty { current.notice },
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
                }
            )
            is SessionState.Pairing -> CardContainer {
                Text("Pairing securely…", color = StatusTeal, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                Text("Connecting to ${current.origin}", color = TextLight, fontSize = 14.sp)
                Text(
                    "Pinned fingerprint: ${current.shortFingerprint}",
                    color = TextMuted,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                )
                SecondaryButton("Cancel") { client.disconnect("Pairing cancelled.") }
            }
            is SessionState.Verify -> CardContainer {
                Text("Approve on your desktop", color = TextLight, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Type this 6-digit code into your visible desktop window within 45 seconds.",
                    color = TextMuted,
                    fontSize = 14.sp
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(BgDark)
                        .border(1.dp, CardBorder, RoundedCornerShape(16.dp))
                        .padding(vertical = 22.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = current.digits,
                        color = StatusTeal,
                        fontSize = 40.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 7.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Text(
                    "Host: ${current.origin}\nFingerprint: ${current.shortFingerprint}",
                    color = TextMuted,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace
                )
                SecondaryButton("Cancel") { client.disconnect("Approval cancelled.") }
            }
            is SessionState.Connected -> ConnectedScreen(current, client)
        }

        Text(
            text = "Private Wi-Fi only · Pinned TLS · 15 min max · No background persistence",
            color = TextMuted,
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
        )
    }
}

@Composable
private fun HeaderRow(state: SessionState) {
    val (badgeText, badgeColor, dotColor) = when (state) {
        is SessionState.Offline -> Triple("Offline", TextMuted, Color(0xFF6B81A3))
        is SessionState.Pairing -> Triple("Pairing", AccentBlue, AccentBlue)
        is SessionState.Verify -> Triple("Verify", Color(0xFFFFD88E), Color(0xFFFFD88E))
        is SessionState.Connected -> Triple("Live", StatusTeal, StatusTeal)
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_brand),
            contentDescription = null,
            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(11.dp))
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text("Universal Remote", color = TextLight, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("ANDROID  ·  0.7.1 PREVIEW", color = TextMuted, fontSize = 11.sp)
        }
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(99.dp))
                .background(CardDark)
                .border(1.dp, CardBorder, RoundedCornerShape(99.dp))
                .padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(dotColor))
            Text(badgeText, color = badgeColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun OfflineScreen(
    deviceLabel: String,
    onDeviceLabelChange: (String) -> Unit,
    notice: String,
    onScanClick: () -> Unit,
    onManualConnect: (String, String, String, String) -> Boolean
) {
    var showManual by remember { mutableStateOf(false) }
    var endpoint by remember { mutableStateOf("") }
    var spki by remember { mutableStateOf("") }
    var cert by remember { mutableStateOf("") }
    var ticket by remember { mutableStateOf("") }

    CardContainer {
        Text("Pair with your desktop", color = TextLight, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "Open Universal Remote on your computer over the same private Wi-Fi, then scan its QR code. No CA certificate install needed.",
            color = TextMuted,
            fontSize = 13.5.sp
        )
        StyledField(
            value = deviceLabel,
            onValueChange = onDeviceLabelChange,
            label = "Device name (1–24 ASCII chars)"
        )
        PrimaryButton("Scan desktop QR code", onScanClick)
        if (notice.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(DangerBg)
                    .padding(horizontal = 12.dp, vertical = 9.dp)
            ) {
                Text(notice, color = DangerRed, fontSize = 12.5.sp)
            }
        }
        TextButton(
            onClick = { showManual = !showManual },
            modifier = Modifier.align(Alignment.CenterHorizontally)
        ) {
            Text(
                if (showManual) "Hide manual fallback" else "Can't scan? Manual fallback",
                color = AccentBlue,
                fontSize = 13.sp
            )
        }
        if (showManual) {
            StyledField(endpoint, { endpoint = it }, "https://192.168.x.x:8443")
            StyledField(spki, { spki = it }, "SPKI SHA-256 pin (43 base64url chars)")
            StyledField(cert, { cert = it }, "Cert SHA-256 pin (43 base64url chars)")
            StyledField(
                value = ticket,
                onValueChange = { ticket = it.take(22) },
                label = "One-time pairing key (22 chars)",
                secret = true
            )
            PrimaryButton("Request access") {
                val ok = onManualConnect(endpoint, spki, cert, ticket)
                if (ok) ticket = ""
            }
        }
    }
}

@Composable
private fun ConnectedScreen(state: SessionState.Connected, client: RemoteClient) {
    var textInput by remember { mutableStateOf("") }
    val sensitivity = remember { mutableFloatStateOf(1.5f) }
    val scrollAccum = remember { mutableFloatStateOf(0f) }
    val minutes = state.secondsLeft / 60
    val seconds = state.secondsLeft % 60

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardDark)
            .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text(state.platform, color = TextLight, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(
                "Pin ${state.shortFingerprint}",
                color = TextMuted,
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(99.dp))
                .background(Color(0xFF0C383F))
                .padding(horizontal = 11.dp, vertical = 5.dp)
        ) {
            Text(
                text = "%d:%02d left".format(minutes, seconds),
                color = StatusTeal,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace
            )
        }
    }

    if ("pointer" in state.capabilities) {
        CardContainer {
            Row(
                modifier = Modifier.fillMaxWidth().height(276.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            Brush.radialGradient(
                                colors = listOf(Color(0xFF162B4D), BgDark)
                            )
                        )
                        .border(1.dp, Color(0xFF2F4E7B), RoundedCornerShape(16.dp))
                        .pointerInput(Unit) {
                            detectTapGestures { client.sendClick() }
                        }
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragEnd = { client.flushPendingMoves(SystemClock.elapsedRealtime()) },
                                onDragCancel = { client.flushPendingMoves(SystemClock.elapsedRealtime()) }
                            ) { change, dragAmount ->
                                change.consume()
                                client.onMoveSample(
                                    rawDx = dragAmount.x,
                                    rawDy = dragAmount.y,
                                    sensitivity = sensitivity.floatValue,
                                    nowMs = SystemClock.elapsedRealtime()
                                )
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Swipe to move", color = TextLight, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        Text("Tap anywhere to click", color = TextMuted, fontSize = 12.sp)
                    }
                }
                Box(
                    modifier = Modifier
                        .width(64.dp)
                        .fillMaxSize()
                        .clip(RoundedCornerShape(16.dp))
                        .background(BgDark)
                        .border(1.dp, CardBorder, RoundedCornerShape(16.dp))
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragEnd = { scrollAccum.floatValue = 0f },
                                onDragCancel = { scrollAccum.floatValue = 0f }
                            ) { change, dragAmount ->
                                change.consume()
                                scrollAccum.floatValue += dragAmount.y
                                if (abs(scrollAccum.floatValue) >= 22f) {
                                    client.sendScroll((-scrollAccum.floatValue).sign.toInt())
                                    scrollAccum.floatValue = 0f
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text("↑\n\nScroll\n\n↓", color = TextMuted, fontSize = 12.sp, textAlign = TextAlign.Center)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { client.sendClick() },
                    modifier = Modifier.weight(1.6f).height(46.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color(0xFF061327))
                ) {
                    Text("Left click", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
                SecondaryButton("Scroll ↑", Modifier.weight(1f)) { client.sendScroll(1) }
                SecondaryButton("Scroll ↓", Modifier.weight(1f)) { client.sendScroll(-1) }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Pointer speed", color = TextMuted, fontSize = 12.sp)
                    Text(
                        "%.1f×".format(sensitivity.floatValue),
                        color = StatusTeal,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Slider(
                    value = sensitivity.floatValue,
                    onValueChange = { sensitivity.floatValue = it },
                    valueRange = 0.5f..3.0f,
                    colors = SliderDefaults.colors(
                        thumbColor = StatusTeal,
                        activeTrackColor = AccentBlue,
                        inactiveTrackColor = ButtonDark
                    )
                )
            }
        }
    }

    if ("text" in state.capabilities) {
        CardContainer {
            Text("Type in focused app", color = TextMuted, fontSize = 12.5.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = textInput,
                    onValueChange = { textInput = it.take(80) },
                    placeholder = { Text("Plain text only", color = TextMuted) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AccentBlue,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextLight,
                        unfocusedTextColor = TextLight
                    )
                )
                Button(
                    onClick = {
                        if (textInput.isNotEmpty() && client.sendText(textInput)) {
                            textInput = ""
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color(0xFF061327)),
                    modifier = Modifier.height(52.dp)
                ) {
                    Text("Send", fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if ("media" in state.capabilities) {
        CardContainer {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                SecondaryButton("Play/Pause", Modifier.weight(1.3f)) { client.sendMedia("toggle") }
                SecondaryButton("Vol −", Modifier.weight(0.95f)) { client.sendMedia("down") }
                SecondaryButton("Vol +", Modifier.weight(0.95f)) { client.sendMedia("up") }
                SecondaryButton("Mute", Modifier.weight(0.95f)) { client.sendMedia("mute") }
            }
        }
    }

    if ("calculator" in state.capabilities) {
        SecondaryButton("Open Calculator ↗") { client.launchCalculator() }
    }

    if (state.notice.isNotEmpty()) {
        Text(state.notice, color = DangerRed, fontSize = 13.sp)
    }

    Button(
        onClick = { client.disconnect("Disconnected.") },
        modifier = Modifier.fillMaxWidth().height(48.dp),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(containerColor = DangerBg, contentColor = DangerRed)
    ) {
        Text("Disconnect", fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun CardContainer(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CardDark)
            .border(1.dp, CardBorder, RoundedCornerShape(18.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp),
        content = content
    )
}

@Composable
private fun PrimaryButton(label: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(50.dp),
        shape = RoundedCornerShape(13.dp),
        colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color(0xFF061327))
    ) {
        Text(label, fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }
}

@Composable
private fun SecondaryButton(label: String, modifier: Modifier = Modifier.fillMaxWidth(), onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier.height(44.dp),
        shape = RoundedCornerShape(11.dp),
        colors = ButtonDefaults.buttonColors(containerColor = ButtonDark, contentColor = TextLight)
    ) {
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun StyledField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    secret: Boolean = false
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, fontSize = 12.sp) },
        singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        modifier = Modifier.fillMaxWidth(),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = AccentBlue,
            unfocusedBorderColor = CardBorder,
            focusedLabelColor = AccentBlue,
            unfocusedLabelColor = TextMuted,
            focusedTextColor = TextLight,
            unfocusedTextColor = TextLight
        )
    )
}
