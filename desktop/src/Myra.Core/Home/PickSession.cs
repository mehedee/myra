namespace Myra.Core;

/// "Pick for Me": one suggestion at a time from a ranked list. Suggest Another never repeats a title until
/// every match has been shown once. It ranks on this computer and never starts playback.
public sealed class PickSession(string scope, IEnumerable<MyraRecommendation> picks)
{
    public const int Limit = 120;

    private readonly List<MyraRecommendation> _picks = [.. picks];
    private int _index;

    /// Where the picks come from, shown to the user, for example "your Watchlist".
    public string Scope { get; } = scope;
    public IReadOnlyList<MyraRecommendation> Picks => _picks;
    /// True after the list wrapped round, so the view can say that every match was shown.
    public bool HasWrapped { get; private set; }
    public MyraRecommendation? Current => _index < _picks.Count ? _picks[_index] : null;
    public bool CanSuggestAnother => _picks.Count > 1;

    public void SuggestAnother()
    {
        if (!CanSuggestAnother) return;
        _index++;
        if (_index < _picks.Count) return;
        _index = 0;
        HasWrapped = true;
    }

    /// Drops the current title for this evening and moves to the next one.
    public void DismissCurrent()
    {
        if (_index >= _picks.Count) return;
        _picks.RemoveAt(_index);
        if (_index < _picks.Count) return;
        _index = 0;
        HasWrapped = _picks.Count > 0;
    }
}
