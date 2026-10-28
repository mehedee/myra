using Avalonia;
using Avalonia.Controls;
using Avalonia.Input;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Platform.Storage;
using Avalonia.Threading;
using Myra.App.Controls;
using Myra.App.Services;
using Myra.App.Torrents;
using Myra.App.ViewModels;
using Myra.Core.Torrents;

namespace Myra.App.Pages;

/// Transfers page. The XAML holds the frame, the add bar and the two sheets; the transfer lists are RowCards that
/// this file rebuilds when the view model reports a change and the visible text differs.
public partial class TransfersPage : UserControl
{
    private MainViewModel? _main;
    private TransfersViewModel? _vm;
    private SegmentedControl<TransfersTab>? _tabs;
    private ChipBar<string>? _chips;
    private string _chipsKey = "";
    private string _activeKey = "";
    private string _streamingKey = "";
    private string _resultsKey = "";
    private bool _syncing;
    private TopLevel? _dropHost;

    public TransfersPage()
    {
        InitializeComponent();
        SheetFileList.SelectionChanged += (_, _) =>
        {
            if (_syncing || _vm is null) return;
            if (SheetFileList.SelectedItem is TorrentFileChoice choice) _vm.SelectFileCommand.Execute(choice);
        };
    }

    protected override void OnDataContextChanged(EventArgs e)
    {
        base.OnDataContextChanged(e);
        if (_vm is not null)
        {
            _vm.Updated -= Rebuild;
            _vm.FocusLinkRequested -= FocusLink;
        }
        _main = DataContext as MainViewModel;
        _vm = _main?.Transfers;
        if (_vm is null) return;
        _vm.Updated += Rebuild;
        _vm.FocusLinkRequested += FocusLink;
        Rebuild();
    }

    // Dropped magnet text and .torrent files open the Transfers flow wherever they land in the window.
    protected override void OnAttachedToVisualTree(VisualTreeAttachmentEventArgs e)
    {
        base.OnAttachedToVisualTree(e);
        if (TopLevel.GetTopLevel(this) is not { } host) return;
        _dropHost = host;
        DragDrop.SetAllowDrop(host, true);
        host.AddHandler(DragDrop.DragOverEvent, OnDragOver);
        host.AddHandler(DragDrop.DropEvent, OnDrop);
    }

    protected override void OnDetachedFromVisualTree(VisualTreeAttachmentEventArgs e)
    {
        base.OnDetachedFromVisualTree(e);
        if (_dropHost is not { } host) return;
        host.RemoveHandler(DragDrop.DragOverEvent, OnDragOver);
        host.RemoveHandler(DragDrop.DropEvent, OnDrop);
        _dropHost = null;
    }

    /// The magnet link or .torrent path a drop carries, or null.
    private static string? DroppedLink(DragEventArgs e)
    {
        foreach (var item in e.DataTransfer.Items.Where(i => i.Formats.Contains(DataFormat.File)))
            if (item.TryGetRaw(DataFormat.File) is IStorageItem { Path.IsFile: true } stored && TransfersViewModel.IsTorrentLink(stored.Path.LocalPath))
                return stored.Path.LocalPath;
        if (e.DataTransfer.TryGetText() is { } text && TransfersViewModel.IsTorrentLink(text)) return text.Trim();
        return null;
    }

    private void OnDragOver(object? sender, DragEventArgs e)
    {
        if (_main is null || _main.IsPlayerVisible) return;
        e.DragEffects = DroppedLink(e) is null ? DragDropEffects.None : DragDropEffects.Copy;
    }

    private void OnDrop(object? sender, DragEventArgs e)
    {
        if (_main is null || _main.IsPlayerVisible || DroppedLink(e) is not { } link) return;
        e.Handled = true;
        _main.OpenTorrentTarget(link);
    }

    private void FocusLink()
    {
        LinkBox.Focus();
        LinkBox.SelectAll();
    }

    // ---------- Lists ----------

    private void Rebuild()
    {
        if (_vm is not { } vm) return;
        if (_tabs is null)
        {
            _tabs = new SegmentedControl<TransfersTab>([(TransfersTab.Transfers, "Transfers"), (TransfersTab.Discover, "Discover")], vm.Tab, tab => vm.Tab = tab);
            TabHost.Content = _tabs;
        }
        _tabs.Selection = vm.Tab;
        SyncFileSelection(vm);
        RebuildStreaming(vm);
        RebuildActive(vm);
        RebuildChips(vm);
        RebuildResults(vm);
    }

    private void SyncFileSelection(TransfersViewModel vm)
    {
        _syncing = true;
        SheetFileList.SelectedItem = vm.SheetFiles.FirstOrDefault(f => f.Index == vm.SelectedFileIndex);
        _syncing = false;
    }

    private void RebuildActive(TransfersViewModel vm)
    {
        var rows = vm.ActiveRows;
        var items = rows.Select(row => ActiveRow(vm, row)).ToList();
        var key = Signature(items);
        if (key == _activeKey) return;
        _activeKey = key;
        if (items.Count == 0)
        {
            ActiveHost.Content = null;
            return;
        }
        var panel = new StackPanel();
        panel.Children.Add(new SectionHeader("Active", items.Count));
        panel.Children.Add(new RowCard(items));
        ActiveHost.Content = panel;
    }

