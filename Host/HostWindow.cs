using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Media.Imaging;
using Avalonia.Platform.Storage;
using Avalonia.Threading;
using QRCoder;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;

namespace UniversalRemote;

public sealed class HostWindow : Window
{
    static IBrush Ink(string hex) => new SolidColorBrush(Color.Parse(hex));
    static TextBlock Label(string text, double size = 14, string hex = "#C7D8EF", FontWeight? weight = null) => new()
    {
        Text = text, TextWrapping = TextWrapping.Wrap, FontSize = size,
        Foreground = Ink(hex), LineHeight = size * 1.4,
        FontWeight = weight ?? FontWeight.Normal
    };
    static Button ButtonFor(string caption, bool accent = false, bool danger = false) => new()
    {
        Content = caption, HorizontalAlignment = HorizontalAlignment.Stretch,
        HorizontalContentAlignment = HorizontalAlignment.Center, MinHeight = 44,
        CornerRadius = new CornerRadius(12), FontWeight = FontWeight.SemiBold, FontSize = 14,
        Background = Ink(accent ? "#8EC8FF" : danger ? "#462330" : "#223857"),
        Foreground = Ink(accent ? "#061327" : danger ? "#FF9AA2" : "#F4F7FF"),
        BorderBrush = Ink(accent ? "#AEE0FF" : danger ? "#6E3548" : "#35517A"),
        BorderThickness = new Thickness(1)
    };
    static TextBox ReadOnlyBox(string value, double size = 12) => new()
    {
        Text = value, IsReadOnly = true, FontSize = size,
        Background = Ink("#0A1528"), Foreground = Ink("#DCE9FA"),
        BorderBrush = Ink("#2B446B"), CornerRadius = new CornerRadius(9),
        FontFamily = new FontFamily("Consolas,Menlo,monospace")
    };

    readonly Border statusPill = new()
    {
        CornerRadius = new CornerRadius(99), Padding = new Thickness(11, 4),
        Background = Ink("#172B47"), BorderBrush = Ink("#2E4A73"), BorderThickness = new Thickness(1),
        VerticalAlignment = VerticalAlignment.Center
    };
    readonly TextBlock statusBadge = new()
    {
        Text = "Stopped", FontSize = 12, FontWeight = FontWeight.SemiBold, Foreground = Ink("#B8CCE8")
    };
    readonly TextBlock status = Label("Ready to pair", 20, "#F4F7FF", FontWeight.SemiBold);
    readonly TextBlock hint = Label("", 13, "#9FB7D6");
    readonly StackPanel panel = new() { Spacing = 12 };
    readonly ComboBox address = new() { HorizontalAlignment = HorizontalAlignment.Stretch, MinHeight = 40 };
    readonly TextBlock addressNote = Label("", 12, "#9AB3D4");
    readonly ComboBox modeSelect = new()
    {
        HorizontalAlignment = HorizontalAlignment.Stretch, MinHeight = 40,
        ItemsSource = new[]
        {
            "Android app · direct Wi-Fi (no CA needed)",
            "Browser / iPhone PWA · trusted HTTPS"
        },
        SelectedIndex = 0
    };
    readonly StackPanel trustedFields = new() { Spacing = 10 };
    readonly StackPanel directFields = new() { Spacing = 9 };
    readonly TextBlock identityPreview = Label("Protected per-host identity is created automatically on first pairing.", 12.5, "#A9C2E3");
    readonly Button rotateIdentity = ButtonFor("Rotate host identity");
    readonly TextBox name = new() { Watermark = "Exact certificate DNS name or selected IP" };
    readonly TextBox path = new() { Watermark = "Select a local .pfx or .p12" };
    readonly TextBox password = new() { Watermark = "PFX password", PasswordChar = '●' };
    readonly TextBox digits = new()
    {
        Watermark = "000000", MaxLength = 6, FontSize = 24,
        HorizontalContentAlignment = HorizontalAlignment.Center,
        Background = Ink("#0A1528"), Foreground = Ink("#79F0DF"),
        BorderBrush = Ink("#355582"), CornerRadius = new CornerRadius(12),
        FontFamily = new FontFamily("Consolas,Menlo,monospace")
    };
    readonly Button start = ButtonFor("Start pairing", accent: true);
    readonly Button stop = ButtonFor("Revoke and stop", danger: true);
    readonly Button allow = ButtonFor("Trust for this session", accent: true);
    readonly Button browse = ButtonFor("Choose certificate…");
    readonly Button refresh = ButtonFor("Refresh addresses");
    readonly DispatcherTimer timer = new() { Interval = TimeSpan.FromSeconds(1) };
    CancellationTokenSource? active;
    TaskCompletionSource<bool>? consent;
    string? challenge;
    Bitmap? bitmap;
    bool closed;
    DateTimeOffset deadline;
    string mode = "";
    bool IsDirectMode => modeSelect.SelectedIndex == 0;

