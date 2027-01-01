using System.Net;
using System.Text;
using UniversalRemote;

if (args is ["--profile"]) return await Bench.Run();
int count = 0;
void Assert(bool success, string name)
{
    if (!success) throw new Exception(name);
    count++;
}
void Reject(Action action, string name)
{
    try { action(); }
    catch (Exception e) when (e is System.Text.Json.JsonException or InvalidDataException or
        InvalidOperationException or FormatException or IndexOutOfRangeException or ArgumentException)
    { count++; return; }
    throw new Exception("Accepted: " + name);
}

var lan = new Binding(IPAddress.Parse("192.168.1.2"), IPAddress.Parse("255.255.255.0"), "fixture.invalid", 8443);
Assert(lan.Allows(IPAddress.Parse("192.168.1.3")), "LAN");
foreach (var ip in new[] { "192.168.2.3", "::1", "203.0.113.4", "127.0.0.1", "172.32.0.1" })
    Assert(!lan.Allows(IPAddress.Parse(ip)), "peer " + ip);
foreach (var ip in new[] { "0.0.0.0", "::", "169.254.0.2", "203.0.113.4", "224.0.0.1" })
    Reject(() => Binding.Select(ip, ip), "public bind");
Reject(() => Binding.Select("127.0.0.1", "bad.invalid/path"), "host injection");
var local = Binding.Select("127.0.0.1", "localhost");
Assert(!local.Allows(lan.Address), "loopback");
var clock = new Clock();
var bucket = new Bucket(2, 1, clock);
Assert(bucket.Take() && bucket.Take() && !bucket.Take(), "burst");
clock.Advance(1);
Assert(bucket.Take() && !bucket.Take(), "replenish");
using var cancel = new CancellationTokenSource();
Session NewSession() => new(new Smoke(), (_, _, _) => Task.FromResult(false), clock, cancel.Token);
var session = NewSession();
Assert(session.Ticket.Length == 22 && session.Ticket != NewSession().Ticket, "random pair");
Assert(Enumerable.Range(0, 6).All(i => session.TryOpen()) && !session.TryOpen(), "attempt limit");
clock.Advance(120);
Assert(!session.TryOpen(), "expiry");
var second = NewSession();
cancel.Cancel();
Assert(!second.TryOpen(), "revoked");
Assert(Wire.ReadHello("[1,\"pair\",\"fixture\",\"Test device\"]"u8.ToArray(), "fixture") == "Test device", "identity");
foreach (var bad in new[] {
    "[1,\"pair\",\"other\",\"Test\"]", "[1,\"pair\",\"fixture\",\"bad\\nname\"]",
    "[1,\"pair\",\"fixture\",\"X\",0]", "[1,\"pair\",\"fixture\",\"\"]" })
    Reject(() => Wire.ReadHello(Encoding.UTF8.GetBytes(bad), "fixture"), "invalid hello");
foreach (var bad in new[] {
    "", "null", "[]", "{}", "[1]", "[1,1]", "[2,1,\"click\"]", "[1,0,\"click\"]",
    "[1,2,\"click\"]", "[1,1,\"click\",null]", "[1,1,\"move\",101,0]", "[1,1,\"move\",1.2,0]",
    "[1,1,\"move\",-101,0]", "[1,1,\"scroll\",6]", "[1,1,\"text\",\"bad\\r\"]",
    "[1,1,\"text\",\"\\u0000\"]", "[1,1,\"text\",\"\"]", "[1,1,\"text\",false]",
    "[1,1,\"launch\",\"other\"]", "[1,1,\"media\",\"other\"]", "[1,1,\"shell\"]",
    "[1,1,\"click\",{}]", "[1,1,\"text\",\"" + new string('x', 81) + "\"]",
    "[1,1,\"click\"]" + new string(' ', 1024) })
    Reject(() => Wire.ReadCommand(Encoding.UTF8.GetBytes(bad), 1), "invalid action");
Assert(Wire.ReadCommand("[1,3,\"move\",100,-100]"u8.ToArray(), 3) == new Command("move", 100, -100), "boundary");
using var id1 = HostIdentity.CreateEphemeral(IPAddress.Parse("192.168.1.2"));
using var id2 = HostIdentity.CreateEphemeral(IPAddress.Parse("192.168.1.2"));
Assert(id1.CertPinBase64Url.Length == 43 && id1.SpkiPinBase64Url.Length == 43, "pin lengths");
Assert(id1.Certificate.Export(System.Security.Cryptography.X509Certificates.X509ContentType.Pfx).Length > 0, "fresh host private key can be exported for protected identity storage");
Assert(id1.CertPinBase64Url != id2.CertPinBase64Url && id1.SpkiPinBase64Url != id2.SpkiPinBase64Url, "distinct identities");
Assert(id1.Certificate.MatchesHostname("192.168.1.2", allowWildcards: false, allowCommonName: false), "id san match");
Assert(!id1.Certificate.MatchesHostname("192.168.1.3", allowWildcards: false, allowCommonName: false), "id san mismatch");
Assert(id1.FingerprintHex.Length == 79, "fingerprint hex");
var v2Qr = PairQr.EncodeV2("https://192.168.1.2:8443", id1.SpkiPinBase64Url, id1.CertPinBase64Url, new string('A', 22), 1800000000);
Assert(v2Qr.StartsWith("ur://pair?v=2&u=https%3A%2F%2F192.168.1.2%3A8443&", StringComparison.Ordinal), "v2 qr format");
Reject(() => PairQr.EncodeV2("http://192.168.1.2:8443", id1.SpkiPinBase64Url, id1.CertPinBase64Url, new string('A', 22), 1800000000), "http v2 qr");
Reject(() => PairQr.EncodeV2("https://192.168.1.2:8443", "short", id1.CertPinBase64Url, new string('A', 22), 1800000000), "bad spki pin");
Reject(() => PairQr.EncodeV2("https://192.168.1.2:8443", id1.SpkiPinBase64Url, id1.CertPinBase64Url, "bad", 1800000000), "bad ticket");

