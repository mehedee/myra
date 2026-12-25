using System.Diagnostics;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.Primitives;
using Avalonia.Headless;
using Avalonia.Input;
using Avalonia.Interactivity;
using Avalonia.Threading;
using Avalonia.VisualTree;
using Myra.App.Chrome;
using Myra.App.HomeUi;
using Myra.App.Pages;
using Myra.App.Services;
using Myra.App.ViewModels;
using Myra.App.Views;
using Myra.Core;
using static PageCheckSupport;

/// Checks for Back and Forward, the Movies and TV Series pages, title pages, Open Quickly and poster keys
/// (MYRA_LIBRARY_ONLY=1). Titles and their details are made here; nothing reaches the network.
internal static class LibraryPageChecks
{
    private const int LargeTitles = 20_000;

    public static async Task RunAsync(MainWindow window, MainViewModel vm, AppServices services, string output,
        Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        var store = services.Entertainment;
        var category = services.Store.Categories[0];
        GlobalSearchResult File(string name, long size) => new(category.Id, category.Name, category.RootUrl!,
            new DirectoryEntry(name, new Uri(category.RootUrl!, "Library/" + Uri.EscapeDataString(name)), EntryKind.File, size),
            "Library/" + name, null);

        var files = new List<GlobalSearchResult>
        {
            File("Harbour Night (2019) 720p.mkv", 700_000_000), File("Harbour Night (2019) 1080p.mkv", 1_900_000_000),
            File("Harbour Night (2019) 2160p.mkv", 4_200_000_000),
        };
        files.AddRange(Enumerable.Range(1, 60).Select(i => File($"Shelf Film {i:00} (20{i % 20:00}) 720p.mkv", 1000 + i)));
        // Twelve seasons: a long third one, a fifth that is not there, a gap in the first, and a special.
        for (var season = 1; season <= 12; season++)
        {
            if (season == 5) continue;
            foreach (var episode in Enumerable.Range(1, season == 3 ? 40 : 6).Where(e => !(season == 1 && e == 4)))
                files.Add(File($"Long Saga S{season:00}E{episode:00} 1080p.mkv", 1000 + episode));
        }
        files.Add(File("Long Saga S00E01 1080p.mkv", 500));
        services.Index.Upsert(files, Guid.NewGuid());
        await store.ReloadAsync();

        void Describe(string name, string genre, double rating, string overview, Dictionary<string, int>? seasons = null,
            Dictionary<string, EntertainmentEpisodeInfo>? episodes = null)
        {
            var title = store.Catalogue.First(t => t.Name == name);
            var metadata = new EntertainmentMetadata
            {
                ProviderId = Math.Abs(name.GetHashCode() % 100_000) + 1, Title = name, Overview = overview, Rating = rating, VoteCount = 1200,
                ReleaseDate = "2019-03-01", Genres = [genre], Language = "en", RuntimeMinutes = 130,
                Directors = [new MetadataPerson(1, "Ada Reyes")], Cast = [new MetadataCastMember(2, "Sam Okoro", "Lead")],
                Tagline = "The tide keeps its own time.", SeasonCounts = seasons, Episodes = episodes, DiscoveryFetchedAt = DateTimeOffset.UtcNow,
            };
            services.Index.SaveMetadata(title.MetadataCacheKey(), System.Text.Json.JsonSerializer.Serialize(metadata, SwiftJson.Options));
        }
        const string synopsis = "A harbour pilot takes one last ship through the fog. The crew has its own reasons for the crossing, "
            + "and none of them are on the manifest. By morning the town will have to choose what it believes.";
        Describe("Harbour Night", "Drama", 8.1, synopsis);
        // Eight or more English movies make a category.
        for (var i = 1; i <= 9; i++) Describe($"Shelf Film {i:00}", "Comedy", 6.5, synopsis);
        Describe("Long Saga", "Adventure", 7.6, synopsis,
            Enumerable.Range(1, 12).ToDictionary(s => s.ToString(), s => s == 3 ? 40 : 6),
            new() { ["1|1"] = new() { Name = "The First Tide", Minutes = 44 }, ["1|2"] = new() { Name = "Low Water", Minutes = 42 } });
        await store.ReloadAsync();
        var movie = store.Catalogue.First(t => t.Name == "Harbour Night");
        var saga = store.Catalogue.First(t => t.Name == "Long Saga");
        check(movie.Versions.Count == 3 && movie.Metadata is not null && saga.Metadata?.SeasonCounts?.Count == 12, "the fixtures load with their details");

        var toolbar = window.FindControl<ShellToolbar>("Toolbar")!;
        var back = toolbar.FindControl<Button>("BackNavButton")!;
        var forward = toolbar.FindControl<Button>("ForwardNavButton")!;
        var host = window.FindControl<TitlePageHost>("TitleHost")!;
        var movies = window.FindControl<CataloguePage>("MoviesPageHost")!;
        var seriesPage = window.FindControl<CataloguePage>("SeriesPageHost")!;
        var palette = window.FindControl<OpenQuickly>("Palette")!;
        void Press(PhysicalKey key, RawInputModifiers modifiers = RawInputModifiers.None, string? symbol = null)
        {
            window.KeyPressQwerty(key, modifiers);
            window.KeyReleaseQwerty(key, modifiers);
            Dispatcher.UIThread.RunJobs();
        }
        InputElement? Focused() => window.FocusManager?.GetFocusedElement() as InputElement;

        // ---------- Sidebar, commands and history ----------
        vm.Section = ShellSection.Home;
        check(vm.NavItems.Take(3).Select(n => n.Label).SequenceEqual(["Home", "Movies", "TV Series"]), "the sidebar has Movies and TV Series under Home");
        check(MyraCommands.FromShortcut(Key.K, KeyModifiers.Control) == MyraCommand.OpenQuickly
            && MyraCommands.FromShortcut(Key.Left, KeyModifiers.Alt) == MyraCommand.GoBack
            && MyraCommands.FromShortcut(Key.Right, KeyModifiers.Alt) == MyraCommand.GoForward
            && MyraCommands.FromShortcut(Key.OemOpenBrackets, KeyModifiers.Control) == MyraCommand.GoBack
            && MyraCommands.FromShortcut(Key.OemCloseBrackets, KeyModifiers.Control) == MyraCommand.GoForward,
            "Ctrl+K opens quickly; Alt+arrows and Ctrl+brackets go back and forward");

        vm.SelectedNav = vm.NavItems.First(n => n.Section == ShellSection.Movies);
        await pump(() => !movies.IsBusy && vm.Movies.IsLoaded && vm.Movies.Loading.IsCompleted && Cards(movies.Grid) > 0, 8000);
        var total = store.Catalogue.Count(t => t.Kind == EntertainmentKind.Movie);
        check(movies.IsVisible && vm.Movies.Results.Count == total && vm.Movies.CountText == $"{total:N0} titles",
            $"Movies lists every movie with a count ({vm.Movies.CountText})");
        check(!vm.ShowPageTitle && vm.SearchPrompt == "Search movies" && back.IsEnabled && !forward.IsEnabled,
            "the page shows its own heading, searches movies, and Back is offered");
        check(Named<Button>(movies, "GenreFilter") is not null && Named<ToggleButton>(movies, "HideWatchedFilter") is not null
            && movies.GetVisualDescendants().OfType<ToggleButton>().Count(t => (t.Content as string)?.Contains("watched", StringComparison.OrdinalIgnoreCase) == true) == 1,
            "one filter row with a single Hide Watched filter");
        // Earlier checks of the full run leave their own movies behind: count them from the catalogue.
        var dramas = store.Catalogue.Where(t => t.Kind == EntertainmentKind.Movie && t.Metadata?.Genres?.Contains("Drama") == true)
            .Select(t => t.Id).ToHashSet();
        check(dramas.Contains(store.Catalogue.First(t => t.Name == "Harbour Night").Id)
            && vm.Movies.Options("Genre").Any(o => o.Value == "Drama" && o.Count == dramas.Count) && vm.Movies.Options("Quality").Any(o => o.Label == "4K")
            && vm.Movies.Options("Language").All(o => o.Label != ""), "filters count the titles of this page");
        var counts = vm.Movies.Options("Year").Select(o => o.Count).ToList();
        check(counts.Count > 1 && counts.SequenceEqual(counts.OrderDescending()), "filter options that cover the most titles come first");
        await ShotsAsync(window, output, "70-movies", pump);

        async Task Settle(CatalogueViewModel model) => await pump(() => model.Loading.IsCompleted, 8000);
        vm.Movies.Toggle("Genre", "Drama", true);
        await Settle(vm.Movies);
        check(vm.Movies.Results.Select(t => t.Id).ToHashSet().SetEquals(dramas) && vm.Movies.CountText == $"{dramas.Count:N0} of {total:N0} titles"
            && vm.Movies.FacetLabel("Genre") == "Genre · Drama" && Named<Button>(movies, "ClearCatalogueFilters") is { IsVisible: true, Content: "Clear 1" },
            "a genre filter narrows the page, names itself and offers Clear 1: " + vm.Movies.CountText);
        vm.SelectedNav = vm.NavItems.First(n => n.Section == ShellSection.Series);
        await pump(() => !seriesPage.IsBusy && vm.Series.IsLoaded && vm.Series.Loading.IsCompleted, 8000);
        check(seriesPage.IsVisible && vm.Series.ActiveCount == 0 && vm.Series.Results.Any(t => t.Id == saga.Id)
            && vm.Series.Results.All(t => t.Kind == EntertainmentKind.Series), "TV Series keeps its own filters and lists only series");
        back.Command!.Execute(null);
        await pump(() => vm.IsMoviesPage && vm.Movies.Loading.IsCompleted, 3000);
        check(vm.IsMoviesPage && vm.Movies.Results.Count == dramas.Count && forward.IsEnabled, "Back returns to Movies with its filter");
        Press(PhysicalKey.ArrowRight, RawInputModifiers.Alt);
        check(vm.IsSeriesPage, "Alt+Right goes forward");
        Press(PhysicalKey.ArrowLeft, RawInputModifiers.Alt);
        check(vm.IsMoviesPage, "Alt+Left goes back");
        window.MouseDown(new Point(600, 400), MouseButton.XButton2);
        window.MouseUp(new Point(600, 400), MouseButton.XButton2);
        Dispatcher.UIThread.RunJobs();
        check(vm.IsSeriesPage, "the mouse forward button goes forward");
        window.MouseDown(new Point(600, 400), MouseButton.XButton1);
        window.MouseUp(new Point(600, 400), MouseButton.XButton1);
        Dispatcher.UIThread.RunJobs();
        check(vm.IsMoviesPage, "the mouse back button goes back");

        vm.Movies.ClearFilters();
        vm.Movies.HideWatched = true;
        store.ToggleWatched(movie.Id);
        await pump(() => !movies.IsBusy && vm.Movies.Loading.IsCompleted && vm.Movies.Results.Count == total - 1, 8000);
        check(vm.Movies.Results.All(t => t.Id != movie.Id), "Hide watched leaves out a watched movie");
        store.ToggleWatched(movie.Id);
        vm.Movies.ClearFilters();
        vm.ToolbarSearchText = "harbour n";
        await pump(() => !movies.IsBusy && vm.Movies.Loading.IsCompleted && vm.Movies.Results.Count == 1, 8000);
        check(vm.Movies.Results.Select(t => t.Id).SequenceEqual([movie.Id]), "the search field narrows Movies");
        vm.ToolbarSearchText = "";
        await pump(() => !movies.IsBusy && vm.Movies.Loading.IsCompleted && vm.Movies.Results.Count == total, 8000);

        // ---------- Poster keys ----------
        vm.Movies.Sort = vm.Movies.Sorts.First(s => s.Label == "A to Z");
        await Settle(vm.Movies);
        await pump(() => false, 200);
        check(new CatalogueViewModel(vm, EntertainmentKind.Movie).Sort.Label == "A to Z", "the Movies page remembers its sort for the next start");
        vm.Movies.Toggle("Genre", "Drama", true);
        await Settle(vm.Movies);
        Click(Named<Button>(movies, "CataloguePick")!);
        await pump(() => window.OwnedWindows.OfType<PickForMeWindow>().Any(), 5000);
        var pickWindow = window.OwnedWindows.OfType<PickForMeWindow>().FirstOrDefault();
        check(pickWindow?.Pick is { Scope: "Movies", Title: { } picked } && dramas.Contains(picked.Id) && vm.IsMoviesPage,
            "Pick for Me on Movies picks from the filtered page");
        pickWindow?.Close();
        await pump(() => !window.OwnedWindows.OfType<PickForMeWindow>().Any(), 3000);
        vm.Movies.ClearFilters();
        await Settle(vm.Movies);
        await pump(() => false, 200);
        List<PosterCard> Posters() => movies.Grid.GetVisualDescendants().OfType<PosterCard>().ToList();
        var first = Posters()[0];
        first.GetVisualDescendants().OfType<Button>().First().Focus(NavigationMethod.Tab);
        var reached = new HashSet<PosterCard>();
        for (var i = 0; i < 14; i++)
        {
            if ((Focused() as Visual)?.FindAncestorOfType<PosterCard>() is { } card) reached.Add(card);
            Press(PhysicalKey.Tab);
            await pump(() => false, 30);
        }
        check(reached.Count >= 3, $"Tab moves from poster to poster ({reached.Count} reached)");
        var tile = Posters()[1].GetVisualDescendants().OfType<Button>().First();
        tile.Focus(NavigationMethod.Tab);
        var named = ((HomeCardViewModel)Posters()[1].DataContext!).Title;
        Press(PhysicalKey.B);
        await pump(() => !movies.IsBusy && vm.Movies.Loading.IsCompleted, 8000);
        await pump(() => false, 200);
        check(store.Personal.Watchlist.Contains(named.Id), "B on a poster adds it to the Watchlist: " + named.Name);
        check((Focused() as Visual)?.FindAncestorOfType<PosterCard>()?.DataContext is HomeCardViewModel { InWatchlist: true } kept && kept.Title.Id == named.Id,
            "the poster keeps the focus and shows it is in the Watchlist");
        Press(PhysicalKey.B);
        await pump(() => !movies.IsBusy && vm.Movies.Loading.IsCompleted, 8000);
        await pump(() => false, 200);
        check(!store.Personal.Watchlist.Contains(named.Id), "B again removes it");
        foreach (var (key, label) in new[] { (PhysicalKey.Enter, "Enter"), (PhysicalKey.Space, "Space") })
        {
            Press(key);
            await pump(() => vm.IsTitleShown && host.View is not null, 3000);
            check(vm.IsTitleShown && vm.TitlePage!.TitleId == named.Id && window.OwnedWindows.OfType<DetailWindow>().All(w => !w.IsVisible),
                $"{label} opens the title page inside the window");
            await pump(() => false, 200);
            Press(PhysicalKey.Escape);
            await pump(() => !vm.IsTitleShown, 3000);
            await pump(() => false, 200);
            check(!vm.IsTitleShown && vm.IsMoviesPage && (Focused() as Visual)?.FindAncestorOfType<PosterCard>() is not null,
                $"Escape goes back and returns the focus to a poster after {label}");
        }

        // ---------- The page under a title keeps its place ----------
        var scroll = movies.Grid.GetVisualDescendants().OfType<ScrollViewer>().First();
        scroll.Offset = new Vector(0, 900);
        await pump(() => false, 200);
        var offset = scroll.Offset.Y;
        await vm.ShowDetailsAsync(movie);
        await pump(() => host.View is not null, 3000);
        Press(PhysicalKey.ArrowLeft, RawInputModifiers.Alt);
        await pump(() => false, 300);
        check(offset > 0 && Math.Abs(scroll.Offset.Y - offset) < 1, $"Back keeps the scroll position ({offset:0} -> {scroll.Offset.Y:0})");

        // ---------- Movie page ----------
        await vm.ShowDetailsAsync(movie);
        await pump(() => host.View is not null, 3000);
        var page = host.View!;
        var model = vm.TitlePage!;
        await model.Details.InsightsTask;
        await pump(() => false, 300);
        T Part<T>(string name) where T : Control => Named<T>(page, name)!;
        check(Part<SelectableTextBlock>("TitleText").Text == "Harbour Night" && Part<TextBlock>("TitleFactsLine").Text == "★ 8.1 · 2019 · Drama · English · 2h 10m",
            "the movie page shows the title and its facts: " + Part<TextBlock>("TitleFactsLine").Text);
        check(Part<TextBlock>("DetailTagline").Text == "The tide keeps its own time." && Part<TextBlock>("DetailRatings").Text!.Length > 0
            && Part<TextBlock>("DetailDirectors").Text == "Directed by: Ada Reyes" && Part<TextBlock>("DetailCast").Text!.Contains("Sam Okoro"),
            "tagline, ratings, director and cast are on the page");
        check(model.PrimaryLabel.StartsWith("Play 4K · ") && !Part<Button>("StartOverButton").IsVisible && Part<Button>("DownloadButton").IsVisible,
            "Play names the best release, and a file on a server can be downloaded: " + model.PrimaryLabel);
        check(Part<TextBlock>("ReleaseCardHeading").Text == "Selected version" && Part<TextBlock>("ReleaseCardVersion").Text!.StartsWith("4K · "),
            "the selected release appears once");
        var actions = Part<WrapPanel>("DetailActions").Children.OfType<Control>().ToList();
        check(actions.Any(c => c.Name == "DetailTrailer") && actions.Any(c => c.Name == "DetailThumbs") && actions.Any(c => c.Name == "PageWatchlist")
            && actions.Any(c => c.Name == "PageWatched"), "trailer, thumbs, Watchlist and watched sit with Play");
        check(page.GetVisualDescendants().OfType<Expander>().Any(e => e.Header as string == "Correct Match / Grouping") && Part<Grid>("AiRow").IsVisible,
            "Correct Match and the AI tools stay available");
        check(model.Details.HasSimilar && Part<ItemsControl>("SimilarList").ItemCount > 0, "More Like This is on the page");
        await ShotsAsync(window, output, "71-movie-page", pump);

        Click(Part<Button>("ChangeReleaseButton"));
        await pump(() => page.Releases?.IsOpen == true, 2000);
        var releases = ((ScrollViewer)page.Releases!.Content!).Content as StackPanel;
        var options = releases!.Children.OfType<RadioButton>().ToList();
        check(options.Count == 3 && options[0].IsChecked == true, "Change compares the three releases with the best one selected");
        options[2].IsChecked = true;
        Dispatcher.UIThread.RunJobs();
        check(Part<TextBlock>("ReleaseCardVersion").Text!.StartsWith("720p") && model.PrimaryLabel.StartsWith("Play 720p"),
            "choosing a release updates the card and Play");
        page.Releases.Hide();
        model.AlwaysUse("1080p");
        await pump(() => model.Details.AlwaysUseLabel == "Always 1080p", 3000);
        check(store.TitleQuality(movie.Id) == "1080p" && Part<Button>("AlwaysUseButton").IsVisible, "Always use is saved from the page");
        model.AlwaysUse(BestVersionPicker.Highest);
        Part<Button>("PageWatchlist").Command!.Execute(null);
        await pump(() => false, 200);
        check(store.Personal.Watchlist.Contains(movie.Id), "the Watchlist button works on the page");
        Part<Button>("PageWatchlist").Command!.Execute(null);
        string? copied = null;
        var copy = vm.CopyText;
        vm.CopyText = text =>
        {
            copied = text;
            return Task.CompletedTask;
        };
        var guarded = movie.Versions[0] with
        {
            Media = movie.Versions[0].Media with
            {
                Entry = movie.Versions[0].Media.Entry with { Url = new Uri("http://user:secret@example.invalid/a.mkv") },
            },
        };
        await model.CopyLinkAsync(guarded);
        check(copied == "http://example.invalid/a.mkv", "Copy Link leaves the sign-in out: " + copied);
        vm.CopyText = copy;

        // A recommendation opens its own page; Back returns to this one.
        var similar = Part<ItemsControl>("SimilarList").GetVisualDescendants().OfType<Button>().First();
        Click(similar);
        await pump(() => vm.TitlePage?.TitleId != movie.Id, 3000);
        check(vm.IsTitleShown && vm.TitlePage!.TitleId != movie.Id, "a More Like This poster opens that title");
        Press(PhysicalKey.ArrowLeft, RawInputModifiers.Alt);
        await pump(() => vm.TitlePage?.TitleId == movie.Id, 3000);
        check(vm.TitlePage?.TitleId == movie.Id, "Back returns to the first movie");
        vm.Navigator.Back();
        check(!vm.IsTitleShown && vm.IsMoviesPage, "and then to Movies");

        // The sidebar row of the page under a title closes the title.
        await vm.ShowDetailsAsync(movie);
        vm.GoToSection(ShellSection.Movies);
        check(!vm.IsTitleShown && vm.IsMoviesPage, "choosing Movies again leaves the title page");

        // ---------- Series page ----------
        vm.SelectedNav = vm.NavItems.First(n => n.Section == ShellSection.Series);
        await vm.ShowDetailsAsync(saga);
        await pump(() => host.View is not null, 3000);
        page = host.View!;
        model = vm.TitlePage!;
        await model.Details.InsightsTask;
        await pump(() => false, 400);
        check(model.PrimaryLabel == "Play S1 E1" && Part<TextBlock>("TitleFactsLine").Text!.Contains("12 seasons"),
            "the series page plays the first episode and counts its seasons: " + Part<TextBlock>("TitleFactsLine").Text);
        check(Part<Button>("SeasonButton").Content as string == "Season 1 of 12 ▾" && model.Episodes.Count == 6
            && Texts(page).Contains("1. The First Tide") && Texts(page).Contains("Not in your library"),
            "season 1 shows episode names and its gap");
        check(Part<WrapPanel>("EpisodeStrip").Children.Count == 6, "the episode strip has one cell per episode");
        var summaryScroll = Part<ScrollViewer>("SeriesSummary");
        var episodeScroll = Part<ScrollViewer>("EpisodeScroll");
        episodeScroll.Offset = new Vector(0, 300);
        await pump(() => false, 100);
        check(episodeScroll.Offset.Y > 0 && summaryScroll.Offset.Y == 0, "only the episodes scroll");
        episodeScroll.Offset = default;
        await ShotsAsync(window, output, "72-series-page", pump);

        var seasonFlyout = (Flyout)Part<Button>("SeasonButton").Flyout!;
        seasonFlyout.ShowAt(Part<Button>("SeasonButton"));
        await pump(() => false, 200);
        var seasonList = (StackPanel)((ScrollViewer)((StackPanel)seasonFlyout.Content!).Children[2]).Content!;
        check(seasonList.Children.Count == 13 && seasonList.GetLogicalTexts().Contains("Season 5 is not in your library")
            && seasonList.GetLogicalTexts().Contains("0 of 5 watched"), "the season menu lists every season, its progress and the missing one");
        await ShotsAsync(window, output, "73-season-menu", pump);
        seasonFlyout.Hide();
        model.ShowSeason(5);
        await pump(() => false, 200);
        check(Texts(page).Contains("Season 5 is not in your library.") && model.Episodes.Count == 0, "a missing season says so");
        check(model.GoTo("S3E33") && model.Season == 3 && model.Range == 1, "Go to episode opens the right season and range");
        await pump(() => false, 300);
        check(Part<ComboBox>("EpisodeRange").ItemCount == 2 && model.Episodes.Count == 15 && !model.GoTo("S30E1"),
            "a long season is split into ranges, and an unknown episode is refused");
        model.ShowSeason(0);
        check(model.Episodes.Count == 1 && model.CurrentSeason!.Title == "Specials", "Specials are their own part");
        model.ShowSeason(1);
        await pump(() => false, 200);
        var releaseToggle = page.GetVisualDescendants().OfType<ToggleButton>().First(t => (t.Content as string) == "1080p");
        releaseToggle.IsChecked = true;
        await pump(() => false, 200);
        check(page.GetVisualDescendants().OfType<Button>().Any(b => b.Content as string == "Play This Release" && b.IsEffectivelyVisible)
            && page.GetVisualDescendants().OfType<Button>().Any(b => b.Content as string == "Download" && b.IsEffectivelyVisible),
            "an episode's releases offer Play This Release and Download");
        var one = model.Outline.SeasonNumbered(1)!.Entries[0].Versions[0];
        store.RecordPlayback(one.Media, 600, 2640);
        await pump(() => model.PrimaryLabel.StartsWith("Resume"), 4000);
        check(model.PrimaryLabel == "Resume S1 E1 · 34m left" && Texts(page).Any(t => t.StartsWith("Continue · 34m left")),
            "watching an episode turns Play into Resume: " + model.PrimaryLabel);
        await pump(() => false, 200);
        window.Width = 820;
        await pump(() => false, 300);
        check(Named<ScrollViewer>(page, "EpisodeScroll")!.Bounds.Width > 400, "a narrow window puts the summary above the episodes");
        Capture(window, output, "72-series-narrow.png");
        window.Width = 1200;
        await pump(() => false, 200);
        vm.Navigator.Back();

        // ---------- Open Quickly ----------
        vm.Section = ShellSection.Home;
        Press(PhysicalKey.K, RawInputModifiers.Control);
        await pump(() => palette.IsVisible, 2000);
        var query = Named<TextBox>(palette, "QuickQuery")!;
        check(palette.IsVisible && query.IsFocused && palette.Items.Any(i => i.Name == "Movies" && i.Group == "Pages")
            && palette.Items.Any(i => i.Name == "Refresh Library" && i.Group == "Actions"), "Ctrl+K opens with pages and actions and the field focused");
        window.KeyTextInput("harbour");
        await pump(() => palette.Searching.IsCompleted && palette.Items.Any(i => i.Group == "Titles"), 4000);
        check(palette.Items[0] is { Group: "Titles", Name: "Harbour Night" } && palette.SelectedItem == palette.Items[0], "typing finds the movie first");
        await ShotsAsync(window, output, "74-open-quickly", pump);
        check(Named<Button>(palette, "AskMyraAbout") is { IsVisible: true }, "Ask Myra about the words is offered");
        Press(PhysicalKey.Enter);
        await pump(() => vm.IsTitleShown, 3000);
        check(!palette.IsVisible && vm.TitlePage?.TitleId == movie.Id, "Enter opens the title, keyboard only");
        Press(PhysicalKey.K, RawInputModifiers.Control);
        window.KeyTextInput("tv ser");
        await pump(() => palette.Searching.IsCompleted && palette.Items.Any(i => i.Name == "TV Series"), 4000);
        var pageItem = palette.Items.ToList().FindIndex(i => i is { Group: "Pages", Name: "TV Series" });
        for (var i = 0; i < pageItem; i++) Press(PhysicalKey.ArrowDown);
        check(palette.SelectedItem is { Name: "TV Series", Group: "Pages" }, "Down moves through the results");
        Press(PhysicalKey.Enter);
        check(vm.IsSeriesPage && !vm.IsTitleShown && !palette.IsVisible, "Enter opens the page");
        Press(PhysicalKey.K, RawInputModifiers.Control);
        window.KeyTextInput("zzzqqq");
        await pump(() => palette.Searching.IsCompleted, 4000);
        check(palette.Items.Count == 0 && Texts(palette).Contains("Nothing in Myra matches “zzzqqq”."), "no match says so");
        Press(PhysicalKey.Escape);
        check(!palette.IsVisible && vm.IsSeriesPage, "Escape closes it and nothing else");
        Press(PhysicalKey.K, RawInputModifiers.Control);
        window.KeyTextInput("english movies");
        await pump(() => palette.Searching.IsCompleted && palette.Items.Any(i => i.Group == "Categories"), 4000);
        Press(PhysicalKey.Enter);
        await pump(() => vm.Home.IsBrowsing, 3000);
        check(vm.IsHome && vm.Home.Browse?.Heading == "English Movies" && vm.Home.Browse.Results.Count > 0, "a category opens its See All");
        var browse = vm.Home.Browse;
        await vm.ShowDetailsAsync(movie);
        vm.Navigator.Back();
        check(ReferenceEquals(vm.Home.Browse, browse) && !vm.IsTitleShown, "Back from a title returns to the same See All");
        vm.Home.Browse = null;
        check(vm.Navigator.Current == ShellRoute.Section("Home") && !vm.Home.IsBrowsing, "closing See All on Home also steps back");
    }

