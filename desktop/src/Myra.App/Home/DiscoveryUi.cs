using System.Globalization;
using CommunityToolkit.Mvvm.ComponentModel;
using CommunityToolkit.Mvvm.Input;
using Myra.App.ViewModels;
using Myra.Core;

namespace Myra.App.HomeUi;

/// Display text shared by the hero, the card preview and Details.
public static class TitleFacts
{
    public static string MatchText(int? match) => match is { } value ? $"{value}% match" : "";

    /// "TMDB 8.1 · IMDb 8.4 · RT 92%", only the ratings that are present.
    public static string Ratings(EntertainmentMetadata? metadata)
    {
        if (metadata is null) return "";
        var ratings = new List<string>();
        if (metadata.Rating > 0) ratings.Add("TMDB " + metadata.Rating.ToString("0.0", CultureInfo.CurrentCulture));
        if (metadata.ImdbRating is { } imdb) ratings.Add("IMDb " + imdb.ToString("0.0", CultureInfo.CurrentCulture));
        if (metadata.RottenTomatoes is { } tomatoes) ratings.Add($"RT {tomatoes}%");
        return string.Join(" · ", ratings);
    }

    /// "2021 · 2h 35m · Science Fiction, Adventure": year, runtime and up to three genres.
    public static string Facts(EntertainmentTitle title)
    {
        var facts = new List<string>();
        facts.Add(DiscoveryEngine.ReleaseYear(title)?.ToString(CultureInfo.InvariantCulture) ?? (title.Kind == EntertainmentKind.Series ? "Series" : "Movie"));
        if (AiContext.Runtime(title) is { } minutes) facts.Add(MyraRecommender.Duration(minutes));
        if (title.Metadata is { Genres.Count: > 0 } metadata) facts.Add(string.Join(", ", metadata.Genres.Take(3)));
        return string.Join(" · ", facts);
    }
}

/// Thumbs down, up and love for one title. Choosing the selected thumb again clears it.
public sealed partial class ThumbsViewModel(Func<MyraThumb?> current, Action<MyraThumb?> save) : ObservableObject
{
    public bool IsDown => current() == MyraThumb.Down;
    public bool IsUp => current() == MyraThumb.Up;
    public bool IsLove => current() == MyraThumb.Love;

    public void Refresh()
    {
        OnPropertyChanged(nameof(IsDown));
        OnPropertyChanged(nameof(IsUp));
        OnPropertyChanged(nameof(IsLove));
    }

    [RelayCommand]
    private void Choose(MyraThumb thumb)
    {
        save(current() == thumb ? null : thumb);
        Refresh();
    }
}

/// The expanded card preview, built when it opens so it shows the current state.
public sealed partial class PreviewViewModel(HomeViewModel home, HomeCardViewModel card) : ObservableObject
{
    private EntertainmentTitle Title => card.Title;
    private EntertainmentMetadata? Metadata => Title.Metadata;

    public string Name => Title.DisplayName;
    public IReadOnlyList<ArtworkCandidate> Backdrop => ArtworkResolver.BackdropCandidates(Title);
    public string Plot => Metadata?.Tagline is { Length: > 0 } tagline
        ? tagline + "\n" + Metadata.Overview
        : Metadata is { Overview.Length: > 0 } m ? m.Overview : "No synopsis available.";
    public string MatchText => TitleFacts.MatchText(home.Match(Title));
    public string Ratings => TitleFacts.Ratings(Metadata);
    public string? Certification => Metadata?.Certification;
    public bool HasCertification => Certification is { Length: > 0 };
    public string Facts => TitleFacts.Facts(Title);
    public string Reason => home.Reason(Title);
    public string PlayLabel => card.PlayLabel;
    public bool HasTrailer => Metadata?.TrailerUrl is not null;
    public ThumbsViewModel Thumbs { get; } = new(() => home.ThumbOf(card.Title.Id), thumb => home.SetThumb(card.Title.Id, thumb));

    [RelayCommand] private Task PlayAsync() => home.PlayTitleAsync(Title);
    [RelayCommand] private Task DetailsAsync() => home.ShowDetailsAsync(Title);
    [RelayCommand] private void Trailer() => home.OpenTrailer(Title);
}

/// "Did you like ...?" after a movie, or a series' last available episode, finishes.
public sealed partial class PostPlayViewModel : ObservableObject
{
    private readonly Action _close;

    public PostPlayViewModel(EntertainmentStore store, EntertainmentTitle title, Action close)
    {
        _close = close;
        TitleId = title.Id;
        Question = $"Did you like {title.DisplayName}?";
        Thumbs = new ThumbsViewModel(() => MyraThumbs.Chosen(store.Personal, title.Id), thumb =>
        {
            // A failed save keeps the card, so the thumb can be chosen again.
            if (store.SetThumb(title.Id, thumb)) close();
            else Error = "Your rating was not saved. " + store.ErrorMessage;
        });
    }

    [ObservableProperty] [NotifyPropertyChangedFor(nameof(HasError))] private string _error = "";
    public bool HasError => Error.Length > 0;

    public string TitleId { get; }
    public string Question { get; }
    public ThumbsViewModel Thumbs { get; }

    [RelayCommand] private void Dismiss() => _close();
}
