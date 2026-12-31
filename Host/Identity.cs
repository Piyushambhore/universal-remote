using System.Net;
using System.Runtime.InteropServices;
using System.Security.AccessControl;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Security.Principal;
using Microsoft.AspNetCore.WebUtilities;

namespace UniversalRemote;

/// <summary>
/// Manages a protected per-host TLS identity for direct Android Wi-Fi pairing.
/// The private key stays on this computer and is never installed into OS trust stores.
/// </summary>
public sealed class HostIdentity : IDisposable
{
    public X509Certificate2 Certificate { get; }
    public string CertPinBase64Url { get; }
    public string SpkiPinBase64Url { get; }
    public string FingerprintHex { get; }
    public IPAddress Address { get; }

    HostIdentity(X509Certificate2 cert, IPAddress address)
    {
        Certificate = cert;
        Address = address;
        byte[] certHash = SHA256.HashData(cert.RawData);
        byte[] spkiHash = SHA256.HashData(cert.PublicKey.ExportSubjectPublicKeyInfo());
        CertPinBase64Url = WebEncoders.Base64UrlEncode(certHash);
        SpkiPinBase64Url = WebEncoders.Base64UrlEncode(spkiHash);
        FingerprintHex = string.Join(" ", Enumerable.Range(0, certHash.Length / 2)
            .Select(i => Convert.ToHexString(certHash, i * 2, 2)));
    }

    public static HostIdentity CreateEphemeral(IPAddress address, TimeSpan? validFor = null)
    {
        var cert = GenerateCertificate(address, validFor ?? TimeSpan.FromDays(30));
        return new HostIdentity(cert, address);
    }

    public static HostIdentity LoadOrCreate(IPAddress address, bool rotate = false) =>
        LoadOrCreateIn(IdentityDirectory(), address, rotate);

    public static HostIdentity LoadOrCreateIn(string dir, IPAddress address, bool rotate = false)
    {
        if (!Binding.Private(address) && !address.Equals(IPAddress.Loopback))
            throw new ArgumentException("Identity requires a private IPv4 or loopback address.");

        string safeIp = address.ToString().Replace('.', '-');
        string file = Path.Combine(dir, $"host-{safeIp}.bin");

        EnsureOwnerDirectory(dir);

        if (!rotate && File.Exists(file))
        {
            var existing = TryLoadProtected(file, address);
            if (existing != null) return new HostIdentity(existing, address);
        }

        var fresh = GenerateCertificate(address, TimeSpan.FromDays(30));
        try
        {
            SaveProtected(file, fresh);
            return new HostIdentity(fresh, address);
        }
        catch
        {
            fresh.Dispose();
            throw;
        }
    }

