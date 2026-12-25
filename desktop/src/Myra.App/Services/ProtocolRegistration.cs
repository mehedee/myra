using System.Runtime.Versioning;
using Microsoft.Win32;

namespace Myra.App.Services;

/// The myra: link type for this Windows user. The portable app registers nothing until the user asks;
/// Linux registers it through the menu entry that install.sh writes.
[SupportedOSPlatform("windows")]
internal static class ProtocolRegistration
{
    private const string Key = @"Software\Classes\myra";

    private static string Command => $"\"{Environment.ProcessPath}\" \"%1\"";

    private static string? Registered()
    {
        using var command = Registry.CurrentUser.OpenSubKey(Key + @"\shell\open\command");
        return command?.GetValue(null) as string;
    }

    /// True when links open this copy of Myra.
    public static bool IsEnabled => string.Equals(Registered(), Command, StringComparison.OrdinalIgnoreCase);

    public static void SetEnabled(bool enabled)
    {
        if (enabled)
        {
            using var key = Registry.CurrentUser.CreateSubKey(Key);
            key.SetValue(null, "URL:Myra");
            key.SetValue("URL Protocol", "");
            using var command = key.CreateSubKey(@"shell\open\command");
            command.SetValue(null, Command);
        }
        // Remove only an entry that a copy of Myra wrote.
        else if (Registered()?.Contains("\\Myra.exe\"", StringComparison.OrdinalIgnoreCase) == true)
            Registry.CurrentUser.DeleteSubKeyTree(Key, throwOnMissingSubKey: false);
    }
}
