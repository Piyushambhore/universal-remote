using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.ApplicationLifetimes;
using Avalonia.Styling;
using Avalonia.Themes.Fluent;
using Avalonia.Threading;

namespace UniversalRemote;

public sealed class Program : Application
{
    private static bool testWindow;
    [STAThread]
    public static int Main(string[] args)
    {
        if (args is ["--self-test"]) return Smoke.Run().GetAwaiter().GetResult();
        if (args is ["--check-adapter"])
        {
            NativeDesktop.Check();
            Console.WriteLine("Adapter loaded. No input sent.");
            return 0;
        }
        testWindow = args is ["--ui-test"];
        if (args.Length > 0 && !testWindow) return 2;
        return AppBuilder.Configure<Program>().UsePlatformDetect()
            .StartWithClassicDesktopLifetime([], ShutdownMode.OnMainWindowClose);
    }

    public override void Initialize()
    {
        RequestedThemeVariant = ThemeVariant.Light;
        Styles.Add(new FluentTheme());
    }
    public override void OnFrameworkInitializationCompleted()
    {
        if (ApplicationLifetime is IClassicDesktopStyleApplicationLifetime lifetime)
        {
            var window = new HostWindow(testWindow);
            lifetime.MainWindow = window;
            if (testWindow)
            {
                window.Opened += (_, _) => Dispatcher.UIThread.Post(() =>
                {
                    window.CheckFixture();
                    Console.WriteLine("PASS visible desktop setup, QR, consent, stop and reset states.");
                    lifetime.Shutdown();
                }, DispatcherPriority.Background);
            }
        }
        base.OnFrameworkInitializationCompleted();
    }
}