// Isolated persistence, reload, rotation, corruption recovery, and wrong-IP tests.
var tempIdDir = Path.Combine(Path.GetTempPath(), "ur-id-test-" + Guid.NewGuid().ToString("N"));
try
{
    var ipA = IPAddress.Parse("192.168.1.10");
    var ipB = IPAddress.Parse("192.168.1.11");
    using (var created = HostIdentity.LoadOrCreateIn(tempIdDir, ipA))
    using (var reloaded = HostIdentity.LoadOrCreateIn(tempIdDir, ipA))
    {
        Assert(created.CertPinBase64Url == reloaded.CertPinBase64Url &&
               created.SpkiPinBase64Url == reloaded.SpkiPinBase64Url, "identity persists and reloads identically");
        using (var rotated = HostIdentity.LoadOrCreateIn(tempIdDir, ipA, rotate: true))
        {
            Assert(rotated.CertPinBase64Url != created.CertPinBase64Url, "identity rotation creates distinct cert");
            using var afterRotate = HostIdentity.LoadOrCreateIn(tempIdDir, ipA);
            Assert(afterRotate.CertPinBase64Url == rotated.CertPinBase64Url, "rotated identity persists");
        }
        using (var otherIp = HostIdentity.LoadOrCreateIn(tempIdDir, ipB))
        {
            Assert(otherIp.CertPinBase64Url != created.CertPinBase64Url &&
                   otherIp.Certificate.MatchesHostname("192.168.1.11", allowWildcards: false, allowCommonName: false) &&
                   !otherIp.Certificate.MatchesHostname("192.168.1.10", allowWildcards: false, allowCommonName: false),
                "distinct IP gets distinct SAN-matched identity");
        }
    }
    var fileA = Path.Combine(tempIdDir, "host-192-168-1-10.bin");
    File.WriteAllBytes(fileA, [1, 2, 3, 4]);
    using (var recovered = HostIdentity.LoadOrCreateIn(tempIdDir, ipA))
    {
        Assert(recovered.Certificate.MatchesHostname("192.168.1.10", allowWildcards: false, allowCommonName: false),
            "corrupt identity recovers safely");
    }
}
finally
{
    if (Directory.Exists(tempIdDir)) Directory.Delete(tempIdDir, recursive: true);
}

var pulseClock = new Clock();
var pulse = new OwnerPulse(pulseClock);
pulseClock.Advance(2);
Assert(pulse.Refresh(), "live owner");
pulseClock.Advance(5);
Assert(!pulse.Current() && !pulse.Refresh(), "sleep or UI stall cannot renew authority");
bool unlocked = true;
var guarded = new Session(new NullDesktop(), (_, _, _) => Task.FromResult(false), pulseClock,
    CancellationToken.None, safe: () => unlocked);
Assert(guarded.TryOpen(), "live session");
unlocked = false;
Assert(!guarded.TryOpen(), "lock denies pairing");
unlocked = true;
pulseClock.Advance(121);
Assert(!guarded.TryOpen(), "expired after wake");
foreach (var mask in new[] { "0.0.0.0", "255.0.255.0", "255.255.255.255", "::1" })
    Assert(!Binding.ValidMask(IPAddress.Parse(mask)), "invalid mask");
CheckAdapterRanking();
void CheckAdapterRanking()
{
    var wifi = Binding.Rank(System.Net.NetworkInformation.NetworkInterfaceType.Wireless80211, "Wi-Fi", true);
    var hotspot = Binding.Rank(System.Net.NetworkInformation.NetworkInterfaceType.Wireless80211, "Wi-Fi Direct", false);
    var lan = Binding.Rank(System.Net.NetworkInformation.NetworkInterfaceType.Ethernet, "LAN", true);
    Assert(wifi > hotspot && hotspot > lan && lan >= 0, "multiple adapters and hotspot");
    Assert(Binding.Rank(System.Net.NetworkInformation.NetworkInterfaceType.Ethernet, "WireGuard VPN", true) < 0, "virtual VPN");
    Assert(Binding.Rank(System.Net.NetworkInformation.NetworkInterfaceType.Tunnel, "Tunnel", true) < 0, "tunnel");
}
foreach (var cmd in new Command[] { new("click"), new("media", Value: "mute"), new("text", Value: "AB") })
{
    var issued = new List<NativeDesktop.Input[]>();
    Reject(() => NativeDesktop.SendPairs(cmd, inputs => { issued.Add(inputs); return 1; }), "short input");
    var release = issued[1].Single();
    Assert(issued.Count == 2 && release.Equals(issued[0][1]) &&
        (cmd.Op == "click" ? release.MouseFlags == 4 : (release.KeyFlags & 2) != 0), "release only");
}
foreach (var malformed in new[] { "[1,2,\"click\"]","[1,0,\"click\"]","[1,1,\"click\"][]",
    "[1,1,\"move\",0.5,0]", "[1,1,\"move\",-2147483648,0]", "[1,1,\"move\",1,1,2]" })
    Reject(() => Wire.ReadCommand(Encoding.UTF8.GetBytes(malformed), 1), "strict sequence and arity");
var pressureClock = new Clock();
var quota = new Bucket(40, 50, pressureClock);
for (int tick = 0; tick < 900; tick++)
{
    for (int j = 0; j < 40; j++) if (!quota.Take()) throw new Exception("early rate limit");
    if (quota.Take()) throw new Exception("burst bypass");
    pressureClock.Advance(1);
}
Assert(true, "36,000 accepted and 900 rejected in 15 simulated minutes");

foreach (int limit in new[] { 0, 900, 1800, 3600 })
{
    Assert(Session.Duration(limit, true) == limit, "negotiated duration");
    Assert(Session.Duration(limit, false) == 900, "legacy ceiling");
}
Reject(() => Session.Duration(999, true), "unsupported duration");
var target = new TestTarget();
using (var activeInput = new LiveInput(target))
{
    Assert(activeInput.TryApply(new("key", Value: "arm")), "keyboard armed");
    target.Selected = false;
    Assert(!activeInput.TryApply(new("key", Value: "backspace")), "focus change");
    target.Selected = true;
    Assert(!activeInput.TryApply(new("text", Value: "synthetic")), "no replay after focus returns");
    Assert(target.History.Count == 0, "no unapproved edits");
    activeInput.TryApply(new("drag", Value: "down"));
    Reject(() => activeInput.TryApply(new("drag", Value: "down")), "duplicate drag");
}
Assert(target.History.Select(c => c.Value).SequenceEqual(new[] { "down", "up" }), "cancel releases drag once");
foreach (var chord in new[] { "copy", "paste", "undo", "shiftTab", "shiftLeft" })
{
    var emitted = new List<NativeDesktop.Input>();
    Reject(() => NativeDesktop.SendPairs(new("key", Value: chord), inputs =>
    {
        int n = Math.Min(2, inputs.Length);
        emitted.AddRange(inputs.Take(n));
        return (uint)n;
    }), "partial chord stops");
    Assert(emitted.Count == 4 && emitted[0].VirtualKey == emitted[3].VirtualKey &&
        emitted[1].VirtualKey == emitted[2].VirtualKey && emitted.Skip(2).All(e => (e.KeyFlags & 2) != 0),
        "release in reverse order");
}
foreach (var invalid in new[] { "[1,1,\"key\",\"shell\"]", "[1,1,\"drag\",\"hold\"]" })
    Reject(() => Wire.ReadCommand(Encoding.UTF8.GetBytes(invalid), 1), "reject arbitrary input");

