using Avalonia;
using Myra.Core;

namespace Myra.App;

internal static class Program
{
    /// Null in checks and previews, which build the app without going through Main.
    public static SingleInstance? Instance { get; private set; }

    [STAThread]
    public static int Main(string[] args)
    {
        // Before anything reads the profile: only one process per data folder may open it.
        var link = LinkRequest.Absolute(args.FirstOrDefault());
        using var instance = SingleInstance.AcquireOrSend(AppPaths.DataDirectory, link, TimeSpan.FromSeconds(10), out var sent);
        if (instance is null)
        {
            if (!sent) Console.Error.WriteLine("Myra is already running but does not answer. Close it and try again.");
            return sent ? 0 : 1;
        }
        Instance = instance;
        return BuildAvaloniaApp().StartWithClassicDesktopLifetime(args);
    }

    public static AppBuilder BuildAvaloniaApp() =>
        AppBuilder.Configure<App>()
            .UsePlatformDetect()
            .WithInterFont()
            .LogToTrace();
}
