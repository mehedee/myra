using System.Globalization;
using CommunityToolkit.Mvvm.ComponentModel;
using Myra.Core;

namespace Myra.App.ViewModels;

/// One release of a movie or an episode, with what the page says about it.
public sealed record ReleaseRow(EntertainmentVersion Version, bool IsRecommended, bool IsSelected, bool IsLastPlayed, bool IsAvailable)
{
    public string Id => Version.Id;
    public string QualityText => Version.Quality.Length == 0 ? "Quality / encoding unknown" : Version.Quality;
    public string Resolution => BestVersionPicker.Height(Version) is var height && height > 0 ? height == 2160 ? "4K" : height + "p" : "Unknown quality";
    public string SizeText => Version.Media.Entry.Size is { } size ? Format.Bytes(size) : "Size unknown";
    public string Heading => $"{Resolution} · {SizeText}";
    public string Name => Version.Media.Entry.Name;
    public string SourceText => $"Source: {Version.Media.CategoryName} • {SizeText}";
    public string RelativePath => Version.Media.RelativePath;
    public bool IsLocal => Version.Media.Entry.Url.IsFile;
    public bool CanDownload => !IsLocal;
    public bool CanResume => Version.ProgressSeconds >= 5 && !SeriesOutline.IsFinished(Version);
    public string ProgressText => Version.ProgressSeconds >= 5
        ? $"Saved progress: {(int)(Version.ProgressSeconds / 60)} min {(int)(Version.ProgressSeconds % 60)} sec" : "";
    public int? MinutesLeft => CanResume && Version.Duration > 0
        ? Math.Max(1, (int)Math.Round((Version.Duration - Version.ProgressSeconds) / 60)) : null;
}

/// A title page inside the window. Facts and actions come from <see cref="DetailViewModel"/>; this adds the
/// selected movie release and the series' seasons and episodes.
public sealed partial class TitlePageViewModel : ObservableObject, IDisposable
{
    /// The season number of the files that carry no episode number.
    public const int OtherFiles = -1;

    private readonly MainViewModel _main;
    private string? _selectedRelease;
    private bool _seasonChosen;
    private readonly CancellationTokenSource _closed = new();

    public TitlePageViewModel(MainViewModel main, DetailViewModel details)
    {
        _main = main;
        Details = details;
        TitleId = details.Title.Id;
        Outline = new SeriesOutline(details.Title);
        ShowNextUp();
        details.PropertyChanged += (_, e) =>
        {
            // The library or personal data changed: the details raise everything at once.
            if (string.IsNullOrEmpty(e.PropertyName)) Rebuild();
        };
        if (IsSeries) _ = LoadSeriesDetailsAsync();
    }

    public DetailViewModel Details { get; }
    public string TitleId { get; }
    private EntertainmentTitle Title => Details.Title;
    public bool IsSeries => Title.Kind == EntertainmentKind.Series;

    /// The title left the library while its page was open (removed source, corrected match).
    public bool IsMissing => _main.Entertainment.Catalogue is { Count: > 0 } library && library.All(t => t.Id != TitleId);

    /// The page redraws its lists.
    public event Action? Changed;

    private async Task LoadSeriesDetailsAsync()
    {
        try
        {
            await _main.Entertainment.RefreshSeriesDetailsIfNeededAsync(TitleId, _closed.Token);
        }
        catch (Exception) when (_closed.IsCancellationRequested)
        {
            // The page is gone: nothing to show.
        }
        catch (Exception error)
        {
            // The page keeps what it has; numbers stand in for the missing episode names.
            Details.Message = "Myra could not get the episode names: " + error.Message;
        }
    }

    private void Rebuild()
    {
        Outline = new SeriesOutline(Title);
        if (!_seasonChosen) ShowNextUp();
        else if (!HasPart(Season)) ShowNextUp();
        Changed?.Invoke();
    }

    private bool HasPart(int number) => number == OtherFiles ? Outline.OtherFiles.Count > 0 : Outline.SeasonNumbered(number) is not null;