Console.WriteLine($"PASS {count} protocol, address, session, identity, persistence, QR and rate checks");
// Minimize policy matrix: must fail closed unless opt-in + approved session + visible tray indicator.
if (!MinimizePolicy.ShouldCancelOnMinimize(optIn: false, hasApprovedSession: true, trayIndicatorVisible: true))
    throw new Exception("Minimize without opt-in must cancel");
if (!MinimizePolicy.ShouldCancelOnMinimize(optIn: true, hasApprovedSession: false, trayIndicatorVisible: true))
    throw new Exception("Minimize before approval must cancel");
if (!MinimizePolicy.ShouldCancelOnMinimize(optIn: true, hasApprovedSession: true, trayIndicatorVisible: false))
    throw new Exception("Minimize without visible tray indicator must fail closed");
if (MinimizePolicy.ShouldCancelOnMinimize(optIn: true, hasApprovedSession: true, trayIndicatorVisible: true))
    throw new Exception("Minimize with opt-in + approved session + visible tray must keep active");
Console.WriteLine("PASS minimize opt-in fail-closed policy matrix.");
await Smoke.Run(approve: false);
await Smoke.Run(revoke: true);
await Smoke.RunV2Pinned();
await RunDragTimeoutAndEndReasonRegression();
await RunRemoteDesktopProtocolAndVideoRegression();
try
{
    await RunV093FixesRegression();
    await RunV095KeepAwakeAndCaptureRegression();
}
catch (Exception ex) when (Environment.GetEnvironmentVariable("GITHUB_ACTIONS") == "true")
{
    Console.WriteLine($"::error::{ex.GetType().Name}: {ex.Message.Replace('\n', ' ')}");
    throw;
}
return await Smoke.Run();