    public HostWindow()
    {
        Title = "Universal Remote";
        using var icon = typeof(HostWindow).Assembly.GetManifestResourceStream("192.png")!;
        Icon = new WindowIcon(icon);
        Width = 510; Height = 780; MinWidth = 380; MinHeight = 500;
        Background = Ink("#070D18");
        WindowStartupLocation = WindowStartupLocation.CenterScreen;

        statusPill.Child = statusBadge;
        var topRow = new DockPanel { LastChildFill = true };
        DockPanel.SetDock(statusPill, Dock.Right);
        topRow.Children.Add(statusPill);
        topRow.Children.Add(Label("UNIVERSAL REMOTE  ·  0.7.1 PREVIEW", 11.5, "#8EC8FF", FontWeight.Bold));

        var header = new StackPanel { Spacing = 6, Margin = new Thickness(0, 0, 0, 14) };
        header.Children.Add(topRow);
        header.Children.Add(status);

        var root = new DockPanel { Margin = new Thickness(22) };
        DockPanel.SetDock(header, Dock.Top);
        root.Children.Add(header);

        var footer = new StackPanel { Spacing = 10, Margin = new Thickness(0, 14, 0, 0) };
        footer.Children.Add(hint);
        footer.Children.Add(stop);
        DockPanel.SetDock(footer, Dock.Bottom);
        root.Children.Add(footer);

        root.Children.Add(new ScrollViewer
        {
            Content = new Border
            {
                CornerRadius = new CornerRadius(20),
                Padding = new Thickness(20),
                Background = Ink("#12223B"),
                BorderBrush = Ink("#2B446B"),
                BorderThickness = new Thickness(1),
                Child = panel
            }
        });
        Content = root;

        start.Click += async (_, _) => await StartSession();
        browse.Click += async (_, _) =>
        {
            var files = await StorageProvider.OpenFilePickerAsync(new FilePickerOpenOptions
            {
                Title = "Choose your desktop server certificate",
                FileTypeFilter = [new FilePickerFileType("PKCS #12") { Patterns = ["*.pfx", "*.p12"] }]
            });
            if (files.Count == 1 && files[0].TryGetLocalPath() is { } file) path.Text = file;
        };
        refresh.Click += (_, _) => Addresses();
        modeSelect.SelectionChanged += (_, _) => SyncModeFields();
        rotateIdentity.Click += (_, _) =>
        {
            if (active != null || address.SelectedItem is not string ip) return;
            try
            {
                using var rotated = HostIdentity.LoadOrCreate(IPAddress.Parse(ip), rotate: true);
                identityPreview.Text = $"Rotated fingerprint for {ip}:\n{rotated.FingerprintHex}";
                hint.Text = "Generated a fresh protected host identity. Scan a new QR code on your phone.";
            }
            catch (UnauthorizedAccessException)
            {
                hint.Text = "Could not write the protected identity folder. Check permissions for your user account.";
            }
            catch (Exception)
            {
                hint.Text = "Could not rotate host identity. Check the selected address and user profile.";
            }
        };
        address.SelectionChanged += (_, _) => UpdateIdentityPreview();
        stop.Click += (_, _) => Cancel();
        allow.Click += (_, _) => Decide();
        timer.Tick += (_, _) => UpdateTime();
        Closing += (_, _) => { closed = true; Cancel(); };
        PropertyChanged += (_, e) =>
        {
            if (e.Property == WindowStateProperty && WindowState == WindowState.Minimized) Cancel();
        };

        directFields.Children.Add(Label("No CA certificate install needed. The Android app pins strictly to this computer's QR identity.", 12.5, "#B7CDE8"));
        directFields.Children.Add(identityPreview);
        directFields.Children.Add(rotateIdentity);

        trustedFields.Children.Add(Label("Enter the exact DNS or IP SAN from your trusted RSA server PFX. Keep the private key on this desktop.", 12.5, "#B7CDE8"));
        trustedFields.Children.Add(name);
        trustedFields.Children.Add(path);
        trustedFields.Children.Add(browse);
        trustedFields.Children.Add(password);

        Addresses();
        SyncModeFields();
        Setup("Stopped. No network listener is running until you click Start pairing.");
    }

