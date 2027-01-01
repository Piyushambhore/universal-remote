using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text.RegularExpressions;

namespace UniversalRemote;

// Pure fail-closed policy: hold SYSTEM_REQUIRED only when every single safety
// and owner-intent condition is true. Never holds DISPLAY_REQUIRED.
public static class KeepAwakePolicy
{
    public static bool ShouldHold(
        bool optIn,
        bool approved,
        bool paused,
        bool onAcPower,
        bool safe,
        bool withinTimeout) =>
        optIn && approved && !paused && onAcPower && safe && withinTimeout;
}

public interface IPowerRequestApi
{
    nint Create(string reason);
    bool SetSystemRequired(nint handle);
    bool ClearSystemRequired(nint handle);
    void Close(nint handle);
}

// Documented Windows PowerCreateRequest / PowerSetRequest(PowerRequestSystemRequired).
// Never sets PowerRequestDisplayRequired or AwayModeRequired.
internal sealed class NativePowerRequestApi : IPowerRequestApi
{
    const uint PowerRequestContextVersion = 0;
    const uint PowerRequestContextSimpleString = 1;
    const int PowerRequestSystemRequired = 1;

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    struct ReasonContext
    {
        public uint Version;
        public uint Flags;
        [MarshalAs(UnmanagedType.LPWStr)]
        public string SimpleReasonString;
    }

    [StructLayout(LayoutKind.Sequential)]
    struct SystemPowerStatus
    {
        public byte ACLineStatus;
        public byte BatteryFlag;
        public byte BatteryLifePercent;
        public byte SystemStatusFlag;
        public uint BatteryLifeTime;
        public uint BatteryFullLifeTime;
    }

