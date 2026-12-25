using System.Globalization;
using System.Text.RegularExpressions;

namespace Myra.Core;

/// A whole series laid out for browsing: numbered seasons with their gaps, then Specials, then files that
/// carry no episode number (macOS SeriesOutline).
public sealed partial class SeriesOutline
{
    /// One episode, in the library or known to be missing from it.
    public sealed class Entry
    {
        public required int Season { get; init; }
        public required int Number { get; init; }
        /// Every release of the episode, best first. Empty when the episode is not in the library.
        public required IReadOnlyList<EntertainmentVersion> Versions { get; init; }
        public EntertainmentEpisodeInfo? Info { get; init; }
        /// Position counted from the first episode of the series, when that is known for certain.
        public int? Overall { get; init; }

        public string Id => $"{Season}|{Number}";
        public bool IsMissing => Versions.Count == 0;
        public string Name => Info?.Name is { Length: > 0 } name ? name : $"Episode {Number}";
        /// The number and name, or only "Episode 7" while the real name is unknown.
        public string NumberedName => Name == $"Episode {Number}" ? Name : $"{Number}. {Name}";
        public string Code => $"S{Season} E{Number}";
        /// The release with playback progress that was used last.
        public EntertainmentVersion? Played => Versions.Where(v => v.LastPlayed is not null).MaxBy(v => v.LastPlayed);
        public bool IsFinished => Played is { } played && SeriesOutline.IsFinished(played);
        /// 0 to 1 while the episode is part way through, otherwise null.
        public double? Progress => Played is { } played && !SeriesOutline.IsFinished(played)
            && played.ProgressSeconds >= 5 && played.Duration > 0
            ? Math.Min(1, played.ProgressSeconds / played.Duration) : null;
        public int? MinutesLeft => Progress is null ? null
            : Math.Max(1, (int)Math.Round((Played!.Duration - Played.ProgressSeconds) / 60, MidpointRounding.AwayFromZero));
    }

    public sealed class Season
    {
        /// The TMDB season number; 0 is Specials.
        public required int Number { get; init; }
        public required IReadOnlyList<Entry> Entries { get; init; }

        public string Title => Number == 0 ? "Specials" : $"Season {Number}";
        public int Available => Entries.Count(e => !e.IsMissing);
        public int Missing => Entries.Count - Available;
        public bool IsMissing => Available == 0;
        public int Watched(bool all) => all ? Available : Entries.Count(e => e.IsFinished);
    }

    public sealed record Range(int Index, int First, int Last)
    {
        public string Title => First == Last ? $"{First}" : $"{First}–{Last}";
    }

    /// Seasons longer than this are split into ranges so a list never runs to hundreds of rows.
    public const int RangeThreshold = 30;
    public const int RangeSize = 25;
    /// Gaps are only filled while they stay believable; a misread number never creates a thousand rows.
    public const int MaximumGap = 400;

    public IReadOnlyList<Season> Seasons { get; }
    public Season? Specials { get; }
    public IReadOnlyList<EntertainmentVersion> OtherFiles { get; }

    public static bool IsFinished(EntertainmentVersion version) =>
        version.Duration > 0 && version.ProgressSeconds >= version.Duration - 10;

    public SeriesOutline(EntertainmentTitle title, string? today = null) : this(title.Versions, title.Metadata, today) { }

    public SeriesOutline(IReadOnlyList<EntertainmentVersion> versions, EntertainmentMetadata? metadata, string? today = null)
    {
        today ??= DateTime.Now.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);
        var files = new Dictionary<int, Dictionary<int, List<EntertainmentVersion>>>();
        var other = new List<EntertainmentVersion>();
        foreach (var version in versions)
        {
            if (version.Episode is not { } episode)
            {
                other.Add(version);
                continue;
            }
            var season = version.Season ?? 1;
            if (!files.TryGetValue(season, out var episodes)) files[season] = episodes = [];
            if (!episodes.TryGetValue(episode, out var list)) episodes[episode] = list = [];
            list.Add(version);
        }
        OtherFiles = other;

        EntertainmentEpisodeInfo? Info(int season, int episode) => metadata?.Episodes?.GetValueOrDefault($"{season}|{episode}");
        Entry Make(int season, int number, int? overall) => new()
        {
            Season = season,
            Number = number,
            Versions = files.GetValueOrDefault(season)?.GetValueOrDefault(number) is { } found ? BestVersionPicker.Ranked(found) : [],
            Info = Info(season, number),
            Overall = overall,
        };
        // Episodes that have not aired yet are not missing.
        bool Aired(int season, int number) => Info(season, number)?.AirDate is not { Length: > 0 } date
            || string.CompareOrdinal(date, today) <= 0;