    void SetBadge(string text, string fg, string bg, string border)
    {
        statusBadge.Text = text;
        statusBadge.Foreground = Ink(fg);
        statusPill.Background = Ink(bg);
        statusPill.BorderBrush = Ink(border);
    }

    void SyncModeFields()
    {
        directFields.IsVisible = IsDirectMode;
        trustedFields.IsVisible = !IsDirectMode;
        UpdateIdentityPreview();
    }

    void UpdateIdentityPreview()
    {
        if (address.SelectedItem is not string ip) return;
        addressNote.Text = ip == "127.0.0.1"
            ? "127.0.0.1 accepts local loopback only. Connect to Wi-Fi and click Refresh addresses to pair a phone."
            : $"Selected private LAN address {ip} (port 8443). Only devices on the same subnet can connect.";
        if (IsDirectMode)
        {
            identityPreview.Text = $"Protected per-host identity for {ip}. Private key stays encrypted on this computer.";
        }
    }

    // Prefer active Wi-Fi/LAN private IPv4 with a default gateway; keep 127.0.0.1 last.
    void Addresses()
    {
        var ranked = new List<(int Score, string Ip)>();
        try
        {
            foreach (var nic in NetworkInterface.GetAllNetworkInterfaces()
                         .Where(i => i.OperationalStatus == OperationalStatus.Up &&
                                     i.NetworkInterfaceType != NetworkInterfaceType.Loopback &&
                                     i.NetworkInterfaceType != NetworkInterfaceType.Tunnel))
            {
                var props = nic.GetIPProperties();
                bool hasGateway = props.GatewayAddresses.Any(g =>
                    g.Address.AddressFamily == AddressFamily.InterNetwork && !IPAddress.Any.Equals(g.Address));
                bool isWifi = nic.NetworkInterfaceType == NetworkInterfaceType.Wireless80211;
                foreach (var ua in props.UnicastAddresses)
                {
                    if (!Binding.Private(ua.Address)) continue;
                    int score = (hasGateway ? 4 : 0) + (isWifi ? 2 : 0) + (ua.Address.ToString().StartsWith("192.168.") ? 1 : 0);
                    ranked.Add((score, ua.Address.ToString()));
                }
            }
        }
        catch (NetworkInformationException)
        {
            hint.Text = "Reconnect to Wi-Fi, then click Refresh addresses.";
        }

        var items = ranked
            .GroupBy(x => x.Ip)
            .Select(g => (Score: g.Max(x => x.Score), Ip: g.Key))
            .OrderByDescending(x => x.Score)
            .ThenBy(x => x.Ip, StringComparer.Ordinal)
            .Select(x => x.Ip)
            .ToList();
        items.Add("127.0.0.1");

        address.ItemsSource = items;
        address.SelectedIndex = 0;
        UpdateIdentityPreview();
    }

    void Setup(string message)
    {
        timer.Stop();
        panel.Children.Clear();
        bitmap?.Dispose(); bitmap = null;
        SetBadge("Stopped", "#B8CCE8", "#172B47", "#2E4A73");
        status.Text = "Set up your desktop";
        stop.IsVisible = false;
        start.IsEnabled = true;
        hint.Text = message;

        panel.Children.Add(Label("1  ·  Private Wi-Fi address", 15, "#F4F7FF", FontWeight.SemiBold));
        panel.Children.Add(address);
        panel.Children.Add(addressNote);
        panel.Children.Add(refresh);

        panel.Children.Add(Label("2  ·  Connection mode", 15, "#F4F7FF", FontWeight.SemiBold));
        panel.Children.Add(modeSelect);
        panel.Children.Add(directFields);
        panel.Children.Add(trustedFields);

        panel.Children.Add(Label("3  ·  Start a single 15-minute session", 15, "#F4F7FF", FontWeight.SemiBold));
        panel.Children.Add(start);
        SyncModeFields();
    }