static async Task RunRemoteDesktopProtocolAndVideoRegression()
{
    // 1. Coordinate mapping across primary and offset secondary monitors.
    var primary = new MonitorInfo(0, "DISPLAY1", 0, 0, 1920, 1080, true);
    var (p0x, p0y) = Monitors.MapNormalizedToVirtualDesktop(primary, 0, 0, 0, 0, 1920, 1080);
    var (pcx, pcy) = Monitors.MapNormalizedToVirtualDesktop(primary, 5000, 5000, 0, 0, 1920, 1080);
    var (p1x, p1y) = Monitors.MapNormalizedToVirtualDesktop(primary, 10000, 10000, 0, 0, 1920, 1080);
    if (p0x != 0 || p0y != 0 || p1x != 65535 || p1y != 65535 || Math.Abs(pcx - 32768) > 10 || Math.Abs(pcy - 32768) > 10)
        throw new Exception("Primary monitor mapping mismatch");

    var secondary = new MonitorInfo(1, "DISPLAY2", -1920, 0, 1920, 1080, false);
    var (slx, _) = Monitors.MapNormalizedToVirtualDesktop(secondary, 0, 0, -1920, 0, 3840, 1080);
    var (srx, _) = Monitors.MapNormalizedToVirtualDesktop(secondary, 10000, 0, -1920, 0, 3840, 1080);
    if (slx != 0 || Math.Abs(srx - 32768) > 50)
        throw new Exception($"Secondary monitor mapping mismatch: {slx}, {srx}");

    // 2. Scaling helper.
    if (DesktopCapture.FitWithin(1920, 1080, 1280, 720) != (1280, 720)) throw new Exception("FitWithin 1080p");
    if (DesktopCapture.FitWithin(2560, 1440, 1280, 720) != (1280, 720)) throw new Exception("FitWithin 1440p");
    if (DesktopCapture.FitWithin(800, 600, 1280, 720) != (800, 600)) throw new Exception("FitWithin small");

    // 3. Wire validation for abs, desktop, esc.
    if (Wire.ReadCommand("[1,1,\"abs\",0,10000]"u8.ToArray(), 1) != new Command("abs", 0, 10000))
        throw new Exception("Valid abs rejected");
    if (Wire.ReadCommand("[1,1,\"desktop\",\"start\"]"u8.ToArray(), 1) != new Command("desktop", Value: "start"))
        throw new Exception("Valid desktop start rejected");
    if (Wire.ReadCommand("[1,1,\"key\",\"esc\"]"u8.ToArray(), 1) != new Command("key", Value: "esc"))
        throw new Exception("Valid esc key rejected");
    if (Wire.ReadCommand("[1,1,\"rclick\"]"u8.ToArray(), 1) != new Command("rclick"))
        throw new Exception("Valid rclick rejected");
    foreach (var bad in new[] { "[1,1,\"abs\",-1,0]", "[1,1,\"abs\",10001,0]", "[1,1,\"desktop\",\"evil\"]" })
    {
        try { Wire.ReadCommand(Encoding.UTF8.GetBytes(bad), 1); throw new Exception("Accepted " + bad); }
        catch (InvalidDataException) { }
    }

    // 4. Synthetic JPEG encoding on Windows (no real user desktop pixels captured).
    byte[] synthJpeg = [0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0xFF, 0xD9];
    if (OperatingSystem.IsWindows())
    {
        using var cap = new DesktopCapture(primary);
        int w = 64, h = 36;
        var bgra = new byte[w * h * 4];
        for (int i = 0; i < bgra.Length; i += 4) { bgra[i] = 0x20; bgra[i + 1] = 0x60; bgra[i + 2] = 0xE0; bgra[i + 3] = 0xFF; }
        var pin = System.Runtime.InteropServices.GCHandle.Alloc(bgra, System.Runtime.InteropServices.GCHandleType.Pinned);
        try
        {
            synthJpeg = cap.EncodeBgraToJpeg(pin.AddrOfPinnedObject(), w, h, w * 4, 65);
            if (synthJpeg.Length < 100 || synthJpeg[0] != 0xFF || synthJpeg[1] != 0xD8)
                throw new Exception("GDI+ synthetic JPEG encode failed");
        }
        finally { pin.Free(); }
    }

    // 5. Video auth denied when allowDesktop=false.
    using (var stop = new CancellationTokenSource(TimeSpan.FromSeconds(15)))
    using (var id = HostIdentity.CreateEphemeral(IPAddress.Loopback))
    {
        var binding = new Binding(IPAddress.Loopback, IPAddress.Loopback, "127.0.0.1", 0);
        var desktop = new TestTarget();
        var session = new Session(desktop, (_, _, _) => Task.FromResult(true), TimeProvider.System, stop.Token, allowDesktop: false);
        await using var app = Server.Build(binding, id.Certificate, session);
        await app.StartAsync(stop.Token);
        string origin = app.Urls.Single();
        using var ws = new System.Net.WebSockets.ClientWebSocket();
        ws.Options.Proxy = null;
        ws.Options.SetRequestHeader("Origin", origin);
        ws.Options.SetRequestHeader("X-UR-Input", "live1");
        ws.Options.RemoteCertificateValidationCallback = (_, c, _, _) => id.Certificate.Equals(c);
        await ws.ConnectAsync(new Uri(origin.Replace("https:", "wss:") + "/v1"), stop.Token);
        Task Send(params object[] v) => ws.SendAsync(new ArraySegment<byte>(System.Text.Json.JsonSerializer.SerializeToUtf8Bytes(v)),
            System.Net.WebSockets.WebSocketMessageType.Text, true, stop.Token);
        async Task<string> Recv() { var b = new byte[1024]; var r = await ws.ReceiveAsync(b.AsMemory(), stop.Token); return Encoding.UTF8.GetString(b, 0, r.Count); }
        await Send(1, "pair", session.Ticket, "NoDesktop");
        await Recv();
        var appMsg = System.Text.Json.JsonSerializer.Deserialize<System.Text.Json.JsonElement>(await Recv());
        await Send(1, "ready", appMsg[2].GetString()!);
        var online = await Recv();
        if (online.Contains("desktop1")) throw new Exception("desktop1 advertised when disabled");
        await Send(1, 1, "desktop", "start");
        if (!(await Recv()).Contains("\"focus\"")) throw new Exception("desktop start should be denied when disabled");
        await Send(1, 2, "bye");
        await session.Ended.WaitAsync(TimeSpan.FromSeconds(5));
        await app.StopAsync(stop.Token);
    }

    // 6. Full authenticated /v1 + /v1/video loopback stream with synthetic frame, token replay rejection, abs+click, and clean stop.
    using (var stop = new CancellationTokenSource(TimeSpan.FromSeconds(20)))
    using (var id = HostIdentity.CreateEphemeral(IPAddress.Loopback))
    {
        var binding = new Binding(IPAddress.Loopback, IPAddress.Loopback, "127.0.0.1", 0);
        var desktop = new TestTarget();
        var session = new Session(desktop, (_, _, _) => Task.FromResult(true), TimeProvider.System, stop.Token,
            allowDesktop: true, monitor: primary,
            videoCaptureOverride: (mw, mh, q) => new VideoFrame(64, 36, q, synthJpeg),
            editableProbe: () => false);
        await using var app = Server.Build(binding, id.Certificate, session);
        await app.StartAsync(stop.Token);
        string origin = app.Urls.Single();
        using var ws = new System.Net.WebSockets.ClientWebSocket();
        ws.Options.Proxy = null;
        ws.Options.SetRequestHeader("Origin", origin);
        ws.Options.SetRequestHeader("X-UR-Input", "live1");
        ws.Options.SetRequestHeader("X-UR-Proto", "2");
        ws.Options.RemoteCertificateValidationCallback = (_, c, _, _) => id.Certificate.Equals(c);
        await ws.ConnectAsync(new Uri(origin.Replace("https:", "wss:") + "/v1"), stop.Token);
        Task Send(params object[] v) => ws.SendAsync(new ArraySegment<byte>(System.Text.Json.JsonSerializer.SerializeToUtf8Bytes(v)),
            System.Net.WebSockets.WebSocketMessageType.Text, true, stop.Token);
        async Task<string> Recv() { var b = new byte[1024]; var r = await ws.ReceiveAsync(b.AsMemory(), stop.Token); return Encoding.UTF8.GetString(b, 0, r.Count); }
        await Send(1, "pair", session.Ticket, "DesktopClient");
        await Recv();
        var appMsg = System.Text.Json.JsonSerializer.Deserialize<System.Text.Json.JsonElement>(await Recv());
        await Send(1, "ready", appMsg[2].GetString()!);
        var online = await Recv();
        if (!online.Contains("desktop1")) throw new Exception("desktop1 missing when enabled");
        await Send(1, 1, "desktop", "start");
        var grant = System.Text.Json.JsonSerializer.Deserialize<System.Text.Json.JsonElement>(await Recv());
        if (grant[1].GetString() != "desktop") throw new Exception("Expected desktop grant");
        string vToken = grant[2].GetString()!;

        using (var vws = new System.Net.WebSockets.ClientWebSocket())
        {
            vws.Options.Proxy = null;
            vws.Options.SetRequestHeader("Origin", origin);
            vws.Options.RemoteCertificateValidationCallback = (_, c, _, _) => id.Certificate.Equals(c);
            await vws.ConnectAsync(new Uri(origin.Replace("https:", "wss:") + "/v1/video"), stop.Token);
            var helloBytes = System.Text.Json.JsonSerializer.SerializeToUtf8Bytes(new object[] { 1, "video", vToken });
            await vws.SendAsync(helloBytes, System.Net.WebSockets.WebSocketMessageType.Text, true, stop.Token);
            var fbuf = new byte[128 * 1024];
            var fr = await vws.ReceiveAsync(fbuf.AsMemory(), stop.Token);
            if (fr.MessageType != System.Net.WebSockets.WebSocketMessageType.Binary || fr.Count <= 8 || fbuf[8] != 0xFF || fbuf[9] != 0xD8)
                throw new Exception("Expected binary JPEG video frame");
            var ackBytes = System.Text.Json.JsonSerializer.SerializeToUtf8Bytes(new object[] { 1, 1 });
            await vws.SendAsync(ackBytes, System.Net.WebSockets.WebSocketMessageType.Text, true, stop.Token);
        }
        // Replaying the same video token must be rejected.
        using (var badV = new System.Net.WebSockets.ClientWebSocket())
        {
            badV.Options.Proxy = null;
            badV.Options.SetRequestHeader("Origin", origin);
            badV.Options.RemoteCertificateValidationCallback = (_, c, _, _) => id.Certificate.Equals(c);
            try { await badV.ConnectAsync(new Uri(origin.Replace("https:", "wss:") + "/v1/video"), stop.Token); throw new Exception("Replayed video socket accepted"); }
            catch (System.Net.WebSockets.WebSocketException) { }
        }
        await Send(1, 2, "abs", 5000, 5000);
        await Send(1, 3, "click");
        if (!(await Recv()).Contains("\"ack\"")) throw new Exception("Expected click ack");
        if (await Recv() != "[1,\"editable\",0]") throw new Exception("Expected editable=0 probe after synthetic abs+click");
        await Send(1, 4, "desktop", "stop");
        if (!(await Recv()).Contains("\"ack\"")) throw new Exception("Expected desktop stop ack");
        await Send(1, 5, "bye");
        await session.Ended.WaitAsync(TimeSpan.FromSeconds(5));
        if (!desktop.History.Select(c => c.Op).SequenceEqual(new[] { "abs", "click" }))
            throw new Exception("Unexpected abs/click history");
        await app.StopAsync(stop.Token);
    }

    Console.WriteLine("PASS Remote Desktop monitor mapping, JPEG encode, desktop1 auth, /v1/video stream, replay rejection, and abs+click.");
}

