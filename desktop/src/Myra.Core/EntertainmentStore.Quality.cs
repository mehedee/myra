namespace Myra.Core;

/// Smart collections, the quality preferences and accepting several matches at once.
public sealed partial class EntertainmentStore
{
    /// The saved smart collections, or the built-in ones while the profile has never changed them.
    public IReadOnlyList<SmartCollection> SmartCollections => Personal.SmartCollections ?? SmartCollectionRules.Defaults();

    /// Adds or replaces one collection by ID. Returns false for an incomplete one or when the list is full.
    public bool SaveSmartCollection(SmartCollection collection)
    {
        if (!SmartCollectionRules.IsValid(collection)) return false;
        var saved = collection.Clone();
        saved.Name = saved.Name.Trim();
        var full = false;
        return Mutate(data =>
        {
            var list = data.SmartCollections ?? SmartCollectionRules.Defaults();
            var index = list.FindIndex(c => c.Id == saved.Id);
            if (index >= 0) list[index] = saved;
            else if (list.Count < SmartCollectionRules.MaximumCollections) list.Add(saved);
            else full = true;
            data.SmartCollections = list;
        }) && !full;
    }

    public bool DeleteSmartCollection(Guid id) => Mutate(data =>
    {
        var list = data.SmartCollections ?? SmartCollectionRules.Defaults();
        list.RemoveAll(c => c.Id == id);
        data.SmartCollections = list;
    });

    public bool SetSmartCollectionPinned(Guid id, bool pinned) => Mutate(data =>
    {
        var list = data.SmartCollections ?? SmartCollectionRules.Defaults();
        if (list.FirstOrDefault(c => c.Id == id) is { } collection) collection.PinnedToHome = pinned;
        data.SmartCollections = list;
    });

    public string? TitleQuality(string titleId) => Personal.TitleQualities?.GetValueOrDefault(titleId);

    /// Null or "highest" removes the title's "Always use" choice.
    public bool SetTitleQuality(string titleId, string? quality) => Mutate(data =>
    {
        var qualities = data.TitleQualities ?? [];
        if (quality is null or BestVersionPicker.Highest) qualities.Remove(titleId);
        else qualities[titleId] = quality;
        data.TitleQualities = qualities.Count == 0 ? null : qualities;
    });

    public string? PreferredQuality => Personal.Preferences.PreferredQuality;

    public bool SetPreferredQuality(string? quality) => Mutate(data =>
        data.Preferences.PreferredQuality = quality is null or BestVersionPicker.Highest ? null : quality);

    /// The one version rule with this profile's preferences applied.
    public BestVersionChoice? BestVersion(string titleId, IReadOnlyList<EntertainmentVersion> versions) =>
        BestVersionPicker.Choose(versions, TitleQuality(titleId), PreferredQuality);

    /// Saves the guessed identity of each title in one write and one reload. Titles that no longer exist are
    /// skipped, and whole titles are skipped once the profile's correction limit is reached.
    /// Returns how many titles were accepted.
    /// Runs on a worker thread: thousands of matches take a while to apply and write.
    public Task<int> AcceptMatchesAsync(
        IReadOnlyList<(string TitleId, AttentionGuess Guess)> matches, CancellationToken cancellationToken = default) =>
        Task.Run(() => AcceptMatchesCoreAsync(matches, cancellationToken), cancellationToken);

    private async Task<int> AcceptMatchesCoreAsync(
        IReadOnlyList<(string TitleId, AttentionGuess Guess)> matches, CancellationToken cancellationToken)
    {
        var titles = Catalogue.ToDictionary(t => t.Id, StringComparer.Ordinal);
        var accepted = 0;
        var changed = Mutate(data =>
        {
            foreach (var (titleId, guess) in matches)
            {
                var name = guess.Title.Trim();
                if (name.Length is 0 or > 300 || !titles.TryGetValue(titleId, out var title)) continue;
                var added = title.Versions.Count(v => !data.MatchCorrections.ContainsKey(v.Id));
                if (data.MatchCorrections.Count + added > MaximumCorrections) continue;
                var year = guess.Year is { } y && EntertainmentGrouping.YearPattern().IsMatch(y) ? y : null;
                foreach (var version in title.Versions)
                    data.MatchCorrections[version.Id] = new EntertainmentMatchCorrection(name, year, guess.Kind);
                var nextId = EntertainmentGrouping.TitleId(guess.Kind, name, year);
                if (nextId != titleId) MoveTitle(data, titleId, nextId);
                accepted++;
            }
        });
        if (!changed) return 0;
        if (accepted > 0) await ReloadAsync(cancellationToken).ConfigureAwait(false);
        return accepted;
    }

    private const int MaximumCorrections = 100_000;

    private static void MoveTitle(EntertainmentPersonalData data, string previousId, string nextId)
    {
        if (data.Watchlist.Remove(previousId)) data.Watchlist.Add(nextId);
        if (data.Watched.Remove(previousId)) data.Watched.Add(nextId);
        if (data.Followed.Remove(previousId)) data.Followed.Add(nextId);
        foreach (var collection in data.Collections)
            if (collection.TitleIds.Remove(previousId)) collection.TitleIds.Add(nextId);
        // The target keeps its own choice when it already has one.
        Move(data.TitleQualities);
        Move(data.Ratings);
        Move(data.Notes);
        if (data.RecommendationFeedback is { } feedback)
        {
            if (feedback.Liked.Remove(previousId)) feedback.Liked.Add(nextId);
            if (feedback.Disliked.Remove(previousId)) feedback.Disliked.Add(nextId);
            Move(feedback.Dismissed);
        }
        Move(data.Thumbs);
        MyraThumbs.Mirror(data);

        void Move<T>(Dictionary<string, T>? values)
        {
            if (values is not null && values.Remove(previousId, out var value)) values.TryAdd(nextId, value);
        }
    }

    /// Imported collections are added; one the current profile already has keeps the current rules.
    /// A profile that still shows the built-in collections takes the imported ones over the built-ins.
    private static void MergeSmartCollections(EntertainmentPersonalData result, EntertainmentPersonalData incoming)
    {
        if (incoming.SmartCollections is not { } imported) return;
        if (result.SmartCollections is not { } current)
        {
            result.SmartCollections = imported.Select(c => c.Clone()).ToList();
            return;
        }
        foreach (var collection in imported)
            if (current.Count < SmartCollectionRules.MaximumCollections && current.All(c => c.Id != collection.Id))
                current.Add(collection.Clone());
    }
}
