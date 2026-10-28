using System.Globalization;
using System.Text.RegularExpressions;

namespace Myra.Core;

public sealed record AiIntentParse(AiSearchIntent Intent, bool IsConfident);

/// Reads explicit constraints without inference. Unknown exclusions prevent a fixed-rule fallback.
public static class AiIntentParser
{
    private static readonly IReadOnlyDictionary<string, string> Languages = new Dictionary<string, string>
    {
        ["english"] = "en", ["korean"] = "ko", ["japanese"] = "ja", ["french"] = "fr",
        ["spanish"] = "es", ["german"] = "de", ["bengali"] = "bn", ["bangla"] = "bn",
        ["hindi"] = "hi", ["chinese"] = "zh", ["italian"] = "it", ["tamil"] = "ta",
        ["arabic"] = "ar", ["portuguese"] = "pt", ["turkish"] = "tr",
    };
    private static readonly IReadOnlyDictionary<string, int> Numbers = new Dictionary<string, int>
    {
        ["one"] = 1, ["two"] = 2, ["three"] = 3, ["four"] = 4, ["five"] = 5,
        ["ten"] = 10, ["fifteen"] = 15, ["twenty"] = 20, ["thirty"] = 30,
        ["forty"] = 40, ["forty-five"] = 45, ["sixty"] = 60, ["ninety"] = 90,
    };
    private static readonly (string Pattern, string[] Genres)[] GenreAliases =
    [
        (@"sci-?fi|science[ -]fiction", ["Science Fiction"]),
        (@"rom-?com", ["Romance", "Comedy"]),
        (@"documentar(?:y|ies)", ["Documentary"]),
        (@"animat(?:ed|ion|ions)|cartoons?", ["Animation"]),
        (@"kids?|children'?s", ["Family"]),
    ];
    private static bool Matches(string pattern, string text) =>
        Regex.IsMatch(text, @"\b(?:" + pattern + @")\b", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);

    private static string GenrePattern(string genre) => genre.EndsWith('y')
        ? Regex.Escape(genre[..^1]) + "(?:y|ies)" : Regex.Escape(genre) + "s?";

    public static bool MentionsGenre(string genre, string prompt) =>
        Matches(GenrePattern(genre), prompt)
        || GenreAliases.Any(a => a.Genres.Contains(genre, StringComparer.OrdinalIgnoreCase) && Matches(a.Pattern, prompt));