static async Task RunV093FixesRegression()
{
    // 1. EditableFocusPolicy matrix (minimal boolean only; never reads values or passwords).
    if (!EditableFocusPolicy.ShouldAutoOpenKeyboard(true, true, EditableFocusPolicy.ControlTypeEdit, false, false, true))
        throw new Exception("Edit control must allow auto keyboard");
    if (!EditableFocusPolicy.ShouldAutoOpenKeyboard(true, true, EditableFocusPolicy.ControlTypeDocument, false, false, true))
        throw new Exception("Document control must allow auto keyboard");
    if (!EditableFocusPolicy.ShouldAutoOpenKeyboard(true, true, EditableFocusPolicy.ControlTypeComboBox, false, false, true))
        throw new Exception("ComboBox control must allow auto keyboard");
    if (EditableFocusPolicy.ShouldAutoOpenKeyboard(false, true, EditableFocusPolicy.ControlTypeEdit, false, false, true))
        throw new Exception("Opt-out must deny auto keyboard");
    if (EditableFocusPolicy.ShouldAutoOpenKeyboard(true, false, EditableFocusPolicy.ControlTypeEdit, false, false, true))
        throw new Exception("Missing focus must deny auto keyboard");
    if (EditableFocusPolicy.ShouldAutoOpenKeyboard(true, true, EditableFocusPolicy.ControlTypeEdit, true, false, true))
        throw new Exception("Password field must deny auto keyboard");
    if (EditableFocusPolicy.ShouldAutoOpenKeyboard(true, true, EditableFocusPolicy.ControlTypeEdit, false, true, true))
        throw new Exception("ReadOnly field must deny auto keyboard");
    if (EditableFocusPolicy.ShouldAutoOpenKeyboard(true, true, EditableFocusPolicy.ControlTypeEdit, false, false, false))
        throw new Exception("Disabled field must deny auto keyboard");
    if (EditableFocusPolicy.ShouldAutoOpenKeyboard(true, true, 50000 /* Button */, false, false, true))
        throw new Exception("Non-editable control type must deny auto keyboard");

    // 2. Wire validation for pause command.
    if (Wire.ReadCommand("[1,1,\"pause\",\"background\"]"u8.ToArray(), 1) != new Command("pause", Value: "background"))
        throw new Exception("pause background rejected");
    if (Wire.ReadCommand("[1,2,\"pause\",\"resume\"]"u8.ToArray(), 2) != new Command("pause", Value: "resume"))
        throw new Exception("pause resume rejected");
    try { Wire.ReadCommand("[1,1,\"pause\",\"forever\"]"u8.ToArray(), 1); throw new Exception("Accepted invalid pause value"); }
    catch (InvalidDataException) { }

    var primary = new MonitorInfo(0, "DISPLAY1", 0, 0, 1920, 1080, true);
    byte[] synthJpeg = [0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0xFF, 0xD9];

    // 3. InputBlockedException with Safe=true keeps session alive, releases drag, sends "blocked", and notifies owner.
    //    InputBlockedException with Safe=false fails closed immediately with distinct unsafeReason.
    foreach (bool staySafe in new[] { true, false })
    {
        using var stop = new CancellationTokenSource(TimeSpan.FromSeconds(15));
        using var id = HostIdentity.CreateEphemeral(IPAddress.Loopback);
        var binding = new Binding(IPAddress.Loopback, IPAddress.Loopback, "127.0.0.1", 0);
        bool safeFlag = true;
        string notice = "";
        var desktop = new BlockingTarget(() => { if (!staySafe) safeFlag = false; });
        var session = new Session(desktop, (_, _, _) => Task.FromResult(true), TimeProvider.System, stop.Token,
            safe: () => safeFlag, onNotice: n => notice = n, unsafeReason: () => "secure-desktop");
        await using var app = Server.Build(binding, id.Certificate, session);
        await app.StartAsync(stop.Token);
        string origin = app.Urls.Single();
        using var ws = new System.Net.WebSockets.ClientWebSocket();
        ws.Options.Proxy = null;
        ws.Options.SetRequestHeader("Origin", origin);
        ws.Options.SetRequestHeader("X-UR-Input", "live1");
        ws.Options.SetRequestHeader("X-UR-Proto", "2");
        ws.Options.RemoteCertificateValidationCallback = (_, c, _, _) => id.Certificate.Equals(c);
        await ws.ConnectAsync(new Uri(origin.Replace("https:", "wss:") + "/v1"), stop.Token);
        Task Send(params object[] v) => ws.SendAsync(new ArraySegment<byte>(System.Text.Json.JsonSerializer.SerializeToUtf8Bytes(v)),
            System.Net.WebSockets.WebSocketMessageType.Text, true, stop.Token);
        async Task<string> Recv() { var b = new byte[1024]; var r = await ws.ReceiveAsync(b.AsMemory(), stop.Token); return Encoding.UTF8.GetString(b, 0, r.Count); }
        await Send(1, "pair", session.Ticket, "BlockCheck");
        await Recv();
        var appMsg = System.Text.Json.JsonSerializer.Deserialize<System.Text.Json.JsonElement>(await Recv());
        await Send(1, "ready", appMsg[2].GetString()!);
        await Recv();
        await Send(1, 1, "drag", "down");
        if (!(await Recv()).Contains("\"ack\"")) throw new Exception("Expected drag down ack");
        desktop.BlockNext = true;
        await Send(1, 2, "move", 5, 5);
        if (staySafe)
        {
            var resp = await Recv();
            if (!resp.Contains("\"blocked\"")) throw new Exception("Expected nonfatal blocked message, got " + resp);
            if (notice.Length == 0) throw new Exception("Expected owner notice on blocked input");
            if (!desktop.History.Any(c => c.Op == "drag" && c.Value == "up"))
                throw new Exception("Expected drag release on blocked input");
            // Session must still be alive for the next command.
            await Send(1, 3, "status");
            if (!(await Recv()).Contains("\"status\"")) throw new Exception("Session should stay alive after nonfatal blocked input");
            await Send(1, 4, "bye");
            await session.Ended.WaitAsync(TimeSpan.FromSeconds(5));
        }
        else
        {
            await session.Ended.WaitAsync(TimeSpan.FromSeconds(5));
            if (session.EndReason != "secure-desktop")
                throw new Exception("Unsafe blocked input must fail closed with secure-desktop, got " + session.EndReason);
        }
        await app.StopAsync(stop.Token);
    }

    // 4. Pause background stops video, blocks input, resumes cleanly without replay, and editableProbe fires with settle retry only for v0.9.4 peers.
    {
        using var stop = new CancellationTokenSource(TimeSpan.FromSeconds(20));
        using var id = HostIdentity.CreateEphemeral(IPAddress.Loopback);
        var binding = new Binding(IPAddress.Loopback, IPAddress.Loopback, "127.0.0.1", 0);
        var desktop = new TestTarget();
        int probeCalls = 0;
        bool probeResult = true;
        var pausedEvents = new List<bool>();
        var session = new Session(desktop, (_, _, _) => Task.FromResult(true), TimeProvider.System, stop.Token,
            allowDesktop: true, monitor: primary,
            videoCaptureOverride: (mw, mh, q) => new VideoFrame(64, 36, q, synthJpeg),
            onPaused: p => pausedEvents.Add(p),
            editableProbe: () => { probeCalls++; return probeResult && probeCalls >= 2; },
            allowAutoKeyboard: true,
            pauseGraceSeconds: 2);
        await using var app = Server.Build(binding, id.Certificate, session);
        await app.StartAsync(stop.Token);
        string origin = app.Urls.Single();
        using var ws = new System.Net.WebSockets.ClientWebSocket();
        ws.Options.Proxy = null;
        ws.Options.SetRequestHeader("Origin", origin);
        ws.Options.SetRequestHeader("X-UR-Input", "live1");
        ws.Options.SetRequestHeader("X-UR-Proto", "2");
        ws.Options.RemoteCertificateValidationCallback = (_, c, _, _) => id.Certificate.Equals(c);
        await ws.ConnectAsync(new Uri(origin.Replace("https:", "wss:") + "/v1"), stop.Token);
        Task Send(params object[] v) => ws.SendAsync(new ArraySegment<byte>(System.Text.Json.JsonSerializer.SerializeToUtf8Bytes(v)),
            System.Net.WebSockets.WebSocketMessageType.Text, true, stop.Token);
        async Task<string> Recv() { var b = new byte[1024]; var r = await ws.ReceiveAsync(b.AsMemory(), stop.Token); return Encoding.UTF8.GetString(b, 0, r.Count); }
        await Send(1, "pair", session.Ticket, "PauseCheck");
        await Recv();
        var appMsg = System.Text.Json.JsonSerializer.Deserialize<System.Text.Json.JsonElement>(await Recv());
        await Send(1, "ready", appMsg[2].GetString()!);
        await Recv();

        // Start desktop stream, then pause background: ActiveVideo must be cleared.
        await Send(1, 1, "desktop", "start");
        if (!(await Recv()).Contains("\"desktop\"")) throw new Exception("Expected desktop grant");
        if (session.ActiveVideo == null) throw new Exception("Expected active video");

        await Send(1, 2, "pause", "background");
        if (!(await Recv()).Contains("\"ack\"")) throw new Exception("Expected pause ack");
        if (session.ActiveVideo != null) throw new Exception("Video must stop immediately on background pause");

        // Click while paused must be rejected with focus and must NOT dispatch.
        await Send(1, 3, "click");
        if (!(await Recv()).Contains("\"focus\"")) throw new Exception("Input while paused must be blocked");
        if (desktop.History.Count != 0) throw new Exception("Input dispatched while paused");

        // Resume within grace window.
        await Send(1, 4, "pause", "resume");
        if (!(await Recv()).Contains("\"ack\"")) throw new Exception("Expected resume ack");
        if (session.ActiveVideo != null) throw new Exception("Video must NOT auto-restart on resume");
        if (!pausedEvents.SequenceEqual(new[] { true, false })) throw new Exception("Unexpected pause callback sequence");

        // Editable probe retries once after 80ms -> fires [1, "editable", 1] on second check.
        await Send(1, 5, "abs", 4000, 4000);
        await Send(1, 6, "click");
        if (!(await Recv()).Contains("\"ack\"")) throw new Exception("Expected click ack");
        if (await Recv() != "[1,\"editable\",1]") throw new Exception("Expected editable=1 after settle retry");

        probeResult = false;
        await Send(1, 7, "abs", 2000, 2000);
        await Send(1, 8, "click");
        if (!(await Recv()).Contains("\"ack\"")) throw new Exception("Expected second click ack");
        if (await Recv() != "[1,\"editable\",0]") throw new Exception("Expected editable=0 after non-editable tap");

        // Pause again and stay silent past 2s grace: must expire with pause-expired.
        await Send(1, 9, "pause", "background");
        if (!(await Recv()).Contains("\"ack\"")) throw new Exception("Expected second pause ack");
        await session.Ended.WaitAsync(TimeSpan.FromSeconds(8));
        if (session.EndReason != "pause-expired") throw new Exception("Expected pause-expired, got " + session.EndReason);
        await app.StopAsync(stop.Token);
    }

    // 5. Open-ended (duration=0) session aborted by client must log client-aborted, NEVER session-expired.
    {
        using var stop = new CancellationTokenSource(TimeSpan.FromSeconds(15));
        using var id = HostIdentity.CreateEphemeral(IPAddress.Loopback);
        var binding = new Binding(IPAddress.Loopback, IPAddress.Loopback, "127.0.0.1", 0);
        var desktop = new TestTarget();
        var session = new Session(desktop, (_, _, _) => Task.FromResult(true), TimeProvider.System, stop.Token, duration: 0);
        await using var app = Server.Build(binding, id.Certificate, session);
        await app.StartAsync(stop.Token);
        string origin = app.Urls.Single();
        using var ws = new System.Net.WebSockets.ClientWebSocket();
        ws.Options.Proxy = null;
        ws.Options.SetRequestHeader("Origin", origin);
        ws.Options.SetRequestHeader("X-UR-Input", "live1");
        ws.Options.SetRequestHeader("X-UR-Proto", "2");
        ws.Options.RemoteCertificateValidationCallback = (_, c, _, _) => id.Certificate.Equals(c);
        await ws.ConnectAsync(new Uri(origin.Replace("https:", "wss:") + "/v1"), stop.Token);
        Task Send(params object[] v) => ws.SendAsync(new ArraySegment<byte>(System.Text.Json.JsonSerializer.SerializeToUtf8Bytes(v)),
            System.Net.WebSockets.WebSocketMessageType.Text, true, stop.Token);
        async Task<string> Recv() { var b = new byte[1024]; var r = await ws.ReceiveAsync(b.AsMemory(), stop.Token); return Encoding.UTF8.GetString(b, 0, r.Count); }
        await Send(1, "pair", session.Ticket, "AbortCheck");
        await Recv();
        var appMsg = System.Text.Json.JsonSerializer.Deserialize<System.Text.Json.JsonElement>(await Recv());
        await Send(1, "ready", appMsg[2].GetString()!);
        await Recv();
        ws.Abort();
        await session.Ended.WaitAsync(TimeSpan.FromSeconds(5));
        if (session.EndReason == "session-expired")
            throw new Exception("Open-ended session MUST NOT report session-expired on client abort!");
        await app.StopAsync(stop.Token);
    }

    Console.WriteLine("PASS v0.9.4 editable settle retry, nonfatal blocked vs secure-desktop revoke, pause/resume, open-ended abort reason, and pause-expired.");
}

