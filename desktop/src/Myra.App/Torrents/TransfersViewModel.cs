using Avalonia.Platform.Storage;
using Avalonia.Threading;
using CommunityToolkit.Mvvm.ComponentModel;
using CommunityToolkit.Mvvm.Input;
using Myra.App.Services;
using Myra.App.ViewModels;
using Myra.Core;
using Myra.Core.Torrents;

namespace Myra.App.Torrents;

public enum TransfersTab
{
    Transfers,
    Discover,
}

/// One file of a torrent in the Play / Download choice. Episodes show "Season 1 · Episode 2" (macOS TorrentAddSheet).
public sealed class TorrentFileChoice(TorrentFile file)
{
    public TorrentFile File { get; } = file;
    public int Index => File.Index;
    public string Title => File.Episode is { } episode ? $"Season {episode.Season} · Episode {episode.Number}" : File.Name;
    public string Path => File.Path;
    public string Size => TorrentFormat.Bytes(File.Size);
}

/// View state of the Transfers page (macOS TorrentsView and TorrentController): the one-time consent sheet, the add
/// bar, discovery, the transfer list and the Play / Download choice. Everything here wraps <see cref="TorrentService"/>,
/// which never throws: failures arrive in <see cref="Error"/>. The service raises Changed on a worker thread, so the
/// view model coalesces the notifications onto the UI thread.
public sealed partial class TransfersViewModel : ObservableObject
{
    private readonly MainViewModel _main;
    private int _refreshPending;
    private bool _loading;
    private bool _reviewing;
    private string? _localError;
    private TorrentDiscoveryItem? _pendingDiscovery;
    private TorrentIdentity? _serviceSelecting;
    private TorrentIdentity? _sheet;
    private TorrentIdentity? _sheetFilesFor;
    private IReadOnlyList<TorrentFileChoice> _sheetFiles = [];

    public TransfersViewModel(MainViewModel main, TorrentService service)
    {
        _main = main;
        Service = service;
        service.Changed += (_, _) => RequestRefresh();
        service.Discovery.Changed += (_, _) => RequestRefresh();
        PlayHandler = main.PlayTorrentAsync;
        PickTorrentFile = PickTorrentFileFromWindowAsync;
    }

    public TorrentService Service { get; }

    /// Opens the stream in the player. Checks replace it to see the playback without libVLC.
    public Func<TorrentPlayback, Task> PlayHandler { get; set; }

    /// Asks the user for a .torrent file. Checks replace it.
    public Func<Task<string?>> PickTorrentFile { get; set; }

    /// Asks the page to focus the link field (Open Torrent Link).
    public event Action? FocusLinkRequested;

    /// Raised on the UI thread after every refresh. Pages rebuild their lists from it.
    public event Action? Updated;

    [ObservableProperty] private TransfersTab _tab = TransfersTab.Transfers;
    [ObservableProperty] [NotifyPropertyChangedFor(nameof(CanAddLink))] private string _linkText = "";
    [ObservableProperty] [NotifyPropertyChangedFor(nameof(CanChoose))] private int? _selectedFileIndex;
    [ObservableProperty] private bool _keepAfterWatching;

    // ---------- Loading ----------

    /// Opens the torrent storage. Contacts no peer, tracker or server.
    public async Task EnsureLoadedAsync()
    {
        if (Service.Ready || _loading) return;
        _loading = true;
        try
        {
            await Service.LoadAsync();
        }
        finally
        {
            _loading = false;
        }
        Refresh();
    }

    // ---------- State ----------

    public bool Ready => Service.Ready;
    public bool HasConsent => Service.HasConsent;
    public bool Importing => Service.Importing;
    public string? Notice => Service.Notice;
    public bool HasNotice => Notice is { Length: > 0 };
    public string? Error => Service.LastError ?? _localError;
    public bool HasError => Error is { Length: > 0 };
    public bool CanAddLink => Ready && LinkText.Trim().Length > 0;
    public bool IsTransfersTab => Tab == TransfersTab.Transfers;
    public bool IsDiscoverTab => Tab == TransfersTab.Discover;