    void Cancel()
    {
        active?.Cancel();
        consent?.TrySetResult(false);
    }

    void UpdateTime()
    {
        var left = deadline - DateTimeOffset.UtcNow;
        if (left <= TimeSpan.Zero) { Cancel(); return; }
        status.Text = $"{mode}  ·  {left:mm\\:ss} left";
    }

    void Phase(string title, string badgeText, string badgeFg, string badgeBg, string badgeBorder, int seconds)
    {
        panel.Children.Clear();
        bitmap?.Dispose(); bitmap = null;
        stop.IsVisible = true;
        deadline = DateTimeOffset.UtcNow.AddSeconds(seconds);
        mode = title;
        SetBadge(badgeText, badgeFg, badgeBg, badgeBorder);
        UpdateTime();
        timer.Start();
    }

    void ShowPair(string origin, string ticket, HostIdentity? identity = null)
    {
        Phase("Scan to pair", "Pairing", "#79F0DF", "#0C383F", "#2D6F72", 120);
        if (identity != null)
        {
            long exp = DateTimeOffset.UtcNow.AddSeconds(120).ToUnixTimeSeconds();
            string payload = PairQr.EncodeV2(origin, identity.SpkiPinBase64Url, identity.CertPinBase64Url, ticket, exp);
            panel.Children.Add(Label("Scan with Universal Remote on Android (same Wi-Fi).", 15.5, "#F4F7FF", FontWeight.SemiBold));
            using var qr = QRCodeGenerator.GenerateQrCode(payload, QRCodeGenerator.ECCLevel.M);
            using var code = new PngByteQRCode(qr);
            bitmap = new Bitmap(new MemoryStream(code.GetGraphic(8)));
            panel.Children.Add(new Border
            {
                Background = Brushes.White, CornerRadius = new CornerRadius(14),
                Padding = new Thickness(12), HorizontalAlignment = HorizontalAlignment.Center,
                Child = new Image { Source = bitmap, Width = 250, Height = 250 }
            });
            panel.Children.Add(Label(origin, 15, "#8EC8FF", FontWeight.SemiBold));
            panel.Children.Add(Label($"Fingerprint: {identity.FingerprintHex}", 11.5, "#A8C3E5"));

            var manualPanel = new StackPanel { Spacing = 6 };
            manualPanel.Children.Add(Label("Only needed if the Android camera cannot scan the QR:", 12, "#9AB3D4"));
            manualPanel.Children.Add(ReadOnlyBox($"SPKI: {identity.SpkiPinBase64Url}", 11));
            manualPanel.Children.Add(ReadOnlyBox($"Cert: {identity.CertPinBase64Url}", 11));
            manualPanel.Children.Add(ReadOnlyBox(ticket, 14));
            panel.Children.Add(new Expander
            {
                Header = "Show manual pairing details",
                HorizontalAlignment = HorizontalAlignment.Stretch,
                Content = manualPanel
            });
            hint.Text = "No CA certificate needed. The Android app pins strictly to this QR identity.";
            return;
        }

        panel.Children.Add(Label("Scan with your phone browser on the same Wi-Fi.", 15.5, "#F4F7FF", FontWeight.SemiBold));
        using var qrPwa = QRCodeGenerator.GenerateQrCode(origin + "/#" + ticket, QRCodeGenerator.ECCLevel.M);
        using var codePwa = new PngByteQRCode(qrPwa);
        bitmap = new Bitmap(new MemoryStream(codePwa.GetGraphic(8)));
        panel.Children.Add(new Border
        {
            Background = Brushes.White, CornerRadius = new CornerRadius(14),
            Padding = new Thickness(12), HorizontalAlignment = HorizontalAlignment.Center,
            Child = new Image { Source = bitmap, Width = 250, Height = 250 }
        });
        panel.Children.Add(Label("Or open this address and enter the key", 13, "#9AB3D4"));
        panel.Children.Add(ReadOnlyBox(origin, 14));
        panel.Children.Add(ReadOnlyBox(ticket, 17));
        hint.Text = "If the phone cannot connect, check Wi-Fi, DNS, certificate trust and TCP 8443. Never bypass a warning.";
    }

