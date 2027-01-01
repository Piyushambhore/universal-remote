using System.Diagnostics;
using System.Runtime.InteropServices;

namespace UniversalRemote;

public sealed class InputBlockedException(string message) : InvalidOperationException(message);

public sealed class NativeDesktop : IDesktop
{
    public string Platform => OperatingSystem.IsWindows() ? "Windows" : "macOS";

    internal static int MacEpoch() => MacEvent(-2, 0, 0, "");

    public static bool Permitted() => !OperatingSystem.IsMacOS() || MacEvent(-1, 0, 0, "") == 1;

    public static void Check()
    {
        if (OperatingSystem.IsWindows() && Environment.Is64BitProcess && Marshal.SizeOf<Input>() == 40) return;
        if (OperatingSystem.IsMacOS() && MacEvent(0, 0, 0, "") == 1) return;
        throw new PlatformNotSupportedException();
    }

    // Win64 INPUT. The MOUSEINPUT and KEYBDINPUT unions start after padding.
    [StructLayout(LayoutKind.Explicit, Size = 40)]
    internal struct Input
    {
        [FieldOffset(0)] public int Type;
        [FieldOffset(8)] public int X;
        [FieldOffset(12)] public int Y;
        [FieldOffset(16)] public int Data;
        [FieldOffset(20)] public int MouseFlags;
        [FieldOffset(8)] public ushort VirtualKey;
        [FieldOffset(10)] public ushort Scan;
        [FieldOffset(12)] public int KeyFlags;
    }

