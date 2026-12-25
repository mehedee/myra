using Avalonia;
using Avalonia.Automation;
using Avalonia.Controls;
using Avalonia.Controls.Primitives;
using Avalonia.Layout;
using Myra.App.Controls;
using Myra.App.Services;
using Myra.App.Styles;
using Myra.Core;

namespace Myra.App.Views;

// General: Appearance (theme, accent, icon), Updates (hook), Notifications, About.
public partial class SettingsWindow
{
    private static readonly (AppThemeMode Mode, string Label)[] ThemeChoices =
        [(AppThemeMode.System, "System"), (AppThemeMode.Light, "Light"), (AppThemeMode.Dark, "Dark")];

    private static readonly (MyraIconVariant Variant, string Label)[] VariantChoices =
        [(MyraIconVariant.Automatic, "Follow System"), (MyraIconVariant.Default, "Default"), (MyraIconVariant.Dark, "Dark"), (MyraIconVariant.Clear, "Clear"), (MyraIconVariant.Tinted, "Tinted")];

    internal static void ApplyTheme(AppThemeMode mode) => App.ApplyTheme(mode);

    private void BuildGeneral()
    {
        var page = Page(SettingsTab.General);
        var settings = _settings;

        // Appearance
        var appearance = new SettingsGroup("Appearance");
        appearance.Add(new SettingsRow("Theme", "Follows the system theme by default", SettingsSelect.Create("Theme",
            ThemeChoices.Select(c => new SettingsOption<AppThemeMode>(c.Mode, c.Label)).ToList(), settings.Theme, mode =>
            {
                settings.Theme = mode;
                ApplyTheme(mode);
            })));
        appearance.Add(new SettingsRow("Accent colour", "Buttons, selection and the sidebar follow this colour",
            new MyraAccentPicker(MyraAccentPalette.Parse(settings.AccentColor), accent =>
            {
                settings.AccentColor = accent.ToString();
                MyraAccentPalette.Apply(accent);
                SaveQuietly();
            })));
        BuildIconRows(appearance);
        page.Children.Add(appearance);

        // Updates (SettingsHooks.CreateUpdatesSettings)
        var updates = new SettingsGroup("Updates", _services is null ? null : "Installing an update always asks for your confirmation.");
        Control? hooked = null;
        if (_services is not null)
        {
            try
            {
                hooked = SettingsHooks.CreateUpdatesSettings?.Invoke(_services);
            }
            catch (Exception ex) when (ex is InvalidOperationException or ArgumentException)
            {
                hooked = SettingsInlineMessage.Create("Updates could not be shown: " + ex.Message, warning: true);
            }
        }
        if (hooked is SettingsRowList list)
            foreach (var row in list.TakeRows()) updates.Add(row);
        else if (hooked is not null) updates.Add(hooked);
        else
        {
            var check = new Button { Content = "Check Now", IsEnabled = false };
            ToolTip.SetTip(check, "Update checks are not available in this build yet.");
            updates.Add(new SettingsRow("Current version", "Myra " + AboutAttribution.Version, check));
            updates.Add(SettingsInlineMessage.Create("Automatic update checks are not available in this build yet."));
        }
        page.Children.Add(updates);

        // Notifications
        var notifications = new SettingsGroup("Notifications");
        var enabled = _services?.Entertainment.Personal.Preferences.Notifications ?? false;
        var notify = new SettingsToggleRow("Notify me about new episodes of followed series", enabled,
            on => _services?.Entertainment.SetNotifications(on),
            "Following a show sets its current episodes as the baseline");
        notify.IsEnabled = _services is not null;
        notifications.Add(notify);
        page.Children.Add(notifications);
        page.Children.Add(new SettingsGroup("Tray",
            OperatingSystem.IsWindows() ? null : "Some Linux desktops have no tray. Myra may not appear there.",
            new SettingsToggleRow("Tray icon", _settings.TrayIcon, on =>
            {
                _settings.TrayIcon = on;
                SaveQuietly();
            }, "Now playing, indexing and downloads")));
        if (OperatingSystem.IsWindows()) page.Children.Add(BuildLinks());

        // About
        var about = new SettingsGroup("About Myra " + AboutAttribution.Version);
        var notices = new StackPanel { Spacing = 8, Margin = new Thickness(12, 10) };
        notices.Children.Add(AboutAttribution.TmdbBlock());
        foreach (var notice in AboutAttribution.Notices()) notices.Children.Add(notice);
        about.Add(notices);
        page.Children.Add(about);
    }

