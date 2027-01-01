using System.Buffers.Binary;
using System.Net.WebSockets;
using System.Runtime.InteropServices;
using System.Runtime.InteropServices.ComTypes;
using System.Security.Cryptography;
using System.Text.Json;

namespace UniversalRemote;

public sealed record MonitorInfo(int Index, string Name, int Left, int Top, int Width, int Height, bool IsPrimary)
{
    public string Label => $"{(IsPrimary ? $"Display {Index + 1} (Primary)" : $"Display {Index + 1}")} · {Width}×{Height}";
    public override string ToString() => Label;
}

public static class Monitors
{
    public const int NormMax = 10000;

    public static List<MonitorInfo> List()
    {
        if (!OperatingSystem.IsWindows()) return [];
        var list = new List<MonitorInfo>();
        int idx = 0;
        bool Callback(nint hMonitor, nint hdc, ref Rect rect, nint data)
        {
            var info = new MonitorInfoEx { Size = Marshal.SizeOf<MonitorInfoEx>() };
            if (GetMonitorInfoW(hMonitor, ref info))
            {
                int w = info.Monitor.Right - info.Monitor.Left;
                int h = info.Monitor.Bottom - info.Monitor.Top;
                if (w > 0 && h > 0)
                {
                    list.Add(new MonitorInfo(
                        idx++,
                        string.IsNullOrWhiteSpace(info.DeviceName) ? $"Display {idx}" : info.DeviceName,
                        info.Monitor.Left,
                        info.Monitor.Top,
                        w,
                        h,
                        (info.Flags & 1) != 0));
                }
            }
            return true;
        }
        EnumDisplayMonitors(0, 0, Callback, 0);
        // Primary first, stable index order.
        var ordered = list.OrderByDescending(m => m.IsPrimary).ThenBy(m => m.Left).ThenBy(m => m.Top).ToList();
        return ordered.Select((m, i) => m with { Index = i }).ToList();
    }

    public static (int Left, int Top, int Width, int Height) VirtualScreenBounds()
    {
        if (!OperatingSystem.IsWindows()) return (0, 0, 1, 1);
        int x = GetSystemMetrics(76);
        int y = GetSystemMetrics(77);
        int w = GetSystemMetrics(78);
        int h = GetSystemMetrics(79);
        return (x, y, Math.Max(1, w), Math.Max(1, h));
    }

    // Pure coordinate mapping: normalized [0..10000] on the selected monitor ->
    // Win32 MOUSEEVENTF_ABSOLUTE | MOUSEEVENTF_VIRTUALDESK [0..65535].
    public static (int AbsX, int AbsY) MapNormalizedToVirtualDesktop(
        MonitorInfo monitor, int nx, int ny, int vx, int vy, int vw, int vh)
    {
        if (monitor.Width <= 0 || monitor.Height <= 0 || vw <= 0 || vh <= 0)
            throw new ArgumentOutOfRangeException(nameof(monitor));
        int cx = Math.Clamp(nx, 0, NormMax);
        int cy = Math.Clamp(ny, 0, NormMax);
        double px = monitor.Left + (cx / (double)NormMax) * Math.Max(0, monitor.Width - 1);
        double py = monitor.Top + (cy / (double)NormMax) * Math.Max(0, monitor.Height - 1);
        double normVx = (px - vx) / Math.Max(1, vw - 1);
        double normVy = (py - vy) / Math.Max(1, vh - 1);
        int absX = (int)Math.Round(Math.Clamp(normVx, 0, 1) * 65535.0);
        int absY = (int)Math.Round(Math.Clamp(normVy, 0, 1) * 65535.0);
        return (absX, absY);
    }

    delegate bool MonitorEnumProc(nint hMonitor, nint hdc, ref Rect rect, nint data);