    void Confirm(string label, string code)
    {
        Phase("Confirm phone", "Approval needed", "#FFD88E", "#3B2D12", "#745926", 45);
        challenge = code;
        digits.Text = "";
        panel.Children.Add(Label("Request from “" + label + "”", 20, "#F4F7FF", FontWeight.SemiBold));
        panel.Children.Add(Label("This name is self-reported. Check your phone screen and enter its 6-digit code below.", 13.5, "#B7CDE8"));
        panel.Children.Add(digits);
        panel.Children.Add(Label("Approving grants pointer, clicks, typing in focused apps, media keys and Calculator. Close private windows first.", 12.5, "#9EB6D6"));
        panel.Children.Add(allow);
        hint.Text = "Unexpected request? Press Revoke and stop immediately.";
        digits.Focus();
    }

    void Decide()
    {
        if (consent == null || challenge == null || active?.IsCancellationRequested != false) return;
        bool match = digits.Text == challenge && DateTimeOffset.UtcNow < deadline;
        challenge = null;
        digits.Text = "";
        consent.TrySetResult(match);
        if (!match) Cancel();
    }

    void Connected(string label)
    {
        Phase("Connected", "Live", "#79F0DF", "#0C3B3E", "#2C807E", 900);
        panel.Children.Add(Label("Approved for this session", 13, "#79F0DF", FontWeight.SemiBold));
        panel.Children.Add(Label(label, 24, "#F4F7FF", FontWeight.Bold));
        panel.Children.Add(Label("Pointer, scroll, text, media and Calculator controls are active. Keep this window open while connected.", 13.5, "#B7CDE8"));
        hint.Text = "Minimizing or closing this window revokes access immediately. Reconnect with a fresh QR and approval.";
    }

    async Task<bool> Approve(string label, string code, CancellationToken token)
    {
        var pending = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
        await Dispatcher.UIThread.InvokeAsync(() =>
        {
            token.ThrowIfCancellationRequested();
            consent = pending;
            Confirm(label, code);
        });
        return await pending.Task.WaitAsync(token);
    }

