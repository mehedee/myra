using System.Text;

namespace Myra.Core;

/// The evidence that decided a title's primary shelf, in the order the classifier trusts it.
public enum HomeCategorySource
{
    Tmdb,
    Omdb,
    Folder,
    FileName,
    Type,
}

/// Where one title belongs on automatic Home shelves. No network access and no AI are involved.
/// Primary is at most one language or type shelf (English Movies, Hindi Movies, Anime, TV Series,
/// Korean Series). GenreShelves are Documentaries and Kids and Family, which may apply beside it.
public sealed record HomeCategoryAssignment(
    HomeCategoryKind? Primary, HomeCategorySource? PrimarySource, IReadOnlySet<HomeCategoryKind> GenreShelves);

/// Classifies titles from evidence in this order: TMDB, then OMDb, then folder names, then file-name tags.
///
/// - Anime is a title inside an Anime folder, or Japanese animation by TMDB or OMDb. The Anime folder
///   rule is checked before metadata, because the user organised the file.
/// - Language and type come from the first source that knows the language. That answer is final, so TMDB
///   beats a folder, and a folder beats a file-name tag.
/// - Genre shelves use the same rule. When TMDB or OMDb reports genres, that answer is final. Otherwise a
///   folder name, and then a file-name tag, can place the title.
public static class HomeCategoryClassifier
{
    public static HomeCategoryAssignment Classify(EntertainmentTitle title, MovieMetadata? movie = null)
    {
        var facts = new Facts(title, movie);
        var (kind, source) = PrimaryShelf(facts);
        var genres = new HashSet<HomeCategoryKind>();
        if (IsDocumentary(facts)) genres.Add(HomeCategoryKind.Documentaries);
        if (IsKidsAndFamily(facts)) genres.Add(HomeCategoryKind.KidsAndFamily);
        return new HomeCategoryAssignment(kind, source, genres);
    }

    // ---------- Primary shelf ----------

    private static (HomeCategoryKind?, HomeCategorySource?) PrimaryShelf(Facts facts)
    {
        if (facts.FolderTokens.Overlaps(Tags.AnimeFolder)) return (HomeCategoryKind.Anime, HomeCategorySource.Folder);
        if (facts.TmdbLanguage == Language.Japanese && facts.TmdbIsAnimated) return (HomeCategoryKind.Anime, HomeCategorySource.Tmdb);
        if (facts.OmdbIsJapan && facts.OmdbIsAnimated) return (HomeCategoryKind.Anime, HomeCategorySource.Omdb);

        if (facts.TmdbLanguage is { } tmdb) return (Shelf(tmdb, facts.Kind), HomeCategorySource.Tmdb);
        if (facts.OmdbLanguage is { } omdb) return (Shelf(omdb, facts.Kind), HomeCategorySource.Omdb);

        if (facts.Kind == EntertainmentKind.Series && facts.FolderTokens.Overlaps(Tags.TvFolder))
            return (HomeCategoryKind.TvSeries, HomeCategorySource.Folder);
        if (FolderLanguage(facts.FolderTokens) is { } folderLanguage && Shelf(folderLanguage, facts.Kind) is { } folderShelf)
            return (folderShelf, HomeCategorySource.Folder);

        var fileTokens = facts.FileTokens();
        if (fileTokens.Overlaps(Tags.AnimeFile)) return (HomeCategoryKind.Anime, HomeCategorySource.FileName);
        if (FileLanguage(fileTokens) is { } fileLanguage && Shelf(fileLanguage, facts.Kind) is { } fileShelf)
            return (fileShelf, HomeCategorySource.FileName);

        return facts.Kind == EntertainmentKind.Series ? (HomeCategoryKind.TvSeries, HomeCategorySource.Type) : (null, null);
    }

    /// Maps a language code and a title type to a language or type shelf.
    private static HomeCategoryKind? Shelf(string language, EntertainmentKind kind) => (language, kind) switch
    {
        (Language.Korean, EntertainmentKind.Series) => HomeCategoryKind.KoreanSeries,
        (_, EntertainmentKind.Series) => HomeCategoryKind.TvSeries,
        (Language.Hindi, EntertainmentKind.Movie) => HomeCategoryKind.HindiMovies,
        (Language.English, EntertainmentKind.Movie) => HomeCategoryKind.EnglishMovies,
        (_, EntertainmentKind.Movie) => HomeCategoryKind.OtherLanguages,
        _ => null,
    };