    public IReadOnlyList<TorrentTransferRow> Rows => Service.Rows;
    public TorrentTransferRow? StreamingRow => Service.StreamingRow;

    /// The rows of the Active list: everything but the streaming transfer, narrowed by the toolbar search.
    public IReadOnlyList<TorrentTransferRow> ActiveRows
    {
        get
        {
            var query = _main.TransfersSearchText.Trim();
            return Rows.Where(r => !r.IsStreaming && (query.Length == 0 || r.Name.Contains(query, StringComparison.CurrentCultureIgnoreCase))).ToList();
        }
    }

    public bool ShowEmpty => Rows.Count == 0;

    /// Transfers that are neither finished nor paused. The sidebar badge shows this count.
    public int ActiveCount => Rows.Count(r => !r.IsComplete && !r.IsPaused);

    public TorrentJob? Job(string id) => Service.Jobs.FirstOrDefault(j => j.Id == id);
    public TorrentTransfer Transfer(string id) => Service.Transfers.GetValueOrDefault(id) ?? new TorrentTransfer();

    // ---------- Consent ----------

    /// The one-time privacy notice. It shows when a link waits for consent, or from Settings (Review).
    public bool ConsentSheetVisible => Service.ConsentRequest is not null || _pendingDiscovery is not null || _reviewing;
    public string ConsentNotice => TorrentConsent.Notice;
    public bool ConsentCanGrant => !HasConsent;
    public bool ConsentCanWithdraw => HasConsent;

    public string ConsentStatus => Service.ConsentGrantedAt is { } at ? $"Accepted {at.ToLocalTime():d MMM yyyy, HH:mm}." : TorrentConsent.NotAccepted;

    [RelayCommand]
    private async Task GrantConsentAsync()
    {
        var discovery = _pendingDiscovery;
        _pendingDiscovery = null;
        _reviewing = false;
        await Service.GrantConsentAsync();
        if (discovery is not null) await ImportDiscoveryAsync(discovery);
        OpenSheetFromService();
        Refresh();
    }

    [RelayCommand]
    private void DeclineConsent()
    {
        _pendingDiscovery = null;
        _reviewing = false;
        Service.DeclineConsent();
        Refresh();
    }

    [RelayCommand]
    private async Task WithdrawConsentAsync()
    {
        _reviewing = false;
        await Service.WithdrawConsentAsync();
        Refresh();
    }

    [RelayCommand]
    private void ReviewConsent()
    {
        _reviewing = true;
        Refresh();
    }

    [RelayCommand]
    private void DoneConsent()
    {
        _reviewing = false;
        Refresh();
    }

    // ---------- Add bar and import ----------

    /// Magnet link or local .torrent path from the add bar.
    [RelayCommand]
    private async Task AddLinkAsync()
    {
        var value = LinkText.Trim();
        if (value.Length == 0) return;
        ClearMessages();
        await EnsureLoadedAsync();
        var kind = await Service.OpenLinkAsync(Resolve(value));
        if (kind == TorrentLinkKind.Ignored) _localError = "Paste a magnet link, or choose a .torrent file.";
        else if (Service.LastError is null) LinkText = "";
        OpenSheetFromService();
        Refresh();
    }

    [RelayCommand]
    private async Task ImportFileAsync()
    {
        _main.Section = ShellSection.Transfers;
        string? path;
        try
        {
            path = await PickTorrentFile();
        }
        catch (Exception error)
        {
            _localError = "The file picker could not open: " + error.Message;
            Refresh();
            return;
        }
        if (path is null) return;
        ClearMessages();
        await EnsureLoadedAsync();
        await Service.ImportTorrentFileAsync(path);
        OpenSheetFromService();
        Refresh();
    }