    [StructLayout(LayoutKind.Sequential)]
    struct Rect { public int Left, Top, Right, Bottom; }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    struct MonitorInfoEx
    {
        public int Size;
        public Rect Monitor;
        public Rect Work;
        public uint Flags;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 32)]
        public string DeviceName;
    }

    [DllImport("user32.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    static extern bool EnumDisplayMonitors(nint hdc, nint clip, MonitorEnumProc proc, nint data);
    [DllImport("user32.dll", CharSet = CharSet.Unicode), DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    static extern bool GetMonitorInfoW(nint hMonitor, ref MonitorInfoEx info);
    [DllImport("user32.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    static extern int GetSystemMetrics(int index);
}

public sealed record VideoFrame(int Width, int Height, int Quality, byte[] Jpeg);

public sealed class DesktopCapture : IDisposable
{
    public const int MaxFrameBytes = 512 * 1024;
    static readonly Guid JpegFormatId = new("b96b3cae-0728-11d3-9d7b-0000f81ef32e");
    static readonly Guid EncoderQualityId = new("1d5be4b5-fa4a-452d-9cdd-5db35105e7eb");

    readonly MonitorInfo monitor;
    readonly nint gdipToken;
    readonly bool gdipStarted;
    readonly Guid jpegClsid;
    nint memDc;
    nint dib;
    nint oldBmp;
    nint bits;
    int dibW, dibH;
    bool disposed;

    public DesktopCapture(MonitorInfo monitor)
    {
        if (!OperatingSystem.IsWindows())
            throw new PlatformNotSupportedException("Native desktop capture is supported on Windows hosts only.");
        this.monitor = monitor;
        var input = new GdiplusStartupInput { GdiplusVersion = 1 };
        int status = GdiplusStartup(out gdipToken, ref input, 0);
        if (status != 0) throw new InvalidOperationException("Could not initialize GDI+ encoder.");
        gdipStarted = true;
        jpegClsid = FindJpegClsid();
        if (jpegClsid == Guid.Empty)
        {
            Dispose();
            throw new InvalidOperationException("JPEG encoder unavailable.");
        }
    }

    public static (int W, int H) FitWithin(int srcW, int srcH, int maxW, int maxH)
    {
        if (srcW <= 0 || srcH <= 0) return (640, 360);
        double scale = Math.Min(1.0, Math.Min(maxW / (double)srcW, maxH / (double)srcH));
        int w = Math.Max(2, ((int)Math.Round(srcW * scale)) & ~1);
        int h = Math.Max(2, ((int)Math.Round(srcH * scale)) & ~1);
        return (w, h);
    }

    void EnsureSurface(int w, int h)
    {
        if (dib != 0 && dibW == w && dibH == h) return;
        ReleaseSurface();
        nint screenDc = GetDC(0);
        if (screenDc == 0) throw new InvalidOperationException("Desktop DC unavailable.");
        try
        {
            memDc = CreateCompatibleDC(screenDc);
            if (memDc == 0) throw new InvalidOperationException("Compatible DC unavailable.");
            var bmi = new BitmapInfoHeader
            {
                biSize = Marshal.SizeOf<BitmapInfoHeader>(),
                biWidth = w,
                biHeight = -h, // top-down DIB
                biPlanes = 1,
                biBitCount = 32,
                biCompression = 0 // BI_RGB
            };
            dib = CreateDIBSection(memDc, ref bmi, 0, out bits, 0, 0);
            if (dib == 0 || bits == 0) throw new InvalidOperationException("DIB section unavailable.");
            oldBmp = SelectObject(memDc, dib);
            dibW = w; dibH = h;
        }
        finally { ReleaseDC(0, screenDc); }
    }

    public VideoFrame Capture(int maxW, int maxH, int quality)
    {
        ObjectDisposedException.ThrowIf(disposed, this);
        var (w, h) = FitWithin(monitor.Width, monitor.Height, maxW, maxH);
        EnsureSurface(w, h);
        nint screenDc = GetDC(0);
        if (screenDc == 0) throw new InvalidOperationException("Desktop DC unavailable.");
        try
        {
            bool ok;
            if (w == monitor.Width && h == monitor.Height)
            {
                ok = BitBlt(memDc, 0, 0, w, h, screenDc, monitor.Left, monitor.Top, 0x00CC0020 | 0x40000000);
            }
            else
            {
                SetStretchBltMode(memDc, 4); // HALFTONE
                SetBrushOrgEx(memDc, 0, 0, 0);
                ok = StretchBlt(memDc, 0, 0, w, h, screenDc, monitor.Left, monitor.Top, monitor.Width, monitor.Height, 0x00CC0020 | 0x40000000);
            }
            if (!ok) throw new InvalidOperationException("Desktop frame capture denied or unavailable.");
            DrawCursor(memDc, w, h);
        }
        finally { ReleaseDC(0, screenDc); }

        int clampedQ = Math.Clamp(quality, 35, 85);
        byte[] jpeg = EncodeBgraToJpeg(bits, w, h, w * 4, clampedQ);
        return new VideoFrame(w, h, clampedQ, jpeg);
    }

    // Also exposed for synthetic unit test without capturing real desktop pixels.
    internal byte[] EncodeBgraToJpeg(nint scan0, int w, int h, int stride, int quality)
    {
        ObjectDisposedException.ThrowIf(disposed, this);
        // PixelFormat32bppRGB = 0x22009
        int st = GdipCreateBitmapFromScan0(w, h, stride, 0x22009, scan0, out nint gdipBitmap);
        if (st != 0 || gdipBitmap == 0) throw new InvalidOperationException("GDI+ bitmap creation failed.");
        try
        {
            if (CreateStreamOnHGlobal(0, true, out IStream stream) != 0)
                throw new InvalidOperationException("Memory stream creation failed.");
            try
            {
                long qVal = Math.Clamp(quality, 35, 85);
                var qHandle = GCHandle.Alloc(qVal, GCHandleType.Pinned);
                try
                {
                    var encParams = new EncoderParameters
                    {
                        Count = 1,
                        Parameter = new EncoderParameter
                        {
                            Guid = EncoderQualityId,
                            NumberOfValues = 1,
                            Type = 4, // ValueTypeLong
                            Value = qHandle.AddrOfPinnedObject()
                        }
                    };
                    var clsid = jpegClsid;
                    int saveStatus = GdipSaveImageToStream(gdipBitmap, stream, ref clsid, ref encParams);
                    if (saveStatus != 0) throw new InvalidOperationException("JPEG encode failed.");
                }
                finally { qHandle.Free(); }

                stream.Stat(out STATSTG stat, 1);
                if (stat.cbSize <= 0 || stat.cbSize > MaxFrameBytes)
                    throw new InvalidOperationException("Encoded frame exceeded size bound.");
                var len = (int)stat.cbSize;
                stream.Seek(0, 0, 0);
                var data = new byte[len];
                nint readPtr = Marshal.AllocHGlobal(sizeof(int));
                try
                {
                    stream.Read(data, len, readPtr);
                    int actual = Marshal.ReadInt32(readPtr);
                    return actual == len ? data : data[..actual];
                }
                finally { Marshal.FreeHGlobal(readPtr); }
            }
            finally { if (OperatingSystem.IsWindows()) Marshal.ReleaseComObject(stream); }
        }
        finally { GdipDisposeImage(gdipBitmap); }
    }

    void DrawCursor(nint dc, int dstW, int dstH)
    {
        var ci = new CursorInfo { cbSize = Marshal.SizeOf<CursorInfo>() };
        if (!GetCursorInfo(ref ci) || (ci.flags & 1) == 0 || ci.hCursor == 0) return;
        int hx = 0, hy = 0;
        if (GetIconInfo(ci.hCursor, out var ii))
        {
            hx = ii.xHotspot; hy = ii.yHotspot;
            if (ii.hbmMask != 0) DeleteObject(ii.hbmMask);
            if (ii.hbmColor != 0) DeleteObject(ii.hbmColor);
        }
        int cx = (int)Math.Round(((ci.ptScreenPos.X - hx) - monitor.Left) * (dstW / (double)monitor.Width));
        int cy = (int)Math.Round(((ci.ptScreenPos.Y - hy) - monitor.Top) * (dstH / (double)monitor.Height));
        if (cx is >= -64 and <= 8192 && cy is >= -64 and <= 8192)
            DrawIconEx(dc, cx, cy, ci.hCursor, 0, 0, 0, 0, 3);
    }

    static Guid FindJpegClsid()
    {
        if (GdipGetImageEncodersSize(out uint num, out uint size) != 0 || num == 0 || size == 0)
            return Guid.Empty;
        nint buf = Marshal.AllocHGlobal((int)size);
        try
        {
            if (GdipGetImageEncoders(num, size, buf) != 0) return Guid.Empty;
            int step = Marshal.SizeOf<ImageCodecInfo>();
            for (int i = 0; i < num; i++)
            {
                var info = Marshal.PtrToStructure<ImageCodecInfo>(buf + i * step);
                if (info.FormatID == JpegFormatId) return info.Clsid;
            }
            return Guid.Empty;
        }
        finally { Marshal.FreeHGlobal(buf); }
    }

    void ReleaseSurface()
    {
        if (memDc != 0 && oldBmp != 0) { SelectObject(memDc, oldBmp); oldBmp = 0; }
        if (dib != 0) { DeleteObject(dib); dib = 0; bits = 0; }
        if (memDc != 0) { DeleteDC(memDc); memDc = 0; }
        dibW = 0; dibH = 0;
    }

    public void Dispose()
    {
        if (disposed) return;
        disposed = true;
        ReleaseSurface();
        if (gdipStarted) GdiplusShutdown(gdipToken);
    }

    [StructLayout(LayoutKind.Sequential)] struct Point { public int X, Y; }
    [StructLayout(LayoutKind.Sequential)] struct CursorInfo { public int cbSize, flags; public nint hCursor; public Point ptScreenPos; }
    [StructLayout(LayoutKind.Sequential)] struct IconInfo { public bool fIcon; public int xHotspot, yHotspot; public nint hbmMask, hbmColor; }
    [StructLayout(LayoutKind.Sequential)] struct BitmapInfoHeader { public int biSize, biWidth, biHeight; public short biPlanes, biBitCount; public int biCompression, biSizeImage, biXPelsPerMeter, biYPelsPerMeter, biClrUsed, biClrImportant; }
    [StructLayout(LayoutKind.Sequential)] struct GdiplusStartupInput { public uint GdiplusVersion; public nint DebugEventCallback; public bool SuppressBackgroundThread, SuppressExternalCodecs; }
    [StructLayout(LayoutKind.Sequential)] struct EncoderParameter { public Guid Guid; public uint NumberOfValues, Type; public nint Value; }
    [StructLayout(LayoutKind.Sequential)] struct EncoderParameters { public uint Count; public EncoderParameter Parameter; }
    [StructLayout(LayoutKind.Sequential)] struct ImageCodecInfo { public Guid Clsid, FormatID; public nint CodecName, DllName, FormatDescription, FilenameExtension, MimeType; public uint Flags, Version, SigCount, SigSize; public nint SigPattern, SigMask; }

    [DllImport("user32.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)] static extern nint GetDC(nint hwnd);
    [DllImport("user32.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)] static extern int ReleaseDC(nint hwnd, nint hdc);
    [DllImport("user32.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)] static extern bool GetCursorInfo(ref CursorInfo ci);
    [DllImport("user32.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)] static extern bool GetIconInfo(nint hIcon, out IconInfo info);
    [DllImport("user32.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)] static extern bool DrawIconEx(nint hdc, int x, int y, nint hIcon, int cx, int cy, uint step, nint brush, uint flags);
    [DllImport("gdi32.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)] static extern nint CreateCompatibleDC(nint hdc);
    [DllImport("gdi32.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)] static extern bool DeleteDC(nint hdc);
    [DllImport("gdi32.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)] static extern nint CreateDIBSection(nint hdc, ref BitmapInfoHeader bmi, uint usage, out nint bits, nint section, uint offset);
    [DllImport("gdi32.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)] static extern nint SelectObject(nint hdc, nint obj);
    [DllImport("gdi32.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)] static extern bool DeleteObject(nint obj);
    [DllImport("gdi32.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)] static extern bool BitBlt(nint dst, int x, int y, int cx, int cy, nint src, int sx, int sy, uint rop);
    [DllImport("gdi32.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)] static extern bool StretchBlt(nint dst, int x, int y, int w, int h, nint src, int sx, int sy, int sw, int sh, uint rop);
    [DllImport("gdi32.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)] static extern int SetStretchBltMode(nint hdc, int mode);
    [DllImport("gdi32.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)] static extern bool SetBrushOrgEx(nint hdc, int x, int y, nint prev);
    [DllImport("ole32.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)] static extern int CreateStreamOnHGlobal(nint hGlobal, bool deleteOnRelease, out IStream stream);
    [DllImport("gdiplus.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)] static extern int GdiplusStartup(out nint token, ref GdiplusStartupInput input, nint output);
    [DllImport("gdiplus.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)] static extern void GdiplusShutdown(nint token);
    [DllImport("gdiplus.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)] static extern int GdipCreateBitmapFromScan0(int width, int height, int stride, int format, nint scan0, out nint bitmap);
    [DllImport("gdiplus.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)] static extern int GdipSaveImageToStream(nint image, IStream stream, ref Guid clsid, ref EncoderParameters encParams);
    [DllImport("gdiplus.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)] static extern int GdipDisposeImage(nint image);
    [DllImport("gdiplus.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)] static extern int GdipGetImageEncodersSize(out uint numEncoders, out uint size);
    [DllImport("gdiplus.dll"), DefaultDllImportSearchPaths(DllImportSearchPath.System32)] static extern int GdipGetImageEncoders(uint numEncoders, uint size, nint encoders);
}

public sealed record VideoStats(bool Streaming, int Width, int Height, double Fps, int LastBytes, int Quality, string Reason = "");

public sealed class VideoSession(
    MonitorInfo monitor,
    TimeProvider clock,
    CancellationToken ownerStop,
    Func<bool>? safe = null,
    Action<VideoStats>? onStats = null,
    Func<int, int, int, VideoFrame>? captureOverride = null) : IDisposable
{
    public const int HeaderBytes = 8;
    public MonitorInfo Monitor { get; } = monitor;
    public string Token { get; } = Microsoft.AspNetCore.WebUtilities.WebEncoders.Base64UrlEncode(RandomNumberGenerator.GetBytes(16));
    readonly long created = clock.GetTimestamp();
    readonly CancellationTokenSource stop = CancellationTokenSource.CreateLinkedTokenSource(ownerStop);
    int claimed;
    int disposed;
    public string EndReason { get; private set; } = "";
    bool Safe => !stop.IsCancellationRequested && (safe?.Invoke() ?? true);
    public bool Available => Safe && Volatile.Read(ref claimed) == 0 && clock.GetElapsedTime(created).TotalSeconds < 30;
    public bool TryOpen() => Available;
    public void Stop() { try { stop.Cancel(); } catch (ObjectDisposedException) { } }

    public async Task Run(WebSocket socket, CancellationToken aborted)
    {
        using var linked = CancellationTokenSource.CreateLinkedTokenSource(stop.Token, aborted);
        DesktopCapture? capture = null;
        try
        {
            var buf = new byte[256];
            using (var helloT = CancellationTokenSource.CreateLinkedTokenSource(linked.Token))
            {
                helloT.CancelAfter(TimeSpan.FromSeconds(5));
                var r = await socket.ReceiveAsync(buf.AsMemory(), helloT.Token);
                if (!r.EndOfMessage || r.MessageType != WebSocketMessageType.Text || !ReadVideoHello(buf.AsSpan(0, r.Count), Token))
                    return;
            }
            if (!Available || Interlocked.CompareExchange(ref claimed, 1, 0) != 0) return;
            if (captureOverride == null) capture = new DesktopCapture(Monitor);

            int maxW = 1280, maxH = 720, quality = 62;
            int sentInWindow = 0;
            long windowStart = clock.GetTimestamp();
            var ackBuf = new byte[128];

            for (uint seq = 1; Safe && !linked.IsCancellationRequested; seq++)
            {
                long frameStart = clock.GetTimestamp();
                VideoFrame frame;
                try
                {
                    frame = captureOverride != null
                        ? captureOverride(maxW, maxH, quality)
                        : capture!.Capture(maxW, maxH, quality);
                }
                catch (InvalidOperationException)
                {
                    // Never hold or resend a stale frame when lid-closed or display-off disables capture.
                    EndReason = "capture-unavailable";
                    return;
                }
                if (frame.Jpeg.Length == 0 || frame.Jpeg.Length > DesktopCapture.MaxFrameBytes) return;

                var packet = new byte[HeaderBytes + frame.Jpeg.Length];
                BinaryPrimitives.WriteUInt32BigEndian(packet.AsSpan(0, 4), seq);
                BinaryPrimitives.WriteUInt16BigEndian(packet.AsSpan(4, 2), (ushort)frame.Width);
                BinaryPrimitives.WriteUInt16BigEndian(packet.AsSpan(6, 2), (ushort)frame.Height);
                frame.Jpeg.CopyTo(packet, HeaderBytes);

                using (var sendT = CancellationTokenSource.CreateLinkedTokenSource(linked.Token))
                {
                    sendT.CancelAfter(TimeSpan.FromSeconds(3));
                    await socket.SendAsync(packet.AsMemory(), WebSocketMessageType.Binary, true, sendT.Token);
                }

                // Wait for client ack to enforce bounded latest-frame-only backpressure.
                using (var ackT = CancellationTokenSource.CreateLinkedTokenSource(linked.Token))
                {
                    ackT.CancelAfter(TimeSpan.FromSeconds(4));
                    var r = await socket.ReceiveAsync(ackBuf.AsMemory(), ackT.Token);
                    if (!r.EndOfMessage || r.MessageType != WebSocketMessageType.Text) return;
                    if (!ReadVideoAck(ackBuf.AsSpan(0, r.Count), seq)) return;
                }

                double roundMs = clock.GetElapsedTime(frameStart).TotalMilliseconds;
                // Adaptive quality & resolution ladder.
                if (roundMs > 130 || frame.Jpeg.Length > 200_000)
                {
                    if (quality > 42) quality -= 8;
                    else if (maxW > 960) { maxW = 960; maxH = 540; }
                    else if (maxW > 640) { maxW = 640; maxH = 360; }
                }
                else if (roundMs < 55 && frame.Jpeg.Length < 95_000)
                {
                    if (maxW < 1280) { maxW = 1280; maxH = 720; }
                    else if (quality < 70) quality += 4;
                }

                sentInWindow++;
                double winSec = clock.GetElapsedTime(windowStart).TotalSeconds;
                if (winSec >= 1.0)
                {
                    onStats?.Invoke(new VideoStats(true, frame.Width, frame.Height, sentInWindow / winSec, frame.Jpeg.Length, frame.Quality));
                    sentInWindow = 0;
                    windowStart = clock.GetTimestamp();
                }

                // Target up to ~30 FPS max without spinning CPU.
                int sleepMs = (int)Math.Max(0, 33 - roundMs);
                if (sleepMs > 0) await Task.Delay(sleepMs, linked.Token);
            }
        }
        catch (Exception) { /* Stop capture immediately on any error, cancel, or lock. */ }
        finally
        {
            capture?.Dispose();
            string reason = EndReason.Length > 0 ? EndReason : "video-stopped";
            onStats?.Invoke(new VideoStats(false, 0, 0, 0, 0, 0, EndReason));
            if (socket.State is WebSocketState.Open or WebSocketState.CloseReceived)
            {
                try
                {
                    using var closeT = new CancellationTokenSource(TimeSpan.FromSeconds(1));
                    await socket.CloseOutputAsync(WebSocketCloseStatus.NormalClosure, reason, closeT.Token);
                    // Drain briefly so an immediate socket.Abort() does not send TCP RST before the peer reads the close reason.
                    var drain = new byte[64];
                    while (socket.State == WebSocketState.CloseSent && !closeT.IsCancellationRequested)
                    {
                        var r = await socket.ReceiveAsync(drain.AsMemory(), closeT.Token);
                        if (r.MessageType == WebSocketMessageType.Close) break;
                    }
                }
                catch { }
            }
            try { socket.Abort(); } catch { }
        }
    }

    public static bool ReadVideoHello(ReadOnlySpan<byte> data, string expectedToken)
    {
        try
        {
            using var doc = JsonDocument.Parse(data.ToArray(), new JsonDocumentOptions { MaxDepth = 1 });
            var a = doc.RootElement;
            if (a.ValueKind != JsonValueKind.Array || a.GetArrayLength() != 3) return false;
            if (a[0].ValueKind != JsonValueKind.Number || a[0].GetInt32() != 1) return false;
            if (a[1].ValueKind != JsonValueKind.String || a[1].GetString() != "video") return false;
            string token = a[2].GetString() ?? "";
            return CryptographicOperations.FixedTimeEquals(
                System.Text.Encoding.UTF8.GetBytes(token),
                System.Text.Encoding.UTF8.GetBytes(expectedToken));
        }
        catch { return false; }
    }

    public static bool ReadVideoAck(ReadOnlySpan<byte> data, uint expectedSeq)
    {
        try
        {
            using var doc = JsonDocument.Parse(data.ToArray(), new JsonDocumentOptions { MaxDepth = 1 });
            var a = doc.RootElement;
            if (a.ValueKind != JsonValueKind.Array || a.GetArrayLength() != 2) return false;
            if (a[0].ValueKind != JsonValueKind.Number || a[0].GetInt32() != 1) return false;
            return a[1].ValueKind == JsonValueKind.Number && a[1].TryGetUInt32(out uint seq) && seq == expectedSeq;
        }
        catch { return false; }
    }

    public void Dispose()
    {
        if (Interlocked.Exchange(ref disposed, 1) != 0) return;
        Stop();
        stop.Dispose();
    }
}
