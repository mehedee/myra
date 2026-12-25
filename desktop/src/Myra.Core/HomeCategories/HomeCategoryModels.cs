namespace Myra.Core;

/// Built-in automatic Home shelves. Id is the stable category id stored in preferences (macOS raw value).
public enum HomeCategoryKind
{
    EnglishMovies,
    HindiMovies,
    Anime,
    OtherLanguages,
    TvSeries,
    KoreanSeries,
    Documentaries,
    KidsAndFamily,
}

public static class HomeCategoryKinds
{
    /// Default shelf order.
    public static IReadOnlyList<HomeCategoryKind> All { get; } = Enum.GetValues<HomeCategoryKind>();

    public static string Id(this HomeCategoryKind kind) => kind switch
    {
        HomeCategoryKind.EnglishMovies => "english-movies",
        HomeCategoryKind.HindiMovies => "hindi-movies",
        HomeCategoryKind.Anime => "anime",
        HomeCategoryKind.OtherLanguages => "other-languages",
        HomeCategoryKind.TvSeries => "tv-series",
        HomeCategoryKind.KoreanSeries => "korean-series",
        HomeCategoryKind.Documentaries => "documentaries",
        _ => "kids-and-family",
    };

    public static string DisplayName(this HomeCategoryKind kind) => kind switch
    {
        HomeCategoryKind.EnglishMovies => "English Movies",
        HomeCategoryKind.HindiMovies => "Hindi Movies",
        HomeCategoryKind.Anime => "Anime",
        HomeCategoryKind.OtherLanguages => "Other Languages",
        HomeCategoryKind.TvSeries => "TV Series",
        HomeCategoryKind.KoreanSeries => "Korean Series",
        HomeCategoryKind.Documentaries => "Documentaries",
        _ => "Kids and Family",
    };

    /// Plain-language description of how titles join this shelf, shown beside the shelf in settings.
    public static string Rule(this HomeCategoryKind kind) => kind switch
    {
        HomeCategoryKind.EnglishMovies =>
            "Movies whose TMDB or OMDb original language is English. Folder or file names are used only when neither has a language.",
        HomeCategoryKind.HindiMovies =>
            "Movies whose TMDB or OMDb language is Hindi, or that sit in a Hindi or Bollywood folder, or carry a Hindi tag in the file name.",
        HomeCategoryKind.Anime =>
            "Japanese animation by TMDB or OMDb, any title inside an Anime folder, or an Anime tag in the file name when nothing else is known.",
        HomeCategoryKind.OtherLanguages =>
            "Movies in a known language other than English or Hindi, by TMDB, OMDb or their folder. Movies with no known language are not listed here.",
        HomeCategoryKind.TvSeries => "Series that do not belong to Korean Series or Anime.",
        HomeCategoryKind.KoreanSeries =>
            "Series whose TMDB or OMDb language is Korean, or that sit in a Korean or K-Drama folder, or carry a Korean or K-Drama tag.",
        HomeCategoryKind.Documentaries =>
            "Titles with the Documentary genre by TMDB or OMDb, or in a Documentaries folder or tagged Documentary when no genre is known.",
        _ => "Titles with the Kids or Family genre by TMDB or OMDb, or in a Kids or Family folder when no genre is known.",
    };

    /// Language shelves are mutually exclusive: a title joins at most one. Documentaries and Kids and
    /// Family are genre shelves and may overlap with a language shelf.
    public static bool IsPrimaryShelf(this HomeCategoryKind kind) =>
        kind is not (HomeCategoryKind.Documentaries or HomeCategoryKind.KidsAndFamily);
}

public static class HomeCategoryRules
{
    /// A category appears on Home only once it has at least this many titles.
    public const int MinimumTitleCount = 8;
    /// From its first title a category has a Browse tile and a page.
    public const int MinimumBrowseCount = 1;
}

/// An automatic shelf with its titles already ordered for display.
/// TitleIds are EntertainmentTitle.Id values: rating first, then name, then id.
public sealed record HomeCategory(HomeCategoryKind Kind, IReadOnlyList<string> TitleIds)
{
    public string Id => Kind.Id();
    public string DisplayName => Kind.DisplayName();
    public string Rule => Kind.Rule();
    public int Count => TitleIds.Count;

    public bool Equals(HomeCategory? other) => other is not null && Kind == other.Kind && TitleIds.SequenceEqual(other.TitleIds);

    public override int GetHashCode() => HashCode.Combine(Kind, TitleIds.Count);
}

/// A category after the user's show, hide, reorder and pin choices are applied.
public sealed record ArrangedHomeCategory(HomeCategory Category, bool IsPinned, bool IsHidden)
{
    public string Id => Category.Id;
}

/// An automatic Home shelf after the user's hidden, pinned and order choices are applied, with its
/// titles resolved from the filtered catalogue in shelf order.
public sealed record HomeAutomaticShelf(ArrangedHomeCategory Arranged, IReadOnlyList<EntertainmentTitle> Titles)
{
    public string Id => Arranged.Id;
    public string Name => Arranged.Category.DisplayName;
    public string Subtitle => Arranged.IsPinned
        ? "Pinned • automatic shelf"
        : $"Automatic shelf • {Arranged.Category.Count} titles";
}