    public static string IdentityDirectory()
    {
        string root = OperatingSystem.IsWindows()
            ? Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData)
            : Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), ".config");
        return Path.Combine(root, "UniversalRemote", "identity");
    }

    static X509Certificate2 GenerateCertificate(IPAddress address, TimeSpan validFor)
    {
        using var rsa = RSA.Create(2048);
        var req = new CertificateRequest(
            $"CN=Universal Remote Host ({address})",
            rsa,
            HashAlgorithmName.SHA256,
            RSASignaturePadding.Pkcs1);
        req.CertificateExtensions.Add(new X509BasicConstraintsExtension(false, false, 0, true));
        req.CertificateExtensions.Add(new X509KeyUsageExtension(
            X509KeyUsageFlags.DigitalSignature | X509KeyUsageFlags.KeyEncipherment, true));
        req.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(
            [new Oid("1.3.6.1.5.5.7.3.1")], true));
        var san = new SubjectAlternativeNameBuilder();
        san.AddIpAddress(address);
        req.CertificateExtensions.Add(san.Build());
        req.CertificateExtensions.Add(new X509SubjectKeyIdentifierExtension(req.PublicKey, false));

        var now = DateTimeOffset.UtcNow;
        using var selfSigned = req.CreateSelfSigned(now.AddMinutes(-5), now.Add(validFor));
        // Re-import through PKCS#12 so Kestrel on Windows has an exportable private key handle.
        return X509CertificateLoader.LoadPkcs12(selfSigned.Export(X509ContentType.Pfx), null, X509KeyStorageFlags.Exportable);
    }

    static bool MatchesIdentityRequirements(X509Certificate2 cert, IPAddress address)
    {
        if (!cert.HasPrivateKey) return false;
        using var rsa = cert.GetRSAPublicKey();
        if (rsa is not { KeySize: >= 2048 }) return false;
        if (cert.NotBefore.ToUniversalTime() > DateTime.UtcNow) return false;
        if (cert.NotAfter.ToUniversalTime() <= DateTime.UtcNow.AddDays(2)) return false;
        return cert.MatchesHostname(address.ToString(), allowWildcards: false, allowCommonName: false);
    }

    static X509Certificate2? TryLoadProtected(string file, IPAddress address)
    {
        try
        {
            if (!OperatingSystem.IsWindows())
            {
                var mode = File.GetUnixFileMode(file);
                if ((mode & (UnixFileMode.GroupRead | UnixFileMode.GroupWrite | UnixFileMode.GroupExecute |
                             UnixFileMode.OtherRead | UnixFileMode.OtherWrite | UnixFileMode.OtherExecute)) != 0)
                    return null;
            }
            byte[] raw = File.ReadAllBytes(file);
            byte[] pfx = OperatingSystem.IsWindows() ? DpapiUnprotect(raw) : raw;
            var cert = X509CertificateLoader.LoadPkcs12(pfx, null);
            if (!MatchesIdentityRequirements(cert, address))
            {
                cert.Dispose();
                return null;
            }
            return cert;
        }
        catch
        {
            return null;
        }
    }

    static void SaveProtected(string file, X509Certificate2 cert)
    {
        byte[] pfx = cert.Export(X509ContentType.Pfx);
        byte[] stored = OperatingSystem.IsWindows() ? DpapiProtect(pfx) : pfx;
        string temp = file + ".tmp";
        File.WriteAllBytes(temp, stored);
        RestrictFileToOwner(temp);
        File.Move(temp, file, overwrite: true);
        RestrictFileToOwner(file);
    }

    static void EnsureOwnerDirectory(string dir)
    {
        Directory.CreateDirectory(dir);
        if (OperatingSystem.IsWindows())
        {
            var sid = WindowsIdentity.GetCurrent().User;
            if (sid == null) return;
            var info = new DirectoryInfo(dir);
            var security = new DirectorySecurity();
            security.SetAccessRuleProtection(isProtected: true, preserveInheritance: false);
            security.AddAccessRule(new FileSystemAccessRule(
                sid,
                FileSystemRights.FullControl,
                InheritanceFlags.ContainerInherit | InheritanceFlags.ObjectInherit,
                PropagationFlags.None,
                AccessControlType.Allow));
            info.SetAccessControl(security);
        }
        else
        {
            File.SetUnixFileMode(dir, UnixFileMode.UserRead | UnixFileMode.UserWrite | UnixFileMode.UserExecute);
        }
    }

    static void RestrictFileToOwner(string file)
    {
        if (OperatingSystem.IsWindows())
        {
            var sid = WindowsIdentity.GetCurrent().User;
            if (sid == null) return;
            var info = new FileInfo(file);
            var security = new FileSecurity();
            security.SetAccessRuleProtection(isProtected: true, preserveInheritance: false);
            security.AddAccessRule(new FileSystemAccessRule(
                sid,
                FileSystemRights.FullControl,
                AccessControlType.Allow));
            info.SetAccessControl(security);
        }
        else
        {
            File.SetUnixFileMode(file, UnixFileMode.UserRead | UnixFileMode.UserWrite);
        }
    }

    [StructLayout(LayoutKind.Sequential)]
    struct DataBlob
    {
        public int cbData;
        public IntPtr pbData;
    }

    const int CryptProtectUiForbidden = 0x1;

    [DllImport("crypt32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    static extern bool CryptProtectData(
        ref DataBlob pDataIn, string? szDataDescr, IntPtr pOptionalEntropy,
        IntPtr pvReserved, IntPtr pPromptStruct, int dwFlags, out DataBlob pDataOut);

    [DllImport("crypt32.dll", SetLastError = true)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    static extern bool CryptUnprotectData(
        ref DataBlob pDataIn, IntPtr ppszDataDescr, IntPtr pOptionalEntropy,
        IntPtr pvReserved, IntPtr pPromptStruct, int dwFlags, out DataBlob pDataOut);

    [DllImport("kernel32.dll", SetLastError = true)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    static extern IntPtr LocalFree(IntPtr hMem);

    static byte[] DpapiProtect(byte[] data)
    {
        var handle = GCHandle.Alloc(data, GCHandleType.Pinned);
        try
        {
            var input = new DataBlob { cbData = data.Length, pbData = handle.AddrOfPinnedObject() };
            if (!CryptProtectData(ref input, "Universal Remote Host Identity", IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, CryptProtectUiForbidden, out var output))
                throw new CryptographicException("Failed to protect host identity.");
            try
            {
                var result = new byte[output.cbData];
                Marshal.Copy(output.pbData, result, 0, output.cbData);
                return result;
            }
            finally { LocalFree(output.pbData); }
        }
        finally { handle.Free(); }
    }

    static byte[] DpapiUnprotect(byte[] data)
    {
        var handle = GCHandle.Alloc(data, GCHandleType.Pinned);
        try
        {
            var input = new DataBlob { cbData = data.Length, pbData = handle.AddrOfPinnedObject() };
            if (!CryptUnprotectData(ref input, IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, CryptProtectUiForbidden, out var output))
                throw new CryptographicException("Failed to unprotect host identity.");
            try
            {
                var result = new byte[output.cbData];
                Marshal.Copy(output.pbData, result, 0, output.cbData);
                return result;
            }
            finally { LocalFree(output.pbData); }
        }
        finally { handle.Free(); }
    }

    public void Dispose() => Certificate.Dispose();
}
