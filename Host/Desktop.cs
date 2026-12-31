using System.Diagnostics;
using System.Runtime.InteropServices;

namespace UniversalRemote;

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
                "move" => 1, "scroll" => 2, "click" => 3, "text" => 4, "media" => 5,
                _ => throw new InvalidOperationException()
            };
            if (MacEvent(kind, cmd.X, cmd.Y, cmd.Value) != 1) throw new InvalidOperationException();
            return;
        }
        if (!OperatingSystem.IsWindows()) throw new PlatformNotSupportedException();
        SendPairs(cmd, events => SendInput((uint)events.Length, events, 40));
    }

    internal static void SendPairs(Command cmd, Func<Input[], uint> send)
    {
        Input[] events = cmd.Op switch
        {
            "move" => [new() { X = cmd.X, Y = cmd.Y, MouseFlags = 1 }],
            "scroll" => [new() { Data = cmd.X * 120, MouseFlags = 0x800 }],
            "click" => [new() { MouseFlags = 2 }, new() { MouseFlags = 4 }],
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
        if (count < events.Length && (count & 1) != 0) send([events[count]]);
        throw new InvalidOperationException();
    }
}