    /// Magnet and .torrent links from the command line, a drop or a command. Other links change nothing.
    public async Task<TorrentLinkKind> OpenLinkAsync(string link)
    {
        var target = Resolve(link);
        if (!IsTorrentLink(link)) return TorrentLinkKind.Ignored;
        _main.Section = ShellSection.Transfers;
        ClearMessages();
        await EnsureLoadedAsync();
        var kind = await Service.OpenLinkAsync(target);
        OpenSheetFromService();
        Refresh();
        return kind;
    }

    /// Focuses the add bar (Open Torrent Link).
    public void FocusLink()
    {
        _main.Section = ShellSection.Transfers;
        Tab = TransfersTab.Transfers;
        FocusLinkRequested?.Invoke();
        _ = EnsureLoadedAsync();
    }

    /// True for a magnet link or a local .torrent file.
    public static bool IsTorrentLink(string text) => TorrentLinkRouter.Route(Resolve(text)).Kind != TorrentLinkKind.Ignored;

    /// A relative path that exists becomes a full path, which the link router requires.
    private static string Resolve(string text)
    {
        var value = text.Trim().Trim('"');
        try
        {
            return !value.Contains("://", StringComparison.Ordinal) && !value.StartsWith("magnet:", StringComparison.OrdinalIgnoreCase) && File.Exists(value)
                ? Path.GetFullPath(value)
                : value;
        }
        catch (Exception)
        {
            return value;
        }
    }

    private async Task<string?> PickTorrentFileFromWindowAsync()
    {
        if (_main.Windows?.OwnerWindow is not { } owner) return null;
        var files = await owner.StorageProvider.OpenFilePickerAsync(new FilePickerOpenOptions
        {
            Title = "Import a .torrent file",
            AllowMultiple = false,
            FileTypeFilter = [new FilePickerFileType("Torrent files") { Patterns = ["*.torrent"] }],
        });
        return files.FirstOrDefault()?.TryGetLocalPath();
    }

    private void ClearMessages()
    {
        _localError = null;
        Service.ClearError();
    }

    [RelayCommand]
    private void DismissError()
    {
        _localError = null;
        Service.ClearError();
        Refresh();
    }

    [RelayCommand]
    private void DismissNotice() => Service.ClearNotice();

    // ---------- Tabs and discovery ----------

    [RelayCommand]
    private void ShowTab(TransfersTab tab) => Tab = tab;

    partial void OnTabChanged(TransfersTab value)
    {
        OnPropertyChanged(nameof(IsTransfersTab));
        OnPropertyChanged(nameof(IsDiscoverTab));
        // The tab control on the page follows a tab chosen from code (Open Torrent Link, a new link).
        Updated?.Invoke();
    }

    public TorrentDiscovery Discovery => Service.Discovery;

    public string DiscoveryQuery
    {
        get => Discovery.Query;
        set
        {
            if (Discovery.Query == value) return;
            Discovery.Query = value ?? "";
            OnPropertyChanged();
        }
    }

    public string SelectedProvider => Discovery.SelectedProvider;
    public IReadOnlyList<TorrentDiscoveryItem> DiscoveryResults => Discovery.Results;
    public IReadOnlyList<string> DiscoveryFailures => Discovery.Failures;
    public bool DiscoverySearching => Discovery.Searching;
    public bool DiscoveryHasMore => Discovery.HasMore;
    public string? DiscoveryError => Discovery.Error;
    public bool HasDiscoveryError => DiscoveryError is { Length: > 0 };
    public bool DiscoveryEmpty => DiscoveryResults.Count == 0 && !DiscoverySearching;

    /// Provider chips: the two built-in sources, then "All Sources" and each Torznab source once one is added.
    public IReadOnlyList<(string Id, string Title)> Providers
    {
        get
        {
            List<(string, string)> items = [(TorrentDiscovery.OpenProvider, "Open Movies"), (TorrentDiscovery.ArchiveProvider, "Internet Archive")];
            var sources = Discovery.Sources;
            if (sources.Count > 0)
            {
                items.Add((TorrentDiscovery.AllProviders, "All Sources"));
                items.AddRange(sources.Select(s => (s.Id.ToString(), s.Name)));
            }
            return items;
        }
    }

