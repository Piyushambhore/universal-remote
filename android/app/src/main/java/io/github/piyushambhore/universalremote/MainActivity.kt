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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlin.math.roundToInt
import kotlin.math.sign

private val BgDark = Color(0xFF091222)
private val CardDark = Color(0xFF14243D)
private val ButtonDark = Color(0xFF243958)
private val AccentBlue = Color(0xFF8EC8FF)
private val StatusTeal = Color(0xFF83E8DB)
private val TextLight = Color(0xFFF4F7FF)
private val TextMuted = Color(0xFFC7D8EF)
private val DangerRed = Color(0xFFFF8F8F)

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
                    onPrimary = Color(0xFF08152A),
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
        // Never keep a control session alive in the background.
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
            localError = "Camera permission denied. Use manual pairing details from your desktop instead."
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
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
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
                Text("Check your desktop", color = TextLight, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Type these six digits on your computer within 45 seconds to approve this session.",
                    color = TextMuted,
                    fontSize = 14.sp
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(BgDark)
                        .padding(vertical = 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = current.digits,
                        color = StatusTeal,
                        fontSize = 38.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 6.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Text(
                    "Host: ${current.origin}\nFingerprint: ${current.shortFingerprint}",
                    color = TextMuted,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                )
                SecondaryButton("Cancel") { client.disconnect("Approval cancelled.") }
            }
            is SessionState.Connected -> ConnectedScreen(current, client)
        }

        Text(
            text = "Private Wi-Fi only · Pinned TLS · 15 min maximum · No background persistence",
            color = TextMuted,
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
        )
    }
}

@Composable
private fun HeaderRow(state: SessionState) {
    val (badgeText, badgeColor) = when (state) {
        is SessionState.Offline -> "Offline" to TextMuted
        is SessionState.Pairing -> "Pairing" to AccentBlue
        is SessionState.Verify -> "Verify" to AccentBlue
        is SessionState.Connected -> "Connected" to StatusTeal
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_brand),
            contentDescription = null,
            modifier = Modifier.size(42.dp).clip(RoundedCornerShape(10.dp))
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text("Universal Remote", color = TextLight, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text("ANDROID  /  0.7.0 PREVIEW", color = TextMuted, fontSize = 11.sp)
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(99.dp))
                .background(CardDark)
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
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
        Text("Pair a desktop", color = TextLight, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "Connect on the same private Wi-Fi. No CA certificate install needed: this app pins strictly to your host's QR identity.",
            color = TextMuted,
            fontSize = 14.sp
        )
        StyledField(
            value = deviceLabel,
            onValueChange = onDeviceLabelChange,
            label = "Device name (1–24 ASCII chars)"
        )
        PrimaryButton("Scan desktop QR code", onScanClick)
        TextButton(
            onClick = { showManual = !showManual },
            modifier = Modifier.align(Alignment.CenterHorizontally)
        ) {
            Text(
                if (showManual) "Hide manual entry" else "Enter pairing details manually",
                color = AccentBlue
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
        if (notice.isNotEmpty()) {
            Text(notice, color = DangerRed, fontSize = 13.sp)
        }
    }
}

@Composable
private fun ConnectedScreen(state: SessionState.Connected, client: RemoteClient) {
    var textInput by remember { mutableStateOf("") }
    val minutes = state.secondsLeft / 60
    val seconds = state.secondsLeft % 60

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text(state.platform, color = TextLight, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(
                "Pin: ${state.shortFingerprint}",
                color = TextMuted,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
        }
        Text(
            text = "%d:%02d left".format(minutes, seconds),
            color = StatusTeal,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace
        )
    }

    if ("pointer" in state.capabilities) {
        CardContainer {
            Row(
                modifier = Modifier.fillMaxWidth().height(180.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val lastMoveMs = remember { androidx.compose.runtime.mutableLongStateOf(0L) }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .clip(RoundedCornerShape(14.dp))
                        .background(BgDark)
                        .border(1.dp, Color(0xFF2B4670), RoundedCornerShape(14.dp))
                        .pointerInput(Unit) {
                            detectTapGestures { client.sendClick() }
                        }
                        .pointerInput(Unit) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                val now = SystemClock.elapsedRealtime()
                                if (now - lastMoveMs.longValue < 28L) return@detectDragGestures
                                val dx = (dragAmount.x * 1.5f).roundToInt().coerceIn(-100, 100)
                                val dy = (dragAmount.y * 1.5f).roundToInt().coerceIn(-100, 100)
                                if (dx != 0 || dy != 0) {
                                    client.sendMove(dx, dy)
                                    lastMoveMs.longValue = now
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Swipe to move", color = TextLight, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text("Tap to click", color = TextMuted, fontSize = 12.sp)
                    }
                }
                val scrollAccum = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
                Box(
                    modifier = Modifier
                        .width(68.dp)
                        .fillMaxSize()
                        .clip(RoundedCornerShape(14.dp))
                        .background(BgDark)
                        .border(1.dp, Color(0xFF2B4670), RoundedCornerShape(14.dp))
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragEnd = { scrollAccum.floatValue = 0f },
                                onDragCancel = { scrollAccum.floatValue = 0f }
                            ) { change, dragAmount ->
                                change.consume()
                                scrollAccum.floatValue += dragAmount.y
                                if (kotlin.math.abs(scrollAccum.floatValue) >= 24f) {
                                    client.sendScroll((-scrollAccum.floatValue).sign.toInt())
                                    scrollAccum.floatValue = 0f
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text("↑\nScroll\n↓", color = TextMuted, fontSize = 12.sp, textAlign = TextAlign.Center)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                SecondaryButton("Click", Modifier.weight(1f)) { client.sendClick() }
                SecondaryButton("Scroll ↑", Modifier.weight(1f)) { client.sendScroll(1) }
                SecondaryButton("Scroll ↓", Modifier.weight(1f)) { client.sendScroll(-1) }
            }
        }
    }

    if ("text" in state.capabilities) {
        CardContainer {
            Text("Type in focused app", color = TextMuted, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = textInput,
                    onValueChange = { textInput = it.take(80) },
                    placeholder = { Text("Plain text only", color = TextMuted) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AccentBlue,
                        unfocusedBorderColor = ButtonDark,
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
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AccentBlue,
                        contentColor = Color(0xFF08152A)
                    ),
                    modifier = Modifier.height(52.dp)
                ) {
                    Text("Send", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    if ("media" in state.capabilities) {
        CardContainer {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                SecondaryButton("Play/Pause", Modifier.weight(1.2f)) { client.sendMedia("toggle") }
                SecondaryButton("Vol −", Modifier.weight(1f)) { client.sendMedia("down") }
                SecondaryButton("Vol +", Modifier.weight(1f)) { client.sendMedia("up") }
                SecondaryButton("Mute", Modifier.weight(1f)) { client.sendMedia("mute") }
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
        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF472531), contentColor = DangerRed)
    ) {
        Text("Disconnect", fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun CardContainer(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CardDark)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp),
        content = content
    )
}

@Composable
private fun PrimaryButton(label: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(48.dp),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color(0xFF08152A))
    ) {
        Text(label, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    }
}

@Composable
private fun SecondaryButton(label: String, modifier: Modifier = Modifier.fillMaxWidth(), onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier.height(44.dp),
        shape = RoundedCornerShape(10.dp),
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
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        modifier = Modifier.fillMaxWidth(),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = AccentBlue,
            unfocusedBorderColor = ButtonDark,
            focusedLabelColor = AccentBlue,
            unfocusedLabelColor = TextMuted,
            focusedTextColor = TextLight,
            unfocusedTextColor = TextLight
        )
    )
}
