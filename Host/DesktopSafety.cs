using System.Net.NetworkInformation;
using System.Runtime.InteropServices;
using Microsoft.Win32;

namespace UniversalRemote;

// Pure fail-closed policy: minimizing ends the session unless the owner explicitly
// opted in, the session is already approved, AND a visible tray indicator is active.
public static class MinimizePolicy
{
    public static bool ShouldCancelOnMinimize(bool optIn, bool hasApprovedSession, bool trayIndicatorVisible) =>
        !(optIn && hasApprovedSession && trayIndicatorVisible);
}

// Fail closed if the UI thread stops responding or the system clock jumps.
public sealed class OwnerPulse(TimeProvider clock)
{
    sealed record Sample(long Stamp, DateTimeOffset Utc);
    Sample last = new(clock.GetTimestamp(), clock.GetUtcNow());
    public bool Current()
    {
        var sample = Volatile.Read(ref last);
        return clock.GetElapsedTime(sample.Stamp).TotalSeconds is >= 0 and < 5 &&
            (clock.GetUtcNow() - sample.Utc).TotalSeconds is >= -1 and < 5;
    }
    public bool Refresh()
    {
        if (!Current()) return false;
        Volatile.Write(ref last, new(clock.GetTimestamp(), clock.GetUtcNow()));
        return true;
    }
}

sealed class DesktopSafety : IDisposable
{
    readonly CancellationTokenSource lifetime;
    readonly OwnerPulse pulse = new(TimeProvider.System);
    readonly int generation;
    readonly System.Net.IPAddress? boundAddress;
    string revokeReason = "";

    public string RevokeReason => Volatile.Read(ref revokeReason);

    public DesktopSafety(CancellationTokenSource lifetime, System.Net.IPAddress? boundAddress = null)
    {
        this.lifetime = lifetime;
        this.boundAddress = boundAddress;
        try
        {
            if (OperatingSystem.IsWindows())
            {
                SystemEvents.PowerModeChanged += Power;
                SystemEvents.SessionSwitch += Switch;
            }
            else generation = NativeDesktop.MacEpoch();
            NetworkChange.NetworkAddressChanged += Network;
        }
        catch { Dispose(); throw; }
    }

    public void MarkOwnerClosed() => SetReason("window-closed");

    void SetReason(string reason) => Interlocked.CompareExchange(ref revokeReason, reason, "");

    void Revoke(string reason)
    {
        SetReason(reason);
        try { lifetime.Cancel(); } catch (ObjectDisposedException) { }
    }

    void Network(object? sender, EventArgs e)
    {
        if (boundAddress != null && !System.Net.IPAddress.IsLoopback(boundAddress) && IsBoundAddressActive(boundAddress))
            return;
        Revoke("network-changed");
    }

    internal static bool IsBoundAddressActive(System.Net.IPAddress expected)
    {
        try
        {
            foreach (var nic in NetworkInterface.GetAllNetworkInterfaces()
                         .Where(n => n.OperationalStatus == OperationalStatus.Up &&
                                     Binding.Rank(n.NetworkInterfaceType, n.Name + " " + n.Description, false) >= 0))
            {
                foreach (var ua in nic.GetIPProperties().UnicastAddresses)
                {
                    if (ua.Address.Equals(expected) && Binding.ValidMask(ua.IPv4Mask)) return true;
                }
            }
            return false;
        }
        catch { return false; }
    }

    void Switch(object sender, SessionSwitchEventArgs e) => Revoke("session-locked");

    void Power(object sender, PowerModeChangedEventArgs e)
    {
        if (OperatingSystem.IsWindows() && e.Mode != PowerModes.StatusChange) Revoke("power-change");
    }

    public bool Refresh() => pulse.Refresh() && Safe();

    public bool Safe()
    {
        if (lifetime.IsCancellationRequested)
        {
            SetReason("window-closed");
            return false;
        }
        if (!pulse.Current())
        {
            SetReason("safety-unknown");
            return false;
        }
        if (OperatingSystem.IsWindows())
        {
            var desk = CheckDefaultDesktop();
            if (desk == DesktopState.Default) return true;
            SetReason(desk == DesktopState.NonDefault ? "secure-desktop" : "safety-unknown");
            return false;
        }
        if (generation > 0 && NativeDesktop.MacEpoch() == generation) return true;
        SetReason("safety-unknown");
        return false;
    }

    enum DesktopState { Default, NonDefault, Unknown }

    static DesktopState CheckDefaultDesktop()
    {
        var handle = OpenInputDesktop(0, false, 1);
        if (handle == 0) return DesktopState.Unknown;
        try
        {
            var name = new byte[64];
            if (!GetUserObjectInformationW(handle, 2, name, 64, out uint size) || size == 0 || size > 64)
                return DesktopState.Unknown;
            return size == 16 && MemoryMarshal.Cast<byte, char>(name.AsSpan(0, 16)).SequenceEqual("Default\0")
                ? DesktopState.Default
                : DesktopState.NonDefault;
        }
        finally { CloseDesktop(handle); }
    }

    [DllImport("user32.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    static extern nint OpenInputDesktop(uint flags, bool inherit, uint access);
    [DllImport("user32.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    static extern bool CloseDesktop(nint handle);
    [DllImport("user32.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    static extern bool GetUserObjectInformationW(nint handle, int index, [Out] byte[] output, uint capacity, out uint needed);

    public void Dispose()
    {
        NetworkChange.NetworkAddressChanged -= Network;
        if (OperatingSystem.IsWindows())
        {
            SystemEvents.PowerModeChanged -= Power;
            SystemEvents.SessionSwitch -= Switch;
        }
    }
}