    [RelayCommand]
    private Task SearchAsync() => Discovery.Search();

    [RelayCommand]
    private Task LoadMoreAsync() => Discovery.Search(more: true);

    [RelayCommand]
    private void CancelSearch()
    {
        Discovery.Cancel();
        Refresh();
    }

    [RelayCommand]
    private Task SelectProviderAsync(string provider)
    {
        if (provider == Discovery.SelectedProvider) return Task.CompletedTask;
        Discovery.SelectedProvider = provider;
        Discovery.Cancel();
        return Discovery.Search();
    }

    [RelayCommand]
    private void CancelImport() => Service.CancelImport();

    /// Play and Download on a discovery result both fetch the torrent and open the Play / Download choice.
    /// Fetching a torrent file is network use, so the consent sheet comes first.
    public async Task ImportDiscoveryAsync(TorrentDiscoveryItem item)
    {
        await EnsureLoadedAsync();
        if (Service.Importing || !Service.Ready) return;
        ClearMessages();
        if (!Service.HasConsent)
        {
            _pendingDiscovery = item;
            Refresh();
            return;
        }
        await Service.ImportDiscoveryAsync(item);
        OpenSheetFromService();
        Refresh();
    }

    /// After a link or import the service names the torrent to choose from. Opening the choice again for the same
    /// torrent is a new request, so the sheet follows the service here and not only when its value changes.
    private void OpenSheetFromService()
    {
        if (Service.SelectingJob is { } id && !ConsentSheetVisible) _sheet = id;
    }

    // ---------- Play / Download choice ----------

    /// The torrent whose files the Play / Download choice shows.
    public TorrentIdentity? SheetIdentity => _sheet;

    public TorrentJob? SheetJob => _sheet is { } id ? Job(id.RawValue) : null;
    public bool SheetVisible => SheetJob is not null && !ConsentSheetVisible;
    public string SheetTitle => SheetJob?.Name ?? "Magnet link";
    public IReadOnlyList<TorrentFileChoice> SheetFiles => _sheetFiles;
    public bool SheetResolving => SheetJob is not null && SheetFiles.Count == 0;
    public bool SheetHasFiles => SheetFiles.Count > 0;
    public bool CanChoose => SheetVisible && HasConsent && SelectedFileIndex is { } index && SheetFiles.Any(f => f.Index == index);

    public string SheetState
    {
        get
        {
            var state = _sheet is { } id ? Transfer(id.RawValue).State : "";
            return state.Length == 0 || SheetResolving && state.StartsWith("Paused", StringComparison.Ordinal) ? "Resolving metadata…" : state;
        }
    }

    [RelayCommand]
    private void SelectFile(TorrentFileChoice? file) => SelectedFileIndex = file?.Index;

    [RelayCommand]
    private void CloseSheet()
    {
        _sheet = null;
        Refresh();
    }

    /// Opens the choice for a saved transfer ("Choose Video…").
    public void ChooseVideo(string id)
    {
        if (Job(id) is null) return;
        _sheet = TorrentIdentity.Parse(id);
        Tab = TransfersTab.Transfers;
        Refresh();
    }

    /// Play Now: stream the chosen file in the player. Keep after watching decides whether the cache stays.
    [RelayCommand]
    private async Task PlayNowAsync()
    {
        if (!CanChoose || _sheet is not { } id || SelectedFileIndex is not { } index) return;
        ClearMessages();
        await Service.SetKeepAsync(id, KeepAfterWatching);
        var playback = await Service.PlayAsync(id, index);
        if (playback is null)
        {
            Refresh();
            return;
        }
        _sheet = null;
        Refresh();
        await PlayHandler(playback);
    }