    /// One Active row: state, byte progress, speed and peers, with the controls of macOS TorrentsView.activeRow.
    private static RowCardItem ActiveRow(TransfersViewModel vm, TorrentTransferRow row)
    {
        var job = vm.Job(row.Id);
        var fraction = row.BytesTotal > 0 ? Math.Min(1, (double)row.BytesDone / row.BytesTotal) : 0;
        List<RowCardAction> actions = [];
        if (job?.SelectedFileIndex is null) actions.Add(new RowCardAction("Choose Video…", null, () => vm.ChooseVideo(row.Id), IsTextButton: true));
        else actions.Add(new RowCardAction("Play or download…", "IconPlay", () => vm.ChooseVideo(row.Id)));
        actions.Add(row.IsPaused
            ? new RowCardAction("Resume", "IconPlay", () => _ = vm.ResumeAsync(row.Id))
            : new RowCardAction("Pause", "IconPause", () => _ = vm.PauseAsync(row.Id)));
        actions.Add(new RowCardAction("Cancel", "IconStop", () => _ = vm.CancelAsync(row.Id)));
        actions.Add(row.KeepDownload
            ? new RowCardAction("Turn off Keep Download", "IconBookmarkFilled", () => _ = vm.KeepAsync(row.Id, false))
            : new RowCardAction("Keep Download", "IconBookmark", () => _ = vm.KeepAsync(row.Id, true)));
        actions.Add(new RowCardAction("Remove from list (keeps cached files)", "IconClose", () => _ = vm.RemoveAsync(row.Id, false)));
        // A kept torrent cannot be deleted until Keep Download is turned off, so that control is withheld.
        if (!row.KeepDownload) actions.Add(new RowCardAction("Remove and delete cached files…", "IconDelete", () => _ = vm.RemoveAsync(row.Id, true)));
        var status = row.IsComplete ? new StatusPill("Complete", StatusPillStyle.Ok)
            : row.IsPaused ? new StatusPill("Paused", StatusPillStyle.Warn)
            : new StatusPill(row.State.Length == 0 ? "Finding peers" : row.State, StatusPillStyle.Live);
        return new RowCardItem(row.Id, row.Name, row.IsComplete ? "IconCheck" : "IconDownload", row.KeepDownload ? ["Kept"] : [],
            [$"{Myra.App.ViewModels.Format.Bytes(row.BytesDone)} of {Myra.App.ViewModels.Format.Bytes(row.BytesTotal)}",
                "↓ " + Myra.App.ViewModels.Format.Bytes(row.DownloadSpeed) + "/s", $"{row.Peers} peers"],
            status, fraction, actions);
    }

    private void RebuildStreaming(TransfersViewModel vm)
    {
        var row = vm.StreamingRow;
        var transfer = row is null ? null : vm.Transfer(row.Id);
        var key = row is null ? "" : string.Join('|', row.Id, row.State, row.BufferedSeconds.ToString("0"), row.DownloadSpeed, row.Peers, row.KeepDownload,
            transfer!.StreamPercent.ToString("0"), transfer.Downloaded);
        if (key == _streamingKey) return;
        _streamingKey = key;
        StreamingHost.Content = row is null ? null : StreamingCard(vm, row, transfer!);
    }