    private static string? FolderLanguage(HashSet<string> tokens)
    {
        if (tokens.Overlaps(Tags.HindiFolder)) return Language.Hindi;
        if (tokens.Overlaps(Tags.KoreanFolder)) return Language.Korean;
        if (tokens.Overlaps(Tags.EnglishFolder)) return Language.English;
        return null;
    }

    private static string? FileLanguage(HashSet<string> tokens)
    {
        if (tokens.Overlaps(Tags.HindiFile)) return Language.Hindi;
        if (tokens.Overlaps(Tags.KoreanFile)) return Language.Korean;
        return null;
    }

    // ---------- Genre shelves ----------

    private static bool IsDocumentary(Facts facts)
    {
        if (facts.TmdbGenres is { } tmdb) return tmdb.Contains(Genre.Documentary);
        if (facts.OmdbGenres is { } omdb) return omdb.Contains(Genre.Documentary);
        return facts.FolderTokens.Overlaps(Tags.DocumentaryFolder) || facts.FileTokens().Overlaps(Tags.DocumentaryFile);
    }

    private static bool IsKidsAndFamily(Facts facts)
    {
        if (facts.TmdbGenres is { } tmdb) return tmdb.Overlaps(Genre.KidsAndFamily);
        if (facts.OmdbGenres is { } omdb) return omdb.Overlaps(Genre.KidsAndFamily);
        return facts.FolderTokens.Overlaps(Tags.KidsFolder) || facts.FileTokens().Overlaps(Tags.KidsFile);
    }

    // ---------- Evidence ----------

    private static class Language
    {
        public const string English = "en";
        public const string Hindi = "hi";
        public const string Korean = "ko";
        public const string Japanese = "ja";
    }

    private static class Genre
    {
        public const string Animation = "animation";
        public const string Documentary = "documentary";
        public static readonly HashSet<string> KidsAndFamily = ["kids", "family"];
    }

    /// Folder tags match a whole path component, so "Family Guy" does not count as a Family folder.
    /// File-name tags match words and adjacent word pairs, so "K.Drama" also matches.
    private static class Tags
    {
        public static readonly HashSet<string> AnimeFolder = ["anime", "animes"];
        public static readonly HashSet<string> AnimeFile = ["anime"];
        public static readonly HashSet<string> TvFolder = ["tvshows", "tvshow", "tvseries", "series", "shows", "tv"];
        public static readonly HashSet<string> HindiFolder = ["hindi", "bollywood"];
        public static readonly HashSet<string> KoreanFolder = ["korean", "koreanseries", "korea", "kdrama", "kdramas"];
        public static readonly HashSet<string> EnglishFolder = ["english", "hollywood"];
        public static readonly HashSet<string> HindiFile = ["hindi", "bollywood"];
        public static readonly HashSet<string> KoreanFile = ["korean", "kdrama", "kdramas"];
        public static readonly HashSet<string> DocumentaryFolder = ["documentary", "documentaries", "docs"];
        public static readonly HashSet<string> DocumentaryFile = ["documentary", "documentaries"];
        public static readonly HashSet<string> KidsFolder = ["kids", "kid", "family"];
        public static readonly HashSet<string> KidsFile = ["kids"];
    }

    /// The evidence for one title, read once so each rule is a set check.
    private sealed class Facts
    {
        public readonly EntertainmentKind Kind;
        public readonly string? TmdbLanguage;
        public readonly HashSet<string>? TmdbGenres;
        public readonly string? OmdbLanguage;
        public readonly HashSet<string>? OmdbGenres;
        public readonly bool OmdbIsJapan;
        public readonly HashSet<string> FolderTokens;
        private readonly IReadOnlyList<EntertainmentVersion> _versions;
        private HashSet<string>? _fileTokens;

        public bool TmdbIsAnimated => TmdbGenres?.Contains(Genre.Animation) == true;
        public bool OmdbIsAnimated => OmdbGenres?.Contains(Genre.Animation) == true;