static async Task RunV095KeepAwakeAndCaptureRegression()
{
    // 1. KeepAwakePolicy matrix: all 6 conditions must be true.
    if (!KeepAwakePolicy.ShouldHold(true, true, false, true, true, true))
        throw new Exception("ShouldHold failed when all conditions true");
    if (KeepAwakePolicy.ShouldHold(false, true, false, true, true, true)) throw new Exception("optIn=false must not hold");
    if (KeepAwakePolicy.ShouldHold(true, false, false, true, true, true)) throw new Exception("approved=false must not hold");
    if (KeepAwakePolicy.ShouldHold(true, true, true, true, true, true)) throw new Exception("paused=true must not hold");
    if (KeepAwakePolicy.ShouldHold(true, true, false, false, true, true)) throw new Exception("onAcPower=false must not hold");
    if (KeepAwakePolicy.ShouldHold(true, true, false, true, false, true)) throw new Exception("safe=false must not hold");
    if (KeepAwakePolicy.ShouldHold(true, true, false, true, true, false)) throw new Exception("withinTimeout=false must not hold");

    // 2. SystemAwakeGuard synthetic lifecycle (never touches real OS power state).
    var api = new MockPowerApi();
    using (var guard = new SystemAwakeGuard(api, "synthetic"))
    {
        if (guard.Update(false, true, false, true, true, true) || api.SetCount != 0)
            throw new Exception("Must stay off when not opted in");
        if (!guard.Update(true, true, false, true, true, true) || !guard.IsActive || api.SetCount != 1)
            throw new Exception("Must acquire once when all conditions hold");
        if (!guard.Update(true, true, false, true, true, true) || api.SetCount != 1)
            throw new Exception("Update must be idempotent");
        // Pause releases immediately.
        if (guard.Update(true, true, true, true, true, true) || guard.IsActive || api.ClearCount != 1)
            throw new Exception("Pause must release keep-awake");
        // Resume re-acquires cleanly.
        if (!guard.Update(true, true, false, true, true, true) || api.SetCount != 2)
            throw new Exception("Resume must re-acquire when safe and on AC");
        // AC removal releases immediately.
        if (guard.Update(true, true, false, false, true, true) || guard.IsActive || api.ClearCount != 2)
            throw new Exception("AC loss must release keep-awake");
        // Lock/revoke releases immediately.
        guard.Update(true, true, false, true, true, true);
        if (guard.Update(true, true, false, true, false, true) || guard.IsActive || api.ClearCount != 3)
            throw new Exception("Unsafe/lock must release keep-awake");
        // Expiry releases immediately.
        guard.Update(true, true, false, true, true, true);
        if (guard.Update(true, true, false, true, true, false) || guard.IsActive || api.ClearCount != 4)
            throw new Exception("Expiry must release keep-awake");
        // Re-acquire and verify Dispose releases and closes handle.
        guard.Update(true, true, false, true, true, true);
    }
    if (api.ClearCount != 5 || api.CloseCount != api.CreateCount)
        throw new Exception("Dispose must clear and close every handle");

    // 3. Unsupported / denied power request API fails closed without throwing.
    var deniedApi = new MockPowerApi { FailCreate = true };
    using (var deniedGuard = new SystemAwakeGuard(deniedApi))
    {
        if (deniedGuard.Update(true, true, false, true, true, true) || deniedGuard.IsActive)
            throw new Exception("Failed create must fail closed");
    }

    var denySetApi = new MockPowerApi { FailSet = true };
    using (var denySetGuard = new SystemAwakeGuard(denySetApi))
    {
        if (denySetGuard.Update(true, true, false, true, true, true) || denySetGuard.IsActive || denySetApi.CloseCount != 1)
            throw new Exception("Failed set must close handle and fail closed");
    }

    // 4. Read-only powercfg parser synthetic verification.
    string sampleLid = "Current AC Power Setting Index: 0x00000001\nCurrent DC Power Setting Index: 0x00000000\n";
    if (PowerSettingsReader.FormatLidAction(PowerSettingsReader.ParseIndex(sampleLid, true)) != "Sleep")
        throw new Exception("AC lid Sleep parse failed");
    if (PowerSettingsReader.FormatLidAction(PowerSettingsReader.ParseIndex(sampleLid, false)) != "Do nothing")
        throw new Exception("DC lid Do nothing parse failed");
    string sampleSleep = "Current AC Power Setting Index: 0x000000b4\nCurrent DC Power Setting Index: 0x000000b4\n";
    if (PowerSettingsReader.FormatSeconds(PowerSettingsReader.ParseIndex(sampleSleep, true)) != "180s")
        throw new Exception("180s parse failed");

    // 5. VideoSession capture-unavailable closes cleanly with no stale frame.
    var primary = new MonitorInfo(0, "DISPLAY1", 0, 0, 1920, 1080, true);
    VideoStats? lastStats = null;
    using (var stop = new CancellationTokenSource(TimeSpan.FromSeconds(15)))
    using (var id = HostIdentity.CreateEphemeral(IPAddress.Loopback))
    {
        var binding = new Binding(IPAddress.Loopback, IPAddress.Loopback, "127.0.0.1", 0);
        var desktop = new TestTarget();
        var session = new Session(desktop, (_, _, _) => Task.FromResult(true), TimeProvider.System, stop.Token,
            allowDesktop: true, monitor: primary,
            onVideoStats: s => lastStats = s,
            videoCaptureOverride: (_, _, _) => throw new InvalidOperationException("Synthetic lid-closed capture failure"));
        await using var app = Server.Build(binding, id.Certificate, session);
        await app.StartAsync(stop.Token);
        string origin = app.Urls.Single();
        using var ws = new System.Net.WebSockets.ClientWebSocket();
        ws.Options.Proxy = null;
        ws.Options.SetRequestHeader("Origin", origin);
        ws.Options.SetRequestHeader("X-UR-Input", "live1");
        ws.Options.SetRequestHeader("X-UR-Proto", "2");
        ws.Options.RemoteCertificateValidationCallback = (_, c, _, _) => id.Certificate.Equals(c);
        await ws.ConnectAsync(new Uri(origin.Replace("https:", "wss:") + "/v1"), stop.Token);
        Task Send(params object[] v) => ws.SendAsync(new ArraySegment<byte>(System.Text.Json.JsonSerializer.SerializeToUtf8Bytes(v)),
            System.Net.WebSockets.WebSocketMessageType.Text, true, stop.Token);
        async Task<string> Recv() { var b = new byte[1024]; var r = await ws.ReceiveAsync(b.AsMemory(), stop.Token); return Encoding.UTF8.GetString(b, 0, r.Count); }
        await Send(1, "pair", session.Ticket, "CaptureFail");
        await Recv();
        var appMsg = System.Text.Json.JsonSerializer.Deserialize<System.Text.Json.JsonElement>(await Recv());
        await Send(1, "ready", appMsg[2].GetString()!);
        await Recv();
        await Send(1, 1, "desktop", "start");
        var grant = System.Text.Json.JsonSerializer.Deserialize<System.Text.Json.JsonElement>(await Recv());
        string vToken = grant[2].GetString()!;

        using (var vws = new System.Net.WebSockets.ClientWebSocket())
        {
            vws.Options.Proxy = null;
            vws.Options.SetRequestHeader("Origin", origin);
            vws.Options.RemoteCertificateValidationCallback = (_, c, _, _) => id.Certificate.Equals(c);
            await vws.ConnectAsync(new Uri(origin.Replace("https:", "wss:") + "/v1/video"), stop.Token);
            var helloBytes = System.Text.Json.JsonSerializer.SerializeToUtf8Bytes(new object[] { 1, "video", vToken });
            await vws.SendAsync(helloBytes, System.Net.WebSockets.WebSocketMessageType.Text, true, stop.Token);
            var fbuf = new byte[1024];
            var fr = await vws.ReceiveAsync(fbuf.AsMemory(), stop.Token);
            if (fr.MessageType != System.Net.WebSockets.WebSocketMessageType.Close || vws.CloseStatusDescription != "capture-unavailable")
                throw new Exception($"Expected capture-unavailable close, got {fr.MessageType} / {vws.CloseStatusDescription}");
            if (vws.State == System.Net.WebSockets.WebSocketState.CloseReceived)
                await vws.CloseOutputAsync(System.Net.WebSockets.WebSocketCloseStatus.NormalClosure, "ack", stop.Token);
        }
        if (lastStats == null || lastStats.Streaming || lastStats.Reason != "capture-unavailable")
            throw new Exception("Expected capture-unavailable stats notification");
        await Send(1, 2, "bye");
        await session.Ended.WaitAsync(TimeSpan.FromSeconds(5));
        await app.StopAsync(stop.Token);
    }

    Console.WriteLine("PASS v0.9.5 KeepAwakePolicy, SystemAwakeGuard lifecycle, unsupported API fail-closed, powercfg parser, and capture-unavailable.");
}

