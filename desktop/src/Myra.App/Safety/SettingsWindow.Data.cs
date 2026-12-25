using Avalonia;
using Avalonia.Controls;
using Avalonia.Media;
using Avalonia.Threading;
using Myra.App.Controls;
using Myra.Core;

namespace Myra.App.Views;

// Data: daily backups and Back Up Now, restore points with a confirmed restore and Undo, and the
// storage totals with a cleanup of regenerable caches only.
public partial class SettingsWindow
{
    /// Asks before a restore or a cleanup. Checks replace it.
    public Func<string, Task<bool>>? ConfirmData { get; set; }

    /// The last storage measurement and restore list refresh (checks await it).
    public Task DataRefresh { get; private set; } = Task.CompletedTask;

    private Task<bool> AskAsync(string message) => ConfirmData?.Invoke(message) ?? new ConfirmDialog(message).ShowDialog<bool>(this);

    private void BuildData()
    {
        var page = Page(SettingsTab.Data);
        if (_services is null)
        {
            page.Children.Add(new SettingsGroup("Safety net", null, SettingsInlineMessage.Create("Backups are not available here.")));
            return;
        }
        var backups = _services.Backups;

        var safety = new SettingsGroup("Safety net",
            "Backups keep the watchlist, watched state, ratings, notes, collections and preferences, with a copy of the library index. "
            + "They never include API keys and never touch your media files.");
        safety.Add(new SettingsToggleRow("Back up daily", backups.DailyEnabled, on => backups.DailyEnabled = on,
            "Runs when Myra starts, if the last backup is a day old"));
        safety.Add(new SettingsRow("Keep", "The oldest backups are removed first", SettingsSelect.Create("Keep",
            BackupRetention.KeepChoices.Select(n => new SettingsOption<int>(n, $"{n} backups")).ToList(), backups.Keep, n => backups.Keep = n)));
        var backUp = new Button { Name = "BackUpNow", Content = "Back Up Now", Classes = { "accent" } };
        backUp.Click += async (_, _) => await backups.BackUpNowAsync();
        safety.Add(new SettingsRow("Back up now", "Saves a manual restore point", backUp));
        var message = InlineStatus();
        message.Name = "BackupMessage";
        safety.Add(message);
        page.Children.Add(safety);

        var points = new StackPanel { Name = "RestorePoints" };
        page.Children.Add(new SettingsGroup("Restore points",
            "Restoring brings back watched state and preferences only. Playback history and the library index are not changed.", points));
        var storage = new StackPanel { Name = "StorageRows" };
        page.Children.Add(new SettingsGroup("Storage",
            "Clean up removes only regenerable caches. The library, settings, backups and credentials are kept.", storage));

        static void Fill(StackPanel panel, IEnumerable<Control> rows)
        {
            panel.Children.Clear();
            foreach (var row in rows)
            {
                if (panel.Children.Count > 0) panel.Children.Add(new Border { Classes = { "line" } });
                panel.Children.Add(row);
            }
        }

        static SettingsRow Size(string title, string detail, long bytes) =>
            new(title, detail, new TextBlock { Text = StorageSummary.Formatted(bytes), Classes = { "rowDetail" } });

        void ShowPoints(IReadOnlyList<BackupRecord> records, bool undoAvailable)
        {
            var rows = new List<Control>();
            if (records.Count == 0) rows.Add(new SettingsRow("No restore points yet", "The first daily backup runs shortly after launch."));
            foreach (var record in records.Take(14))
            {
                var restore = new Button { Name = "Restore", Content = "Restore…", IsEnabled = record.Manifest.HasPersonal && !backups.IsWorking };
                var date = record.CreatedAt.ToLocalTime().ToString("g");
                restore.Click += async (_, _) =>
                {
                    if (await AskAsync("Restore watched state and preferences?\n\nYour current state is kept, so you can Undo. "
                        + $"Playback history and the library index are not changed. Backup from {date}."))
                        await backups.RestoreAsync(record);
                };
                rows.Add(new SettingsRow(date, $"{record.Manifest.Kind} · {StorageSummary.Formatted(record.Bytes)}"
                    + (record.Manifest.HasDatabase ? "" : " · without library index"), restore));
            }
            if (undoAvailable)
            {
                var undo = new Button { Name = "UndoRestore", Content = "Undo", IsEnabled = !backups.IsWorking };
                undo.Click += async (_, _) => await backups.UndoLastRestoreAsync();
                rows.Add(new SettingsRow("Undo last restore", "Returns to the state kept before the restore", undo));
            }
            Fill(points, rows);
        }

        void ShowStorage(StorageSummary summary, IReadOnlyList<CleanupCandidate> reclaimable)
        {
            var reclaim = new Button { Name = "ReclaimSpace", Content = "Reclaim Space…", IsEnabled = summary.ReclaimableBytes > 0 && !backups.IsWorking };
            reclaim.Click += async (_, _) =>
            {
                if (await AskAsync("Reclaim space?\n\nRemoves only regenerable caches. Your library, settings, backups and credentials are kept."))
                    await backups.CleanUpAsync(reclaimable);
            };
            Fill(storage,
            [
                Size("Library index", "Your saved catalogue and search index", summary.LibraryIndexBytes),
                Size("Backups", "Restore points and older upgrade copies", summary.BackupBytes),
                Size("Artwork cache", "Posters and backdrops, rebuilt as needed", summary.ArtworkBytes),
                Size("Regenerable caches", $"Home cache {StorageSummary.Formatted(summary.HomeCacheBytes)} · unfinished backup and staging files",
                    summary.ReclaimableBytes),
                new SettingsRow("Clean up", "Frees " + StorageSummary.Formatted(summary.ReclaimableBytes), reclaim),
            ]);
        }

        // Only the latest measurement is shown: an older one can finish after it.
        var latest = 0;
        async Task Measure()
        {
            var ticket = ++latest;
            var (records, undo, summary, reclaimable) = await Task.Run(() =>
            {
                var candidates = LibraryCleanup.Plan(AppPaths.IndexPath, backups.Store);
                return (backups.Records(), backups.RollbackAvailable,
                    StorageSummary.Make(AppPaths.IndexPath, backups.Store.Root, ArtworkDiskCache.DefaultDirectory(), candidates), candidates);
            });
            if (ticket != latest) return;
            ShowPoints(records, undo);
            ShowStorage(summary, reclaimable);
        }

        void Update()
        {
            backUp.IsEnabled = !backups.IsWorking;
            message.Text = backups.IsWorking ? "Working…" : backups.Message ?? "";
            message.IsVisible = message.Text.Length > 0;
            if (backups.Failed) message.Bind(TextBlock.ForegroundProperty, message.GetResourceObservable("MyraWarnBrush"));
            else message.ClearValue(TextBlock.ForegroundProperty);
            DataRefresh = Measure();
        }

        void OnChanged() => Dispatcher.UIThread.Post(Update);
        backups.Changed += OnChanged;
        Closed += (_, _) => backups.Changed -= OnChanged;
        Fill(storage, [new SettingsRow("Measuring storage…")]);
        _tabs[SettingsTab.Data].IsCheckedChanged += (_, _) =>
        {
            if (_tabs[SettingsTab.Data].IsChecked == true) Update();
        };
    }
}
