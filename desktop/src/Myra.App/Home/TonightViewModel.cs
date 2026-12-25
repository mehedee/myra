using System.Globalization;
using CommunityToolkit.Mvvm.ComponentModel;
using CommunityToolkit.Mvvm.Input;
using Myra.App.ViewModels;
using Myra.Core;

namespace Myra.App.HomeUi;

/// Tonight's pick banner (macOS HomeView.tonightBanner). It shows one suggestion from a TonightSession and
/// always carries a reason. Another moves to the next suggestion; Why? lists the reasons; the feedback
/// buttons save thumbs and Not Tonight in personal data.
/// Ranking happens off the UI thread in HomeViewModel; this class only reads the finished session.
public sealed partial class TonightViewModel(HomeViewModel home) : ObservableObject
{
    private TonightSession? _session;

    /// Called on the UI thread with the session that was just ranked (null when there is none) and the
    /// title to resume. An unfinished title takes the plate; without one it shows the pick.
    internal void Update(TonightSession? session, EntertainmentTitle? resume)
    {
        _session = session;
        Resume = resume;
        OnPropertyChanged(string.Empty);
        Thumbs.Refresh();
        AnotherCommand.NotifyCanExecuteChanged();
    }

    /// The end time follows the clock.
    internal void RefreshClock() => OnPropertyChanged(nameof(TimingText));

    public EntertainmentTitle? Resume { get; private set; }
    public bool IsResume => Resume is not null;
    public bool IsPick => Resume is null;

    /// "S1 E2" for the episode being resumed.
    public string EpisodeText =>
        Resume?.ResumeVersion is { Season: { } season, Episode: { } episode } ? $"S{season} E{episode}" : "";
    public bool HasEpisodeText => EpisodeText.Length > 0;
    public double ResumeFraction =>
        Resume?.ResumeVersion is { Duration: > 0 } version ? Math.Clamp(version.ProgressSeconds / version.Duration, 0, 1) : 0;
    public bool HasProgress => ResumeFraction > 0;

    /// "1h 5m left · ends 22:40". Empty when the running time is unknown.
    public string TimingText => Title is { } title && TonightPlanner.Minutes(title) is { } minutes
        ? $"{MyraRecommender.Duration(minutes)}{(title.ResumeVersion is null ? "" : " left")} · ends {TonightLineViewModel.Clock(home.Line.Now().AddMinutes(minutes))}"
        : "";
    public bool HasTiming => TimingText.Length > 0;
    public string DetailsLabel => IsResume && Title?.Kind == EntertainmentKind.Series ? "Episodes" : "More Info";

    /// Re-reads the thumbs without ranking again.
    internal void RefreshFeedback() => Thumbs.Refresh();

    /// The ranking behind the match changed.
    internal void RefreshInsight()
    {
        OnPropertyChanged(nameof(MatchText));
        Thumbs.Refresh();
    }

    private ThumbsViewModel? _thumbs;
    public ThumbsViewModel Thumbs => _thumbs ??= new(() => home.ThumbOf(TitleId), thumb => home.SetThumb(TitleId, thumb));

    public HomeViewModel Home => home;
    public MyraRecommendation? Pick => _session?.Pick;
    /// The plate shows something: a title to resume, or a pick.
    public bool HasPick => Title is not null;
    public EntertainmentTitle? Title => Resume ?? Pick?.Title;
    public string Name => Title?.DisplayName ?? "";
    public string TitleId => Title?.Id ?? "";

    /// "TONIGHT'S PICK · FRIDAY EVENING · ABOUT 2H 40M FREE".
    public string Eyebrow => IsResume ? "PICK UP WHERE YOU LEFT OFF"
        : ("A good one for now" + (string.IsNullOrEmpty(_session?.Headline) ? "" : " · " + _session!.Headline)).ToUpperInvariant();

    /// "2021 · 2h 35m · Science Fiction, Adventure".
    public string Facts => Title is { } title ? TitleFacts.Facts(title) : "";
    public string MatchText => Title is { } title ? TitleFacts.MatchText(home.Match(title)) : "";
    public string Rating => Title?.Metadata is { Rating: > 0 } m ? "★ " + m.Rating.ToString("0.0", CultureInfo.CurrentCulture) : "";
    public string Certification => Title?.Metadata?.Certification ?? "";
    public bool HasCertification => Certification.Length > 0;
    public string Tagline => Title?.Metadata?.Tagline ?? "";
    public bool HasTagline => Tagline.Length > 0;
    public string Plot => Title?.Metadata?.Overview ?? "";
    public bool HasPlot => Plot.Length > 0;
    public bool HasTrailer => Title?.Metadata?.TrailerUrl is not null;

    /// The reasons behind the pick. Never empty: a pick without a reason shows the fallback sentence.
    public IReadOnlyList<string> Reasons => IsResume ? ["Continue where you left off"]
        : Pick is { Reasons.Count: > 0 } pick ? pick.Reasons : [TonightSession.WhyFallback];

    /// The banner line: the first two reasons.
    public string Reason => string.Join(" · ", Reasons.Take(2));

    public string WhyHeading => $"Why {Name}?";
    public string WhyFootnote => TonightSession.WhyFootnote;
    public string PlayLabel => Title?.ResumeVersion is null ? "Play" : "Resume";
    public IReadOnlyList<ArtworkCandidate> Backdrop => Title is { } title ? ArtworkResolver.BackdropCandidates(title) : [];
    public bool CanShowAnother => IsPick && _session?.CanShowAnother == true;

    [RelayCommand]
    private Task PlayAsync() => Title is { } title ? home.PlayTitleAsync(title) : Task.CompletedTask;

    [RelayCommand(CanExecute = nameof(CanShowAnother))]
    private void Another() => home.ShowAnotherPick();

    [RelayCommand] private void NotTonight() => home.NotTonight(TitleId);

    [RelayCommand]
    private void Trailer()
    {
        if (Title is { } title) home.OpenTrailer(title);
    }

    [RelayCommand] private Task DetailsAsync() => Title is { } title ? home.ShowDetailsAsync(title) : Task.CompletedTask;
}
