using System.Text.Json;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Headless;
using Avalonia.Input;
using Avalonia.Threading;
using Avalonia.VisualTree;
using Myra.App;
using Myra.App.HomeUi;
using Myra.App.Services;
using Myra.App.ViewModels;
using Myra.App.Views;
using Myra.Core;

/// Checks for the Discovery v2 UI: hero, rows, preview, See All, Details and post-play. Runs on the Home check library
/// with fixture metadata written to the index cache. No trailer is opened and nothing leaves the machine.
internal static class DiscoveryChecks
{
    private static T? Named<T>(Visual root, string name) where T : Control =>
        root.GetVisualDescendants().OfType<T>().FirstOrDefault(c => c.Name == name);

    private static void Capture(Window target, string output, string name)
    {
        for (var i = 0; i < 3; i++)
        {
            Dispatcher.UIThread.RunJobs();
            AvaloniaHeadlessPlatform.ForceRenderTimerTick();
        }
        target.CaptureRenderedFrame()?.Save(Path.Combine(output, name));
        Console.WriteLine("saved " + name);
    }

    public static async Task RunAsync(MainWindow window, MainViewModel vm, AppServices services, string output,
        Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        var store = services.Entertainment;
        var home = vm.Home;
        vm.Section = ShellSection.Home;
        App.ApplyTheme(AppThemeMode.Dark);

        async Task Settle()
        {
            await pump(() => false, 700);
            await pump(() => !home.IsPreparing && !home.IsRanking, 8000);
        }
        void ClickAt(Control target)
        {
            var point = target.TranslatePoint(new Point(target.Bounds.Width / 2, target.Bounds.Height / 2), window) ?? default;
            window.MouseMove(point, RawInputModifiers.None);
            window.MouseDown(point, MouseButton.Left, RawInputModifiers.None);
            window.MouseUp(point, MouseButton.Left, RawInputModifiers.None);
            Dispatcher.UIThread.RunJobs();
        }

        await Settle();
        var banner = window.GetVisualDescendants().OfType<TonightBanner>().First();
        var trailerButton = Named<Button>(banner, "TrailerButton")!;
        check(!trailerButton.IsVisible, "the hero hides Trailer without a trailer key");

        // ---------- Fixture metadata ----------
        var genres = new[] { "Drama", "Thriller", "Comedy" };
        var library = store.Catalogue.Where(t => t.Versions.All(v => v.Media.CategoryName == "Home Library")).ToList();
        for (var i = 0; i < library.Count; i++)
        {
            var title = library[i];
            var metadata = new EntertainmentMetadata
            {
                ProviderId = 1000 + i, Title = title.Name, Overview = "A quiet town keeps a secret that returns every winter, and one keeper has to read it aloud before the thaw.",
                Tagline = "Every light leaves a shadow.", Certification = "PG-13", Rating = 6.0 + i % 4, VoteCount = 500 + i, ReleaseDate = $"{2000 + i}-03-01",
                Genres = [genres[i % 3], genres[(i + 1) % 3]], Language = "en", RuntimeMinutes = 80 + i * 3, TrailerKey = "abcDEF12345",
                ImdbRating = 7.4, RottenTomatoes = 91, Directors = [new MetadataPerson(1, "Ada Field")],
                Cast = [new MetadataCastMember(10 + i % 3, "Lee Marsh"), new MetadataCastMember(20, "Kit Vale")],
                Keywords = [new MetadataKeyword(i % 3, "secret")], DiscoveryFetchedAt = DateTimeOffset.Now,
            };
            services.Index.SaveMetadata(title.MetadataCacheKey(), JsonSerializer.Serialize(metadata, SwiftJson.Options));
        }
        // A watched title seeds a "Because you watched" row.
        store.ToggleWatched(library[0].Id);
        await store.ReloadAsync();
        home.Schedule();
        await pump(() => store.Catalogue.Any(t => t.Metadata?.TrailerKey is not null), 8000);
        await Settle();

        // ---------- Hero ----------
        var tonight = home.Tonight;
        check(tonight.HasPick && Named<TextBlock>(banner, "MatchText")!.Text!.EndsWith("% match") && Named<TextBlock>(banner, "TaglineText")!.IsEffectivelyVisible
            && Named<TextBlock>(banner, "PlotText")!.MaxLines == 3 && tonight.Certification == "PG-13" && trailerButton.IsVisible,
            $"the hero shows match, tagline, plot, certification and Trailer: {tonight.MatchText}, {tonight.Facts}");

        // ---------- Rows ----------
        var rows = home.DiscoveryShelves.Select(s => s.Name).ToList();
        var rowViews = Named<ItemsControl>(window, "DiscoveryList")!.GetVisualDescendants().OfType<HomeShelfView>().ToList();
        check(rows.Count >= 1 && rows[0] == "Top Picks for You" && rowViews.Count == rows.Count && home.DiscoveryShelves.All(s => s.Cards.Count >= 4),
            "discovery rows are bound: " + string.Join(", ", rows));
        check(rowViews.All(v => Named<Button>(v, "SeeAllButton")!.IsVisible) && home.DiscoveryShelves[0].Cards.All(c => c.HasMatch),
            "every row has See All and its cards show a match");
        Capture(window, output, "70-discovery-home.png");

        store.SetHomeCategoryHidden("discovery:topPicks", true);
        await Settle();
        check(home.DiscoveryShelves.All(s => s.Name != "Top Picks for You"), "Customise Home can hide a recommendation row group");
        store.SetHomeCategoryHidden("discovery:topPicks", false);
        await Settle();

        // ---------- Thumbs ----------
        var picked = tonight.TitleId;
        ClickAt(Named<Button>(banner, "LoveButton")!);
        await pump(() => store.Personal.Thumbs?.GetValueOrDefault(picked) == "love", 3000);
        var sidecar = File.ReadAllText(store.DiscoveryPath);
        check(store.Personal.Thumbs?.GetValueOrDefault(picked) == "love" && sidecar.Contains("love"), "a thumbs click persists");
        store.SetThumb(picked, null);
        await Settle();

        // ---------- Preview ----------
        var scroller = Named<ScrollViewer>(window.GetVisualDescendants().OfType<HomeView>().First(), "Scroller")!;
        var rowView = Named<ItemsControl>(window, "DiscoveryList")!.GetVisualDescendants().OfType<HomeShelfView>().First();
        scroller.Offset = new Vector(0, rowView.TranslatePoint(default, (Visual)scroller.Content!)!.Value.Y);
        await pump(() => false, 300);
        var poster = rowView.GetVisualDescendants().OfType<PosterCard>().First();
        var posterPoint = poster.TranslatePoint(new Point(70, 100), window)!.Value;
        window.MouseMove(posterPoint, RawInputModifiers.None);
        check(poster.Preview is null, "the preview does not open at once");
        await pump(() => poster.Preview is not null, 2000);
        var preview = poster.Preview?.Child as PreviewCard;
        await pump(() => false, 500);
        check(preview is not null && Named<TextBlock>(preview, "PreviewMatch")!.Text!.EndsWith("% match")
            && !string.IsNullOrEmpty(Named<TextBlock>(preview, "PreviewReason")!.Text) && Named<Button>(preview, "PreviewTrailer")!.IsVisible,
            "hover opens the preview with match, reason and Trailer");
        Capture(window, output, "71-discovery-preview.png");
        poster.ClosePreview();
        window.MouseMove(new Point(2, 2), RawInputModifiers.None);
        poster.GetVisualDescendants().OfType<Button>().First().Focus(NavigationMethod.Tab);
        await pump(() => poster.Preview is not null, 2000);
        check(poster.Preview is not null, "keyboard focus opens the same preview");

        // Down moves into the preview, Escape returns to the card, Tab past the end closes it.
        Control? Focused() => TopLevel.GetTopLevel(window)!.FocusManager!.GetFocusedElement() as Control;
        bool InPreview() => poster.Preview?.Child is Control { IsKeyboardFocusWithin: true };
        void Press(PhysicalKey key)
        {
            window.KeyPressQwerty(key, RawInputModifiers.None);
            window.KeyReleaseQwerty(key, RawInputModifiers.None);
            Dispatcher.UIThread.RunJobs();
        }
        var tile = Focused()!;
        Press(PhysicalKey.ArrowDown);
        await pump(InPreview, 2000);
        await pump(() => false, 500);
        check(InPreview() && Focused() is Button, "Down on a focused card moves into the preview");
        Press(PhysicalKey.Escape);
        await pump(() => false, 700);
        check(poster.Preview is null && ReferenceEquals(Focused(), tile), "Escape returns to the card and the preview stays closed");
        Press(PhysicalKey.ArrowDown);
        await pump(InPreview, 2000);
        var presses = 0;
        while (InPreview() && presses++ < 12) Press(PhysicalKey.Tab);
        check(presses > 1 && poster.Preview is null && Focused() is { } after && !ReferenceEquals(after, tile),
            $"tabbing out of the preview closes it ({presses} presses)");
        poster.ClosePreview();
        scroller.Offset = default;

        // ---------- See All ----------
        home.SeeAllCommand.Execute(home.DiscoveryShelves[0]);
        await pump(() => false, 500);
        var browse = home.Browse!;
        var view = window.GetVisualDescendants().OfType<BrowseView>().First();
        check(browse is not null && view.IsEffectivelyVisible && browse.Results.Count >= home.DiscoveryShelves[0].Count
            && Named<TextBlock>(view, "ResultCount")!.Text == browse.CountText, "See All opens a grid with a result count: " + browse!.CountText);
        var recommended = browse.Results.Select(t => t.Id).ToList();
        browse.Sort = browse.SortChoices.First(c => c.Key == DiscoverySortKey.Title);
        var alphabetical = browse.Results.Select(t => t.Id).ToList();
        browse.ToggleDirectionCommand.Execute(null);
        check(!recommended.SequenceEqual(alphabetical) && browse.Results.Select(t => t.Id).SequenceEqual(alphabetical.AsEnumerable().Reverse()),
            "the See All sort and direction change the order");
        check(services.Store.Settings.BrowseSorts.GetValueOrDefault("discovery:topPicks") == "Title-", "the last sort is remembered per page");
        var total = browse.Results.Count;
        browse.Facets.First(f => f.Name == "Genre").Options[0].IsChecked = true;
        var filtered = browse.Results.Count;
        browse.ClearFiltersCommand.Execute(null);
        check(filtered < total && browse.Results.Count == total, $"filters narrow the grid ({filtered} of {total}) and Clear filters restores it");
        await pump(() => false, 500);
        Capture(window, output, "72-discovery-see-all.png");
        home.CloseBrowseCommand.Execute(null);
        home.SeeAllCommand.Execute(home.DiscoveryShelves[0]);
        check(home.Browse!.Sort.Key == DiscoverySortKey.Title && home.Browse.IsReversed, "reopening the page restores its sort");
        home.CloseBrowseCommand.Execute(null);

        // ---------- See All follows changes ----------
        home.SeeAllCommand.Execute(home.DiscoveryShelves.First(s => s.Name == "Top Picks for You"));
        var page = home.Browse!;
        page.Sort = page.SortChoices.First(c => c.Key == DiscoverySortKey.Title);
        var disliked = page.Results[0].Id;
        store.SetThumb(disliked, MyraThumb.Down);
        await Settle();
        check(ReferenceEquals(home.Browse, page) && page.Results.All(t => t.Id != disliked) && page.Cards.All(c => c.Title.Id != disliked),
            "a thumbs-down title leaves Top Picks See All");
        store.SetThumb(disliked, null);
        await Settle();
        home.CloseBrowseCommand.Execute(null);

        var listed = library.Skip(1).Take(2).Select(t => t.Id).ToList();
        foreach (var id in listed.Where(id => !store.Personal.Watchlist.Contains(id))) store.ToggleWatchlist(id);
        await Settle();
        home.SeeAllCommand.Execute(home.PersonalShelves.First(s => s.Name == "Watchlist"));
        page = home.Browse!;
        var kept = page.Cards.First(c => c.Title.Id == listed[1]);
        store.ToggleWatchlist(listed[0]);
        await Settle();
        check(page.Cards.All(c => c.Title.Id != listed[0]) && page.Cards.Any(c => ReferenceEquals(c, kept)),
            "removing from the watchlist removes only that card");
        store.ToggleWatchlist(listed[1]);
        await Settle();
        check(page.IsEmpty && page.Cards.Count == 0, "an emptied watchlist empties its See All page");
        home.CloseBrowseCommand.Execute(null);

        // ---------- Sorting and saving stay off the UI thread ----------
        var fresh = new DiscoveryEngine(store.Catalogue, store.Personal, DateTimeOffset.Now);
        // A folder where the settings file should be makes every save fail.
        var unwritable = Path.Combine(output, "unwritable-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(unwritable);
        var sorting = new BrowseViewModel(home, AppStore.Load(unwritable), "check:sort", "Check", _ => store.Catalogue, fresh);
        check(sorting.IsSorting && sorting.Results.Count == store.Catalogue.Count,
            "an unranked page shows its titles at once and sorts in the background");
        await pump(() => sorting.Sorting.IsCompleted, 5000);
        check(!sorting.IsSorting && sorting.Results.Select(t => t.Id).SequenceEqual(fresh.Sort(store.Catalogue, DiscoverySortKey.Recommended).Select(t => t.Id)),
            "the background sort completes in Recommended order");
        sorting.Sort = sorting.SortChoices.First(c => c.Key == DiscoverySortKey.Title);
        var titles = fresh.Sort(store.Catalogue, DiscoverySortKey.Title).Select(t => t.Id).ToList();
        check(sorting.Results.Select(t => t.Id).SequenceEqual(titles), "the new order applies before the settings write");
        await pump(() => sorting.SettingsSave.IsCompleted, 5000);
        check(sorting.SettingsSave.IsCompletedSuccessfully, "a failed settings write is not thrown");
        Directory.Delete(unwritable, true);

        // ---------- Details ----------
        var shown = store.Catalogue.First(t => t.Id == picked);
        using (var details = new DetailViewModel(vm, shown))
        {
            var detailWindow = new DetailWindow(details) { Width = 900, Height = 1000 };
            detailWindow.Show();
            await pump(() => details.InsightsTask.IsCompleted, 5000);
            await pump(() => false, 500);
            check(details.MatchText.EndsWith("% match") && details.ReasonText.Length > 0 && details.HasSimilar
                && details.Ratings.Contains("IMDb") && details.Ratings.Contains("RT 91%") && details.HasCast && details.HasDirectors
                && Named<Button>(detailWindow, "DetailTrailer")!.IsVisible
                && Named<StackPanel>(detailWindow, "SimilarSection")!.IsVisible,
                $"Details shows match, reason, ratings, credits, Trailer and {details.Similar.Count} similar titles");
            Capture(detailWindow, output, "73-discovery-detail.png");
            var next = details.Similar[0];
            details.ShowSimilarCommand.Execute(next);
            await pump(() => details.InsightsTask.IsCompleted, 5000);
            check(details.Title.Id == next.Title.Id, "a similar poster shows its own Details");
            detailWindow.Close();
        }

        // ---------- More Like This and post-play ----------
        home.ShowSimilar(shown);
        check(home.Browse is { Heading: var heading } && heading.StartsWith("More Like ") && home.Browse.Results.Count > 0, "More Like This lists local similar titles");
        var similar = home.Browse!.Results.Select(t => t.Id).ToList();
        home.Browse.ToggleDirectionCommand.Execute(null);
        check(home.Browse.Results.Select(t => t.Id).SequenceEqual(similar.AsEnumerable().Reverse()), "reversed Recommended reverses the similarity order");
        home.Browse.ToggleDirectionCommand.Execute(null);
        home.CloseBrowseCommand.Execute(null);
        var film = store.Catalogue.First(t => t.Kind == EntertainmentKind.Movie && library.Any(l => l.Id == t.Id) && MyraThumbs.Chosen(store.Personal, t.Id) is null);
        var series = store.Catalogue.First(t => t.Kind == EntertainmentKind.Series && library.Any(l => l.Id == t.Id) && MyraThumbs.Chosen(store.Personal, t.Id) is null);
        vm.OfferPostPlay(series.Versions.OrderBy(v => v.Episode).First().Media, 1);
        check(vm.PostPlay is null, "no prompt while the series has a later episode");
        vm.OfferPostPlay(series.Versions.OrderBy(v => v.Episode).Last().Media, 1);
        check(vm.PostPlay?.TitleId == series.Id, "the last available episode asks for a thumb");
        vm.PostPlay!.DismissCommand.Execute(null);
        vm.OfferPostPlay(film.Versions[0].Media, 0.69);
        check(vm.PostPlay is null, "no prompt when under 70% of the runtime was played");
        vm.OfferPostPlay(film.Versions[0].Media, 0.7);
        await pump(() => false, 300);
        var card = Named<Border>(window, "PostPlayCard")!;
        check(card.IsVisible && Named<TextBlock>(window, "PostPlayQuestion")!.Text == $"Did you like {film.DisplayName}?", "a finished movie asks for a thumb");
        Capture(window, output, "74-discovery-post-play.png");
        // A folder where the temporary file goes makes the thumb save fail.
        Directory.CreateDirectory(store.DiscoveryPath + ".restore-tmp.tmp");
        ClickAt(Named<Button>(Named<ThumbBar>(window, "PostPlayThumbs")!, "LikeButton")!);
        await pump(() => false, 300);
        check(vm.PostPlay is not null && card.IsVisible && Named<TextBlock>(window, "PostPlayError")!.IsEffectivelyVisible
            && MyraThumbs.Chosen(store.Personal, film.Id) is null, "a failed thumb save keeps the card and shows an error");
        Directory.Delete(store.DiscoveryPath + ".restore-tmp.tmp");
        store.ClearError();
        ClickAt(Named<Button>(Named<ThumbBar>(window, "PostPlayThumbs")!, "LikeButton")!);
        check(store.Personal.Thumbs?.GetValueOrDefault(film.Id) == "up" && vm.PostPlay is null && !card.IsVisible, "a post-play thumb is saved and closes the card");
        store.SetThumb(film.Id, null);
        store.ToggleWatched(library[0].Id);
        await Settle();
    }
}