    async Task StartSession()
    {
        if (active != null || address.SelectedItem is not string ip) return;
        bool direct = IsDirectMode;
        using var lifetime = new CancellationTokenSource();
        active = lifetime;
        var token = lifetime.Token;
        start.IsEnabled = false;
        string message = direct
            ? "Session closed. Click Start pairing for a fresh QR code and approval."
            : "Session closed. Enter the PFX password again for a new QR and fresh approval.";
        try
        {
            var binding = Binding.Select(ip, direct || string.IsNullOrWhiteSpace(name.Text) ? ip : name.Text.Trim());
            var secret = direct ? null : password.Text;
            var file = direct ? "" : (path.Text?.Trim().Trim('"') ?? "");
            if (!direct && (!File.Exists(file) || file.StartsWith(@"\\")))
                throw new SetupError("Choose a local PFX file. See SETUP.md for trusted-HTTPS certificate requirements.");
            password.Text = "";
            panel.Children.Clear();
            panel.Children.Add(Label(direct
                ? "Preparing protected host identity and checking permissions…"
                : "Validating PFX certificate and checking permissions…", 14, "#DCE9FA"));
            SetBadge("Starting", "#8EC8FF", "#162C4E", "#2F5185");
            status.Text = "Starting host";
            hint.Text = "No listener during validation.";
            stop.IsVisible = true;
            NativeDesktop.Check();
            if (!NativeDesktop.Permitted())
                throw new SetupError("Review Accessibility in System Settings → Privacy & Security. Grant access only to Universal Remote, then restart.");
            HostIdentity? hostIdentity = direct
                ? await Task.Run(() => HostIdentity.LoadOrCreate(binding.Address), token)
                : null;
            using var identityOwner = hostIdentity;
            using var certificate = direct
                ? null
                : await Task.Run(() => LoadIdentity(file, secret, binding.Name), token);
            secret = null;
            token.ThrowIfCancellationRequested();
            var serverCert = hostIdentity?.Certificate ?? certificate!;
            var session = new Session(new NativeDesktop(), Approve, TimeProvider.System, token,
                label => Dispatcher.UIThread.Post(() => { if (!token.IsCancellationRequested) Connected(label); }));
            await using var app = Server.Build(binding, serverCert, session);
            using var stopping = app.Lifetime.ApplicationStopping.Register(lifetime.Cancel);
            try
            {
                await app.StartAsync(token);
                token.ThrowIfCancellationRequested();
                ShowPair(binding.Origin, session.Ticket, hostIdentity);
                await session.Ended.WaitAsync(token);
            }
            finally
            {
                lifetime.Cancel();
                await app.StopAsync(TimeSpan.FromSeconds(3));
            }
        }
        catch (SetupError error) { message = error.Message; }
        catch (OperationCanceledException) { message = "Stopped or timed out. Click Start pairing to begin a fresh session."; }
        catch (UnauthorizedAccessException)
        {
            message = direct
                ? "Could not write the protected host identity folder. Check permissions for your user account."
                : "Cannot read the selected PFX file. Check file permissions for your user account.";
        }
        catch (CryptographicException)
        {
            message = direct
                ? "Could not generate or unlock the protected host identity. Click Rotate host identity or check your user profile."
                : "Cannot open this PFX. Verify the password and export the private key with the server chain.";
        }
        catch (ArgumentException) { message = "Choose an active private Wi-Fi IPv4 address (or a valid lowercase DNS name in trusted-HTTPS mode)."; }
        catch (IOException)
        {
            message = direct
                ? "Could not start on port 8443 or save the host identity. Close any other Universal Remote window and refresh addresses."
                : "Check PFX access, close any other host using TCP 8443, and refresh the selected network address.";
        }
        catch (Exception)
        {
            message = direct
                ? "Direct-mode host stopped unexpectedly. Check OS permissions, port 8443, and run the packaged self-test."
                : "Host stopped. Check OS permissions, the native adapter, and your network. Run the packaged self-test.";
        }
        finally
        {
            lifetime.Cancel();
            active = null;
            consent = null; challenge = null;
            password.Text = digits.Text = "";
            if (!closed) Setup(message);
        }
    }

    static X509Certificate2 LoadIdentity(string file, string? secret, string host)
    {
        var cert = X509CertificateLoader.LoadPkcs12FromFile(file, secret);
        try
        {
            using var key = cert.GetRSAPublicKey();
            if (!cert.HasPrivateKey || key is not { KeySize: >= 2048 })
                throw new SetupError("Select a server PFX with an RSA key of 2048 bits or more.");
            if (!cert.MatchesHostname(host, allowWildcards: false, allowCommonName: false))
                throw new SetupError("Certificate name mismatch. Enter the exact DNS or IP SAN on this certificate.");
            if (!cert.Verify() || cert.NotAfter.ToUniversalTime() <= DateTime.UtcNow.AddMinutes(20))
                throw new SetupError("Certificate is untrusted or expiring. Check its chain, dates and issuer. Never bypass trust warnings.");
            return cert;
        }
        catch { cert.Dispose(); throw; }
    }

    public void CheckFixture()
    {
        if (active != null || stop.IsVisible || address.SelectedIndex != 0) throw new InvalidOperationException();
        using var fixtureId = HostIdentity.CreateEphemeral(IPAddress.Loopback);
        ShowPair("https://127.0.0.1:8443", "AAAAAAAAAAAAAAAAAAAAAA", fixtureId);
        ShowPair("https://fixture.invalid:8443", "synthetic-only");
        Confirm("Fixture", "123456");
        Connected("Fixture");
        if (!stop.IsVisible) throw new InvalidOperationException();
        Setup("Synthetic fixture complete");
        if (stop.IsVisible || active != null) throw new InvalidOperationException();
    }
    sealed class SetupError(string message) : Exception(message);
}