    [DllImport("user32.dll", SetLastError = true)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    static extern uint SendInput(uint count, Input[] events, int size);

    [DllImport("UniversalRemoteMac", EntryPoint = "remoteEvent")]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory)]
    static extern int MacEvent(int kind, int x, int y, [MarshalAs(UnmanagedType.LPUTF8Str)] string text);

    static Input[] Keys(ushort code, bool unicode)
    {
        var down = new Input { Type = 1, KeyFlags = unicode ? 4 : 1 };
        if (unicode) down.Scan = code;
        else down.VirtualKey = code;
        var up = down;
        up.KeyFlags |= 2;
        return [down, up];
    }

    [StructLayout(LayoutKind.Sequential)]
    struct FocusInfo
    {
        public int Size, Flags;
        public nint Active, Focus, Capture, Menu, Move, Caret;
        public int Left, Top, Right, Bottom;
    }
    [DllImport("user32.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    static extern bool GetGUIThreadInfo(uint thread, ref FocusInfo info);
    [DllImport("user32.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    static extern nint GetForegroundWindow();

    (nint Window, nint Control) target;
    MonitorInfo? selectedMonitor;
    public void SetMonitor(MonitorInfo? monitor) => selectedMonitor = monitor;
    public bool Focus(bool capture)
    {
        if (OperatingSystem.IsMacOS()) return MacEvent(capture ? -3 : -4, 0, 0, "") == 1;
        var info = new FocusInfo { Size = Marshal.SizeOf<FocusInfo>() };
        bool hasGui = GetGUIThreadInfo(0, ref info);
        if (hasGui && info.Menu != 0) return false;
        if (hasGui && info.Active != 0 && info.Focus != 0)
        {
            if (capture) target = (info.Active, info.Focus);
            return target == (info.Active, info.Focus);
        }
        // WinUI3 / Windows 11 Search / Chromium islands can report Focus == 0 while active.
        // Stay strictly pinned to the exact foreground window and require an editable non-password UIA control.
        nint fg = GetForegroundWindow();
        if (fg == 0 || !EditableFocus.IsFocusedEditable()) return false;
        if (capture) target = (fg, 0);
        return target == (fg, 0);
    }

    public void ForgetFocus()
    {
        target = default;
        if (OperatingSystem.IsMacOS()) MacEvent(-5, 0, 0, "");
    }

    // Chords are atomic. No standalone modifier-down command exists on the wire.
    static Input[] Chord(string key)
    {
        int vk = key switch
        {
            "backspace" => 8, "tab" or "shiftTab" => 9, "enter" => 13, "esc" => 27,
            "previous" => 33, "next" => 34, "left" or "shiftLeft" => 37,
            "up" or "shiftUp" => 38, "right" or "shiftRight" => 39, "down" or "shiftDown" => 40,
            "copy" => 67, "paste" => 86, "undo" => 90, _ => throw new InvalidDataException()
        };
        var pair = Keys((ushort)vk, false);
        if (vk is < 33 or > 40) { pair[0].KeyFlags = 0; pair[1].KeyFlags = 2; }
        int modifier = vk >= 65 ? 17 : key.StartsWith("shift", StringComparison.Ordinal) ? 16 : 0;
        if (modifier == 0) return pair;
        var down = new Input { Type = 1, VirtualKey = (ushort)modifier };
        var up = down;
        up.KeyFlags = 2;
        return [down, pair[0], pair[1], up];
    }

    public void Apply(Command cmd)
    {
        if (cmd is { Op: "launch", Value: "calculator" })
        {
            var start = OperatingSystem.IsWindows()
                ? new ProcessStartInfo(Path.Combine(Environment.SystemDirectory, "calc.exe"))
                : new ProcessStartInfo("/usr/bin/open") { ArgumentList = { "/System/Applications/Calculator.app" } };
            start.UseShellExecute = false;
            using var process = Process.Start(start);
            return;
        }
        if (OperatingSystem.IsMacOS())
        {
            int kind = cmd.Op switch
            {
                "move" => 1, "scroll" => 2, "click" => 3, "text" => 4, "media" => 5, "key" => 6, "drag" => 7, "rclick" => 8,
                _ => throw new InvalidOperationException()
            };
            if (MacEvent(kind, cmd.X, cmd.Y, cmd.Value) != 1) throw new InvalidOperationException();
            return;
        }
        if (!OperatingSystem.IsWindows()) throw new PlatformNotSupportedException();
        if (cmd.Op == "abs")
        {
            var mon = selectedMonitor ?? Monitors.List().FirstOrDefault() ?? throw new InvalidOperationException();
            var (vx, vy, vw, vh) = Monitors.VirtualScreenBounds();
            var (ax, ay) = Monitors.MapNormalizedToVirtualDesktop(mon, cmd.X, cmd.Y, vx, vy, vw, vh);
            SendPairs(new("abs", ax, ay), events => SendInput((uint)events.Length, events, 40));
            return;
        }
        SendPairs(cmd, events => SendInput((uint)events.Length, events, 40));
    }

    internal static void SendPairs(Command cmd, Func<Input[], uint> send)
    {
        Input[] events = cmd.Op switch
        {
            "move" => [new() { X = cmd.X, Y = cmd.Y, MouseFlags = 1 }],
            "abs" => [new() { X = cmd.X, Y = cmd.Y, MouseFlags = 0x0001 | 0x4000 | 0x8000 }],
            "scroll" => [new() { Data = cmd.X * 120, MouseFlags = 0x800 }],
            "click" => [new() { MouseFlags = 2 }, new() { MouseFlags = 4 }],
            "rclick" => [new() { MouseFlags = 0x0008 }, new() { MouseFlags = 0x0010 }],
            "drag" => [new() { MouseFlags = cmd.Value == "down" ? 2 : 4 }],
            "key" => Chord(cmd.Value),
            "text" => cmd.Value.SelectMany(c => Keys(c, true)).ToArray(),
            "media" => Keys(cmd.Value switch
            {
                "toggle" => 0xb3, "mute" => 0xad, "up" => 0xaf, "down" => 0xae,
                _ => throw new InvalidOperationException()
            }, false),
            _ => throw new InvalidOperationException()
        };
        uint count = send(events);
        if (count == events.Length) return;
        // A partial down/up batch must never repeat the down or send the remainder.
        if (cmd.Op == "key" && events.Length == 4 && count is > 0 and < 4)
        {
            if (count == 2) send([events[2]]);
            send([events[3]]);
        }
        else if (count < events.Length && (count & 1) != 0) send([events[count]]);
        throw new InputBlockedException("Target window blocked synthetic input.");
    }
}
