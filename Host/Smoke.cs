using System.Net;
using System.Net.WebSockets;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Text.Json;

namespace UniversalRemote;

// Uses only an in-memory loopback identity and a recording adapter.
public sealed class Smoke : IDesktop
{
    public string Platform => "Fixture";
    readonly List<Command> events = [];
    public void Apply(Command command) => events.Add(command);

    public static async Task<int> Run(bool approve = true, bool revoke = false)
    {
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(15));
        using var key = RSA.Create(2048);
        var req = new CertificateRequest("CN=localhost", key, HashAlgorithmName.SHA256, RSASignaturePadding.Pkcs1);
        var names = new SubjectAlternativeNameBuilder();
        names.AddIpAddress(IPAddress.Loopback);
        req.CertificateExtensions.Add(names.Build());
        using var generated = req.CreateSelfSigned(DateTimeOffset.UtcNow.AddMinutes(-1), DateTimeOffset.UtcNow.AddHours(1));
        using var cert = X509CertificateLoader.LoadPkcs12(generated.Export(X509ContentType.Pfx), null);
        var binding = new Binding(IPAddress.Loopback, IPAddress.Loopback, "127.0.0.1", 0);
        var desktop = new Smoke();
        var consent = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
        var session = new Session(desktop, (_, _, ct) => consent.Task.WaitAsync(ct), TimeProvider.System, timeout.Token);
        await using var app = Server.Build(binding, cert, session);
        await app.StartAsync(timeout.Token);
        string origin = app.Urls.Single();
        var url = new Uri(origin.Replace("https:", "wss:") + "/v1");
        using var http = new HttpClient(new HttpClientHandler
        {
            ServerCertificateCustomValidationCallback = (_, c, _, _) => cert.Equals(c)
        }) { BaseAddress = new Uri(origin), Timeout = TimeSpan.FromSeconds(5) };
        foreach (var path in new[] { "/", "/app.js", "/glass.css", "/app.webmanifest", "/192.png", "/512.png" })
            if ((await http.GetByteArrayAsync(path)).Length == 0) throw new Exception(path);
        http.DefaultRequestHeaders.Host = "other.invalid";
        if ((await http.GetAsync("/")).StatusCode != HttpStatusCode.Forbidden) throw new Exception("Host filter");
        ClientWebSocket Connect(string? from)
        {
            var ws = new ClientWebSocket();
            ws.Options.RemoteCertificateValidationCallback = (_, c, _, _) => cert.Equals(c);
            if (from != null) ws.Options.SetRequestHeader("Origin", from);
            return ws;
        }
        foreach (var from in new[] { "https://other.invalid", null })
        {
            using var bad = Connect(from);
            try { await bad.ConnectAsync(url, timeout.Token); throw new Exception("Origin filter"); }
            catch (WebSocketException) { }
        }
        using var socket = Connect(origin);
        await socket.ConnectAsync(url, timeout.Token);
        Task Send(params object[] values) => socket.SendAsync(new ArraySegment<byte>(JsonSerializer.SerializeToUtf8Bytes(values)),
            WebSocketMessageType.Text, true, timeout.Token);
        async Task<JsonElement> Expect(string state)
        {
            var data = new byte[1024];
            var result = await socket.ReceiveAsync(data.AsMemory(), timeout.Token);
            var response = JsonSerializer.Deserialize<JsonElement>(data.AsSpan(0, result.Count));
            if (response[1].GetString() != state) throw new Exception(state);
            return response;
        }
        await Send(1, "pair", session.Ticket, "Fixture");
        await Expect("verify");
        if (desktop.events.Count != 0 || session.Available) throw new Exception("Consent");
        consent.SetResult(approve);
        if (!approve)
        {
            await session.Ended.WaitAsync(timeout.Token);
            if (desktop.events.Count != 0 || session.TryOpen()) throw new Exception("Denied");
            await app.StopAsync(timeout.Token);
            Console.WriteLine("PASS denied consent spends the ticket and dispatches nothing.");
            return 0;
        }
        var approved = await Expect("approved");
        await Send(1, "ready", approved[2].GetString()!);
        await Expect("online");
        await Send(1, 1, "move", 4, -5);
        await Send(1, 2, "click");
        await Send(1, 3, "scroll", 1);
        await Send(1, 4, "text", "fixture");
        await Send(1, 5, "media", "toggle");
        await Send(1, 6, "launch", "calculator");
        await Send(1, 7, "status");
        await Expect("status");
        if (revoke) timeout.Cancel();
        else await Send(1, 7, "click");
        await session.Ended.WaitAsync(TimeSpan.FromSeconds(4));
        if (desktop.events.Count != 6 || session.TryOpen()) throw new Exception("Replay");
        await app.StopAsync(TimeSpan.FromSeconds(4));
        if (revoke) Console.WriteLine("PASS desktop revocation closes the socket.");
        else Console.WriteLine("PASS loopback HTTPS assets, Host, WSS Origin, consent, 6 synthetic actions, status, replay and revocation.");
        return 0;
    }
}
