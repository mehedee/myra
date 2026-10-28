using System.Globalization;
using CommunityToolkit.Mvvm.ComponentModel;
using CommunityToolkit.Mvvm.Input;
using Myra.App.ViewModels;
using Myra.Core;

namespace Myra.App.HomeUi;

/// Tonight's pick banner (macOS HomeView.tonightBanner). It shows one suggestion from a TonightSession and
/// always carries a reason. Another moves to the next suggestion; Why? lists the reasons; the feedback
/// buttons save More Like This, Less Like This and Not Tonight in personal data.
/// Ranking happens off the UI thread in HomeViewModel; this class only reads the finished session.
public sealed partial class TonightViewModel(HomeViewModel home) : ObservableObject
{
    private TonightSession? _session;

    /// Called on the UI thread with the session that was just ranked (null when there is none).
    internal void Update(TonightSession? session)
    {
        _session = session;
        OnPropertyChanged(string.Empty);
        AnotherCommand.NotifyCanExecuteChanged();
    }

    /// Re-reads the feedback state (liked, disliked) without ranking again.
    internal void RefreshFeedback()
    {
        OnPropertyChanged(nameof(IsLiked));
        OnPropertyChanged(nameof(IsDisliked));
        OnPropertyChanged(nameof(LikeLabel));
    }

    public HomeViewModel Home => home;
    public MyraRecommendation? Pick => _session?.Pick;
    public bool HasPick => Pick is not null;
    public EntertainmentTitle? Title => Pick?.Title;
    public string Name => Title?.DisplayName ?? "";
    public string TitleId => Title?.Id ?? "";

    /// "TONIGHT'S PICK · FRIDAY EVENING · ABOUT 2H 40M FREE".
    public string Eyebrow => ("Tonight's pick" + (string.IsNullOrEmpty(_session?.Headline) ? "" : " · " + _session!.Headline)).ToUpperInvariant();

    /// "2021 · Science Fiction · Adventure · 2h 35m · ★ 8.2": year (or kind), two genres, runtime, rating.
    public string Facts
    {
        get
        {
            if (Title is not { } title) return "";
            var facts = new List<string> { title.Year ?? (title.Kind == EntertainmentKind.Series ? "Series" : "Movie") };
            if (title.Metadata is { } metadata) facts.AddRange(metadata.Genres.Take(2));
            if (AiContext.Runtime(title) is { } minutes) facts.Add(MyraRecommender.Duration(minutes));
            if (title.Metadata is { Rating: > 0 } rated) facts.Add("★ " + rated.Rating.ToString("0.0", CultureInfo.CurrentCulture));
            return string.Join(" · ", facts);
        }
    }

    /// The reasons behind the pick. Never empty: a pick without a reason shows the fallback sentence.
    public IReadOnlyList<string> Reasons => Pick is { Reasons.Count: > 0 } pick ? pick.Reasons : [TonightSession.WhyFallback];

    /// The banner line: the first two reasons.
    public string Reason => string.Join(" · ", Reasons.Take(2));

    public string WhyHeading => $"Why {Name}?";
    public string WhyFootnote => TonightSession.WhyFootnote;
    public string PlayLabel => Title?.ResumeVersion is null ? "Play" : "Resume";
    public IReadOnlyList<ArtworkCandidate> Backdrop => Title is { } title ? ArtworkResolver.BackdropCandidates(title) : [];
    public bool CanShowAnother => _session?.CanShowAnother == true;
    public bool IsLiked => home.Feedback?.Liked.Contains(TitleId) == true;
    public bool IsDisliked => home.Feedback?.Disliked.Contains(TitleId) == true;
    public string LikeLabel => "More Like This";

    [RelayCommand]
    private Task PlayAsync() => Title is { } title ? home.PlayTitleAsync(title) : Task.CompletedTask;

    [RelayCommand(CanExecute = nameof(CanShowAnother))]
    private void Another() => home.ShowAnotherPick();

    [RelayCommand] private void Like() => home.React(MyraReaction.Like, TitleId);
    [RelayCommand] private void Dislike() => home.React(MyraReaction.Dislike, TitleId);
    [RelayCommand] private void NotTonight() => home.React(MyraReaction.NotTonight, TitleId);

    [RelayCommand] private Task DetailsAsync() => Title is { } title ? home.ShowDetailsAsync(title) : Task.CompletedTask;
}
