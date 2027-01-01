using System.Net;
using System.Net.WebSockets;
using System.Net.Security;
using System.Security.Authentication;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text.Json;
using Microsoft.AspNetCore.Server.Kestrel.Core;

namespace UniversalRemote;

public sealed class Session(IDesktop desktop, Func<string, string, CancellationToken, Task<bool>> approve,
    TimeProvider clock, CancellationToken ownerStop, Action<string>? connected = null, Func<bool>? safe = null, int duration = 900,
    bool allowDesktop = false, MonitorInfo? monitor = null, Action<VideoStats>? onVideoStats = null,
    Func<int, int, int, VideoFrame>? videoCaptureOverride = null,
    Action<bool>? onPaused = null, Action<string>? onNotice = null,
    Func<bool>? editableProbe = null, bool allowAutoKeyboard = true, int pauseGraceSeconds = 60,
    Func<string>? unsafeReason = null, Action<string>? onPeerProto = null)
{
    public const int DefaultPauseGraceSeconds = 60;
    readonly int pauseGrace = Math.Clamp(pauseGraceSeconds, 1, DefaultPauseGraceSeconds);
    public bool PeerSupportsV094 { get; private set; }
    string RevokeReason()
    {
        var r = unsafeReason?.Invoke();
        return string.IsNullOrEmpty(r) ? "owner-revoked" : r;
    }
    public int Seconds { get; private set; } = 900;
    public string EndReason { get; private set; } = "";
    public bool AllowDesktop { get; } = allowDesktop;
    public MonitorInfo? SelectedMonitor { get; } = monitor;
    VideoSession? video;
    readonly object videoGate = new();
    public VideoSession? ActiveVideo { get { lock (videoGate) return video; } }
    public void StopVideo()
    {
        VideoSession? v;
        lock (videoGate) { v = video; video = null; }
        v?.Dispose();
    }
    void SetReason(string reason) { if (EndReason.Length == 0) EndReason = reason; }
    public static int Duration(int requested, bool negotiated) => requested is 0 or 900 or 1800 or 3600
        ? negotiated ? requested : 900 : throw new ArgumentOutOfRangeException(nameof(requested));
    public string Ticket { get; } = Microsoft.AspNetCore.WebUtilities.WebEncoders.Base64UrlEncode(RandomNumberGenerator.GetBytes(16));
    readonly long created = clock.GetTimestamp();
    readonly DateTimeOffset issued = clock.GetUtcNow();
    bool Safe => !ownerStop.IsCancellationRequested && (safe?.Invoke() ?? true);
    bool Within(long stamp, DateTimeOffset utc, int seconds)
    {
        var wall = (clock.GetUtcNow() - utc).TotalSeconds;
        return wall >= -1 && wall < seconds && clock.GetElapsedTime(stamp).TotalSeconds < seconds;
    }
    readonly Bucket attempts = new(6, 0.1, clock);
    readonly TaskCompletionSource done = new(TaskCreationOptions.RunContinuationsAsynchronously);
    int claimed;
    public bool Claimed => Volatile.Read(ref claimed) == 1;
    public Task Ended => done.Task;
    public bool Available => Safe && !Claimed && Within(created, issued, 120);
    public bool TryOpen() => Available && attempts.Take();

    public async Task Run(WebSocket socket, CancellationToken aborted, bool live = false, bool time = false, bool v094 = false)
    {
        PeerSupportsV094 = v094;
        onPeerProto?.Invoke(v094 ? "v0.9.4" : "legacy");
        bool mine = false;
        LiveInput? stream = null;
        using var stop = CancellationTokenSource.CreateLinkedTokenSource(ownerStop, aborted);
        try
        {
            var buffer = new byte[Wire.MaxBytes];
            var hello = await Receive(socket, buffer, stop.Token, 5);
            var label = Wire.ReadHello(hello, Ticket);
            if (!Available || Interlocked.CompareExchange(ref claimed, 1, 0) != 0) return;
            mine = true;
            Seconds = Duration(duration, live || time);
            if (live) stream = new LiveInput(desktop);
            using var revoke = stop.Token.Register(() =>
            {
                try { stream?.Dispose(); } catch { /* OS denied release. Socket still closes. */ }
            });
            var challenge = RandomNumberGenerator.GetInt32(1000000).ToString("D6");
            using (var prompt = CancellationTokenSource.CreateLinkedTokenSource(stop.Token))
            {
                var promptStamp = clock.GetTimestamp();
                var promptUtc = clock.GetUtcNow();
                prompt.CancelAfter(TimeSpan.FromSeconds(45));
                await Send(socket, new object[] { 1, "verify", challenge }, prompt.Token);
                if (!await approve(label, challenge, prompt.Token)) return;
                prompt.Token.ThrowIfCancellationRequested();
                if (!Safe || !Within(promptStamp, promptUtc, 45)) return;
            }
            // Never process commands queued before permission. Require a fresh nonce first.
            string nonce = Convert.ToHexString(RandomNumberGenerator.GetBytes(16));
            await Send(socket, new object[] { 1, "approved", nonce }, stop.Token);
            var proof = await Receive(socket, buffer, stop.Token, 5);
            if (!proof.Span.SequenceEqual(JsonSerializer.SerializeToUtf8Bytes(new object[] { 1, "ready", nonce }))) return;
            if (!Safe) return;
            var since = clock.GetTimestamp();
            var startedUtc = clock.GetUtcNow();
            if (Seconds != 0) stop.CancelAfter(TimeSpan.FromSeconds(Seconds));
            connected?.Invoke(label);
            if (!Safe) return;
            string[] caps = !live ? Wire.Capabilities : (AllowDesktop && SelectedMonitor != null ? Wire.DesktopCapabilities : Wire.LiveCapabilities);
            await Send(socket, new object[] { 1, "online", desktop.Platform, caps, Seconds }, stop.Token);
            var input = new Bucket(40, live ? 90 : 50, clock);
            var launch = new Bucket(1, 0.1, clock);
            var typing = new Bucket(live ? 18 : 2, live ? 32 : 2, clock);
            var media = new Bucket(5, 5, clock);
            // Reuse one receive deadline for this socket. Never extend the absolute session limit.
            using var idle = CancellationTokenSource.CreateLinkedTokenSource(stop.Token);
            bool paused = false;
            long pauseStamp = 0;
            DateTimeOffset pauseUtc = default;
            bool lastWasAbs = false;
            for (int seq = 1; ; seq++)
            {
                var last = clock.GetTimestamp();
                var lastUtc = clock.GetUtcNow();
                bool dragging = stream?.Dragging == true;
                int timeout = paused
                    ? Math.Max(1, Math.Min(pauseGrace, pauseGrace - (int)clock.GetElapsedTime(pauseStamp).TotalSeconds))
                    : dragging ? 3 : 20;
                idle.CancelAfter(TimeSpan.FromSeconds(timeout));
                ReadOnlyMemory<byte> bytes;
                try
                {
                    bytes = await ReadFrame(socket, buffer, idle.Token);
                }
                catch (Exception) when (idle.IsCancellationRequested && !ownerStop.IsCancellationRequested && Safe &&
                    (Seconds == 0 || Within(since, startedUtc, Seconds)) && clock.GetElapsedTime(last).TotalSeconds >= timeout - 0.2)
                {
                    SetReason(paused ? "pause-expired" : dragging ? "drag-timeout" : "idle-timeout");
                    return;
                }
                if (ownerStop.IsCancellationRequested || !Safe) { SetReason(RevokeReason()); return; }
                if (Seconds != 0 && !Within(since, startedUtc, Seconds)) { SetReason("session-expired"); return; }
                if (paused && !Within(pauseStamp, pauseUtc, pauseGrace)) { SetReason("pause-expired"); return; }
                if (!Within(last, lastUtc, timeout)) { SetReason(paused ? "pause-expired" : dragging ? "drag-timeout" : "idle-timeout"); return; }
                if (!input.Take()) { SetReason("rate-limit"); return; }
                var cmd = Wire.ReadCommand(bytes, seq);
                int seconds = Seconds == 0 ? 0 : Seconds - (int)clock.GetElapsedTime(since).TotalSeconds;
                if (Seconds != 0 && seconds <= 0) { SetReason("session-expired"); return; }
                if (cmd.Op == "bye") { SetReason("client-bye"); return; }
                if (!live && cmd.Op is "key" or "drag" or "abs" or "desktop" or "pause") { SetReason("invalid-frame"); return; }
                if (cmd.Op == "status")
                {
                    await Send(socket, new object[] { 1, "status", seconds }, stop.Token);
                    continue;
                }
                if (cmd.Op == "pause")
                {
                    if (cmd.Value == "background")
                    {
                        StopVideo();
                        stream?.ReleaseDrag();
                        stream?.Disarm();
                        lastWasAbs = false;
                        paused = true;
                        pauseStamp = clock.GetTimestamp();
                        pauseUtc = clock.GetUtcNow();
                        onPaused?.Invoke(true);
                        await Send(socket, new object[] { 1, "ack", seq }, stop.Token);
                    }
                    else
                    {
                        if (!Safe) { SetReason(RevokeReason()); return; }
                        if (paused && !Within(pauseStamp, pauseUtc, pauseGrace)) { SetReason("pause-expired"); return; }
                        if (paused)
                        {
                            paused = false;
                            onPaused?.Invoke(false);
                        }
                        await Send(socket, new object[] { 1, "ack", seq }, stop.Token);
                    }
                    continue;
                }
                if (paused)
                {
                    // Block all capture and input while Android is backgrounded.
                    if (live && cmd.Op is "key" or "text" or "drag" or "click" or "rclick" or "desktop")
                        await Send(socket, new object[] { 1, "focus", seq }, stop.Token);
                    continue;
                }
                if (cmd.Op == "desktop")
                {
                    lastWasAbs = false;
                    if (!AllowDesktop || SelectedMonitor == null)
                    {
                        await Send(socket, new object[] { 1, "focus", seq }, stop.Token);
                        continue;
                    }
                    if (cmd.Value == "stop")
                    {
                        StopVideo();
                        await Send(socket, new object[] { 1, "ack", seq }, stop.Token);
                        continue;
                    }
                    StopVideo();
                    var createdVideo = new VideoSession(SelectedMonitor, clock, stop.Token, () => Safe, onVideoStats, videoCaptureOverride);
                    lock (videoGate) video = createdVideo;
                    await Send(socket, new object[] { 1, "desktop", createdVideo.Token, SelectedMonitor.Width, SelectedMonitor.Height, SelectedMonitor.Index }, stop.Token);
                    continue;
                }
                if (!(cmd.Op switch
                    {
                        "launch" => launch.Take(), "text" or "key" => typing.Take(), "media" => media.Take(), _ => true
                    }))
                {
                    if (cmd.Op is "key" || (live && cmd.Op == "text")) { SetReason("rate-limit"); return; }
                    await Send(socket, new object[] { 1, "slow" }, stop.Token);
                    continue;
                }
                stop.Token.ThrowIfCancellationRequested();
                bool probeAfterClick = live && AllowDesktop && allowAutoKeyboard && cmd.Op == "click" && lastWasAbs;
                lastWasAbs = cmd.Op == "abs";
                bool applied = false;
                try
                {
                    if (stream == null) { desktop.Apply(cmd); applied = true; }
                    else
                    {
                        if (!stream.TryApply(cmd))
                        {
                            await Send(socket, new object[] { 1, "focus", seq }, stop.Token);
                            continue;
                        }
                        applied = true;
                        if (cmd.Op is "key" or "text" or "drag" or "click" or "rclick")
                            await Send(socket, new object[] { 1, "ack", seq }, stop.Token);
                    }
                }
                catch (InputBlockedException)
                {
                    if (ownerStop.IsCancellationRequested || !Safe) { SetReason(RevokeReason()); return; }
                    stream?.ReleaseDrag();
                    stream?.Disarm();
                    lastWasAbs = false;
                    onNotice?.Invoke("Input blocked by this Windows window (Settings or elevated app). Session stays active.");
                    if (live && PeerSupportsV094) await Send(socket, new object[] { 1, "blocked", seq }, stop.Token);
                    else if (live) await Send(socket, new object[] { 1, "focus", seq }, stop.Token);
                    continue;
                }
                if (applied && probeAfterClick && PeerSupportsV094)
                {
                    // Retry UIA focus probe across Chromium / Windows 11 Search settling window (80ms -> 200ms).
                    bool editable = false;
                    int[] delays = [80, 140];
                    foreach (int ms in delays)
                    {
                        await Task.Delay(ms, stop.Token);
                        if (paused || !Safe || stop.IsCancellationRequested) break;
                        editable = (editableProbe ?? EditableFocus.IsFocusedEditable)();
                        if (editable) break;
                    }
                    if (!paused && Safe && !stop.IsCancellationRequested)
                    {
                        await Send(socket, new object[] { 1, "editable", editable ? 1 : 0 }, stop.Token);
                    }
                }
            }
        }
        catch (OperationCanceledException)
        {
            if (ownerStop.IsCancellationRequested || !Safe) SetReason(RevokeReason());
            else if (aborted.IsCancellationRequested) SetReason("client-aborted");
            else if (Seconds != 0) SetReason("session-expired");
            else SetReason("send-timeout");
        }
        catch (InvalidDataException) { SetReason("invalid-frame"); }
        catch (InvalidOperationException) { SetReason("input-error"); }
        catch (Exception) { SetReason("socket-closed"); /* Fail closed. Never record frames or tickets. */ }
        finally
        {
            StopVideo();
            try { stream?.Dispose(); }
            catch { /* A failed OS release must not prevent socket teardown. */ }
            if (EndReason.Length == 0) SetReason("socket-closed");
            await TrySendClose(socket, EndReason);
            try { socket.Abort(); }
            finally { if (mine) done.TrySetResult(); }
        }
    }

    static async Task TrySendClose(WebSocket ws, string reason)
    {
        if (ws.State is not (WebSocketState.Open or WebSocketState.CloseReceived)) return;
        try
        {
            using var cts = new CancellationTokenSource(TimeSpan.FromMilliseconds(500));
            await ws.CloseOutputAsync(WebSocketCloseStatus.NormalClosure, reason, cts.Token);
            var drain = new byte[64];
            while (ws.State == WebSocketState.CloseSent && !cts.IsCancellationRequested)
            {
                var r = await ws.ReceiveAsync(drain.AsMemory(), cts.Token);
                if (r.MessageType == WebSocketMessageType.Close) break;
            }
        }
        catch { /* Best effort only; socket.Abort() runs next. */ }
    }

    static async Task<ReadOnlyMemory<byte>> Receive(WebSocket ws, byte[] buffer, CancellationToken token, int seconds)
    {
        using var timed = CancellationTokenSource.CreateLinkedTokenSource(token);
        timed.CancelAfter(TimeSpan.FromSeconds(seconds));
        return await ReadFrame(ws, buffer, timed.Token);
    }

    static async ValueTask<ReadOnlyMemory<byte>> ReadFrame(WebSocket ws, byte[] buffer, CancellationToken token)
    {
        var r = await ws.ReceiveAsync(buffer.AsMemory(), token);
        if (!r.EndOfMessage || r.MessageType != WebSocketMessageType.Text || r.Count == 0)
            throw new InvalidDataException();
        return buffer.AsMemory(0, r.Count);
    }

    static async Task Send(WebSocket ws, object data, CancellationToken token)
    {
        using var timed = CancellationTokenSource.CreateLinkedTokenSource(token);
        timed.CancelAfter(TimeSpan.FromSeconds(3));
        await ws.SendAsync(JsonSerializer.SerializeToUtf8Bytes(data).AsMemory(),
            WebSocketMessageType.Text, true, timed.Token);
    }
}