        /// File names are tokenised only when a rule reaches the file-name tier.
        public HashSet<string> FileTokens()
        {
            if (_fileTokens is null)
            {
                var tokens = new HashSet<string>();
                foreach (var version in _versions) AddFileTokens(version.Media.Entry.Name, tokens);
                _fileTokens = tokens;
            }
            return _fileTokens;
        }

        public Facts(EntertainmentTitle title, MovieMetadata? movie)
        {
            Kind = title.Kind;
            TmdbLanguage = Normalized(title.Metadata?.Language);
            TmdbGenres = GenreSet(title.Metadata?.Genres ?? []);

            var languages = List(MovieMetadata.Available(movie?.Language));
            var countries = List(MovieMetadata.Available(movie?.Country));
            OmdbLanguage = languages.Count > 0 ? LanguageCode(languages[0]) : countries.Count > 0 ? CountryLanguage(countries[0]) : null;
            OmdbGenres = GenreSet(List(MovieMetadata.Available(movie?.Genre)));
            OmdbIsJapan = countries.Contains("japan") || languages.Contains("japanese");

            var folders = new HashSet<string>();
            foreach (var version in title.Versions)
            {
                // Folder components come from the relative path string, not from a URL built per call.
                AddFolderKeys(version.Media.RelativePath, parentOnly: true, folders);
                AddFolderKeys(version.Media.CategoryName, parentOnly: false, folders);
            }
            FolderTokens = folders;
            _versions = title.Versions;
        }

        private static string? Normalized(string? value)
        {
            if (value is null) return null;
            var trimmed = value.Trim().ToLowerInvariant();
            return trimmed.Length == 0 ? null : trimmed;
        }

        private static List<string> List(string? value)
        {
            var result = new List<string>();
            if (value is null) return result;
            foreach (var part in value.Split(',', StringSplitOptions.RemoveEmptyEntries))
                if (Normalized(part) is { } normalized) result.Add(normalized);
            return result;
        }

        private static HashSet<string>? GenreSet(IEnumerable<string> names)
        {
            var set = new HashSet<string>();
            foreach (var name in names)
                if (Normalized(name) is { } normalized) set.Add(normalized);
            return set.Count == 0 ? null : set;
        }

        private static string LanguageCode(string name) => name switch
        {
            "english" => Language.English,
            "hindi" => Language.Hindi,
            "korean" => Language.Korean,
            "japanese" => Language.Japanese,
            _ => name,
        };

        private static string? CountryLanguage(string name) => name switch
        {
            "japan" => Language.Japanese,
            "south korea" or "korea" => Language.Korean,
            _ => null,
        };

        /// Whole folder names, normalised to letters and digits: "K-Drama" becomes "kdrama".
        /// With parentOnly the last component (the file name) is skipped.
        private static void AddFolderKeys(string path, bool parentOnly, HashSet<string> keys)
        {
            var end = path.Length;
            if (parentOnly)
            {
                end = path.LastIndexOf('/');
                if (end < 0) return;
            }
            var start = 0;
            while (start <= end)
            {
                var next = path.IndexOf('/', start, end - start);
                var stop = next < 0 ? end : next;
                if (stop > start)
                {
                    var key = FolderKey(path.AsSpan(start, stop - start));
                    if (key.Length > 0) keys.Add(key);
                }
                if (next < 0) break;
                start = next + 1;
            }
        }

        private static string FolderKey(ReadOnlySpan<char> component)
        {
            var builder = new StringBuilder(component.Length);
            foreach (var character in component)
                if (char.IsLetter(character) || char.IsNumber(character)) builder.Append(char.ToLowerInvariant(character));
            return builder.ToString();
        }

        /// Words and adjacent word pairs from a file name, so "K.Drama" yields "kdrama".
        private static void AddFileTokens(string fileName, HashSet<string> tokens)
        {
            var words = new List<string>();
            var builder = new StringBuilder();
            foreach (var character in fileName)
            {
                if (char.IsLetter(character) || char.IsNumber(character))
                {
                    builder.Append(char.ToLowerInvariant(character));
                }
                else if (builder.Length > 0)
                {
                    words.Add(builder.ToString());
                    builder.Clear();
                }
            }
            if (builder.Length > 0) words.Add(builder.ToString());
            foreach (var word in words) tokens.Add(word);
            for (var index = 0; index + 1 < words.Count; index++) tokens.Add(words[index] + words[index + 1]);
        }
    }
}
