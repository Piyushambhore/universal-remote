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
    TimeProvider clock, CancellationToken ownerStop, Action<string>? connected = null)
{
    public string Ticket { get; } = Microsoft.AspNetCore.WebUtilities.WebEncoders.Base64UrlEncode(RandomNumberGenerator.GetBytes(16));
    readonly long created = clock.GetTimestamp();
    readonly Bucket attempts = new(6, 0.1, clock);
    readonly TaskCompletionSource done = new(TaskCreationOptions.RunContinuationsAsynchronously);
    int claimed;
    public bool Claimed => Volatile.Read(ref claimed) == 1;
    public Task Ended => done.Task;
    public bool Available => !ownerStop.IsCancellationRequested && Volatile.Read(ref claimed) == 0 &&
        clock.GetElapsedTime(created) < TimeSpan.FromMinutes(2);
    public bool TryOpen() => Available && attempts.Take();

    public async Task Run(WebSocket socket, CancellationToken aborted)
    {
        bool mine = false;
        using var stop = CancellationTokenSource.CreateLinkedTokenSource(ownerStop, aborted);
        try
        {
            var buffer = new byte[Wire.MaxBytes];
            var hello = await Receive(socket, buffer, stop.Token, 5);
            var label = Wire.ReadHello(hello, Ticket);
            if (!Available || Interlocked.CompareExchange(ref claimed, 1, 0) != 0) return;
            mine = true;
            var challenge = RandomNumberGenerator.GetInt32(1000000).ToString("D6");
            using (var prompt = CancellationTokenSource.CreateLinkedTokenSource(stop.Token))
            {
                prompt.CancelAfter(TimeSpan.FromSeconds(45));
                await Send(socket, new object[] { 1, "verify", challenge }, prompt.Token);
                if (!await approve(label, challenge, prompt.Token)) return;
                prompt.Token.ThrowIfCancellationRequested();
            }
            // Never process commands queued before permission. Require a fresh nonce first.
            string nonce = Convert.ToHexString(RandomNumberGenerator.GetBytes(16));
            await Send(socket, new object[] { 1, "approved", nonce }, stop.Token);
            var proof = await Receive(socket, buffer, stop.Token, 5);
            if (!proof.Span.SequenceEqual(JsonSerializer.SerializeToUtf8Bytes(new object[] { 1, "ready", nonce }))) return;
            var since = clock.GetTimestamp();
            stop.CancelAfter(TimeSpan.FromMinutes(15));
            await Send(socket, new object[] { 1, "online", desktop.Platform, Wire.Capabilities, 900 }, stop.Token);
            connected?.Invoke(label);
            var input = new Bucket(40, 50, clock);
            var launch = new Bucket(1, 0.1, clock);
            var typing = new Bucket(2, 2, clock);
            var media = new Bucket(5, 5, clock);
            for (int seq = 1; ; seq++)
            {
                var bytes = await Receive(socket, buffer, stop.Token, 20);
                if (!input.Take()) return;
                var cmd = Wire.ReadCommand(bytes, seq);
                int seconds = 900 - (int)clock.GetElapsedTime(since).TotalSeconds;
                if (seconds <= 0 || cmd.Op == "bye") return;
                if (cmd.Op == "status")
                {
                    await Send(socket, new object[] { 1, "status", seconds }, stop.Token);
                    continue;
                }
                if (!(cmd.Op switch
                    {
                        "launch" => launch.Take(), "text" => typing.Take(), "media" => media.Take(), _ => true
                    }))
                {
                    await Send(socket, new object[] { 1, "slow" }, stop.Token);
                    continue;
                }
                stop.Token.ThrowIfCancellationRequested();
                desktop.Apply(cmd);
            }
        }
        catch (Exception) { /* Fail closed. Never record frames or tickets. */ }
        finally
        {
            socket.Abort();
            if (mine) done.TrySetResult();
        }
    }

    static async Task<ReadOnlyMemory<byte>> Receive(WebSocket ws, byte[] buffer, CancellationToken token, int seconds)
    {
        using var timed = CancellationTokenSource.CreateLinkedTokenSource(token);
        timed.CancelAfter(TimeSpan.FromSeconds(seconds));
        var r = await ws.ReceiveAsync(buffer.AsMemory(), timed.Token);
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
            if (req.Path.Value == "/v1")
            {
                if (!ctx.WebSockets.IsWebSocketRequest || origin.Count != 1 || !session.TryOpen())
                { res.StatusCode = 403; return; }
                using var socket = await ctx.WebSockets.AcceptWebSocketAsync();
                await session.Run(socket, ctx.RequestAborted);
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
