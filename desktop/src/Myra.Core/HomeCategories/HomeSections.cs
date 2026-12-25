namespace Myra.Core;

/// The sections of Home that can be hidden or moved. The Now plate is always first and the Tonight line
/// always follows it. Id is the value the macOS app stores; SeriesToWatch exists only on Windows and Linux.
public sealed record HomeSection(string Id, string Title, string Detail)
{
    public static readonly HomeSection Tonight = new("tonight", "Tonight", "What fits into the evening, laid out by running time.");

    /// The movable sections in their default order, which is the order Home had before they could move.
    public static readonly IReadOnlyList<HomeSection> Movable =
    [
        new("continueWatching", "Up Next", "Everything you have started and not finished."),
        new("recommended", "Recommendations", "Top Picks, genre rows and more, ranked on this computer."),
        new("browse", "Browse", "One tile for each category in your library."),
        new("pinned", "Pinned Categories", "The categories you pin, as their own shelves."),
        new("categories", "Other Categories", $"Categories with {HomeCategoryRules.MinimumTitleCount} titles or more that are not pinned."),
        new("topRated", "Top Rated Movies", "TMDB ratings weighted by the number of votes."),
        new("recent", "Recently Added", "Found most recently by the library index."),
        new("seriesToWatch", "Series to Watch", "Well-rated series you have not watched."),
        new("latest", "Latest Releases", "Newest release dates among matched titles."),
        new("watchlist", "Watchlist", "Titles you saved to watch later."),
        new("newEpisodes", "New Episodes", "New files for series you follow."),
        new("collections", "Your Collections", "Your own collections and pinned smart collections."),
    ];
}