    [DllImport("kernel32.dll", SetLastError = true)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    static extern nint PowerCreateRequest(ref ReasonContext context);

    [DllImport("kernel32.dll", SetLastError = true)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    static extern bool PowerSetRequest(nint powerRequest, int requestType);

    [DllImport("kernel32.dll", SetLastError = true)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    static extern bool PowerClearRequest(nint powerRequest, int requestType);

    [DllImport("kernel32.dll", SetLastError = true)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    static extern bool CloseHandle(nint handle);

    [DllImport("kernel32.dll", SetLastError = true)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    static extern bool GetSystemPowerStatus(out SystemPowerStatus status);

    static readonly nint InvalidHandle = new(-1);

    public static bool IsOnAcPower()
    {
        if (!OperatingSystem.IsWindows()) return false;
        try
        {
            return GetSystemPowerStatus(out var s) && s.ACLineStatus == 1;
        }
        catch
        {
            return false;
        }
    }

    public nint Create(string reason)
    {
        if (!OperatingSystem.IsWindows()) return 0;
        var ctx = new ReasonContext
        {
            Version = PowerRequestContextVersion,
            Flags = PowerRequestContextSimpleString,
            SimpleReasonString = reason
        };
        var h = PowerCreateRequest(ref ctx);
        return h == InvalidHandle ? 0 : h;
    }

    public bool SetSystemRequired(nint handle) =>
        OperatingSystem.IsWindows() && handle != 0 && PowerSetRequest(handle, PowerRequestSystemRequired);

    public bool ClearSystemRequired(nint handle) =>
        OperatingSystem.IsWindows() && handle != 0 && PowerClearRequest(handle, PowerRequestSystemRequired);

    public void Close(nint handle)
    {
        if (OperatingSystem.IsWindows() && handle != 0) CloseHandle(handle);
    }
}

public sealed class SystemAwakeGuard(
    IPowerRequestApi api,
    string reason = "Universal Remote approved active session (AC only)") : IDisposable
{
    readonly object gate = new();
    nint handle;
    bool active;
    bool disposed;
    public string Status { get; private set; } = "Off";
    public bool IsActive { get { lock (gate) return active; } }

    public bool Update(bool optIn, bool approved, bool paused, bool onAcPower, bool safe, bool withinTimeout)
    {
        lock (gate)
        {
            if (disposed) return false;
            bool should = KeepAwakePolicy.ShouldHold(optIn, approved, paused, onAcPower, safe, withinTimeout);
            if (!should)
            {
                string releaseReason = !optIn ? "Off"
                    : !approved ? "Waiting for approval"
                    : paused ? "Released (phone paused in background)"
                    : !onAcPower ? "Released (PC not plugged into AC power)"
                    : !safe ? "Released (session locked or unsafe)"
                    : "Released (session expired)";
                ReleaseInternal(releaseReason);
                return false;
            }
            if (active) return true;
            try
            {
                if (handle == 0) handle = api.Create(reason);
                if (handle == 0)
                {
                    Status = "Keep-awake unavailable on this system";
                    return false;
                }
                if (!api.SetSystemRequired(handle))
                {
                    api.Close(handle);
                    handle = 0;
                    Status = "Windows denied SYSTEM_REQUIRED power request";
                    return false;
                }
                active = true;
                Status = "Keeping PC awake (AC only · system required, display may turn off)";
                return true;
            }
            catch
            {
                ReleaseInternal("Keep-awake unavailable on this system");
                return false;
            }
        }
    }

    public void Release(string status = "Released")
    {
        lock (gate) ReleaseInternal(status);
    }

    void ReleaseInternal(string status)
    {
        if (active && handle != 0)
        {
            try { api.ClearSystemRequired(handle); } catch { }
            active = false;
        }
        if (handle != 0)
        {
            try { api.Close(handle); } catch { }
            handle = 0;
        }
        Status = status;
    }

    public void Dispose()
    {
        lock (gate)
        {
            if (disposed) return;
            disposed = true;
            ReleaseInternal("Released");
        }
    }
}

public sealed record PowerSettingsSnapshot(
    string LidAcAction,
    string LidDcAction,
    int? SleepAcSeconds,
    int? SleepDcSeconds,
    int? DisplayAcSeconds,
    int? DisplayDcSeconds,
    bool OnAcPower);

public static class PowerSettingsReader
{
    public static string FormatLidAction(int? code) => code switch
    {
        0 => "Do nothing",
        1 => "Sleep",
        2 => "Hibernate",
        3 => "Shut down",
        _ => "Unknown"
    };

    public static string FormatSeconds(int? seconds) => seconds switch
    {
        null => "Unknown",
        0 => "Never",
        _ => $"{seconds}s"
    };

    public static int? ParseIndex(string output, bool ac)
    {
        string pattern = ac
            ? @"Current AC Power Setting Index:\s*0x([0-9a-fA-F]+)"
            : @"Current DC Power Setting Index:\s*0x([0-9a-fA-F]+)";
        var m = Regex.Match(output, pattern, RegexOptions.CultureInvariant);
        if (!m.Success) return null;
        return int.TryParse(m.Groups[1].Value, System.Globalization.NumberStyles.HexNumber,
            System.Globalization.CultureInfo.InvariantCulture, out int val) ? val : null;
    }

    // Strictly read-only query. Never modifies any Windows power setting.
    public static PowerSettingsSnapshot ReadCurrent()
    {
        bool ac = NativePowerRequestApi.IsOnAcPower();
        if (!OperatingSystem.IsWindows())
            return new("Unsupported", "Unsupported", null, null, null, null, false);

        string lid = Query("/qh SCHEME_CURRENT SUB_BUTTONS LIDACTION");
        string sleep = Query("/q SCHEME_CURRENT SUB_SLEEP STANDBYIDLE");
        string disp = Query("/q SCHEME_CURRENT SUB_VIDEO VIDEOIDLE");

        return new(
            FormatLidAction(ParseIndex(lid, ac: true)),
            FormatLidAction(ParseIndex(lid, ac: false)),
            ParseIndex(sleep, ac: true),
            ParseIndex(sleep, ac: false),
            ParseIndex(disp, ac: true),
            ParseIndex(disp, ac: false),
            ac);
    }

    static string Query(string args)
    {
        try
        {
            var psi = new ProcessStartInfo("powercfg.exe", args)
            {
                UseShellExecute = false,
                RedirectStandardOutput = true,
                CreateNoWindow = true
            };
            using var p = Process.Start(psi);
            if (p == null) return "";
            string text = p.StandardOutput.ReadToEnd();
            return p.WaitForExit(2000) ? text : "";
        }
        catch { return ""; }
    }
}