static async Task RunDragTimeoutAndEndReasonRegression()
{
    using var stop = new CancellationTokenSource(TimeSpan.FromSeconds(25));
    using var id = HostIdentity.CreateEphemeral(IPAddress.Loopback);
    var binding = new Binding(IPAddress.Loopback, IPAddress.Loopback, "127.0.0.1", 0);
    var desktop = new TestTarget();
    var consent = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
    var session = new Session(desktop, (_, _, ct) => consent.Task.WaitAsync(ct), TimeProvider.System, stop.Token);
    await using var app = Server.Build(binding, id.Certificate, session);
    await app.StartAsync(stop.Token);
    string origin = app.Urls.Single();
    using var ws = new System.Net.WebSockets.ClientWebSocket();
    ws.Options.Proxy = null;
    ws.Options.SetRequestHeader("Origin", origin);
    ws.Options.SetRequestHeader("X-UR-Input", "live1");
    ws.Options.RemoteCertificateValidationCallback = (_, c, _, _) => id.Certificate.Equals(c);
    await ws.ConnectAsync(new Uri(origin.Replace("https:", "wss:") + "/v1"), stop.Token);
    Task Send(params object[] v) => ws.SendAsync(new ArraySegment<byte>(System.Text.Json.JsonSerializer.SerializeToUtf8Bytes(v)),
        System.Net.WebSockets.WebSocketMessageType.Text, true, stop.Token);
    async Task<string> Recv() { var b = new byte[1024]; var r = await ws.ReceiveAsync(b.AsMemory(), stop.Token); return Encoding.UTF8.GetString(b, 0, r.Count); }
    await Send(1, "pair", session.Ticket, "DragCheck");
    await Recv();
    consent.SetResult(true);
    var approved = System.Text.Json.JsonSerializer.Deserialize<System.Text.Json.JsonElement>(await Recv());
    await Send(1, "ready", approved[2].GetString()!);
    await Recv();
    // Send drag down + 1s status keepalives past 5s (must stay alive and never abort).
    await Send(1, 1, "drag", "down");
    await Recv();
    for (int s = 2; s <= 5; s++)
    {
        await Task.Delay(1000, stop.Token);
        await Send(1, s, "status");
        if (!(await Recv()).Contains("\"status\"")) throw new Exception("Expected status during drag keepalive");
    }
    // Now go silent for >3s during drag: host MUST release drag safely and record drag-timeout.
    await session.Ended.WaitAsync(TimeSpan.FromSeconds(5));
    if (session.EndReason != "drag-timeout") throw new Exception("Expected drag-timeout, got " + session.EndReason);
    if (!desktop.History.Select(c => c.Value).SequenceEqual(new[] { "down", "up" }))
        throw new Exception("Drag was not cleanly released on drag-timeout");
    await app.StopAsync(stop.Token);
    Console.WriteLine("PASS drag keepalive survives 5s and dead-peer drag-timeout releases button cleanly.");
}