    /// Download: keep the chosen file in the cache and copy it to the download folder when it completes.
    [RelayCommand]
    private async Task DownloadAsync()
    {
        if (!CanChoose || _sheet is not { } id || SelectedFileIndex is not { } index) return;
        ClearMessages();
        if (await Service.DownloadAsync(id, index))
        {
            _sheet = null;
            _main.ShowToast("Download started. The file is saved to your download folder when it completes.");
        }
        Refresh();
    }

    // ---------- Transfer controls ----------

    public Task PauseAsync(string id) => Service.PauseAsync(TorrentIdentity.Parse(id));
    public Task ResumeAsync(string id) => Service.ResumeAsync(TorrentIdentity.Parse(id));
    public Task CancelAsync(string id) => Service.CancelAsync(TorrentIdentity.Parse(id));
    public Task KeepAsync(string id, bool keep) => Service.SetKeepAsync(TorrentIdentity.Parse(id), keep);

    /// Removes the transfer. With deleteData the cache folder goes too, after a confirmation. Keep Download blocks that.
    public async Task RemoveAsync(string id, bool deleteData)
    {
        if (deleteData && _main.Confirm is { } confirm
            && !await confirm("Remove this torrent and delete its cached files? Cancel the transfer and turn off Keep Download first. Files in your library are never removed."))
            return;
        ClearMessages();
        await Service.RemoveAsync(TorrentIdentity.Parse(id), deleteData);
        Refresh();
    }

    [RelayCommand]
    private async Task ClearUnusedCacheAsync()
    {
        ClearMessages();
        await EnsureLoadedAsync();
        await Service.ClearUnusedCacheAsync();
        _main.ShowToast("Unused torrent cache cleared.");
        Refresh();
    }

    // ---------- Refresh ----------

    private void RequestRefresh()
    {
        if (Interlocked.Exchange(ref _refreshPending, 1) != 0) return;
        Dispatcher.UIThread.Post(() =>
        {
            Volatile.Write(ref _refreshPending, 0);
            Refresh();
        });
    }

    /// Reads the service again and tells the bindings. Runs on the UI thread.
    public void Refresh()
    {
        // The service picks the torrent to choose from after a link resolves; a row's Choose Video picks it locally.
        if (Service.SelectingJob != _serviceSelecting)
        {
            _serviceSelecting = Service.SelectingJob;
            if (_serviceSelecting is not null && !ConsentSheetVisible) _sheet = _serviceSelecting;
        }
        if (_sheet is not null && Job(_sheet.RawValue) is null) _sheet = null;
        SyncSheetFiles();
        _main.TransfersActiveCount = ActiveCount;
        OnPropertyChanged(string.Empty);
        Updated?.Invoke();
    }

    private void SyncSheetFiles()
    {
        var job = SheetJob;
        var files = job is null ? [] : TorrentFile.PlaybackOrder(job.Files).Select(f => new TorrentFileChoice(f)).ToList();
        if (job?.Identity != _sheetFilesFor || !files.Select(f => f.Index).SequenceEqual(_sheetFiles.Select(f => f.Index)))
        {
            var opening = files.Count > 0 && (_sheetFiles.Count == 0 || job?.Identity != _sheetFilesFor);
            _sheetFilesFor = job?.Identity;
            _sheetFiles = files;
            if (opening || SelectedFileIndex is not { } selected || files.All(f => f.Index != selected))
            {
                SelectedFileIndex = job is null ? null : TorrentFile.DefaultSelection(job.Files)?.Index;
                if (opening && job is not null) KeepAfterWatching = job.KeepDownload;
            }
        }
        else if (job is not null && SelectedFileIndex is null && files.Count > 0)
        {
            SelectedFileIndex = TorrentFile.DefaultSelection(job.Files)?.Index;
        }
        if (job is null) SelectedFileIndex = null;
    }
}
