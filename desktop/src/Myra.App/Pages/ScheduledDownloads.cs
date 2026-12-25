using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;
using Myra.App.Controls;
using Myra.App.ViewModels;
using Myra.Core;

namespace Myra.App.Pages;

/// The Scheduled section of the Downloads page (macOS ScheduledDownloadsView).
public static class ScheduledDownloads
{
    public static Control Build(MainViewModel main, Func<string, bool> matches)
    {
        var settings = main.Store.Settings;
        var window = settings.OffPeakWindow;
        var queue = main.Automatic;
        var panel = new StackPanel { Spacing = 12, Margin = new Thickness(26, 0, 26, 30) };
        panel.Children.Add(new TextBlock
        {
            Name = "ScheduledNote", Classes = { "muted" }, TextWrapping = TextWrapping.Wrap,
            Text = settings.AutomaticDownloads
                ? $"New episodes of series you follow download in your off-peak window ({window.Text}). Myra must be open for them to start."
                : $"Automatic downloads are off. Turn them on in Settings > Downloads to queue new episodes for the off-peak window ({window.Text}).",
        });
        var items = queue.Items.Where(i => matches(i.SeriesTitle) || matches(i.EpisodeName))
            .OrderBy(i => i.Status switch { AutomaticDownloadStatus.Pending => 0, AutomaticDownloadStatus.Running => 1, _ => 2 })
            .ThenBy(i => i.Status == AutomaticDownloadStatus.Pending ? i.FoundAt.UtcTicks : -i.FoundAt.UtcTicks)
            .ToList();
        if (items.Count == 0)
        {
            var empty = new StackPanel { Name = "ScheduledEmpty", Spacing = 8, HorizontalAlignment = HorizontalAlignment.Center, Margin = new Thickness(0, 48), MaxWidth = 460 };
            empty.Children.Add(new TextBlock { Text = "Nothing is scheduled", FontSize = 18, FontWeight = FontWeight.SemiBold, HorizontalAlignment = HorizontalAlignment.Center });
            empty.Children.Add(new TextBlock
            {
                Text = "New episodes of series you follow appear here when automatic downloads are on.", Classes = { "muted" },
                TextWrapping = TextWrapping.Wrap, TextAlignment = TextAlignment.Center,
            });
            panel.Children.Add(empty);
            return panel;
        }
        var now = queue.Now();
        var later = settings.AutomaticDownloads && !window.Contains(now, queue.Zone);
        panel.Children.Add(new RowCard(items.Select(item => Row(queue, item, now, later ? window : null))) { Name = "ScheduledList" });
        return panel;
    }

    private static RowCardItem Row(AutomaticDownloadQueue queue, AutomaticDownloadItem item, DateTimeOffset now, OffPeakWindow? starts)
    {
        var pending = item.Status == AutomaticDownloadStatus.Pending;
        List<string> meta = [item.SeriesTitle, "Found " + Ago(now - item.FoundAt)];
        if (item.Size is > 0 and var size) meta.Add(Format.Bytes(size));
        if (pending && starts is { } window) meta.Add("Starts " + OffPeakWindow.ClockText(window.StartMinute));
        if (item.Status is AutomaticDownloadStatus.Failed or AutomaticDownloadStatus.Skipped && item.Message is { } message) meta.Add(message);
        List<RowCardAction> actions = pending
            ? [new("Run now", "IconPlay", () => _ = queue.RunNowAsync(item.Id), IsTextButton: true),
               new("Skip", "IconClose", () => queue.Skip(item.Id), IsTextButton: true)]
            : [];
        var pill = item.Status switch
        {
            AutomaticDownloadStatus.Pending => new StatusPill("Waiting"),
            AutomaticDownloadStatus.Running => new StatusPill("Downloading", StatusPillStyle.Live),
            AutomaticDownloadStatus.Finished => new StatusPill("Finished", StatusPillStyle.Ok),
            AutomaticDownloadStatus.Failed => new StatusPill("Failed", StatusPillStyle.Err),
            _ => new StatusPill("Skipped", StatusPillStyle.Warn),
        };
        return new RowCardItem(item.Id.ToString(), item.EpisodeName, "IconDownload", ["Auto"], meta, pill, null, actions);
    }

    private static string Ago(TimeSpan age) => age.TotalMinutes < 1 ? "just now"
        : age.TotalHours < 1 ? $"{(int)age.TotalMinutes} min ago"
        : age.TotalDays < 1 ? $"{(int)age.TotalHours} h ago"
        : (int)age.TotalDays == 1 ? "yesterday" : $"{(int)age.TotalDays} days ago";
}