    /// Both pages with a very large library: filtering and sorting stay off the UI thread and the grid stays small.
    /// Without enough titles already loaded, it adds its own.
    public static async Task LargeAsync(MainWindow window, MainViewModel vm, AppServices services, string output,
        Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        var store = services.Entertainment;
        if (store.Catalogue.Count < LargeTitles)
        {
            var category = services.Store.Categories[0];
            services.Index.Upsert(Enumerable.Range(1, LargeTitles).Select(i =>
            {
                var name = $"Archive Film {i:00000} ({1950 + i % 70}) {(i % 3 == 0 ? "2160p" : "720p")}.mkv";
                return new GlobalSearchResult(category.Id, category.Name, category.RootUrl!,
                    new DirectoryEntry(name, new Uri(category.RootUrl!, "Archive/" + Uri.EscapeDataString(name)), EntryKind.File, 1000 + i),
                    "Archive/" + name, null);
            }).ToList(), Guid.NewGuid());
            await store.ReloadAsync();
        }
        var movies = window.FindControl<CataloguePage>("MoviesPageHost")!;
        vm.Section = ShellSection.Home;
        await pump(() => !vm.Home.IsPreparing, 60000);
        vm.Movies.ClearFilters();

        // The longest a job waited for the UI thread while the action ran: how long the thread was held.
        async Task<double> Stall(Action act, Func<bool> done)
        {
            var longest = 0.0;
            using var stop = new CancellationTokenSource();
            var probe = Task.Run(async () =>
            {
                while (!stop.IsCancellationRequested)
                {
                    var waiting = Stopwatch.StartNew();
                    await Dispatcher.UIThread.InvokeAsync(() => { }, DispatcherPriority.Background);
                    longest = Math.Max(longest, waiting.Elapsed.TotalMilliseconds);
                    await Task.Delay(2);
                }
            });
            await Task.Delay(20);
            act();
            await pump(done, 60000);
            await pump(() => false, 100);
            stop.Cancel();
            await pump(() => probe.IsCompleted, 5000);
            return longest;
        }
        bool Settled() => !movies.IsBusy && vm.Movies.Loading.IsCompleted;
        var open = await Stall(() => vm.Section = ShellSection.Movies, () => Settled() && vm.Movies.Results.Count >= LargeTitles && Cards(movies.Grid) > 0);
        var cards = Cards(movies.Grid);
        check(vm.Movies.Results.Count >= LargeTitles && cards is > 0 and < 120,
            $"{vm.Movies.Results.Count:N0} movies build {cards} cards");
        var filter = await Stall(() => vm.Movies.Toggle("Quality", "2160p", true), () => Settled() && vm.Movies.Results.Count < LargeTitles);
        var search = await Stall(() => vm.ToolbarSearchText = "film 001", () => Settled());
        vm.ToolbarSearchText = "";
        await pump(Settled, 60000);
        // Generous limits: this guards against work moving back onto the UI thread, not against a slow machine.
        check(open < 1000 && filter < 600 && search < 600,
            $"the UI thread is never held long with {LargeTitles:N0}+ titles (open {open:0} ms, filter {filter:0} ms, search {search:0} ms)");
        await ShotsAsync(window, output, "75-movies-large", pump);
        vm.Movies.ClearFilters();
        var palette = window.FindControl<OpenQuickly>("Palette")!;
        var type = await Stall(() => vm.Post(MyraCommand.OpenQuickly), () => palette.IsVisible);
        window.KeyTextInput("archive film 19999");
        await pump(() => palette.Searching.IsCompleted && palette.Items.Any(i => i.Group == "Titles"), 60000);
        check(palette.Items.FirstOrDefault()?.Name == "Archive Film 19999" && type < 500, $"Open Quickly finds one title among {LargeTitles:N0}+ ({type:0} ms to open): " + palette.Items.FirstOrDefault()?.Name);
        palette.Close();
        vm.Section = ShellSection.Home;
    }

    private static int Cards(Control root) => root.GetVisualDescendants().OfType<PosterCard>().Count();

    private static List<string> Texts(Visual root) => root.GetVisualDescendants().OfType<TextBlock>()
        .Where(t => t.IsEffectivelyVisible && t.Text is not null).Select(t => t.Text!).ToList();

    private static List<string> GetLogicalTexts(this Control root) =>
        Avalonia.LogicalTree.LogicalExtensions.GetLogicalDescendants(root).OfType<TextBlock>().Select(t => t.Text ?? "").ToList();

    private static void Click(Button button)
    {
        button.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        Dispatcher.UIThread.RunJobs();
    }
}
