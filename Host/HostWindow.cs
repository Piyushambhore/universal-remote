using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Media.Imaging;
using Avalonia.Platform.Storage;
using Avalonia.Threading;
using QRCoder;
using System.Net.NetworkInformation;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;

namespace UniversalRemote;

public sealed class HostWindow : Window
{
    static IBrush Ink(string hex) => new SolidColorBrush(Color.Parse(hex));
    static TextBlock Label(string text, double size = 15) => new()
    {
        Text = text, TextWrapping = TextWrapping.Wrap, FontSize = size,
        Foreground = Ink("#C7D8EF"), LineHeight = size * 1.4
    };
    static Button ButtonFor(string caption, bool accent = false) => new()
    {
        Content = caption, HorizontalAlignment = HorizontalAlignment.Stretch,
        HorizontalContentAlignment = HorizontalAlignment.Center, MinHeight = 42,
        CornerRadius = new CornerRadius(10), FontWeight = FontWeight.SemiBold,
        Background = Ink(accent ? "#8EC8FF" : "#243958"),
        Foreground = Ink(accent ? "#08152A" : "#F4F7FF")
    };

    readonly TextBlock status = Label("Stopped", 19);
    readonly TextBlock hint = Label("");
    readonly StackPanel panel = new() { Spacing = 11 };
    readonly ComboBox address = new() { HorizontalAlignment = HorizontalAlignment.Stretch };
    readonly ComboBox modeSelect = new()
    {
        HorizontalAlignment = HorizontalAlignment.Stretch,
        ItemsSource = new[]
        {
            "Android app · direct Wi-Fi (no CA needed)",
            "Browser / iPhone PWA · trusted HTTPS"
        },
        SelectedIndex = 0
    };
    readonly StackPanel trustedFields = new() { Spacing = 10 };
    readonly StackPanel directFields = new() { Spacing = 8 };
    readonly TextBlock identityPreview = Label("Generated on first pairing and protected for your user account.", 13);
    readonly Button rotateIdentity = ButtonFor("Rotate host identity");
    readonly TextBox name = new() { Watermark = "Exact certificate DNS name or selected IP" };
    readonly TextBox path = new() { Watermark = "Select a local .pfx or .p12" };
    readonly TextBox password = new() { Watermark = "PFX password", PasswordChar = '●' };
    readonly TextBox digits = new() { Watermark = "Six digits on your phone", MaxLength = 6 };
    readonly Button start = ButtonFor("Start pairing", true);
    readonly Button stop = ButtonFor("Revoke and stop");
    readonly Button allow = ButtonFor("Trust for this session", true);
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
        Width = 505; Height = 760; MinWidth = 370; MinHeight = 470;
        Background = Ink("#091222");
        WindowStartupLocation = WindowStartupLocation.CenterScreen;
        var header = new StackPanel { Spacing = 4, Margin = new Thickness(0, 0, 0, 14) };
        header.Children.Add(Label("UNIVERSAL REMOTE      0.7.0   PREVIEW", 12));
        status.Foreground = Ink("#83E8DB");
        header.Children.Add(status);
        var root = new DockPanel { Margin = new Thickness(22) };
        DockPanel.SetDock(header, Dock.Top);
        root.Children.Add(header);
        var footer = new StackPanel { Spacing = 10, Margin = new Thickness(0, 12, 0, 0) };
        footer.Children.Add(hint);
        footer.Children.Add(stop);
        DockPanel.SetDock(footer, Dock.Bottom);
        root.Children.Add(footer);
        root.Children.Add(new ScrollViewer { Content = new Border {
            CornerRadius = new CornerRadius(18), Padding = new Thickness(18),
            Background = Ink("#14243D"), Child = panel } });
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
                using var rotated = HostIdentity.LoadOrCreate(System.Net.IPAddress.Parse(ip), rotate: true);
                identityPreview.Text = $"Rotated host fingerprint for {ip}:\n{rotated.FingerprintHex}";
                hint.Text = "Generated a new protected host identity. Scan a fresh QR on your phone.";
            }
            catch (Exception) { hint.Text = "Could not rotate host identity. Check permissions and selected address."; }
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
        directFields.Children.Add(Label("Creates a protected per-host TLS identity with no CA certificate install. The Android app pins strictly to this QR identity.", 13));
        directFields.Children.Add(identityPreview);
        directFields.Children.Add(rotateIdentity);
        trustedFields.Children.Add(Label("Enter the exact name on your RSA server certificate. Your phone must resolve it to the chosen address. Keep the key here.", 13));
        trustedFields.Children.Add(name);
        trustedFields.Children.Add(path);
        trustedFields.Children.Add(browse);
        trustedFields.Children.Add(password);
        Addresses();
        SyncModeFields();
        Setup("No listener. Use your own unlocked computer on trusted private Wi-Fi.");
    }

    void SyncModeFields()
    {
        directFields.IsVisible = IsDirectMode;
        trustedFields.IsVisible = !IsDirectMode;
        UpdateIdentityPreview();
    }

    void UpdateIdentityPreview()
    {
        if (!IsDirectMode || address.SelectedItem is not string ip) return;
        identityPreview.Text = $"Protected per-host identity for {ip}. Private key stays on this computer.";
    }

    void Addresses()
    {
        var items = new List<string> { "127.0.0.1" };
        try
        {
            items.AddRange(NetworkInterface.GetAllNetworkInterfaces()
                .Where(i => i.OperationalStatus == OperationalStatus.Up)
                .SelectMany(i => i.GetIPProperties().UnicastAddresses)
                .Where(a => Binding.Private(a.Address)).Select(a => a.Address.ToString()).Distinct());
        }
        catch (NetworkInformationException) { hint.Text = "Reconnect to Wi-Fi, then refresh addresses."; }
        address.ItemsSource = items;
        address.SelectedIndex = 0;
    }

    void Setup(string message)
    {
        timer.Stop();
        panel.Children.Clear();
        bitmap?.Dispose(); bitmap = null;
        status.Text = "Stopped  ·  Set up your desktop";
        stop.IsVisible = false;
        start.IsEnabled = true;
        hint.Text = message;
        panel.Children.Add(Label("1   Select the desktop Wi-Fi address", 17));
        panel.Children.Add(address);
        panel.Children.Add(Label("127.0.0.1 is for this computer only. Select its private LAN address for a phone.", 13));
        panel.Children.Add(refresh);
        panel.Children.Add(Label("2   Choose how your phone connects", 17));
        panel.Children.Add(modeSelect);
        panel.Children.Add(directFields);
        panel.Children.Add(trustedFields);
        panel.Children.Add(Label("3   Start a single 15-minute session", 17));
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
    void Phase(string title, int seconds)
    {
        panel.Children.Clear();
        bitmap?.Dispose(); bitmap = null;
        stop.IsVisible = true;
        deadline = DateTimeOffset.UtcNow.AddSeconds(seconds);
        mode = title;
        UpdateTime();
        timer.Start();
    }

    void ShowPair(string origin, string ticket, HostIdentity? identity = null)
    {
        Phase("Scan to pair", 120);
        if (identity != null)
        {
            long exp = DateTimeOffset.UtcNow.AddSeconds(120).ToUnixTimeSeconds();
            string payload = PairQr.EncodeV2(origin, identity.SpkiPinBase64Url, identity.CertPinBase64Url, ticket, exp);
            panel.Children.Add(Label("Scan with Universal Remote on Android (same Wi-Fi).", 17));
            using var qr = QRCodeGenerator.GenerateQrCode(payload, QRCodeGenerator.ECCLevel.M);
            using var code = new PngByteQRCode(qr);
            bitmap = new Bitmap(new MemoryStream(code.GetGraphic(8)));
            panel.Children.Add(new Image { Source = bitmap, Width = 254, Height = 254 });
            panel.Children.Add(Label("Manual verification details", 14));
            panel.Children.Add(Label(origin, 15));
            panel.Children.Add(new TextBox { Text = identity.FingerprintHex, IsReadOnly = true, FontSize = 11 });
            panel.Children.Add(new TextBox { Text = $"SPKI: {identity.SpkiPinBase64Url}", IsReadOnly = true, FontSize = 11 });
            panel.Children.Add(new TextBox { Text = $"Cert: {identity.CertPinBase64Url}", IsReadOnly = true, FontSize = 11 });
            panel.Children.Add(new TextBox { Text = ticket, IsReadOnly = true, FontSize = 16 });
            hint.Text = "No CA certificate needed. The Android app pins strictly to this QR identity. Match the fingerprint if entering manually.";
            return;
        }
        panel.Children.Add(Label("Scan with your phone on the same Wi-Fi.", 17));
        using var qrPwa = QRCodeGenerator.GenerateQrCode(origin + "/#" + ticket, QRCodeGenerator.ECCLevel.M);
        using var codePwa = new PngByteQRCode(qrPwa);
        bitmap = new Bitmap(new MemoryStream(codePwa.GetGraphic(8)));
        panel.Children.Add(new Image { Source = bitmap, Width = 254, Height = 254 });
        panel.Children.Add(Label("Or open this address and enter the key", 14));
        panel.Children.Add(Label(origin, 16));
        panel.Children.Add(Label(ticket, 19));
        hint.Text = "If the phone cannot connect, check its Wi-Fi, DNS, certificate trust and TCP 8443. Never bypass a warning.";
    }

    void Confirm(string label, string code)
    {
        Phase("Confirm your phone", 45);
        challenge = code;
        digits.Text = "";
        panel.Children.Add(Label("Request from “" + label + "”", 21));
        panel.Children.Add(Label("This name is self-reported. Check the actual phone. Enter the number on its display."));
        panel.Children.Add(digits);
        panel.Children.Add(Label("Trust grants pointer, clicks, typing in any focused app, media control and Calculator. Close private windows."));
        panel.Children.Add(allow);
        hint.Text = "If this is unexpected, press Revoke and stop.";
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
        Phase("Connected", 900);
        panel.Children.Add(Label("Trusted for this session", 17));
        panel.Children.Add(Label(label, 24));
        panel.Children.Add(Label("Pointer, text, media and Calculator are active. Keep this window open. Stop before you leave or lock the desktop."));
        hint.Text = "Minimizing or closing this window revokes access. Reconnect with a fresh QR and approval.";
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
        using var lifetime = new CancellationTokenSource();
        active = lifetime;
        var token = lifetime.Token;
        start.IsEnabled = false;
        string message = "Session closed. Start pairing again for a new QR and fresh approval.";
        try
        {
            bool direct = IsDirectMode;
            var binding = Binding.Select(ip, direct || string.IsNullOrWhiteSpace(name.Text) ? ip : name.Text.Trim());
            var secret = direct ? null : password.Text;
            var file = direct ? "" : (path.Text?.Trim().Trim('"') ?? "");
            if (!direct && (!File.Exists(file) || file.StartsWith(@"\\")))
                throw new SetupError("Choose a local PFX file. See the setup guide for certificate requirements.");
            password.Text = "";
            panel.Children.Clear();
            panel.Children.Add(Label("Checking your identity and desktop permissions…"));
            status.Text = "Checking setup";
            hint.Text = "No listener during validation.";
            stop.IsVisible = true;
            NativeDesktop.Check();
            if (!NativeDesktop.Permitted())
                throw new SetupError("Review Accessibility in System Settings → Privacy & Security. Grant access only to this trusted host, then restart.");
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
        catch (OperationCanceledException) { message = "Stopped or timed out. Start again to request fresh access."; }
        catch (CryptographicException) { message = "Cannot open this PFX. Verify the password and export the private key with the server chain."; }
        catch (ArgumentException) { message = "Choose an active private address and enter a lowercase DNS name or the selected IP."; }
        catch (IOException) { message = "Check PFX access. Close any other host using TCP 8443 and refresh the selected network address."; }
        catch (Exception) { message = "Host stopped. Check OS permissions, the native adapter and your network. Run the packaged self-test."; }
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
        using var fixtureId = HostIdentity.CreateEphemeral(System.Net.IPAddress.Loopback);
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