    public string FactsLine
    {
        get
        {
            var metadata = Title.Metadata;
            var parts = new List<string?>
            {
                metadata is { Rating: > 0 } ? "★ " + metadata.Rating.ToString("0.0", CultureInfo.CurrentCulture) : null,
                DiscoveryEngine.ReleaseYear(Title)?.ToString(CultureInfo.InvariantCulture),
                IsSeries ? null : metadata?.Genres.FirstOrDefault(),
                metadata?.Language is { Length: > 0 } code ? CatalogueViewModel.LanguageName(code) : null,
            };
            if (IsSeries)
            {
                var seasons = Outline.Seasons.Count;
                var episodes = Outline.Playable.Count + (Outline.Specials?.Available ?? 0);
                if (seasons > 0) parts.Add($"{seasons} {(seasons == 1 ? "season" : "seasons")}");
                if (episodes > 0) parts.Add($"{episodes} {(episodes == 1 ? "episode" : "episodes")}");
            }
            else parts.Add(Details.FactsText);
            return string.Join(" · ", parts.Where(p => !string.IsNullOrEmpty(p)));
        }
    }

    private ReleaseRow Row(EntertainmentVersion version, string? recommended, string? selected) => new(
        version, version.Id == recommended, version.Id == selected,
        version.Id == DetailViewModel.LastPlayedId(Title, _main.Entertainment.Personal),
        !version.Media.Entry.Url.IsFile || File.Exists(version.Media.Entry.Url.LocalPath));

    public IReadOnlyList<ReleaseRow> Rows(IReadOnlyList<EntertainmentVersion> versions)
    {
        var best = _main.Entertainment.BestVersion(Title.Id, versions)?.Version.Id;
        var selected = IsSeries ? null : Selected?.Id;
        return BestVersionPicker.Ranked(versions).Select(v => Row(v, versions.Count > 1 ? best : null, selected)).ToList();
    }

    // ---------- Movie ----------

    /// The release Play and Download use: the chosen one, else the best.
    public EntertainmentVersion? Selected => Title.Versions.FirstOrDefault(v => v.Id == _selectedRelease)
        ?? _main.Entertainment.BestVersion(Title.Id, Title.Versions)?.Version;

    public ReleaseRow? SelectedRow => Selected is { } version ? Row(version, null, version.Id) : null;

    public void Select(string versionId)
    {
        _selectedRelease = versionId;
        Changed?.Invoke();
    }

    // ---------- Play ----------

    private EntertainmentVersion? MovieResume => Title.ResumeVersion;

    /// What the main button says.
    public string PrimaryLabel
    {
        get
        {
            if (!IsSeries)
            {
                if (MovieResume is { } resume)
                {
                    var row = Row(resume, null, null);
                    return "Resume " + row.Resolution + (row.MinutesLeft is { } left ? $" · {left}m left" : "");
                }
                return SelectedRow is { } chosen ? "Play " + chosen.Heading : "Play";
            }
            if (Outline.NextUp is { } next)
                return next.Progress is not null ? $"Resume {next.Code} · {next.MinutesLeft}m left" : $"Play {next.Code}";
            return Title.ResumeVersion is null ? "Play" : "Resume";
        }
    }

    public Task PlayPrimaryAsync()
    {
        if (!IsSeries) return MovieResume is { } resume ? _main.ResumeVersionAsync(resume) : PlaySelectedAsync();
        if (Outline.NextUp is { } next) return PlayEpisodeAsync(next);
        var file = Title.ResumeVersion ?? Outline.OtherFiles.FirstOrDefault() ?? Title.Versions.FirstOrDefault();
        return file is null ? Task.CompletedTask : PlayAsync(file);
    }

    /// "Start over" is offered beside Resume.
    public bool CanStartOver => !IsSeries && MovieResume is not null;

    public Task PlaySelectedAsync(bool fromStart = false) =>
        Selected is { } version ? PlayAsync(version, fromStart) : Task.CompletedTask;

    public Task PlayEpisodeAsync(SeriesOutline.Entry entry)
    {
        if (entry.IsMissing) return Task.CompletedTask;
        var version = entry.Progress is not null ? entry.Played!
            : _main.Entertainment.BestVersion(Title.Id, entry.Versions)!.Version;
        return PlayAsync(version);
    }

    /// Resumes a part-watched file, else starts it.
    public Task PlayAsync(EntertainmentVersion version, bool fromStart = false) =>
        !fromStart && version.ProgressSeconds >= 5 && !SeriesOutline.IsFinished(version)
            ? _main.ResumeVersionAsync(version)
            : _main.StartTitleAsync(Title with { Versions = [version] }, resume: false);

    public async Task DownloadAsync(EntertainmentVersion version)
    {
        if (version.Media.Entry.Url.IsFile) return;
        var group = GlobalDownloadManifestBuilder.Groups([version.Media]).Single();
        await _main.Downloads.DownloadManifestAsync(version.Media.Entry.Name, group.Manifest);
    }

