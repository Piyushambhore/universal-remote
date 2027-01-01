using Avalonia.Automation;
using Avalonia.Input;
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
    static TextBlock Label(string text, double size = 14, string hex = "#A8B1C2", FontWeight? weight = null) => new()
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
        Background = Ink(accent ? "#425675" : danger ? "#2B1618" : "#272B34"),
        Foreground = Ink(accent ? "#FFFFFF" : danger ? "#F87171" : "#F3F5F8"),
        BorderBrush = Ink(accent ? "#5B7399" : danger ? "#5E252A" : "#3A404D"),
        BorderThickness = new Thickness(1)
    };
    static TextBox ReadOnlyBox(string value, double size = 12) => new()
    {
        Text = value, IsReadOnly = true, FontSize = size,
        Background = Ink("#14171D"), Foreground = Ink("#D5DCE8"),
        BorderBrush = Ink("#313641"), CornerRadius = new CornerRadius(9),
        FontFamily = new FontFamily("Consolas,Menlo,monospace")
    };

    readonly Border statusPill = new()
    {
        CornerRadius = new CornerRadius(99), Padding = new Thickness(11, 4),
        Background = Ink("#1E222A"), BorderBrush = Ink("#343A46"), BorderThickness = new Thickness(1),
        VerticalAlignment = VerticalAlignment.Center
    };
    readonly TextBlock statusBadge = new()
    {
        Text = "Stopped", FontSize = 12, FontWeight = FontWeight.SemiBold, Foreground = Ink("#A8B1C2")
    };
    readonly TextBlock status = Label("Pair", 30, "#F3F5F8", FontWeight.SemiBold);
    readonly TextBlock hint = Label("", 13, "#949EAF");
    readonly StackPanel panel = new() { Spacing = 12 };
    readonly ComboBox address = new() { HorizontalAlignment = HorizontalAlignment.Stretch, MinHeight = 40 };
    readonly TextBlock addressNote = Label("", 12, "#949EAF");
    readonly ComboBox modeSelect = new()
    {
        HorizontalAlignment = HorizontalAlignment.Stretch, MinHeight = 40,
        ItemsSource = new[]
        {
            "Android app",
            "iPhone or Android browser"
        },
        SelectedIndex = 0
    };
    readonly StackPanel trustedFields = new() { Spacing = 10 };
    readonly StackPanel directFields = new() { Spacing = 9 };
    readonly TextBlock identityPreview = Label("Protected per-host identity is created automatically on first pairing.", 12.5, "#949EAF");
    readonly Button rotateIdentity = ButtonFor("Rotate host identity");
    readonly TextBox name = new() { Watermark = "Exact certificate DNS name or selected IP" };
    readonly TextBox path = new() { Watermark = "Select a local .pfx or .p12" };
    readonly TextBox password = new() { Watermark = "PFX password", PasswordChar = '●' };
    readonly TextBox digits = new()
    {
        Watermark = "000000", MaxLength = 6, FontSize = 24,
        HorizontalContentAlignment = HorizontalAlignment.Center,
        Background = Ink("#14171D"), Foreground = Ink("#93B4F5"),
        BorderBrush = Ink("#3B4252"), CornerRadius = new CornerRadius(12),
        FontFamily = new FontFamily("Consolas,Menlo,monospace")
    };
    readonly Button start = ButtonFor("Pair", accent: true);
    readonly Button stop = ButtonFor("Disconnect", danger: true);
    readonly ComboBox duration = new()
    {
        ItemsSource = new[] { "15 minutes", "30 minutes", "1 hour", "Until disconnect" },
        SelectedIndex = 0, HorizontalAlignment = HorizontalAlignment.Stretch, MinHeight = 40
    };
    readonly CheckBox allowDesktop = new()
    {
        Content = "Allow Remote Desktop (stream selected monitor to phone)",
        IsChecked = false, FontSize = 13.5, FontWeight = FontWeight.SemiBold,
        Foreground = Ink("#F3F5F8")
    };
    readonly CheckBox keepRunningMinimized = new()
    {
        Content = "Keep session active when minimized (shows system tray indicator)",
        IsChecked = false, FontSize = 12.5,
        Foreground = Ink("#D5DCE8")
    };
    readonly CheckBox keepPcAwake = new()
    {
        Content = "Keep PC awake during approved session (plugged in)",
        IsChecked = false, FontSize = 12.5,
        Foreground = Ink("#D5DCE8")
    };
    readonly TextBlock keepAwakeStatus = Label("Keep-awake: Off", 12, "#949EAF");
    readonly Button stopKeepAwake = ButtonFor("Stop keep-awake");
    readonly Expander powerGuide = new() { Header = "Closed-lid & screen-off guide (read-only)", HorizontalAlignment = HorizontalAlignment.Stretch };
    readonly TextBlock powerSummary = Label("Reading power settings…", 11.5, "#A8B1C2");
    readonly SystemAwakeGuard awakeGuard = new(new NativePowerRequestApi());
    bool acLostDuringSession;
    bool sessionPaused;
    TrayIcon? activeTray;
    bool activeTrayVisible;
    bool sessionApproved;
    readonly ComboBox monitorSelect = new()
    {
        HorizontalAlignment = HorizontalAlignment.Stretch, MinHeight = 40
    };
    readonly TextBlock streamStatus = Label("Not streaming.", 12.5, "#93B4F5", FontWeight.SemiBold);
    readonly Button stopViewing = ButtonFor("Stop screen streaming");
    List<MonitorInfo> availableMonitors = [];
    Session? current;
    bool openEnded;
    readonly Button allow = ButtonFor("Approve this phone", accent: true);
    readonly Button browse = ButtonFor("Choose certificate…");
    readonly Button refresh = ButtonFor("Refresh networks");
    readonly DispatcherTimer timer = new() { Interval = TimeSpan.FromSeconds(1) };
    CancellationTokenSource? active;
    TaskCompletionSource<bool>? consent;
    string? challenge;
    Bitmap? bitmap;
    bool closed;
    DateTimeOffset deadline;
    string mode = "";
    bool IsDirectMode => modeSelect.SelectedIndex == 0;

    readonly Expander options = new() { Header = "Network and identity", HorizontalAlignment = HorizontalAlignment.Stretch };
    readonly StackPanel diagnostics = new() { Spacing = 9 };
    readonly ScrollViewer scroll = new();
    readonly TextBlock network = Label("", 14, "#93B4F5", FontWeight.SemiBold);
    DesktopSafety? safety;
    readonly bool fixture;

    public HostWindow(bool fixture = false)
    {
        this.fixture = fixture;
        Title = "Universal Remote";
        using var icon = typeof(HostWindow).Assembly.GetManifestResourceStream("192.png")!;
        Icon = new WindowIcon(icon);
        Width = 520; Height = 700; MinWidth = 330; MinHeight = 430;
        Background = Ink("#101216");
        WindowStartupLocation = WindowStartupLocation.CenterScreen;

        statusPill.Child = statusBadge;
        var topRow = new DockPanel { LastChildFill = true };
        DockPanel.SetDock(statusPill, Dock.Right);
        topRow.Children.Add(statusPill);
        topRow.Children.Add(Label("UNIVERSAL REMOTE     /     0.9.5", 11.5, "#93B4F5", FontWeight.Bold));

        var header = new StackPanel { Spacing = 12, Margin = new Thickness(0, 0, 0, 14) };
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

        scroll.Content = new Border
            {
                CornerRadius = new CornerRadius(22),
                Padding = new Thickness(20),
                Background = Ink("#1E2128"),
                BorderBrush = Ink("#313641"),
                BorderThickness = new Thickness(1),
                Child = panel
            };
        root.Children.Add(scroll);
        Content = root;
        AutomationProperties.SetName(modeSelect, "Phone app");
        AutomationProperties.SetName(address, "Private network address");
        AutomationProperties.SetName(digits, "Six digits shown on your phone");
        AutomationProperties.SetName(name, "Certificate host name");
        AutomationProperties.SetName(password, "Certificate password");
        AutomationProperties.SetName(path, "Certificate file");
        KeyDown += (_, e) =>
        {
            if (e.Key == Key.Escape && active != null) { e.Handled = true; Cancel(); }
            if (e.Key == Key.Enter && digits.IsFocused && allow.IsEnabled) { e.Handled = true; Decide(); }
        };
        digits.TextChanged += (_, _) =>
            allow.IsEnabled = digits.Text is { Length: 6 } text && text.All(char.IsAsciiDigit);
        options.Content = diagnostics;
        diagnostics.Children.Add(address);
        diagnostics.Children.Add(addressNote);
        diagnostics.Children.Add(refresh);
        diagnostics.Children.Add(directFields);

        var guideBody = new StackPanel { Spacing = 6 };
        guideBody.Children.Add(powerSummary);
        guideBody.Children.Add(Label("One-time manual Windows setting (only if you want closed-lid awake use on AC):", 11.5, "#D5DCE8", FontWeight.SemiBold));
        guideBody.Children.Add(Label("1. Open Control Panel → Power Options → Choose what closing the lid does.\n2. Set 'When I close the lid' → Plugged in = Do nothing. Keep 'On battery' = Sleep.\n3. Keep laptop vents clear; never put a closed running laptop in a bag.\n4. To undo: set Plugged in back to Sleep.", 11.5, "#949EAF"));
        guideBody.Children.Add(Label("Universal Remote never changes global power, lid, battery, or lock settings. Display may turn off. Control stops on actual sleep, lock, AC removal, pause, revoke, or expiry. Wi-Fi wake is not supported.", 11.5, "#949EAF"));
        powerGuide.Content = guideBody;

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
        allowDesktop.IsCheckedChanged += (_, _) => monitorSelect.IsEnabled = allowDesktop.IsChecked == true && availableMonitors.Count > 0;
        stopViewing.Click += (_, _) => { current?.StopVideo(); streamStatus.Text = "Screen streaming stopped by owner."; };
        stopKeepAwake.Click += (_, _) =>
        {
            keepPcAwake.IsChecked = false;
            awakeGuard.Release("Stopped by owner");
            keepAwakeStatus.Text = "Keep-awake: Stopped by owner";
            stopKeepAwake.IsVisible = false;
        };
        stop.Click += (_, _) => Cancel();
        allow.Click += (_, _) => Decide();
        timer.Tick += (_, _) => UpdateTime();
        AppDomain.CurrentDomain.ProcessExit += OnProcessExit;
        if (OperatingSystem.IsWindows() && !fixture)
            Microsoft.Win32.SystemEvents.PowerModeChanged += OnPowerModeChanged;
        Closing += (_, _) =>
        {
            closed = true;
            Cancel();
            awakeGuard.Dispose();
            AppDomain.CurrentDomain.ProcessExit -= OnProcessExit;
            if (OperatingSystem.IsWindows() && !fixture)
                Microsoft.Win32.SystemEvents.PowerModeChanged -= OnPowerModeChanged;
            HideTrayIndicator();
        };
        PropertyChanged += (_, e) =>
        {
            if (e.Property == WindowStateProperty && WindowState == WindowState.Minimized)
            {
                if (active == null) return;
                if (keepRunningMinimized.IsChecked == true && sessionApproved && !activeTrayVisible)
                    EnsureTrayIndicator();
                if (MinimizePolicy.ShouldCancelOnMinimize(keepRunningMinimized.IsChecked == true, sessionApproved, activeTrayVisible))
                {
                    Cancel();
                }
            }
        };

        directFields.Children.Add(Label("The Android app checks this computer against the code.", 12.5, "#949EAF"));
        directFields.Children.Add(identityPreview);
        directFields.Children.Add(rotateIdentity);

        trustedFields.Children.Add(Label("Enter the exact DNS or IP SAN from your trusted RSA server PFX. Keep the private key on this desktop.", 12.5, "#949EAF"));
        trustedFields.Children.Add(name);
        trustedFields.Children.Add(path);
        trustedFields.Children.Add(browse);
        trustedFields.Children.Add(password);

        if (fixture)
        {
            address.ItemsSource = new[] { "Sample network" };
            address.SelectedIndex = 0;
            availableMonitors = [new MonitorInfo(0, "DISPLAY1", 0, 0, 1920, 1080, true)];
        }
        else
        {
            Addresses();
            availableMonitors = Monitors.List();
        }
        monitorSelect.ItemsSource = availableMonitors;
        monitorSelect.SelectedIndex = availableMonitors.Count > 0 ? 0 : -1;
        monitorSelect.IsEnabled = false;
        allowDesktop.IsEnabled = availableMonitors.Count > 0;
        SyncModeFields();
        Setup("No connection. Select Pair to start.");
    }

    void SetBadge(string text)
    {
        statusBadge.Text = text;
        statusBadge.Foreground = text == "Live" ? Ink("#34D399") : text is "Approval needed" or "Paused" ? Ink("#FBBF24") : Ink("#A8B1C2");
        statusPill.Background = Ink("#1E222A");
        statusPill.BorderBrush = text == "Live" ? Ink("#235342") : Ink("#343A46");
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
        network.Text = ip == "127.0.0.1" ? "No local network. Refresh after you join Wi-Fi." :
            $"Private network  {address.SelectedIndex + 1}  ·  Ready";
        addressNote.Text = ip == "127.0.0.1"
            ? "127.0.0.1 accepts local loopback only. Connect to Wi-Fi and click Refresh networks to pair a phone."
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
                int score = Binding.Rank(nic.NetworkInterfaceType, nic.Name + " " + nic.Description, hasGateway);
                if (score < 0) continue;
                foreach (var ua in props.UnicastAddresses)
                {
                    if (!Binding.Private(ua.Address) || !Binding.ValidMask(ua.IPv4Mask)) continue;
                    ranked.Add((score, ua.Address.ToString()));
                }
            }
        }
        catch (NetworkInformationException)
        {
            hint.Text = "Reconnect to Wi-Fi, then click Refresh networks.";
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
        scroll.Offset = default;
        bitmap?.Dispose(); bitmap = null;
        SetBadge("Stopped");
        status.Text = "Pair your phone";
        stop.IsVisible = false;
        start.IsEnabled = true;
        hint.Text = message;

        panel.Children.Add(Label("Join the same private Wi-Fi on both devices.", 17, "#F3F5F8", FontWeight.SemiBold));
        panel.Children.Add(network);
        panel.Children.Add(Label("Choose your phone app"));
        panel.Children.Add(modeSelect);
        panel.Children.Add(trustedFields);
        AutomationProperties.SetName(duration, "Access duration");
        panel.Children.Add(Label("Access after approval"));
        panel.Children.Add(duration);
        AutomationProperties.SetName(allowDesktop, "Allow Remote Desktop");
        AutomationProperties.SetName(monitorSelect, "Monitor to stream");
        if (fixture)
        {
            powerSummary.Text = "Sample AC power: Lid AC = Sleep · Idle sleep AC = 180s · Display AC = 180s";
        }
        else
        {
            RefreshPowerSummary();
        }
        if (OperatingSystem.IsWindows() || fixture)
        {
            panel.Children.Add(allowDesktop);
            panel.Children.Add(monitorSelect);
            panel.Children.Add(keepRunningMinimized);
            panel.Children.Add(keepPcAwake);
            panel.Children.Add(powerGuide);
        }
        panel.Children.Add(start);
        panel.Children.Add(Label("Included in 0.9.5: OFF-by-default AC-only keep-awake (SYSTEM_REQUIRED only, no display hold), read-only lid/idle power check & guide, clean capture-unavailable handling on closed lid, plus all 0.9.4 fixes.", 12, "#949EAF"));
        panel.Children.Add(options);
        options.IsExpanded = address.SelectedItem as string == "127.0.0.1";
        SyncModeFields();
    }

    void OnProcessExit(object? sender, EventArgs e) => awakeGuard.Release("Process exiting");

    void OnPowerModeChanged(object sender, Microsoft.Win32.PowerModeChangedEventArgs e)
    {
        if (!OperatingSystem.IsWindows()) return;
        if (e.Mode != Microsoft.Win32.PowerModes.StatusChange)
        {
            awakeGuard.Release("Released (power change)");
            return;
        }
        if (!NativePowerRequestApi.IsOnAcPower() && awakeGuard.IsActive)
        {
            acLostDuringSession = true;
            awakeGuard.Release("Released (AC power removed)");
            Dispatcher.UIThread.Post(() =>
            {
                keepAwakeStatus.Text = "Keep-awake released: PC switched to battery.";
                stopKeepAwake.IsVisible = false;
            });
        }
    }

    void RefreshPowerSummary()
    {
        Task.Run(() =>
        {
            var snap = PowerSettingsReader.ReadCurrent();
            string text = $"Current ({(snap.OnAcPower ? "AC plugged in" : "Battery / DC")}): " +
                          $"Lid AC={snap.LidAcAction}, DC={snap.LidDcAction} · " +
                          $"Idle sleep AC={PowerSettingsReader.FormatSeconds(snap.SleepAcSeconds)}, DC={PowerSettingsReader.FormatSeconds(snap.SleepDcSeconds)} · " +
                          $"Display AC={PowerSettingsReader.FormatSeconds(snap.DisplayAcSeconds)}";
            Dispatcher.UIThread.Post(() => { if (!closed) powerSummary.Text = text; });
        });
    }

    void SyncKeepAwake()
    {
        bool onAc = !fixture && NativePowerRequestApi.IsOnAcPower();
        bool safeNow = safety?.Safe() == true;
        bool within = openEnded || DateTimeOffset.UtcNow < deadline;
        bool optIn = keepPcAwake.IsChecked == true && !acLostDuringSession;
        bool held = awakeGuard.Update(optIn, sessionApproved, sessionPaused, onAc, safeNow, within);
        keepAwakeStatus.Text = $"Keep-awake: {awakeGuard.Status}";
        stopKeepAwake.IsVisible = held;
    }

    void Cancel()
    {
        awakeGuard.Release("Released");
        safety?.MarkOwnerClosed();
        active?.Cancel();
        consent?.TrySetResult(false);
    }

    void UpdateTime()
    {
        if (safety?.Refresh() == false) { awakeGuard.Release("Released"); Cancel(); return; }
        if (sessionApproved) SyncKeepAwake();
        if (openEnded) { status.Text = "Connected · Until disconnect"; return; }
        var left = deadline - DateTimeOffset.UtcNow;
        if (left <= TimeSpan.Zero) { awakeGuard.Release("Released (session expired)"); Cancel(); return; }
        status.Text = $"{mode}  ·  {(int)left.TotalMinutes}:{left.Seconds:D2} left";
    }

    void Phase(string title, string badgeText, int seconds)
    {
        panel.Children.Clear();
        scroll.Offset = default;
        bitmap?.Dispose(); bitmap = null;
        stop.IsVisible = true;
        deadline = DateTimeOffset.UtcNow.AddSeconds(seconds);
        openEnded = seconds == 0;
        mode = title;
        stop.Content = title == "Connected" ? "Disconnect" : "Cancel pairing";
        SetBadge(badgeText);
        UpdateTime();
        timer.Start();
    }

    void ShowPair(string origin, string ticket, HostIdentity? identity = null)
    {
        Phase("Scan to pair", "Pairing", 120);
        if (identity != null)
        {
            long exp = DateTimeOffset.UtcNow.AddSeconds(120).ToUnixTimeSeconds();
            string payload = PairQr.EncodeV2(origin, identity.SpkiPinBase64Url, identity.CertPinBase64Url, ticket, exp);
            panel.Children.Add(Label("In the Android app, tap + or Scan QR code.", 15.5, "#F3F5F8", FontWeight.SemiBold));
            using var qr = QRCodeGenerator.GenerateQrCode(payload, QRCodeGenerator.ECCLevel.M);
            using var code = new PngByteQRCode(qr);
            bitmap = new Bitmap(new MemoryStream(code.GetGraphic(8)));
            panel.Children.Add(new Border
            {
                Background = Brushes.White, CornerRadius = new CornerRadius(14),
                Padding = new Thickness(12), HorizontalAlignment = HorizontalAlignment.Center,
                Child = new Image { Source = bitmap, Width = 250, Height = 250 }
            });


            var manualPanel = new StackPanel { Spacing = 6 };
            manualPanel.Children.Add(ReadOnlyBox(origin));
            manualPanel.Children.Add(Label($"Fingerprint: {identity.FingerprintHex}", 11.5));
            manualPanel.Children.Add(ReadOnlyBox($"SPKI: {identity.SpkiPinBase64Url}", 11));
            manualPanel.Children.Add(ReadOnlyBox($"Cert: {identity.CertPinBase64Url}", 11));
            manualPanel.Children.Add(ReadOnlyBox(ticket, 14));
            panel.Children.Add(new Expander
            {
                Header = "Show manual pairing details",
                HorizontalAlignment = HorizontalAlignment.Stretch,
                Content = manualPanel
            });
            hint.Text = "Keep this code private. Use the Android app on the same Wi-Fi.";
            return;
        }

        panel.Children.Add(Label("Scan with your phone browser on the same Wi-Fi.", 15.5, "#181D29", FontWeight.SemiBold));
        using var qrPwa = QRCodeGenerator.GenerateQrCode(origin + "/#" + ticket, QRCodeGenerator.ECCLevel.M);
        using var codePwa = new PngByteQRCode(qrPwa);
        bitmap = new Bitmap(new MemoryStream(codePwa.GetGraphic(8)));
        panel.Children.Add(new Border
        {
            Background = Brushes.White, CornerRadius = new CornerRadius(14),
            Padding = new Thickness(12), HorizontalAlignment = HorizontalAlignment.Center,
            Child = new Image { Source = bitmap, Width = 250, Height = 250 }
        });
        panel.Children.Add(Label("Or open this address and enter the key", 13, "#485574"));
        panel.Children.Add(ReadOnlyBox(origin, 14));
        panel.Children.Add(ReadOnlyBox(ticket, 17));
        hint.Text = "If the phone cannot connect, check Wi-Fi, DNS, certificate trust and TCP 8443. Never bypass a warning.";
    }

    void Confirm(string label, string code)
    {
        Phase("Approve", "Approval needed", 45);
        allow.IsEnabled = false;
        challenge = code;
        digits.Text = "";
        panel.Children.Add(Label("Request from “" + label + "”", 20, "#F3F5F8", FontWeight.SemiBold));
        panel.Children.Add(Label("The phone supplies this name. Enter the six digits shown on your phone.", 13.5, "#A8B1C2"));
        panel.Children.Add(digits);
        panel.Children.Add(Label("Approving grants pointer, clicks, typing, shortcuts (including paste), media keys and Calculator. Close private windows first.", 12.5, "#949EAF"));
        if (current?.AllowDesktop == true && current.SelectedMonitor is { } mon)
            panel.Children.Add(Label($"Remote Desktop ON: will stream {mon.Label} live to this phone while unlocked.", 13, "#F87171", FontWeight.SemiBold));
        int limit = current?.Seconds ?? 900;
        panel.Children.Add(Label(limit == 0 ? "Access until disconnect. Stay at this computer." :
            $"Access for {limit / 60} minutes. Stay at this computer.", 14, "#93B4F5", FontWeight.SemiBold));
        panel.Children.Add(allow);
        hint.Text = "If you did not request access, press Escape.";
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

    void RestoreFromTray()
    {
        if (closed) return;
        Show();
        WindowState = WindowState.Normal;
        Activate();
    }

    void EnsureTrayIndicator()
    {
        if (activeTrayVisible || fixture || closed) return;
        try
        {
            var app = Application.Current;
            if (app == null) return;
            using var iconStream = typeof(HostWindow).Assembly.GetManifestResourceStream("192.png");
            if (iconStream == null) return;
            var menu = new NativeMenu();
            var restore = new NativeMenuItem("Restore window");
            restore.Click += (_, _) => Dispatcher.UIThread.Post(RestoreFromTray);
            menu.Add(restore);
            if (current?.AllowDesktop == true)
            {
                var stopVid = new NativeMenuItem("Stop screen streaming");
                stopVid.Click += (_, _) => Dispatcher.UIThread.Post(() =>
                {
                    current?.StopVideo();
                    streamStatus.Text = "Screen streaming stopped by owner.";
                });
                menu.Add(stopVid);
            }
            menu.Add(new NativeMenuItemSeparator());
            var disc = new NativeMenuItem("Disconnect & Stop");
            disc.Click += (_, _) => Dispatcher.UIThread.Post(Cancel);
            menu.Add(disc);

            var tray = new TrayIcon
            {
                Icon = new WindowIcon(iconStream),
                ToolTipText = "Universal Remote · Active session (click to restore)",
                Menu = menu,
                IsVisible = true
            };
            tray.Clicked += (_, _) => Dispatcher.UIThread.Post(RestoreFromTray);
            var list = new TrayIcons { tray };
            TrayIcon.SetIcons(app, list);
            activeTray = tray;
            activeTrayVisible = tray.IsVisible;
        }
        catch
        {
            activeTrayVisible = false;
            activeTray = null;
        }
    }

    void HideTrayIndicator()
    {
        try
        {
            if (activeTray != null)
            {
                activeTray.IsVisible = false;
                activeTray.Dispose();
                activeTray = null;
            }
            if (Application.Current is { } app) TrayIcon.SetIcons(app, new TrayIcons());
        }
        catch { }
        activeTrayVisible = false;
    }

    void Connected(string label)
    {
        sessionApproved = true;
        sessionPaused = false;
        acLostDuringSession = false;
        if (keepRunningMinimized.IsChecked == true) EnsureTrayIndicator();
        Phase("Connected", "Live", current?.Seconds ?? 900);
        panel.Children.Add(Label("Approved for this session", 13, "#34D399", FontWeight.SemiBold));
        panel.Children.Add(Label(label, 24, "#F3F5F8", FontWeight.Bold));
        panel.Children.Add(Label("Pointer, scroll, text, media and Calculator controls are active.", 13.5, "#A8B1C2"));
        SyncKeepAwake();
        if (keepPcAwake.IsChecked == true)
        {
            panel.Children.Add(keepAwakeStatus);
            panel.Children.Add(stopKeepAwake);
        }
        if (current?.AllowDesktop == true && current.SelectedMonitor is { } mon)
        {
            streamStatus.Text = $"Remote Desktop ready for {mon.Label}. Waiting for phone to start viewing.";
            panel.Children.Add(streamStatus);
            panel.Children.Add(stopViewing);
        }
        hint.Text = keepRunningMinimized.IsChecked == true && activeTrayVisible
            ? "Minimizing keeps this session active with a system tray icon (Stop / Restore). Close or lock ends access."
            : "Press Escape, close, or minimize this window to disconnect. Pair again to reconnect.";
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
        if (fixture || active != null || address.SelectedItem is not string ip) return;
        bool direct = IsDirectMode;
        using var lifetime = new CancellationTokenSource();
        active = lifetime;
        var token = lifetime.Token;
        start.IsEnabled = false;
        string message = direct
            ? "Session closed. Select Pair for a fresh QR code and approval."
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
            scroll.Offset = default;
            panel.Children.Add(Label(direct
                ? "Preparing protected host identity and checking permissions…"
                : "Validating PFX certificate and checking permissions…", 14, "#D5DCE8"));
            SetBadge("Starting");
            status.Text = "Starting host";
            hint.Text = "No listener during validation.";
            stop.IsVisible = true;
            NativeDesktop.Check();
            stop.Content = "Cancel pairing";
            safety = new DesktopSafety(lifetime, binding.Address);
            if (!NativeDesktop.Permitted())
                throw new SetupError("Review Accessibility in System Settings → Privacy & Security. Grant access only to Universal Remote, then restart.");
            if (!safety.Safe()) throw new SetupError("Unlock this computer. Return to the main desktop and select Pair.");
            HostIdentity? hostIdentity = direct
                ? await Task.Run(() => HostIdentity.LoadOrCreate(binding.Address), token)
                : null;
            using var identityOwner = hostIdentity;
            using var certificate = direct
                ? null
                : await Task.Run(() => LoadIdentity(file, secret, binding.Name), token);
            secret = null;
            token.ThrowIfCancellationRequested();
            if (!safety.Refresh()) throw new SetupError("Setup took too long. Check your network and select Pair.");
            var serverCert = hostIdentity?.Certificate ?? certificate!;
            bool desktopEnabled = direct && allowDesktop.IsChecked == true && monitorSelect.SelectedItem is MonitorInfo;
            MonitorInfo? selectedMon = desktopEnabled ? (MonitorInfo)monitorSelect.SelectedItem! : null;
            var nativeDesktop = new NativeDesktop();
            nativeDesktop.SetMonitor(selectedMon);
            var session = current = new Session(nativeDesktop, Approve, TimeProvider.System, token,
                label => Dispatcher.UIThread.Invoke(() => { token.ThrowIfCancellationRequested(); Connected(label); }),
                safety.Safe, duration.SelectedIndex switch { 1 => 1800, 2 => 3600, 3 => 0, _ => 900 },
                allowDesktop: desktopEnabled,
                monitor: selectedMon,
                onVideoStats: stats => Dispatcher.UIThread.Post(() =>
                {
                    if (closed || current == null) return;
                    streamStatus.Text = stats.Streaming
                        ? $"Streaming {selectedMon?.Label}: {stats.Width}×{stats.Height} · {stats.Fps:F1} fps · {stats.LastBytes / 1024} KB (q={stats.Quality})"
                        : stats.Reason == "capture-unavailable"
                            ? "Screen capture unavailable (lid may be closed or display powered off). Controller remains active."
                            : "Screen streaming stopped.";
                }),
                onPaused: isPaused => Dispatcher.UIThread.Post(() =>
                {
                    if (closed || current == null) return;
                    sessionPaused = isPaused;
                    SyncKeepAwake();
                    SetBadge(isPaused ? "Paused" : "Live");
                    hint.Text = isPaused
                        ? "Phone app paused in background · Capture, input, and keep-awake stopped · Waiting up to 60s."
                        : "Phone app resumed.";
                    if (isPaused) streamStatus.Text = "Paused while phone app is in background.";
                }),
                onNotice: notice => Dispatcher.UIThread.Post(() =>
                {
                    if (closed || current == null) return;
                    hint.Text = notice;
                }),
                unsafeReason: () => safety?.RevokeReason ?? "owner-revoked",
                onPeerProto: proto => Dispatcher.UIThread.Post(() =>
                {
                    if (closed || current == null) return;
                    if (proto != "v0.9.4")
                        hint.Text = "Older phone app detected. Update Android APK to 0.9.4 for auto-keyboard and pause/resume.";
                }));
            await using var app = Server.Build(binding, serverCert, session);
            using var stopping = app.Lifetime.ApplicationStopping.Register(lifetime.Cancel);
            try
            {
                await app.StartAsync(token);
                token.ThrowIfCancellationRequested();
                ShowPair(binding.Origin, session.Ticket, hostIdentity);
                await session.Ended.WaitAsync(token);
                message = DescribeEndReason(session.EndReason, direct);
                RecordSanitizedSessionEnd(session.EndReason, session.Seconds);
            }
            finally
            {
                lifetime.Cancel();
                await app.StopAsync(TimeSpan.FromSeconds(3));
            }
        }
        catch (SetupError error) { message = error.Message; }
        catch (OperationCanceledException) { message = "Access stopped. Check the network and unlock both devices. Select Pair to start again."; }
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
            awakeGuard.Release("Released");
            lifetime.Cancel();
            sessionApproved = false;
            sessionPaused = false;
            acLostDuringSession = false;
            stopKeepAwake.IsVisible = false;
            HideTrayIndicator();
            safety?.Dispose();
            safety = null;
            current = null;
            duration.SelectedIndex = 0;
            active = null;
            consent = null; challenge = null;
            password.Text = digits.Text = "";
            if (!closed) Setup(message);
        }
    }

    static void RecordSanitizedSessionEnd(string reason, int configuredSeconds)
    {
        try
        {
            string dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "UniversalRemote");
            Directory.CreateDirectory(dir);
            string logPath = Path.Combine(dir, "last-session.log");
            string safeReason = reason switch
            {
                "client-bye" or "client-aborted" or "send-timeout" or "session-expired" or
                "owner-revoked" or "window-closed" or "secure-desktop" or "session-locked" or
                "power-change" or "network-changed" or "safety-unknown" or "drag-timeout" or
                "idle-timeout" or "pause-expired" or "rate-limit" or "invalid-frame" or "input-error" or "socket-closed" => reason,
                _ => "closed"
            };
            string entry = $"{DateTimeOffset.UtcNow:O} version=0.9.5 reason={safeReason} duration={configuredSeconds}s";
            var lines = File.Exists(logPath) ? File.ReadAllLines(logPath).TakeLast(19).ToList() : [];
            lines.Add(entry);
            File.WriteAllLines(logPath, lines);
        }
        catch { /* Non-fatal sanitized telemetry file. */ }
    }

    static string DescribeEndReason(string reason, bool direct) => reason switch
    {
        "client-bye" => "Phone disconnected. Select Pair for a fresh QR code.",
        "client-aborted" => "Phone connection dropped (app killed or network reset). Select Pair for a fresh QR code.",
        "send-timeout" => "Phone stopped receiving data (network stall). Check Wi-Fi and pair again.",
        "session-expired" => "Session duration ended. Select Pair for a fresh QR code.",
        "window-closed" => "Access stopped by owner (window closed or Cancel pressed). Select Pair to start again.",
        "secure-desktop" => "Access stopped (UAC prompt or secure desktop active). Pair again after closing it.",
        "session-locked" => "Access stopped (Windows session locked or switched). Unlock and pair again.",
        "power-change" => "Access stopped (computer entered sleep or power change). Pair again.",
        "network-changed" => "Access stopped (selected Wi-Fi address changed or dropped). Refresh networks and pair again.",
        "safety-unknown" => "Access stopped (desktop safety state could not be verified). Select Pair to start again.",
        "owner-revoked" => "Access stopped (desktop lock, network change, or window closed). Select Pair to start again.",
        "drag-timeout" => "Drag paused without signal for 3 seconds; button released and session closed.",
        "idle-timeout" => "No signal from phone for 20 seconds. Check Wi-Fi and pair again.",
        "pause-expired" => "Phone stayed in background past the 60-second pause limit. Session ended safely.",
        "rate-limit" => "Input limit reached. Select Pair to start again.",
        "invalid-frame" => "Unexpected protocol frame rejected. Update both apps and pair again.",
        "input-error" => "Windows blocked desktop input (for example, an elevated window or lock screen). Pair again.",
        "socket-closed" => "Connection closed by phone or Wi-Fi network. Pair again.",
        _ => direct
            ? "Session closed. Select Pair for a fresh QR code and approval."
            : "Session closed. Enter the PFX password again for a new QR and fresh approval."
    };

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
        if (!fixture || active != null || stop.IsVisible || address.SelectedIndex != 0) throw new InvalidOperationException();
        using var fixtureId = HostIdentity.CreateEphemeral(IPAddress.Loopback);
        ShowPair("https://127.0.0.1:8443", "AAAAAAAAAAAAAAAAAAAAAA", fixtureId);
        ShowPair("https://fixture.invalid:8443", "synthetic-only");
        Confirm("Example phone", "123456");
        if (allow.IsEnabled) throw new InvalidOperationException();
        Phase("Connected", "Live", 0);
        if (!openEnded || !stop.IsVisible) throw new InvalidOperationException();
        Connected("Example phone");
        if (!stop.IsVisible) throw new InvalidOperationException();
        if (stop.Content as string != "Disconnect") throw new InvalidOperationException();
        allowDesktop.IsChecked = true;
        if (!monitorSelect.IsEnabled || availableMonitors.Count == 0) throw new InvalidOperationException();
        allowDesktop.IsChecked = false;
        keepRunningMinimized.IsChecked = true;
        if (keepRunningMinimized.IsChecked != true) throw new InvalidOperationException();
        keepRunningMinimized.IsChecked = false;
        if (keepPcAwake.IsChecked == true) throw new InvalidOperationException();
        sessionApproved = false;
        Setup("Synthetic fixture complete");
        modeSelect.SelectedIndex = 1;
        if (!trustedFields.IsVisible) throw new InvalidOperationException();
        modeSelect.SelectedIndex = 0;
        foreach (var size in new[] { new Size(330, 430), new Size(520, 680), new Size(830, 510) })
        {
            var visual = (Control)Content!;
            visual.Measure(size);
            visual.Arrange(new Rect(size));
            if (visual.Bounds.Width > size.Width || start.Bounds.Width <= 0) throw new InvalidOperationException();
        }
        if (stop.IsVisible || active != null) throw new InvalidOperationException();
    }
    sealed class SetupError(string message) : Exception(message);
}