    /// The Now Streaming panel: a still, the title with a live pill, the verified bar and the stream numbers.
    private Control StreamingCard(TransfersViewModel vm, TorrentTransferRow row, TorrentTransfer transfer)
    {
        var verified = Math.Clamp(transfer.StreamPercent / 100, 0, 1);
        static string Clock(double seconds)
        {
            var total = Math.Max(0, (int)Math.Round(seconds));
            return $"{total / 60}:{total % 60:00}";
        }
        Control Kv(string label, string value) => new StackPanel
        {
            Orientation = Orientation.Horizontal, Spacing = 4,
            Children =
            {
                new TextBlock { Text = label, FontSize = 12, Foreground = Brush("MyraText2Brush") },
                new TextBlock { Text = value, FontSize = 12, FontWeight = FontWeight.SemiBold },
            },
        };
        var still = new Border
        {
            Width = 220, Height = 124, CornerRadius = new CornerRadius(10), Background = LibraryPalette.Gradient(row.Name),
            Child = new TextBlock { Text = row.Name, Foreground = Brushes.White, FontWeight = FontWeight.Bold, FontSize = 13, Margin = new Thickness(10),
                VerticalAlignment = VerticalAlignment.Bottom, TextTrimming = TextTrimming.CharacterEllipsis },
        };
        var titleRow = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
        titleRow.Children.Add(new TextBlock { Text = row.Name, FontSize = 15, FontWeight = FontWeight.Bold, MaxLines = 2, TextWrapping = TextWrapping.Wrap, MaxWidth = 360 });
        titleRow.Children.Add(new StatusPill(row.BufferedSeconds < 5 ? "Buffering" : "Playing", StatusPillStyle.Live) { VerticalAlignment = VerticalAlignment.Center });
        var firstStats = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 18, Margin = new Thickness(0, 4, 0, 10) };
        firstStats.Children.Add(Kv("State", row.State.Length == 0 ? "Starting" : row.State));
        firstStats.Children.Add(Kv("Verified", $"{Math.Round(transfer.StreamPercent):0}%"));
        var buffer = new ProgressBar { Classes = { "slim" }, Minimum = 0, Maximum = 1, Value = verified, ShowProgressText = false, Name = "StreamVerifiedBar" };
        var secondStats = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 18, Margin = new Thickness(0, 8, 0, 0) };
        secondStats.Children.Add(Kv("Buffered ahead", Clock(row.BufferedSeconds)));
        secondStats.Children.Add(Kv("↓", Myra.App.ViewModels.Format.Bytes(row.DownloadSpeed) + "/s"));
        secondStats.Children.Add(Kv("Peers", row.Peers.ToString()));
        secondStats.Children.Add(Kv("Cache", Myra.App.ViewModels.Format.Bytes(transfer.Downloaded)));
        var buttons = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8, Margin = new Thickness(0, 12, 0, 0) };
        if (_main?.Player is { IsClosed: false, Current: not null })
        {
            var back = new Button { Content = "Return to Player", Classes = { "accent" }, Name = "ReturnToPlayerButton" };
            back.Click += (_, _) =>
            {
                if (_main is not null) _main.IsPlayerVisible = true;
            };
            buttons.Children.Add(back);
        }
        var keep = new Button { Content = row.KeepDownload ? "Kept" : "Keep a Copy", IsEnabled = !row.KeepDownload, Name = "KeepCopyButton" };
        keep.Click += (_, _) => _ = vm.KeepAsync(row.Id, true);
        buttons.Children.Add(keep);
        buttons.Children.Add(new TextBlock
        {
            Text = row.KeepDownload ? "Kept after watching." : "Removed from the cache after watching unless you keep a copy.",
            Classes = { "caption" }, VerticalAlignment = VerticalAlignment.Center, TextWrapping = TextWrapping.Wrap, MaxWidth = 280,
        });
        var body = new StackPanel { VerticalAlignment = VerticalAlignment.Center, Children = { titleRow, firstStats, buffer, secondStats, buttons } };
        var grid = new Grid { ColumnDefinitions = new ColumnDefinitions("Auto,*"), ColumnSpacing = 18, Margin = new Thickness(14) };
        grid.Children.Add(still);
        Grid.SetColumn(body, 1);
        grid.Children.Add(body);
        var panel = new StackPanel();
        panel.Children.Add(new SectionHeader("Now Streaming"));
        panel.Children.Add(new Border { Classes = { "panel" }, Child = grid, Name = "NowStreamingCard" });
        return panel;
    }

    private IBrush Brush(string key) => this.TryFindResource(key, ActualThemeVariant, out var value) && value is IBrush brush ? brush : Brushes.Gray;

    private void RebuildChips(TransfersViewModel vm)
    {
        var providers = vm.Providers;
        var key = string.Join('|', providers.Select(p => p.Id + ":" + p.Title));
        if (key != _chipsKey || _chips is null)
        {
            _chipsKey = key;
            _chips = new ChipBar<string>(providers.Select(p => new ChipItem<string>(p.Id, p.Title)), id => id == vm.SelectedProvider,
                id => vm.SelectProviderCommand.Execute(id));
            ChipsHost.Content = _chips;
        }
        _chips.Refresh();
    }

    private void RebuildResults(TransfersViewModel vm)
    {
        var busy = vm.Importing || !vm.Ready;
        var items = vm.DiscoveryResults.Select(item =>
        {
            List<string> meta = [item.Provider];
            if (item.Size is { } size) meta.Add(Myra.App.ViewModels.Format.Bytes(size));
            if (item.Seeders is { } seeders) meta.Add($"{seeders} seeders");
            // Play and Download both fetch the torrent, then open the Play / Download choice.
            void Import()
            {
                if (!vm.Importing && vm.Ready) _ = vm.ImportDiscoveryAsync(item);
            }
            return new RowCardItem(item.Id, item.Title, item.ArchiveId is null ? "IconMovie" : "IconServer", null, meta, null, null,
            [
                new RowCardAction("Play", null, Import, IsTextButton: true),
                new RowCardAction("Download", null, Import, IsTextButton: true),
                new RowCardAction("View source", "IconLink", () => ShellLinks.Open(item.SourceUrl.AbsoluteUri)),
            ]);
        }).ToList();
        var key = busy + "|" + Signature(items);
        if (key == _resultsKey) return;
        _resultsKey = key;
        ResultsHost.Content = items.Count == 0 ? null : new RowCard(items);
    }

    private static string Signature(IEnumerable<RowCardItem> items) => string.Join('\n', items.Select(i =>
        string.Join('|', i.Id, i.Title, i.ThumbnailIcon, string.Join(',', i.Tags ?? []), string.Join(',', i.Meta ?? []), i.Status?.Text,
            i.Progress?.ToString("0.000"), string.Join(',', (i.Actions ?? []).Select(a => a.Title)))));
}
