using System.Net;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using QRCoder;
using Lucky;

if (args is ["--self-test"]) return await Smoke.Run();
if (args is ["--check-adapter"])
{
    NativeDesktop.Check();
    Console.WriteLine("Adapter loaded. No input sent.");
    return 0;
}
if (Console.IsInputRedirected || Console.IsOutputRedirected)
{
    Console.Error.WriteLine("Use a visible interactive terminal.");
    return 2;
}
Console.OutputEncoding = Encoding.UTF8;
Console.WriteLine("LUCKY REMOTE UNIVERSAL   /   0.1.0    •    STOPPED");
Console.WriteLine("Use only on your own unlocked computer. Keep this terminal visible.");
Console.WriteLine("No certificate? See SETUP.md. Use Ctrl+C to quit.");
try
{
    var address = Ask("Bind IPv4", "127.0.0.1");
    var binding = Binding.Select(address, Ask("Certificate DNS name or IP", address));
    return await Activate(binding);
}
catch (Exception e)
{
    Console.Error.WriteLine(e switch
    {
        PlatformNotSupportedException => "Use Windows x64 or a Mac with the bundled Swift library.",
        ArgumentException => "Check your private IPv4 address and certificate name.",
        System.Security.Cryptography.CryptographicException => "Check the PFX file and password.",
        IOException => "Check the file location and whether TCP 8443 is free.",
        _ => "Host stopped. Check your network settings, adapter and certificate."
    });
    return 1;
}

static string Ask(string question, string fallback)
{
    Console.Write($"{question} [{fallback}]: ");
    return Console.ReadLine()?.Trim() is { Length: > 0 } s ? s : fallback;
}

static async Task<int> Activate(Binding binding)
{
    NativeDesktop.Check();
    if (!NativeDesktop.Permitted())
    {
        Console.Error.WriteLine("Give this Mac host Accessibility access in System Settings, then restart.");
        return 2;
    }
    string path = Ask("Server PFX path", "server.pfx").Trim('"');
    Console.Write("PFX password: ");
    var password = new StringBuilder();
    while (true)
    {
        var k = Console.ReadKey(true);
        if (k.Key == ConsoleKey.Enter) break;
        if (k.Key == ConsoleKey.Backspace && password.Length > 0) password.Length--;
        else if (!char.IsControl(k.KeyChar)) password.Append(k.KeyChar);
    }
    Console.WriteLine();
    using var cert = X509CertificateLoader.LoadPkcs12FromFile(path, password.ToString(),
        X509KeyStorageFlags.DefaultKeySet);
    password.Clear();
    if (cert.GetRSAPublicKey() is not { KeySize: >= 2048 })
    {
        Console.WriteLine("This preview requires an RSA certificate of at least 2048 bits.");
        return 2;
    }
    if (!cert.HasPrivateKey || !cert.MatchesHostname(binding.Name, allowWildcards: false, allowCommonName: false)
        || !cert.Verify() || cert.NotAfter.ToUniversalTime() <= DateTime.UtcNow.AddMinutes(20))
    {
        Console.WriteLine("Use a trusted server certificate with a matching SAN, private key and valid chain.");
        return 2;
    }
    Console.WriteLine($"Listen on {binding.Address}:8443 for {binding.Origin}");
    Console.WriteLine("A trusted phone can move and click, type into any focused app, control media and open Calculator.");
    Console.WriteLine("This gives broad access. Close sensitive windows. Never approve a stranger.");
    if (Ask("Type START to activate", "cancel") != "START") return 0;

    using var stop = new CancellationTokenSource();
    Console.CancelKeyPress += (_, e) => { e.Cancel = true; stop.Cancel(); };
    async Task<bool> Confirm(string label, string challenge, CancellationToken token)
    {
        Console.Clear();
        Console.WriteLine($"Request from \"{label}\" (self-reported). Check your phone.");
        Console.WriteLine("Trust for 15 minutes? Grants mouse, typing, media and Calculator.");
        Console.WriteLine("Type the 6 digits shown on your phone to allow. Q rejects. Timeout 45 s.");
        var entered = "";
        while (entered.Length < 6)
        {
            await Task.Delay(50, token);
            if (!Console.KeyAvailable) continue;
            var key = Console.ReadKey(true);
            if (key.Key is ConsoleKey.Q or ConsoleKey.Escape) return false;
            if (char.IsAsciiDigit(key.KeyChar)) entered += key.KeyChar;
        }
        if (entered != challenge) return false;
        Console.Clear();
        Console.WriteLine($"● TRUSTED   {label}   /   input + media + Calculator");
        Console.WriteLine("Session limit 15 min. Press Q or Ctrl+C here to revoke and stop.");
        _ = WatchStop();
        return true;
    }

    async Task WatchStop()
    {
        try
        {
            while (!stop.IsCancellationRequested)
            {
                await Task.Delay(80, stop.Token);
                if (Console.KeyAvailable && Console.ReadKey(true).Key is ConsoleKey.Q or ConsoleKey.Escape) break;
            }
        }
        catch (Exception) { }
        if (!stop.IsCancellationRequested) stop.Cancel();
    }

    var session = new Session(new NativeDesktop(), Confirm, TimeProvider.System, stop.Token);
    await using var app = Server.Build(binding, cert, session);
    await app.StartAsync();
    using var shutdown = app.Lifetime.ApplicationStopping.Register(stop.Cancel);
    Console.Clear();
    Console.WriteLine("SCAN WITH YOUR PHONE   /   2 min   /   Ctrl+C stops");
    using var qr = QRCodeGenerator.GenerateQrCode(binding.Origin + "/#" + session.Ticket, QRCodeGenerator.ECCLevel.M);
    var rows = qr.ModuleMatrix;
    if (Console.WindowWidth > rows.Count * 2)
    {
        Console.BackgroundColor = ConsoleColor.White;
        Console.ForegroundColor = ConsoleColor.Black;
        foreach (var row in rows)
        {
            for (int i = 0; i < row.Length; i++) Console.Write(row[i] ? "██" : "  ");
            Console.WriteLine();
        }
        Console.ResetColor();
    }
    Console.WriteLine($"Or open {binding.Origin} and enter {session.Ticket}");
    Console.WriteLine("Do not share the code. Use Ctrl+C to stop.");
    while (session.Available) await Task.Delay(100);
    if (!stop.IsCancellationRequested && session.Claimed)
        await Task.WhenAny(session.Ended, Task.Delay(Timeout.Infinite, stop.Token));
    stop.Cancel();
    Console.Clear();
    Console.WriteLine("REVOKED   /   Stopping host.");
    await app.StopAsync(TimeSpan.FromSeconds(3));
    return 0;
}
