using System.Diagnostics;
using System.Text.Json;
using System.Net;
using System.Net.NetworkInformation;
using System.Text.RegularExpressions;
using System.Security.Cryptography;

namespace UniversalRemote;

public record Command(string Op, int X = 0, int Y = 0, string Value = "");
public interface IDesktop
{
    string Platform { get; }
    void Apply(Command command);
    bool Focus(bool capture) => false;
    void ForgetFocus() { }
}

public static class Wire
{
    public const int MaxBytes = 1024;
    public static readonly string[] Capabilities = ["pointer", "text", "media", "calculator"];

    public static readonly string[] LiveCapabilities = [.. Capabilities, "live1"];
    public static readonly string[] DesktopCapabilities = [.. LiveCapabilities, "desktop1"];
    public static bool Key(string key) => key is "arm" or "esc" or "backspace" or "enter" or "tab" or
        "left" or "right" or "up" or "down" or "shiftLeft" or "shiftRight" or "shiftUp" or "shiftDown" or
        "shiftTab" or "copy" or "paste" or "undo" or "next" or "previous";

    // Arrays give a single canonical arity. No ignored fields or duplicate keys.
    public static string ReadHello(ReadOnlyMemory<byte> data, string ticket)
    {
        using var doc = Parse(data);
        var a = doc.RootElement;
        if (a.GetArrayLength() != 4 || a[1].GetString() != "pair" ||
            !CryptographicOperations.FixedTimeEquals(
                System.Text.Encoding.UTF8.GetBytes(a[2].GetString() ?? ""),
                System.Text.Encoding.UTF8.GetBytes(ticket)))
            throw new InvalidDataException();
        string label = a[3].GetString() ?? "";
        if (!Regex.IsMatch(label, @"\A[A-Za-z0-9][A-Za-z0-9 _-]{0,23}\z"))
            throw new InvalidDataException();
        return label;
    }

    // Validate the complete array before dispatch. The motion path creates no
    // DOM, intermediate strings or argument arrays.
    public static Command ReadCommand(ReadOnlyMemory<byte> data, int expected)
    {
        if (data.Length > MaxBytes) throw new InvalidDataException();
        var r = new Utf8JsonReader(data.Span, new JsonReaderOptions { MaxDepth = 1 });
        Require(ref r, JsonTokenType.StartArray);
        if (Number(ref r) != 1 || Number(ref r) != expected) throw new InvalidDataException();
        Require(ref r, JsonTokenType.String);
        Command command;
        if (r.ValueTextEquals("move"u8)) command = new("move", Number(ref r, 100), Number(ref r, 100));
        else if (r.ValueTextEquals("abs"u8)) command = new("abs", Range(ref r, 0, Monitors.NormMax), Range(ref r, 0, Monitors.NormMax));
        else if (r.ValueTextEquals("scroll"u8)) command = new("scroll", Number(ref r, 5));
        else if (r.ValueTextEquals("click"u8)) command = new("click");
        else if (r.ValueTextEquals("rclick"u8)) command = new("rclick");
        else if (r.ValueTextEquals("status"u8)) command = new("status");
        else if (r.ValueTextEquals("bye"u8)) command = new("bye");
        else
        {
            var op = r.GetString();
            Require(ref r, JsonTokenType.String);
            string value = r.GetString()!;
            command = op switch
            {
                "text" when value.Length is > 0 and <= 80 &&
                    !value.Any(c => char.IsControl(c) || c is '\u2028' or '\u2029') => new("text", Value: value),
                "key" when Key(value) => new("key", Value: value),
                "drag" when value is "down" or "up" => new("drag", Value: value),
                "desktop" when value is "start" or "stop" => new("desktop", Value: value),
                "pause" when value is "background" or "resume" => new("pause", Value: value),
                "media" when value is "toggle" or "up" or "down" or "mute" => new("media", Value: value),
                "launch" when value == "calculator" => new("launch", Value: value),
                _ => throw new InvalidDataException()
            };
        }
        Require(ref r, JsonTokenType.EndArray);
        if (r.Read()) throw new InvalidDataException();
        return command;
    }

    static int Number(ref Utf8JsonReader reader, int limit = int.MaxValue)
    {
        Require(ref reader, JsonTokenType.Number);
        if (!reader.TryGetInt32(out var n) || n < -limit || n > limit) throw new InvalidDataException();
        return n;
    }

    static int Range(ref Utf8JsonReader reader, int min, int max)
    {
        Require(ref reader, JsonTokenType.Number);
        if (!reader.TryGetInt32(out var n) || n < min || n > max) throw new InvalidDataException();
        return n;
    }

    static void Require(ref Utf8JsonReader reader, JsonTokenType kind)
    {
        if (!reader.Read() || reader.TokenType != kind) throw new InvalidDataException();
    }

    static JsonDocument Parse(ReadOnlyMemory<byte> data)
    {
        if (data.Length > MaxBytes) throw new InvalidDataException();
        var doc = JsonDocument.Parse(data, new() { MaxDepth = 1 });
        var a = doc.RootElement;
        if (a.ValueKind == JsonValueKind.Array && a.GetArrayLength() > 0 &&
            a[0].ValueKind == JsonValueKind.Number && a[0].TryGetInt32(out var v) && v == 1) return doc;
        doc.Dispose();
        throw new InvalidDataException();
    }
}

