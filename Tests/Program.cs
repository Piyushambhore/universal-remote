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
await Smoke.Run(approve: false);
await Smoke.Run(revoke: true);
await Smoke.RunV2Pinned();
await RunDragTimeoutAndEndReasonRegression();
return await Smoke.Run();

static async Task RunDragTimeoutAndEndReasonRegression()
{
    using var stop = new CancellationTokenSource(TimeSpan.FromSeconds(15));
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
