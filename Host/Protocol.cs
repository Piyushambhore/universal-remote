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
}

public static class Wire
{
    public const int MaxBytes = 1024;
    public static readonly string[] Capabilities = ["pointer", "text", "media", "calculator"];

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

    public static Command ReadCommand(ReadOnlyMemory<byte> data, int expected)
    {
        using var doc = Parse(data);
        var a = doc.RootElement;
        int length = a.GetArrayLength();
        if (length < 3 || a[1].GetInt32() != expected) throw new InvalidDataException();
        return (a[2].GetString(), length) switch
        {
            ("move", 5) => new("move", Limit(a[3], 100), Limit(a[4], 100)),
            ("scroll", 4) => new("scroll", Limit(a[3], 5)),
            ("click", 3) => new("click"),
            ("text", 4) when a[3].GetString() is { Length: > 0 and <= 80 } s &&
                !s.Any(c => char.IsControl(c) || c is '\u2028' or '\u2029') => new("text", Value: s),
            ("media", 4) when a[3].GetString() is "toggle" or "up" or "down" or "mute"
                => new("media", Value: a[3].GetString()!),
            ("launch", 4) when a[3].GetString() == "calculator" => new("launch", Value: "calculator"),
            ("status", 3) => new("status"),
            ("bye", 3) => new("bye"),
            _ => throw new InvalidDataException()
        };
    }

    static int Limit(JsonElement e, int max) =>
        e.TryGetInt32(out int n) && n >= -max && n <= max ? n : throw new InvalidDataException();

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

    public static Binding Select(string ip, string name)
    {
        var address = IPAddress.Parse(ip);
        if (address.ToString() != ip || !(Private(address) || address.Equals(IPAddress.Loopback)))
            throw new ArgumentException("Use 127.0.0.1 or a private IPv4 address.");
        if (name != ip && (name.Length > 150 || Uri.CheckHostName(name) != UriHostNameType.Dns ||
            !Regex.IsMatch(name, @"\A[a-z0-9][a-z0-9.-]*[a-z0-9]\z")))
            throw new ArgumentException("Use a lowercase DNS name or the selected IP.");
        var local = NetworkInterface.GetAllNetworkInterfaces()
            .Where(n => n.OperationalStatus == OperationalStatus.Up)
            .SelectMany(n => n.GetIPProperties().UnicastAddresses)
            .FirstOrDefault(a => a.Address.Equals(address));
        if (local is null) throw new ArgumentException("Choose an active interface.");
        return new(address, local.IPv4Mask, name, 8443);
    }

    public bool Allows(IPAddress? peer)
    {
        if (peer == null) return false;
        if (IPAddress.IsLoopback(Address)) return peer.Equals(IPAddress.Loopback);
        if (!Private(peer)) return false;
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