public sealed class Bucket(int capacity, double perSecond, TimeProvider clock)
{
    private double credits = capacity;
    private long last = clock.GetTimestamp();
    public bool Take()
    {
        lock (this)
        {
            long now = clock.GetTimestamp();
            credits = Math.Min(capacity, credits + clock.GetElapsedTime(last, now).TotalSeconds * perSecond);
            last = now;
            if (credits < 1) return false;
            credits--;
            return true;
        }
    }
}

public record Binding(IPAddress Address, IPAddress Mask, string Name, int Port)
{
    public string Authority => $"{Name}:{Port}";
    public string Origin => $"https://{Authority}";

    public static bool Private(IPAddress ip) => ip.GetAddressBytes() switch
    {
        [10, _, _, _] or [192, 168, _, _] or [172, >= 16 and <= 31, _, _] => true,
        _ => false
    };

    // Do not propose tunnels or known VPN adapters as a local phone network.
    public static int Rank(NetworkInterfaceType type, string description, bool gateway)
    {
        if (type is not (NetworkInterfaceType.Wireless80211 or NetworkInterfaceType.Ethernet or
            NetworkInterfaceType.GigabitEthernet or NetworkInterfaceType.FastEthernetT)) return -1;
        if (Regex.IsMatch(description, @"vpn|wireguard|tailscale|zerotier|wintun|tap-windows|utun|hyper-v|vmware|virtualbox",
            RegexOptions.IgnoreCase | RegexOptions.CultureInvariant)) return -1;
        return (type == NetworkInterfaceType.Wireless80211 ? 4 : 0) + (gateway ? 2 : 0);
    }

    public static Binding Select(string ip, string name)
    {
        var address = IPAddress.Parse(ip);
        if (address.ToString() != ip || !(Private(address) || address.Equals(IPAddress.Loopback)))
            throw new ArgumentException("Use 127.0.0.1 or a private IPv4 address.");
        if (name != ip && (name.Length > 150 || Uri.CheckHostName(name) != UriHostNameType.Dns ||
            !Regex.IsMatch(name, @"\A[a-z0-9][a-z0-9.-]*[a-z0-9]\z")))
            throw new ArgumentException("Use a lowercase DNS name or the selected IP.");
        var local = NetworkInterface.GetAllNetworkInterfaces()
            .Where(n => n.OperationalStatus == OperationalStatus.Up &&
                (address.Equals(IPAddress.Loopback) || Rank(n.NetworkInterfaceType, n.Name + " " + n.Description, false) >= 0))
            .SelectMany(n => n.GetIPProperties().UnicastAddresses)
            .FirstOrDefault(a => a.Address.Equals(address));
        if (local is null || !ValidMask(local.IPv4Mask)) throw new ArgumentException("Choose an active interface.");
        return new(address, local.IPv4Mask, name, 8443);
    }

    public static bool ValidMask(IPAddress mask)
    {
        var bytes = mask.GetAddressBytes();
        if (bytes.Length != 4) return false;
        uint bits = System.Buffers.Binary.BinaryPrimitives.ReadUInt32BigEndian(bytes);
        return bits >= 0xff000000 && bits <= 0xfffffffc && (~bits & (~bits + 1)) == 0;
    }

    public bool Allows(IPAddress? peer)
    {
        if (peer == null) return false;
        if (IPAddress.IsLoopback(Address)) return peer.Equals(IPAddress.Loopback);
        if (!Private(peer)) return false;
        if (!ValidMask(Mask)) return false;
        var a = Address.GetAddressBytes();
        var b = peer.GetAddressBytes();
        var m = Mask.GetAddressBytes();
        return Enumerable.Range(0, 4).All(i => (a[i] & m[i]) == (b[i] & m[i]));
    }
}

public static class PairQr
{
    public const int MaxLength = 512;

    public static string EncodeV2(string origin, string spkiPinBase64Url, string certPinBase64Url, string ticket, long expiresUnixSeconds)
    {
        if (!origin.StartsWith("https://", StringComparison.Ordinal))
            throw new ArgumentException("Origin must use https.");
        if (!Regex.IsMatch(spkiPinBase64Url, @"\A[A-Za-z0-9_-]{43}\z") ||
            !Regex.IsMatch(certPinBase64Url, @"\A[A-Za-z0-9_-]{43}\z"))
            throw new ArgumentException("Pins must be 32-byte base64url SHA-256 digests.");
        if (!Regex.IsMatch(ticket, @"\A[A-Za-z0-9_-]{22}\z"))
            throw new ArgumentException("Ticket must be 22 base64url characters.");
        string qr = $"ur://pair?v=2&u={Uri.EscapeDataString(origin)}&s={spkiPinBase64Url}&c={certPinBase64Url}&t={ticket}&e={expiresUnixSeconds}";
        if (qr.Length > MaxLength) throw new ArgumentException("QR payload too long.");
        return qr;
    }
}
