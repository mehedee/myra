using Myra.Core;

namespace Myra.Core.Tests;

/// Port of the navigation and Open Quickly parts of the macOS ShellNavigationTests.
public class ShellNavigationTests
{
    [Fact]
    public void TitlePagesSitOverThePageTheyWereOpenedFrom()
    {
        var navigator = new ShellNavigator();
        navigator.Open(ShellRoute.Section("Movies"));
        navigator.Open(ShellRoute.Title("a"));
        navigator.Open(ShellRoute.Title("b"));
        Assert.Equal(ShellRoute.Section("Movies"), navigator.Base);
        Assert.Equal("Movies", navigator.Section);
        navigator.Back();
        Assert.Equal(ShellRoute.Title("a"), navigator.Current);
        navigator.Back();
        Assert.Equal(ShellRoute.Section("Movies"), navigator.Current);
        Assert.True(navigator.CanGoForward);
        navigator.Open(ShellRoute.Section("Home"));
        Assert.False(navigator.CanGoForward);
    }

    [Fact]
    public void OpeningThePageThatIsShownAddsNothing()
    {
        var navigator = new ShellNavigator();
        navigator.Open(ShellRoute.Section("Home"));
        Assert.False(navigator.CanGoBack);
    }

    [Fact]
    public void TheBaseChangesForAPageButNotForATitle()
    {
        var navigator = new ShellNavigator();
        var changes = 0;
        navigator.BaseChanged += () => changes++;
        navigator.Open(ShellRoute.Title("a"));
        navigator.Back();
        Assert.Equal(0, changes);
        navigator.Open(ShellRoute.Section("Series"));
        Assert.Equal(1, changes);
        navigator.Back();
        Assert.Equal(2, changes);
    }

    [Fact]
    public void HistoryIsBounded()
    {
        var navigator = new ShellNavigator();
        for (var index = 0; index < 200; index++) navigator.Open(ShellRoute.Title($"{index}"));
        Assert.Equal(ShellNavigator.Limit, navigator.History.Count);
        Assert.Equal(ShellRoute.Title("199"), navigator.Current);
        while (navigator.CanGoBack) navigator.Back();
        // The first pages fell off; the base of a title with nothing under it is Home.
        Assert.Equal(ShellRoute.Section("Home"), navigator.Base);
    }

    [Fact]
    public void ASeeAllPageKeepsItsListButIsIdentifiedByItsName()
    {
        var navigator = new ShellNavigator();
        var list = new object();
        navigator.Open(ShellRoute.SeeAll("anime", list));
        navigator.Open(ShellRoute.Title("a"));
        Assert.Equal(ShellRoute.SeeAll("anime"), navigator.Base);
        Assert.Same(list, navigator.Base.Payload);
        Assert.Equal("Home", navigator.Section);
    }

    private static EntertainmentTitle Title(string name, double rating = 7) =>
        new(name, name, null, EntertainmentKind.Movie, []) { Metadata = new EntertainmentMetadata { Title = name, Rating = rating } };

    [Fact]
    public void OpenQuicklyPutsNamesThatStartWithTheWordsFirst()
    {
        var catalogue = new[] { Title("The Harbour", 9), Title("Harbour", 5), Title("Harbour Lights"), Title("Summit") };
        Assert.Equal(["Harbour", "Harbour Lights", "The Harbour"], TitleSearch.Find("harbour", catalogue, 8).Select(t => t.Name));
        Assert.Empty(TitleSearch.Find("  ", catalogue, 8));
    }

    [Fact]
    public void OpenQuicklyForgivesASpellingMistakeAndKeepsItsLimit()
    {
        var catalogue = new[] { Title("Harbour"), Title("Summit") };
        Assert.Equal(["Summit"], TitleSearch.Find("sumit", catalogue, 8).Select(t => t.Name));
        Assert.Single(TitleSearch.Find("m", catalogue, 1));
    }
}