    public async Task CopyLinkAsync(EntertainmentVersion version)
    {
        if (_main.CopyText is null) return;
        // A source address may carry a user name and password; the clipboard never gets them.
        var link = new UriBuilder(version.Media.Entry.Url) { UserName = "", Password = "" }.Uri;
        await _main.CopyText(link.AbsoluteUri);
        _main.ShowToast("Link copied");
    }

    /// A "More Like This" poster opens its own page, so Back returns to this one.
    public Task ShowAsync(EntertainmentTitle title) => _main.ShowDetailsAsync(title);

    public void AlwaysUse(string quality) => _main.Entertainment.SetTitleQuality(Title.Id, quality);

    // ---------- Series ----------

    public SeriesOutline Outline { get; private set; }
    /// The season shown: 0 is Specials, <see cref="OtherFiles"/> the unnumbered files.
    public int Season { get; private set; }
    public int Range { get; private set; }
    /// The episode the page scrolls to.
    public int? TargetEpisode { get; private set; }

    /// Seasons, then Specials, then Other Files.
    public IReadOnlyList<int> Parts
    {
        get
        {
            var parts = Outline.Seasons.Select(s => s.Number).ToList();
            if (Outline.Specials is not null) parts.Add(0);
            if (Outline.OtherFiles.Count > 0) parts.Add(OtherFiles);
            return parts;
        }
    }

    public static string PartTitle(int number) => number switch
    {
        OtherFiles => "Other Files",
        0 => "Specials",
        _ => $"Season {number}",
    };

    private void ShowNextUp()
    {
        TargetEpisode = null;
        if (Outline.NextUp is { } next)
        {
            Season = next.Season;
            Range = SeriesOutline.RangeIndex(next.Number, Outline.SeasonNumbered(next.Season)!);
            if (next.Progress is not null || next.Number > 1) TargetEpisode = next.Number;
        }
        else
        {
            Season = OtherFiles;
            Range = 0;
        }
    }

    public void ShowSeason(int number)
    {
        if (!HasPart(number)) return;
        _seasonChosen = true;
        Season = number;
        Range = 0;
        TargetEpisode = null;
        Changed?.Invoke();
    }

    /// The previous or next part.
    public void StepSeason(int offset)
    {
        var parts = Parts;
        var index = parts.ToList().IndexOf(Season) + offset;
        if (index >= 0 && index < parts.Count) ShowSeason(parts[index]);
    }

    public void ShowRange(int index)
    {
        _seasonChosen = true;
        Range = index;
        TargetEpisode = null;
        Changed?.Invoke();
    }

    public void Show(SeriesOutline.Entry entry)
    {
        if (Outline.SeasonNumbered(entry.Season) is not { } season) return;
        _seasonChosen = true;
        Season = entry.Season;
        Range = SeriesOutline.RangeIndex(entry.Number, season);
        TargetEpisode = entry.Number;
        Changed?.Invoke();
    }

    /// "Go to episode": false when nothing matches.
    public bool GoTo(string text)
    {
        if (Outline.Find(text, Season) is not { } entry) return false;
        Show(entry);
        return true;
    }

    public SeriesOutline.Season? CurrentSeason => Season == OtherFiles ? null : Outline.SeasonNumbered(Season);

    public IReadOnlyList<SeriesOutline.Entry> Episodes =>
        CurrentSeason is { IsMissing: false } season ? SeriesOutline.Entries(season, Range) : [];

    public string EpisodeDetail(SeriesOutline.Entry entry)
    {
        var parts = new List<string?> { entry.Overall is { } overall && overall != entry.Number ? $"{overall} overall" : null };
        if (entry.IsMissing) parts.Add("Not in your library");
        else
        {
            if (entry.Progress is not null) parts.Add($"Continue · {entry.MinutesLeft}m left");
            else if (entry.IsFinished || Details.IsWatched) parts.Add("Watched");
            if (entry.Info?.Minutes is { } minutes) parts.Add($"{minutes}m");
            if (entry.Versions.Any(_main.Entertainment.HasNewEpisode)) parts.Add("New");
        }
        return string.Join(" · ", parts.Where(p => p is not null));
    }

    /// Stops a TMDB request that is still running for this page.
    public void CancelRequests() => _closed.Cancel();

    public void Dispose()
    {
        CancelRequests();
        Details.Dispose();
    }
}

public sealed partial class DetailViewModel
{
    public bool IsWatched => Personal.Watched.Contains(Title.Id);
}