    /// Off until the user turns it on: the portable app writes nothing to the registry by itself.
    [System.Runtime.Versioning.SupportedOSPlatform("windows")]
    private static SettingsGroup BuildLinks()
    {
        var group = new SettingsGroup("Links");
        var failure = SettingsInlineMessage.Create("Windows did not allow this change.", warning: true);
        failure.IsVisible = false;
        group.Add(new SettingsToggleRow("Open myra: links with this copy of Myra", ProtocolRegistration.IsEnabled, on =>
        {
            try
            {
                ProtocolRegistration.SetEnabled(on);
                failure.IsVisible = false;
            }
            catch (Exception error) when (error is UnauthorizedAccessException or System.Security.SecurityException or IOException)
            {
                failure.IsVisible = true;
            }
        }, "Adds the link type for your Windows account. Turn it off to remove it."));
        group.Add(failure);
        return group;
    }

    private void SaveQuietly()
    {
        try
        {
            _services?.Store.Save();
        }
        catch (IOException)
        {
            // Save Settings and Close report write failures.
        }
    }

    private void BuildIconRows(SettingsGroup group)
    {
        var settings = _settings;
        MyraAppearance.Apply(settings);
        var family = MyraIcons.ParseFamily(settings.IconFamily);
        var variant = MyraIcons.ParseVariant(settings.IconVariant);
        var tiles = new Dictionary<MyraIconFamily, (ToggleButton Button, Image Preview)>();
        var row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 10, Margin = new Thickness(12, 4, 12, 12) };
        ComboBox? variantBox = null;

        void Refresh(bool save)
        {
            foreach (var (option, tile) in tiles)
            {
                tile.Preview.Source = MyraAppearance.Image(option, variant, MyraAppearance.SystemIsDark);
                tile.Button.IsChecked = option == family;
            }
            if (!save) return;
            settings.IconFamily = family.ToString();
            settings.IconVariant = variant.ToString();
            MyraAppearance.Apply(settings);
            SaveQuietly();
        }

        foreach (var option in Enum.GetValues<MyraIconFamily>())
        {
            var preview = new Image { Width = 64, Height = 64 };
            var label = new TextBlock { Text = MyraIcons.Title(option), FontSize = 12, HorizontalAlignment = HorizontalAlignment.Center };
            var content = new StackPanel { Spacing = 6, Children = { preview, label } };
            var button = new ToggleButton { Content = content, Padding = new Thickness(10), Tag = option, Name = "IconFamily" + option };
            AutomationProperties.SetName(button, MyraIcons.Title(option) + " icon");
            button.Click += (_, _) =>
            {
                family = option;
                Refresh(save: true);
            };
            tiles[option] = (button, preview);
            row.Children.Add(button);
        }
        variantBox = SettingsSelect.Create("Icon style", VariantChoices.Select(c => new SettingsOption<MyraIconVariant>(c.Variant, c.Label)).ToList(), variant, value =>
        {
            variant = value;
            Refresh(save: true);
        });
        group.Add(new SettingsRow("Myra icon", "Changes the icon of every Myra window, its title bar and the taskbar. "
            + "The file icon of Myra.exe in Explorer stays the packaged one."));
        group.Add(row);
        group.Add(new SettingsRow("Icon style", "Default, Dark, Clear or Tinted. Follow System uses the current theme.", variantBox));
        // Preview the tiles now, but keep the saved values untouched until the user picks something.
        Refresh(save: false);
    }
}
