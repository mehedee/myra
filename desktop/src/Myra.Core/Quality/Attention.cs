namespace Myra.Core;

public enum AttentionKind
{
    Unmatched,
    WrongMatch,
    MissingPoster,
    Duplicate,
}

/// A proposed identity for a title, with a 0 to 100 confidence.
public sealed record AttentionGuess(string Title, string? Year, EntertainmentKind Kind, int Confidence);

/// One title that needs a decision. Nothing here changes the library: accepting an item saves a
/// correction for that title, and original files are never renamed or moved.
public sealed record AttentionItem(
    string TitleId, AttentionKind Kind, string DisplayName, IReadOnlyList<string> FileNames, IReadOnlyList<string> SourceNames,
    AttentionGuess? Guess, string Note)
{
    public string Id => $"{SmartRule.Raw(Kind)}|{TitleId}";

    /// Only a guess at or above the threshold may be accepted in bulk.
    public bool IsConfident => Kind == AttentionKind.Unmatched && Guess is { Confidence: >= AttentionAnalysis.ConfidentThreshold };
}

/// Finds titles that need a decision. Pure over the catalogue.
public static class AttentionAnalysis
{
    public const int ConfidentThreshold = 90;

    public static string KindTitle(AttentionKind kind) => kind switch
    {
        AttentionKind.Unmatched => "Unmatched",
        AttentionKind.WrongMatch => "Wrong match",
        AttentionKind.MissingPoster => "Missing poster",
        _ => "Duplicates",
    };

    /// With corrections, a title whose every file is already corrected is not offered for Accept again.
    public static List<AttentionItem> Items(
        IReadOnlyList<EntertainmentTitle> titles, IReadOnlyDictionary<string, EntertainmentMatchCorrection>? corrections = null,
        CancellationToken cancellationToken = default)
    {
        var result = new List<AttentionItem>();
        foreach (var title in titles)
        {
            cancellationToken.ThrowIfCancellationRequested();
            // File and source names are built only for titles that need them: most titles need nothing.
            AttentionItem Item(AttentionKind kind, AttentionGuess? guess, string note) => new(
                title.Id, kind, title.DisplayName, title.Versions.Select(v => v.Media.Entry.Name).ToList(),
                title.Versions.Select(v => v.Media.CategoryName).Distinct().Order(StringComparer.Ordinal).ToList(), guess, note);

            if (title.Metadata is { } metadata)
            {
                if (ReleaseYear(metadata.ReleaseDate) is { } released && title.Year is { } year && released != year)
                    result.Add(Item(AttentionKind.WrongMatch, new(metadata.Title, released, title.Kind, 60),
                        $"Matched to {metadata.Title} ({released}), but the file says {year}."));
                if (metadata.PosterUrl is null && title.PosterUrl is null)
                    result.Add(Item(AttentionKind.MissingPoster, null, "No poster is saved for this title."));
            }
            else if (corrections is not null && title.Versions.All(v => corrections.ContainsKey(v.Id)))
            {
                result.Add(Item(AttentionKind.Unmatched, null, "Confirmed by you. Waiting for details."));
            }
            else
            {
                result.Add(Item(AttentionKind.Unmatched, new(title.Name, title.Year, title.Kind, title.Year is null ? 60 : 95),
                    title.Year is null
                        ? "No year in the file name, so the title could not be matched."
                        : "Best guess from the file name. Accept to confirm it and look up details."));
            }
            if (HasDuplicateEpisodes(title.Versions))
                result.Add(Item(AttentionKind.Duplicate, null, DuplicateNote(title.Versions)));
        }
        return result.OrderBy(i => i.Kind).ThenBy(i => i.DisplayName, NaturalStringComparer.Instance).ToList();
    }

    /// The bulk action: every unmatched item whose guess reaches the threshold.
    public static List<AttentionItem> ConfidentItems(IEnumerable<AttentionItem> items) => items.Where(i => i.IsConfident).ToList();

    public static string? ReleaseYear(string? date) =>
        date is { Length: >= 4 } && date.AsSpan(0, 4).IndexOfAnyExceptInRange('0', '9') < 0 ? date[..4] : null;

    /// Two or more files for the same movie, or the same episode of a series.
    public static bool HasDuplicateEpisodes(IReadOnlyList<EntertainmentVersion> versions)
    {
        if (versions.Count < 2) return false;
        var seen = new HashSet<(int?, int?)>();
        return versions.Any(v => !seen.Add((v.Season, v.Episode)));
    }

    private static string DuplicateNote(IReadOnlyList<EntertainmentVersion> versions)
    {
        var qualities = versions.Select(v => BestVersionPicker.Height(v) is > 0 and var h ? $"{h}p" : "untagged").ToList();
        // A long series can hold hundreds of files; the note names only the first ones.
        var listed = string.Join(" and ", qualities.Take(4)) + (qualities.Count > 4 ? $" and {qualities.Count - 4} more" : "");
        return $"Saved {versions.Count} times: {listed}. Choose the one to play first. No file is deleted.";
    }
}