    public static AiIntentParse Parse(string prompt, AiFeature feature, IReadOnlyList<EntertainmentTitle> titles)
    {
        var text = " " + prompt.ToLowerInvariant().Replace('’', '\'') + " ";
        var confident = text.Split(' ', StringSplitOptions.RemoveEmptyEntries).Length <= 60;
        List<Match> Take(string pattern)
        {
            var matches = Regex.Matches(text, pattern, RegexOptions.IgnoreCase | RegexOptions.CultureInvariant).ToList();
            text = Regex.Replace(text, pattern, " ", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);
            return matches;
        }
        bool? Flag(string pattern) => Take(@"\b(?:" + pattern + @")\b").Count > 0 ? true : null;
        var unwatched = Flag(@"unwatched|not (?:yet )?(?:watched|seen)|haven'?t (?:yet )?(?:seen|watched)|unseen|never (?:watched|seen)|new to me");
        var unfinished = Flag(@"unfinished|in progress|resum(?:e|ing)|half[- ]watched|partly watched|continue watching|keep watching");
        var watched = Flag(@"rewatch\w*|already (?:watched|seen|finished)|seen before|previously watched|finished|i'?ve (?:already )?(?:seen|watched)");
        var watchlisted = Flag(@"watchlist|watch list|saved to watch|my list|bookmarked");
        var movie = Flag(@"movies?|films?") == true;
        var series = Flag(@"series|shows?|tv|episodes?|seasons?") == true;
        if (movie && series) confident = false;
        var genres = titles.SelectMany(t => t.Metadata?.Genres ?? [])
            .Concat(["Action", "Adventure", "Animation", "Comedy", "Crime", "Documentary", "Drama", "Family", "Fantasy", "History", "Horror", "Music", "Mystery", "Romance", "Science Fiction", "Thriller", "War", "Western"]).Distinct(StringComparer.OrdinalIgnoreCase)
            .Where(g => MentionsGenre(g, text)).ToHashSet(StringComparer.OrdinalIgnoreCase);
        foreach (var alias in GenreAliases.Where(a => Matches(a.Pattern, text))) genres.UnionWith(alias.Genres);
        if (genres.Count > 1) confident = false;
        foreach (var genre in genres) Take(@"\b" + GenrePattern(genre) + @"\b");
        foreach (var alias in GenreAliases) Take(@"\b(?:" + alias.Pattern + @")\b");
        var languages = Languages.Where(l => Matches(l.Key, text)).Select(l => l.Value).Distinct().ToList();
        if (languages.Count > 1) confident = false;
        foreach (var language in Languages.Keys) Take(@"\b" + language + @"\b");
        int? minYear = null, maxYear = null;
        foreach (var m in Take(@"\b(?:from |between |in |during )?(19\d{2}|20\d{2}) ?(?:-|–|to|and|through|till|until) ?(19\d{2}|20\d{2})\b"))
        {
            var a = int.Parse(m.Groups[1].Value, CultureInfo.InvariantCulture);
            var b = int.Parse(m.Groups[2].Value, CultureInfo.InvariantCulture);
            minYear = Math.Min(a, b); maxYear = Math.Max(a, b);
        }
        foreach (var m in Take(@"\b(19\d0|20\d0)s\b")) { minYear = int.Parse(m.Groups[1].Value, CultureInfo.InvariantCulture); maxYear = minYear + 9; }
        foreach (var m in Take(@"\b(?:after|since|from|newer than|later than|released after)\s+(19\d{2}|20\d{2})\b")) minYear = int.Parse(m.Groups[1].Value, CultureInfo.InvariantCulture);
        foreach (var m in Take(@"\b(?:before|until|up to|older than|prior to|released before)\s+(19\d{2}|20\d{2})\b")) maxYear = int.Parse(m.Groups[1].Value, CultureInfo.InvariantCulture);
        foreach (var m in Take(@"\b(?:in |released in )?(19\d{2}|20\d{2})\b")) minYear = maxYear = int.Parse(m.Groups[1].Value, CultureInfo.InvariantCulture);
        double? rating = null;
        foreach (var m in Take(@"\b(?:rated|rating|scores?|scored|imdb)\s*(?:of\s+|above\s+|over\s+|at least\s+)?(\d{1,2}(?:\.\d)?)(?:\s*/\s*10)?\b")
            .Concat(Take(@"\b(\d{1,2}(?:\.\d)?)\s*/\s*10\b")))
        {
            var value = double.Parse(m.Groups[1].Value, CultureInfo.InvariantCulture);
            if (value is >= 0 and <= 10) rating = value; else confident = false;
        }
        int? minutes = null;
        var number = @"\d{1,3}|" + string.Join('|', Numbers.Keys.OrderByDescending(n => n.Length));
        var prefix = feature == AiFeature.Plan ? @"(?:available time:\s*)?" : @"(?:under|less than|shorter than|no longer than|within|at most|up to|below|max(?:imum)?(?: of)?)\s+";
        foreach (var m in Take(@"\b" + prefix + "(" + number + @")\s*(hours?|hrs?|minutes?|mins?)\b"))
        {
            var amount = int.TryParse(m.Groups[1].Value, out var numeric) ? numeric : Numbers[m.Groups[1].Value];
            minutes = amount * (m.Groups[2].Value.StartsWith('h') ? 60 : 1);
        }
        if (Matches(@"not|no|without|except|but|never|avoid|excluding|exclude|nothing|don't|doesn't|isn't|more than|at least|longer|shortest|longest|short|long|recent|recently|latest|new|newest|old|older|oldest|classic|last|past|top|best|worst|popular|trending|rated|rating|\d+|hours?|minutes?", text)) confident = false;
        var words = Regex.Matches(text, @"[\p{L}\p{N}]+").Select(m => m.Value).ToList();
        var titleWords = titles.SelectMany(t => Regex.Matches(t.Name.ToLowerInvariant(), @"[\p{L}\p{N}]+").Select(m => m.Value)).ToHashSet();
        var query = feature == AiFeature.NaturalSearch ? string.Join(' ', words.Where(w => w.Length > 1 && !new[] { "the", "and", "for", "with", "from", "something", "watch", "like", "want", "please", "find", "show", "me", "my" }.Contains(w) && titleWords.Contains(w))) : "";
        return new(new AiSearchIntent
        {
            Query = query.Length > 0 ? query : null, Genre = genres.Count == 1 ? genres.First() : null,
            Language = languages.Count == 1 ? languages[0] : null, Kind = movie == series ? null : movie ? "movie" : "series",
            MinimumYear = minYear, MaximumYear = maxYear, MinimumRating = rating, MaximumMinutes = minutes,
            Unwatched = unwatched, Unfinished = unfinished, Watched = watched, Watchlisted = watchlisted,
        }, confident);
    }
}
