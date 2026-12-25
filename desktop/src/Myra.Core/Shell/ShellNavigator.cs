namespace Myra.Core;

public enum ShellRouteKind { Section, SeeAll, Title }

/// One page of the main window. Value is a section name, a see-all key or a title id.
/// Payload carries the page's own state (such as a filtered list) and is not part of its identity.
public sealed record ShellRoute(ShellRouteKind Kind, string Value)
{
    public object? Payload { get; init; }

    public static ShellRoute Section(string name) => new(ShellRouteKind.Section, name);
    public static ShellRoute SeeAll(string key, object? payload = null) => new(ShellRouteKind.SeeAll, key) { Payload = payload };
    public static ShellRoute Title(string id) => new(ShellRouteKind.Title, id);

    public bool Equals(ShellRoute? other) => other is not null && Kind == other.Kind && Value == other.Value;
    public override int GetHashCode() => HashCode.Combine(Kind, Value);
}

/// Back and Forward for the main window (macOS ShellNavigator). A title page sits over the page it was
/// opened from, so that page keeps its scroll position and filters.
public sealed class ShellNavigator
{
    public const int Limit = 60;

    private readonly List<ShellRoute> _history;
    private readonly string _home;
    private int _position;

    public ShellNavigator(string home = "Home")
    {
        _home = home;
        _history = [ShellRoute.Section(home)];
    }

    /// Raised after any move.
    public event Action? Changed;
    /// Raised when the page under any title page changes. Search text belongs to that page.
    public event Action? BaseChanged;

    public IReadOnlyList<ShellRoute> History => _history;
    public ShellRoute Current => _history[_position];
    public ShellRoute Base => BaseAt(_position);
    public bool CanGoBack => _position > 0;
    public bool CanGoForward => _position < _history.Count - 1;

    /// The sidebar section of the page: the last section at or before this one.
    public string Section
    {
        get
        {
            for (var index = _position; index >= 0; index--)
                if (_history[index].Kind == ShellRouteKind.Section) return _history[index].Value;
            return _home;
        }
    }

    public void Open(ShellRoute route)
    {
        if (route == Current) return;
        Move(() =>
        {
            _history.RemoveRange(_position + 1, _history.Count - _position - 1);
            _history.Add(route);
            if (_history.Count > Limit) _history.RemoveRange(0, _history.Count - Limit);
            _position = _history.Count - 1;
        });
    }

    public void Back()
    {
        if (CanGoBack) Move(() => _position--);
    }

    public void Forward()
    {
        if (CanGoForward) Move(() => _position++);
    }

    private ShellRoute BaseAt(int position)
    {
        for (var index = position; index >= 0; index--)
            if (_history[index].Kind != ShellRouteKind.Title) return _history[index];
        return ShellRoute.Section(_home);
    }

    private void Move(Action move)
    {
        var before = Base;
        move();
        if (before != Base) BaseChanged?.Invoke();
        Changed?.Invoke();
    }
}
