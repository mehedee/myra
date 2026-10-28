using Avalonia;
using Avalonia.Controls;
using Myra.App.Views;
using Myra.Core.Torrents;

namespace Myra.App.Torrents;

/// Settings > Torrents > Review: the one-time privacy notice with its status. Allow records the consent; Withdraw
/// stops every transfer and the engine (cached files stay until removed). macOS TorrentConsentSheet.
public sealed class TorrentConsentDialog : AppDialog
{
    public TorrentConsentDialog(TorrentService service) : base("Torrent networking", 480)
    {
        var panel = new StackPanel { Margin = new Thickness(22), Spacing = 14 };
        panel.Children.Add(Title2("Torrent networking"));
        panel.Children.Add(new TextBlock { Text = TorrentConsent.Notice, TextWrapping = Avalonia.Media.TextWrapping.Wrap, Name = "ConsentNotice" });
        panel.Children.Add(Muted(service.ConsentGrantedAt is { } at ? $"Accepted {at.ToLocalTime():d MMM yyyy, HH:mm}." : TorrentConsent.NotAccepted));
        if (service.HasConsent)
        {
            var withdraw = Action("Withdraw Consent");
            var done = Action("Done", accent: true, isDefault: true, isCancel: true);
            withdraw.Name = "WithdrawButton";
            done.Name = "DoneButton";
            withdraw.Click += async (_, _) =>
            {
                await service.WithdrawConsentAsync();
                Close();
            };
            done.Click += (_, _) => Close();
            panel.Children.Add(ButtonRow(withdraw, done));
        }
        else
        {
            var later = Action("Not Now", isCancel: true);
            var allow = Action("Allow and Continue", accent: true, isDefault: true);
            later.Name = "NotNowButton";
            allow.Name = "AllowButton";
            later.Click += (_, _) => Close();
            allow.Click += async (_, _) =>
            {
                await service.GrantConsentAsync();
                Close();
            };
            panel.Children.Add(ButtonRow(later, allow));
        }
        Content = panel;
    }
}
