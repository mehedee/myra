namespace Myra.Core;

/// Titles for Open Quickly, ranked as on macOS: names that start with the words first (an exact name,
/// then the rating), then names that contain them. Spelling mistakes fill whatever room is left.
public static class TitleSearch
{
    public static List<EntertainmentTitle> Find(
        string query, IReadOnlyList<EntertainmentTitle> titles, int limit, CancellationToken cancellationToken = default)
    {
        var needle = TextFolding.Fold(query.Trim());
        if (needle.Length == 0 || limit <= 0) return [];
        var starts = new List<(EntertainmentTitle Title, int Exact, double Rating)>();
        var contains = new List<EntertainmentTitle>();
        var others = new List<EntertainmentTitle>();
        for (var index = 0; index < titles.Count; index++)
        {
            if (index % 1024 == 0) cancellationToken.ThrowIfCancellationRequested();
            var title = titles[index];
            var name = TextFolding.Fold(title.DisplayName);
            if (name.StartsWith(needle, StringComparison.Ordinal))
                starts.Add((title, name.Length == needle.Length ? 1 : 0, title.Metadata?.Rating ?? 0));
            else if (name.Contains(needle, StringComparison.Ordinal)) contains.Add(title);
            else others.Add(title);
        }
        var found = starts.OrderByDescending(s => s.Exact).ThenByDescending(s => s.Rating).Select(s => s.Title)
            .Concat(contains).Take(limit).ToList();
        if (found.Count < limit && needle.Length >= 3)
        {
            var close = new List<(EntertainmentTitle Title, int Score)>();
            for (var index = 0; index < others.Count; index++)
            {
                if (index % 256 == 0) cancellationToken.ThrowIfCancellationRequested();
                if (FuzzySearch.Score(needle, others[index].DisplayName) is { } score) close.Add((others[index], score));
            }
            found.AddRange(close.OrderBy(c => c.Score).Take(limit - found.Count).Select(c => c.Title));
        }
        return found;
    }
}
