using System.Diagnostics;
using System.Net;
using System.Net.WebSockets;
using System.Text.Json;
using UniversalRemote;

// Run with --profile. No device APIs or physical input in this harness.
static class Bench
{
    public static async Task<int> Run()
    {
        var frame = "[1,42,\"move\",17,-6]"u8.ToArray();
        int total = 0;
        for (int i = 0; i < 50_000; i++) total += Wire.ReadCommand(frame, 42).X;
        using var proc = Process.GetCurrentProcess();
        var startAlloc = GC.GetAllocatedBytesForCurrentThread();
        var cpu = proc.TotalProcessorTime;
        var wall = Stopwatch.StartNew();
        for (int i = 0; i < 1_000_000; i++) total += Wire.ReadCommand(frame, 42).X;
        wall.Stop();
        if (total != 17 * 1_050_000) throw new Exception("Movement mismatch");
        var bytes = GC.GetAllocatedBytesForCurrentThread() - startAlloc;
        Console.WriteLine($"1M move frames: wall {wall.Elapsed.TotalMilliseconds:F1} ms, CPU {(proc.TotalProcessorTime-cpu).TotalMilliseconds:F1} ms, {bytes/1e6:F1} B/frame");

        using var limit = new CancellationTokenSource(TimeSpan.FromSeconds(30));
        var token = limit.Token;
        using var id = HostIdentity.CreateEphemeral(IPAddress.Loopback);
        var binding = new Binding(IPAddress.Loopback, IPAddress.Loopback, "127.0.0.1", 0);
        var session = new Session(new Smoke(), (_,_,_) => Task.FromResult(true), TimeProvider.System, token);
        await using var app = Server.Build(binding, id.Certificate, session);
        await app.StartAsync(token);
        using var ws = new ClientWebSocket();
        var origin = app.Urls.Single();
        ws.Options.SetRequestHeader("Origin", origin);
        ws.Options.RemoteCertificateValidationCallback = (_, c, _, _) => id.Certificate.Equals(c);
        await ws.ConnectAsync(new Uri(origin.Replace("https:", "wss:") + "/v1"), token);
        var buffer = new byte[1024];
        async Task<JsonElement> Round(string expected, params object[] data)
        {
            await ws.SendAsync(JsonSerializer.SerializeToUtf8Bytes(data).AsMemory(), WebSocketMessageType.Text, true, token);
            var r = await ws.ReceiveAsync(buffer.AsMemory(), token);
            var msg = JsonSerializer.Deserialize<JsonElement>(buffer.AsSpan(0,r.Count));
            if (msg[1].GetString() != expected) throw new Exception("Protocol");
            return msg;
        }
        await Round("verify", 1, "pair", session.Ticket, "Fixture");
        var n = await ws.ReceiveAsync(buffer.AsMemory(), token);
        var approved = JsonSerializer.Deserialize<JsonElement>(buffer.AsSpan(0,n.Count));
        await Round("online", 1, "ready", approved[2].GetString()!);
        var samples = new double[300];
        cpu = proc.TotalProcessorTime;
        wall.Restart();
        for (int i = 0; i < samples.Length; i++)
        {
            await Task.Delay(24, token);
            var begin = Stopwatch.GetTimestamp();
            await Round("status", 1, i+1, "status");
            samples[i] = Stopwatch.GetElapsedTime(begin).TotalMilliseconds;
        }
        wall.Stop();
        Array.Sort(samples);
        proc.Refresh();
        Console.WriteLine($"300 loopback status RTTs, ms: p50 {samples[149]:F3} p95 {samples[284]:F3} p99 {samples[296]:F3}. Process CPU {(proc.TotalProcessorTime-cpu).TotalMilliseconds:F0} ms / {wall.Elapsed.TotalSeconds:F2} s, working set {proc.WorkingSet64 / 1048576.0:F1} MiB, managed {GC.GetTotalMemory(false) / 1048576.0:F1} MiB.");
        ws.Abort();
        await session.Ended.WaitAsync(token);
        await app.StopAsync(token);
        return 0;
    }
}