        var result = new List<Season>();
        int? countedBefore = 0;
        var previousMaximum = 0;
        var numbered = files.Keys.Where(k => k > 0).ToList();
        if (numbered.Count > 0 && numbered.Max() is var last && last <= 200)
        {
            for (var season = 1; season <= last; season++)
            {
                var numbers = new SortedSet<int>(files.GetValueOrDefault(season)?.Keys ?? Enumerable.Empty<int>());
                var known = metadata?.SeasonCounts?.TryGetValue(season.ToString(CultureInfo.InvariantCulture), out var count) == true
                    ? count : (int?)null;
                var absolute = false;
                if (numbers.Count > 0)
                {
                    int low = numbers.Min, high = numbers.Max, present = numbers.Count;
                    // Files numbered through the whole run ("0958") continue from the previous season.
                    absolute = season > 1 && low > Math.Max(previousMaximum, 1) && low > (known ?? 0);
                    var first = absolute ? low : Math.Min(low, 1);
                    var end = absolute ? high : Math.Max(high, known ?? high);
                    if (end - first < MaximumGap || end - first < (long)present * 2)
                        for (var number = first; number <= end; number++)
                            if (Aired(season, number)) numbers.Add(number);
                    previousMaximum = Math.Max(previousMaximum, high);
                }
                else if (known is > 0 and <= MaximumGap)
                {
                    for (var number = 1; number <= known; number++)
                        if (Aired(season, number)) numbers.Add(number);
                }
                var offset = countedBefore;
                result.Add(new Season
                {
                    Number = season,
                    Entries = numbers.Select(n => Make(season, n, absolute ? n : last > 1 ? offset + n : null)).ToList(),
                });
                // Overall numbers stay certain only while every earlier season's length is known.
                countedBefore = absolute ? null : countedBefore + known;
            }
        }
        Seasons = result;
        Specials = files.GetValueOrDefault(0) is { } specials
            ? new Season { Number = 0, Entries = specials.Keys.Order().Select(n => Make(0, n, null)).ToList() }
            : null;
    }

    public bool IsEmpty => Seasons.Count == 0 && Specials is null && OtherFiles.Count == 0;
    /// Numbered episodes in the library, in order across seasons.
    public IReadOnlyList<Entry> Playable => Seasons.SelectMany(s => s.Entries).Where(e => !e.IsMissing).ToList();
    /// The numbered seasons, then Specials.
    public IEnumerable<Season> AllSeasons => Specials is null ? Seasons : Seasons.Append(Specials);

    public Season? SeasonNumbered(int number) => number == 0 ? Specials : Seasons.FirstOrDefault(s => s.Number == number);

    public Entry? EntryContaining(string versionId) =>
        AllSeasons.SelectMany(s => s.Entries).FirstOrDefault(e => e.Versions.Any(v => v.Id == versionId));

    /// The next or previous episode in the library. Gaps are skipped, seasons are crossed, and Specials
    /// never lead into the numbered run.
    public Entry? Neighbour(string versionId, int offset)
    {
        bool Holds(Entry entry) => entry.Versions.Any(v => v.Id == versionId);
        var list = (Specials?.Entries.Any(Holds) == true ? Specials.Entries : Playable).ToList();
        var index = list.FindIndex(Holds);
        return index >= 0 && index + offset >= 0 && index + offset < list.Count ? list[index + offset] : null;
    }

    /// What "Resume" or "Play" starts: the unfinished episode watched last, else the one after the last
    /// finished episode, else the first episode in the library.
    public Entry? NextUp
    {
        get
        {
            var list = Playable;
            var latest = -1;
            DateTimeOffset? when = null;
            for (var index = 0; index < list.Count; index++)
                if (list[index].Played?.LastPlayed is { } played && (when is null || played > when)) (latest, when) = (index, played);
            if (latest < 0) return list.FirstOrDefault() ?? Specials?.Entries.FirstOrDefault(e => !e.IsMissing);
            if (!list[latest].IsFinished) return list[latest];
            return latest + 1 < list.Count ? list[latest + 1] : list[latest];
        }
    }

    /// Ranges of 25 for a long season; empty when the season is short enough to list whole.
    public static IReadOnlyList<Range> Ranges(Season season)
    {
        var count = season.Entries.Count;
        if (count <= RangeThreshold) return [];
        var ranges = new List<Range>();
        for (var start = 0; start < count; start += RangeSize)
            ranges.Add(new Range(ranges.Count, season.Entries[start].Number, season.Entries[Math.Min(count, start + RangeSize) - 1].Number));
        return ranges;
    }

    public static IReadOnlyList<Entry> Entries(Season season, int range)
    {
        var count = season.Entries.Count;
        if (count <= RangeThreshold) return season.Entries;
        var start = Math.Min(Math.Max(0, range), (count - 1) / RangeSize) * RangeSize;
        return season.Entries.Skip(start).Take(RangeSize).ToList();
    }

    public static int RangeIndex(int number, Season season)
    {
        if (season.Entries.Count <= RangeThreshold) return 0;
        for (var index = 0; index < season.Entries.Count; index++)
            if (season.Entries[index].Number == number) return index / RangeSize;
        return 0;
    }

    /// Finds an episode from "S14E3", "14x3" or a bare number. A bare number matches the count from the start
    /// of the series when it is known, otherwise an episode number in the current season.
    public Entry? Find(string text, int currentSeason)
    {
        var query = text.Trim().ToLowerInvariant();
        if (EpisodeCode().Match(query) is { Success: true } match)
        {
            var season = int.Parse(match.Groups[1].Value, CultureInfo.InvariantCulture);
            var episode = int.Parse(match.Groups[2].Value, CultureInfo.InvariantCulture);
            return SeasonNumbered(season)?.Entries.FirstOrDefault(e => e.Number == episode);
        }
        if (!int.TryParse(query, NumberStyles.None, CultureInfo.InvariantCulture, out var number) || number <= 0) return null;
        var current = SeasonNumbered(currentSeason)?.Entries.FirstOrDefault(e => e.Number == number);
        if (current is not null && (number <= RangeThreshold || Seasons.Count == 1)) return current;
        var all = Seasons.SelectMany(s => s.Entries).ToList();
        if (all.FirstOrDefault(e => e.Overall == number) is { } overall) return overall;
        if (current is not null) return current;
        var matches = all.Where(e => e.Number == number).Take(2).ToList();
        return matches.Count == 1 ? matches[0] : null;
    }

    [GeneratedRegex("^s?\\s*([0-9]{1,3})\\s*(?:episode|ep|e|x)\\s*([0-9]{1,4})$")]
    private static partial Regex EpisodeCode();
}