sealed class Clock : TimeProvider
{
    long now;
    public override long TimestampFrequency => 1000;
    public override long GetTimestamp() => now;
    public void Advance(int seconds) => now += seconds * 1000;
}

sealed class NullDesktop : IDesktop
{
    public string Platform => "Windows";
    public void Apply(Command command) => throw new InvalidOperationException();
}

sealed class TestTarget : IDesktop
{
    public string Platform => "Fixture";
    public bool Selected = true;
    public List<Command> History = [];
    public bool Focus(bool capture) => Selected;
    public void Apply(Command command) => History.Add(command);
}

sealed class BlockingTarget(Action onBlock) : IDesktop
{
    public string Platform => "Fixture";
    public bool BlockNext;
    public List<Command> History = [];
    public bool Focus(bool capture) => true;
    public void Apply(Command command)
    {
        if (BlockNext)
        {
            BlockNext = false;
            onBlock();
            throw new InputBlockedException("Synthetic blocked input");
        }
        History.Add(command);
    }
}

sealed class MockPowerApi : IPowerRequestApi
{
    public bool FailCreate, FailSet;
    public int CreateCount, SetCount, ClearCount, CloseCount;
    public nint Create(string reason) { CreateCount++; return FailCreate ? 0 : (nint)(100 + CreateCount); }
    public bool SetSystemRequired(nint handle) { SetCount++; return !FailSet; }
    public bool ClearSystemRequired(nint handle) { ClearCount++; return true; }
    public void Close(nint handle) { CloseCount++; }
}