public static class Server
{
    static readonly Dictionary<string, string> Assets = new()
    {
        ["index.html"] = "text/html; charset=utf-8", ["app.js"] = "text/javascript",
        ["glass.css"] = "text/css", ["app.webmanifest"] = "application/manifest+json",
        ["192.png"] = "image/png", ["512.png"] = "image/png"
    };

    public static WebApplication Build(Binding binding, X509Certificate2 cert, Session session)
    {
        var builder = WebApplication.CreateEmptyBuilder(new WebApplicationOptions { Args = [] });
        builder.Logging.ClearProviders();

        builder.Services.AddRouting();
        builder.WebHost.UseKestrelCore().UseKestrelHttpsConfiguration().UseKestrel(k =>
        {
            k.AddServerHeader = false;
            k.Limits.MaxRequestBodySize = 0;
            k.Limits.MaxRequestHeadersTotalSize = 8192;
            k.Limits.MaxConcurrentConnections = 16;
            k.Limits.MaxConcurrentUpgradedConnections = 4;
            k.Limits.MaxRequestBufferSize = 16384;
            k.Limits.RequestHeadersTimeout = TimeSpan.FromSeconds(5);
            k.Limits.KeepAliveTimeout = TimeSpan.FromSeconds(10);
            k.Listen(binding.Address, binding.Port, o =>
            {
                o.Protocols = HttpProtocols.Http1;
                o.UseHttps(t =>
                {
                    t.ServerCertificate = cert;
                    t.SslProtocols = SslProtocols.Tls12 | SslProtocols.Tls13;
                    t.HandshakeTimeout = TimeSpan.FromSeconds(5);
                });
            });
        });
        var app = builder.Build();
        var requests = new Bucket(50, 12, TimeProvider.System);
        app.UseWebSockets();
        app.Run(async ctx =>
        {
            var req = ctx.Request;
            var res = ctx.Response;
            var origin = req.Headers.Origin;
            string authority = binding.Port == 0 ? $"{binding.Name}:{ctx.Connection.LocalPort}" : binding.Authority;
            string expected = "https://" + authority;
            if (!requests.Take()) { res.StatusCode = 429; return; }
            if (!req.IsHttps || !binding.Allows(ctx.Connection.RemoteIpAddress) ||
                req.Host.Value != authority || req.Method != "GET" || req.QueryString.HasValue ||
                (origin.Count > 0 && (origin.Count != 1 || origin[0] != expected)))
            { res.StatusCode = 403; return; }
            res.Headers.CacheControl = "no-store";
            res.Headers["X-Content-Type-Options"] = "nosniff";
            res.Headers["Referrer-Policy"] = "no-referrer";
            res.Headers["Cross-Origin-Resource-Policy"] = "same-origin";
            res.Headers["Content-Security-Policy"] = $"default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self'; manifest-src 'self'; connect-src wss://{authority}; frame-ancestors 'none'; base-uri 'none'; form-action 'none'";
            if (req.Path.Value == "/v1/video")
            {
                var activeVideo = session.ActiveVideo;
                if (!ctx.WebSockets.IsWebSocketRequest || origin.Count != 1 || activeVideo == null || !activeVideo.TryOpen())
                { res.StatusCode = 403; return; }
                using var vSocket = await ctx.WebSockets.AcceptWebSocketAsync();
                await activeVideo.Run(vSocket, ctx.RequestAborted);
                return;
            }
            if (req.Path.Value == "/v1")
            {
                if (!ctx.WebSockets.IsWebSocketRequest || origin.Count != 1 || !session.TryOpen())
                { res.StatusCode = 403; return; }
                bool time = ctx.WebSockets.WebSocketRequestedProtocols.Contains("ur.time1");
                bool live = req.Headers["X-UR-Input"].ToString() == "live1";
                bool v094 = req.Headers["X-UR-Proto"].ToString() == "2";
                using var socket = await ctx.WebSockets.AcceptWebSocketAsync(time ? "ur.time1" : null);
                await session.Run(socket, ctx.RequestAborted, live, time, v094);
                return;
            }
            var file = req.Path.Value == "/" ? "index.html" : req.Path.Value![1..];
            if (!Assets.TryGetValue(file, out var type)) { res.StatusCode = 404; return; }
            res.ContentType = type;
            using var stream = typeof(Server).Assembly.GetManifestResourceStream(file)!;
            await stream.CopyToAsync(res.Body, ctx.RequestAborted);
        });
        return app;
    }
}
