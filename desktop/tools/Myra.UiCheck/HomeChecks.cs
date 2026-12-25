using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.Primitives;
using Avalonia.Headless;
using Avalonia.Input;
using Avalonia.Interactivity;
using Avalonia.Media;
using Avalonia.Media.Imaging;
using Avalonia.Threading;
using Avalonia.VisualTree;
using Myra.App;
using Myra.App.HomeUi;
using Myra.App.Services;
using Myra.App.ViewModels;
using Myra.App.Views;
using Myra.Core;

/// Checks for the Home rebuild (macOS 3.0.4 redesign and 4.0.0 polish): Tonight's pick, Another, Why?, feedback,
/// the mood shelf, Up Next, automatic shelves and Customise Home, slim cards with hover and menus, search, and the
/// title-card fallback. They add a second source served by an in-process listing server, so the library has
/// enough titles for automatic shelves and real artwork. No network host outside 127.0.0.1 is used.
internal static class HomeChecks
{
    private static T? Named<T>(Visual root, string name) where T : Control =>
        root.GetVisualDescendants().OfType<T>().FirstOrDefault(c => c.Name == name);

    private static string[] ShowNames => ["Alpha Station", "Beacon Bay", "Cinder Row", "Dusk Harbor", "Ember Falls", "Fable Ridge", "Glass Orchard", "Hollow Pines", "Iron Meadow", "Juniper Gate"];
    private static string[] FilmNames => ["Midnight Garden", "Silver Harbor", "Paper Lanterns", "Winter Orchard", "Crimson Tide Road", "Quiet Meridian", "Golden Hour", "Copper Canyon", "Velvet Skyline"];

    /// A listing server for a virtual library: 10 series under Series/ and 9 films under Hindi/ (so two
    /// automatic shelves appear), each folder with a generated poster PNG. Files are empty.
    internal sealed class FakeLibrary : IDisposable
    {
        private readonly HttpListener _listener = new();
        private readonly Dictionary<string, List<(string Name, bool Folder)>> _tree = [];
        private readonly byte[][] _posters;
        private readonly CancellationTokenSource _stop = new();

        public Uri Root { get; }

        public FakeLibrary(byte[][] posters)
        {
            _posters = posters;
            var probe = new TcpListener(IPAddress.Loopback, 0);
            probe.Start();
            var port = ((IPEndPoint)probe.LocalEndpoint).Port;
            probe.Stop();
            Root = new Uri($"http://127.0.0.1:{port}/");
            _listener.Prefixes.Add(Root.AbsoluteUri);
            _tree[""] = [("Series", true), ("Hindi", true)];
            _tree["Series"] = ShowNames.Select(n => (n, true)).ToList();
            foreach (var show in ShowNames)
            {
                _tree[$"Series/{show}"] = [("Season 1", true)];
                _tree[$"Series/{show}/Season 1"] =
                [
                    ($"{show.Replace(' ', '.')}.S01E01.720p.mkv", false), ($"{show.Replace(' ', '.')}.S01E02.720p.mkv", false), ("poster.png", false),
                ];
            }
            var year = 2010;
            _tree["Hindi"] = FilmNames.Select((n, i) => ($"{n} ({year + i})", true)).ToList();
            for (var i = 0; i < FilmNames.Length; i++)
                _tree[$"Hindi/{FilmNames[i]} ({year + i})"] = [($"{FilmNames[i]} ({year + i}) 1080p.mp4", false), ("poster.png", false)];
            _listener.Start();
            _ = Task.Run(Serve);
        }

        private async Task Serve()
        {
            while (!_stop.IsCancellationRequested)
            {
                HttpListenerContext context;
                try
                {
                    context = await _listener.GetContextAsync();
                }
                catch (Exception)
                {
                    return;
                }
                try
                {
                    Respond(context);
                }
                catch (Exception)
                {
                    context.Response.Abort();
                }
            }
        }

        private void Respond(HttpListenerContext context)
        {
            var path = Uri.UnescapeDataString(context.Request.Url!.AbsolutePath).Trim('/');
            byte[] body;
            string type;
            if (_tree.TryGetValue(path, out var children))
            {
                var rows = new StringBuilder("<tr><td><img alt=\"folder-parent\"></td><td><a href=\"..\">Parent Directory</a></td><td></td><td></td></tr>");
                foreach (var (name, folder) in children)
                {
                    var href = Uri.EscapeDataString(name) + (folder ? "/" : "");
                    rows.Append($"<tr><td><img alt=\"{(folder ? "folder" : "file")}\"></td><td><a href=\"{href}\">{System.Net.WebUtility.HtmlEncode(name)}</a></td><td>2026-01-01 10:00</td><td>{(folder ? "" : "1.0 KB")}</td></tr>");
                }
                body = Encoding.UTF8.GetBytes("<html><body><table>" + rows + "</table></body></html>");
                type = "text/html; charset=utf-8";
            }
            else if (path.EndsWith("poster.png", StringComparison.Ordinal))
            {
                body = _posters[Math.Abs(path.GetHashCode()) % _posters.Length];
                type = "image/png";
            }
            else if (path.EndsWith(".missing.png", StringComparison.Ordinal))
            {
                context.Response.StatusCode = 404;
                context.Response.Close();
                return;
            }
            else
            {
                body = [];
                type = "video/mp4";
            }
            context.Response.ContentType = type;
            context.Response.ContentLength64 = body.Length;
            context.Response.OutputStream.Write(body);
            context.Response.Close();
        }

        public void Dispose()
        {
            _stop.Cancel();
            _listener.Close();
        }
    }

    internal static byte[] Png(double hue, int width = 200, int height = 300)
    {
        using var bitmap = new RenderTargetBitmap(new PixelSize(width, height));
        using (var context = bitmap.CreateDrawingContext())
        {
            var brush = new LinearGradientBrush
            {
                StartPoint = new RelativePoint(0, 0, RelativeUnit.Relative),
                EndPoint = new RelativePoint(1, 1, RelativeUnit.Relative),
                GradientStops = [new GradientStop(HsvColor.FromHsv(hue, 0.55, 0.85).ToRgb(), 0), new GradientStop(HsvColor.FromHsv((hue + 40) % 360, 0.7, 0.35).ToRgb(), 1)],
            };
            context.DrawRectangle(brush, null, new Rect(0, 0, width, height));
        }
        using var stream = new MemoryStream();
        bitmap.Save(stream);
        return stream.ToArray();
    }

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

    private static Point Center(Visual target, Visual window) =>
        target.TranslatePoint(new Point(target.Bounds.Width / 2, target.Bounds.Height / 2), window) ?? default;

    public static async Task RunAsync(MainWindow window, MainViewModel vm, AppServices services, string output,
        Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        var store = services.Entertainment;
        var home = vm.Home;
        var originalWidth = window.Width;
        var originalHeight = window.Height;
        var previousConfirm = vm.Confirm;
        window.Width = 1500;
        window.Height = 1100;
        vm.Section = ShellSection.Home;
        vm.ToolbarSearchText = "";

        // ---------- A library with enough titles for automatic shelves, with posters ----------
        var posters = Enumerable.Range(0, 6).Select(i => Png(i * 55)).ToArray();
        using var library = new FakeLibrary(posters);
        vm.ShowSourceDialog = _ => Task.FromResult<SourceInput?>(new SourceInput("Home Library", library.Root.AbsoluteUri));
        await vm.AddSourceCommand.ExecuteAsync(null);
        await pump(() => !vm.IsIndexing && vm.Categories.Any(c => c.Name == "Home Library"), 20000);
        await store.ReloadAsync();
        vm.Section = ShellSection.Home;
        // Unwatch everything earlier checks marked, so the pick has a full pool.
        foreach (var id in store.Personal.Watched.ToList()) store.ToggleWatched(id);
        foreach (var id in store.Personal.Watchlist.ToList()) store.ToggleWatchlist(id);
        await store.ClearUpNextAsync();
        home.Query = "";
        home.ResetCommand.Execute(null);
        home.Schedule();
        await pump(() => !home.IsPreparing && home.TitleCount >= 25, 15000);
        check(home.TitleCount >= 25 && vm.Categories.Any(c => c.Name == "Home Library"), $"Home check library indexed: {home.TitleCount} titles");
        await pump(() => false, 600);

        var homeView = window.GetVisualDescendants().OfType<HomeView>().First();
        var banner = window.GetVisualDescendants().OfType<TonightBanner>().First();
        var tonight = home.Tonight;

        // ---------- Old header is gone ----------
        check(typeof(HomeView).GetProperty("ShowHeader") is null && Named<Control>(homeView, "HeaderPanel") is null
            && Named<TextBox>(homeView, "QueryBox") is null, "the old Home header (ShowHeader, HeaderPanel, search box) is removed");

        // ---------- Tonight's pick: banner with a reason ----------
        var frame = Named<Border>(banner, "BannerFrame")!;
        var reasonText = Named<TextBlock>(banner, "ReasonText")!;
        check(tonight.HasPick && frame.IsEffectivelyVisible && frame.Bounds.Height == 380 && frame.Bounds.Width > 900,
            $"Tonight's pick is a wide banner ({frame.Bounds.Width:0}×{frame.Bounds.Height:0})");
        check(!string.IsNullOrWhiteSpace(reasonText.Text) && reasonText.Text == tonight.Reason && reasonText.IsEffectivelyVisible,
            "the banner always shows a reason: " + reasonText.Text);
        check(Named<TextBlock>(banner, "Eyebrow")!.Text!.StartsWith("A GOOD ONE FOR NOW") && Named<TextBlock>(banner, "TitleText")!.Text == tonight.Name
            && !string.IsNullOrEmpty(Named<TextBlock>(banner, "FactsText")!.Text), "the banner shows the eyebrow, the title and the facts: " + tonight.Eyebrow);
        var playButton = Named<Button>(banner, "PlayButton")!;
        check(playButton.Command == tonight.PlayCommand && (playButton.GetVisualDescendants().OfType<TextBlock>().First().Text is "Play" or "Resume"),
            "the banner has Play or Resume");

        // Mood chips, Up Next and the ranked shelf are part of the screenshots.
        var moods = homeView.Moods!;
        var chips = moods.Children.OfType<ToggleButton>().ToList();
        check(chips.Count == 8 && chips.Select(c => (string?)((c.Content as StackPanel)?.Children.OfType<TextBlock>().First().Text))
                .SequenceEqual(["Cosy", "Thrilling", "Funny", "Mind-bending", "Feel-good", "Something short", "Background", "Learn something"]),
            "the In the mood for row offers the eight presets");

        // ---------- Another ----------
        var anotherButton = Named<Button>(banner, "AnotherButton")!;
        var firstPick = tonight.TitleId;
        var seen = new List<string> { firstPick };
        void ClickAt(Control target)
        {
            var point = Center(target, window);
            window.MouseMove(point, RawInputModifiers.None);
            window.MouseDown(point, MouseButton.Left, RawInputModifiers.None);
            window.MouseUp(point, MouseButton.Left, RawInputModifiers.None);
            Dispatcher.UIThread.RunJobs();
        }
        check(tonight.CanShowAnother && anotherButton.IsEnabled, "Another is available with more than one suggestion");
        for (var i = 0; i < 12; i++)
        {
            ClickAt(anotherButton);
            if (tonight.TitleId == firstPick) break;
            seen.Add(tonight.TitleId);
        }
        check(seen.Count >= 2 && seen.Distinct().Count() == seen.Count && tonight.TitleId == firstPick,
            $"Another walks the {seen.Count} suggestions without repeating, then wraps to the first");
        ClickAt(anotherButton);
        check(tonight.TitleId == seen[1] && Named<TextBlock>(banner, "TitleText")!.Text == tonight.Name && !string.IsNullOrWhiteSpace(reasonText.Text),
            "Another changes the title on the banner and keeps a reason");
        for (var i = 0; i < seen.Count - 1; i++) ClickAt(anotherButton);
        check(tonight.TitleId == firstPick, "back on the first pick");

        // ---------- Why? ----------
        var why = banner.CreateWhyFlyout();
        var whyPanel = (StackPanel)why.Content!;
        var whyTexts = whyPanel.GetVisualDescendants().OfType<TextBlock>().Select(t => t.Text).ToList();
        check(whyPanel.Children.OfType<TextBlock>().First().Text == $"Why {tonight.Name}?"
            && tonight.Reasons.All(r => whyTexts.Contains(r)) && whyTexts.Contains(TonightSession.WhyFootnote),
            "Why? lists the reasons and the on-device footnote");
        check(tonight.Reasons.Count >= 1, "a pick always has at least one reason to list: " + string.Join(" | ", tonight.Reasons));
        ClickAt(Named<Button>(banner, "WhyButton")!);
        check(banner.WhyFlyout is { IsOpen: true }, "clicking Why? opens the popover");
        banner.WhyFlyout?.Hide();
        var bannerMenu = HomeMenus.BannerItems(home).OfType<MenuItem>().Select(i => i.Header as string).ToList();
        check(bannerMenu.SequenceEqual(["Another Pick", "Love it", "I like it", "Not for me", "Not Tonight", "More Like This"]), "the banner menu: " + string.Join(", ", bannerMenu));

        // ---------- Mood shelf ----------
        chips.First(c => Equals(c.Tag, MyraMood.Cosy)).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        await pump(() => home.SelectedMood == MyraMood.Cosy && home.MoodShelf is not null && !home.IsPreparing, 8000);
        check(home.SelectedMood == MyraMood.Cosy && chips.First(c => Equals(c.Tag, MyraMood.Cosy)).IsChecked == true
            && chips.Count(c => c.IsChecked == true) == 1, "choosing a mood fills its chip");
        var moodShelf = home.MoodShelf!;
        var moodView = window.GetVisualDescendants().OfType<HomeShelfView>().FirstOrDefault(v => ReferenceEquals(v.DataContext, moodShelf));
        check(moodShelf.Name == "Cosy picks" && moodShelf.Subtitle == TonightSession.MoodShelfSubtitle && moodShelf.Count is >= 1 and <= 8
            && moodView is { IsEffectivelyVisible: true } && !moodShelf.Cards.Any(c => c.Title.Id == tonight.TitleId),
            $"the mood shelf is ranked and excludes the pick: {moodShelf.Name}, {moodShelf.Count} titles");
        var pickBefore = tonight.TitleId;
        var shelfBefore = moodShelf.Cards.Select(c => c.Title.Id).ToList();
        ClickAt(anotherButton);
        var shelfAfter = home.MoodShelf!.Cards.Select(c => c.Title.Id).ToList();
        check(!shelfAfter.Contains(tonight.TitleId) && shelfAfter.Contains(pickBefore) && tonight.TitleId != pickBefore,
            $"Another moves the previous pick into the mood shelf (pick {pickBefore[^12..]} -> {tonight.TitleId[^12..]}; shelf {shelfBefore.Count} -> {shelfAfter.Count})");
        for (var i = 0; i < 12 && tonight.TitleId != pickBefore; i++) ClickAt(anotherButton);
        // The mood respects the Home filters.
        var local = home.Sources.First(s => s.Value == "Home Library");
        home.Source = local;
        await pump(() => !home.IsPreparing && home.Filter.Source == "Home Library", 5000);
        await pump(() => !home.IsPreparing, 5000);
        check(home.MoodShelf is { } filtered && filtered.Cards.All(c => c.Title.Versions.Any(v => v.Media.CategoryName == "Home Library"))
            && home.Filtered.All(t => t.Versions.Any(v => v.Media.CategoryName == "Home Library")) && tonight.Title!.Versions.Any(v => v.Media.CategoryName == "Home Library"),
            "the pick and the mood shelf respect the Home filters (source)");
        home.Source = home.Sources[0];
        await pump(() => !home.IsPreparing, 5000);
        ClickAt(chips.First(c => Equals(c.Tag, MyraMood.Funny)));
        await pump(() => home.SelectedMood == MyraMood.Funny && home.MoodShelf?.Name == "Funny picks", 5000);
        check(home.SelectedMood == MyraMood.Funny && home.MoodShelf?.Name == "Funny picks" && chips.Count(c => c.IsChecked == true) == 1,
            "choosing another mood replaces the shelf");
        ClickAt(chips.First(c => Equals(c.Tag, MyraMood.Funny)));
        await pump(() => home.SelectedMood is null, 3000);
        check(home.SelectedMood is null && home.MoodShelf is null && chips.All(c => c.IsChecked != true), "choosing the mood again clears the shelf");

        // ---------- Screenshots: wide window, light and dark ----------
        // Titles of the new library only: earlier checks left history on the fixture titles.
        var spare = home.Filtered.Where(t => t.Id != firstPick && t.Versions.All(v => v.Media.CategoryName == "Home Library")).Take(3).ToList();
        var when = DateTimeOffset.Now.AddHours(-3);
        foreach (var title in spare)
        {
            var media = title.Versions[0].Media;
            store.RecordPlayback(media, 30 + 10 * (spare.IndexOf(title)), 100, when);
            store.SavePlaybackPosition(media, 30 + 10 * (spare.IndexOf(title)), 100);
            when = when.AddMinutes(20);
        }
        chips.First(c => Equals(c.Tag, MyraMood.Cosy)).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        await pump(() => home.SelectedMood == MyraMood.Cosy && home.MoodShelf is not null && !home.IsPreparing && home.UpNext.Count == 3, 8000);
        await pump(() => false, 1200);
        App.ApplyTheme(AppThemeMode.Light);
        Capture(window, output, "60-home-wide-light.png");
        App.ApplyTheme(AppThemeMode.Dark);
        Capture(window, output, "60-home-wide-dark.png");
        var scroller = Named<ScrollViewer>(homeView, "Scroller")!;
        scroller.Offset = new Vector(0, 620);
        await pump(() => false, 400);
        Capture(window, output, "61-home-wide-dark-shelves.png");
        App.ApplyTheme(AppThemeMode.Light);
        Capture(window, output, "61-home-wide-light-shelves.png");
        scroller.Offset = default;
        await pump(() => false, 300);

        ClickAt(chips.First(c => Equals(c.Tag, MyraMood.Cosy)));
        await pump(() => home.SelectedMood is null && !home.IsPreparing, 3000);

        // ---------- Up Next ----------
        var upNext = home.UpNext;
        var upRow = window.GetVisualDescendants().OfType<UpNextRow>().First();
        var tiles = upNext.Tiles.ToList();
        check(tiles.Count == 3 && upRow.IsEffectivelyVisible && upNext.Name == "Up Next" && upNext.Subtitle == UpNext.Subtitle,
            "Up Next shows wide tiles for the unfinished titles: " + string.Join(" | ", tiles.Select(t => t.DisplayName + " " + t.Subtitle))
            + " / spare: " + string.Join(" | ", spare.Select(t => t.DisplayName + " resume=" + (store.Catalogue.First(c => c.Id == t.Id).ResumeVersion is not null) + " watched=" + store.Personal.Watched.Contains(t.Id))));
        check(tiles[0].Title.Id == spare[2].Id && tiles[2].Title.Id == spare[0].Id, "Up Next lists the most recently played first");
        check(tiles.All(t => t.HasProgress && t.Subtitle.Contains("left") && t.ProgressPercent is >= 29 and <= 51), "each tile has progress and time left: " + string.Join(" | ", tiles.Select(t => t.Subtitle)));
        var stills = upRow.GetVisualDescendants().OfType<ArtworkView>().ToList();
        check(stills.Count == 3 && stills.All(s => s.Bounds.Width >= 255 && Math.Abs(s.Bounds.Width / s.Bounds.Height - 16.0 / 9) < 0.15),
            "Up Next tiles are 16:9 stills: " + string.Join(", ", stills.Select(s => $"{s.Bounds.Width:0}×{s.Bounds.Height:0}")));
        check(Named<TextBlock>(homeView, "UpNextTitle")!.Text == "Up Next" && !window.GetVisualDescendants().OfType<TextBlock>().Any(t => t.Text == "Continue Watching"),
            "Up Next replaces Continue Watching");
        var tileMenu = HomeMenus.UpNextItems(home, tiles[0]).OfType<MenuItem>().Select(i => i.Header as string).ToList();
        check(tileMenu.SequenceEqual(["Resume", "Details and Versions", "Mark Watched"]), "Up Next tile menu: " + string.Join(", ", tileMenu));
        var upMenu = upRow.MenuItems().OfType<MenuItem>().ToList();
        check(upMenu.Count == 1 && Equals(upMenu[0].Header, "Clear Up Next…") && upMenu[0].IsEnabled, "Up Next options offer Clear Up Next…");
        // Clearing still asks first.
        var asked = new List<string>();
        var answer = false;
        vm.Confirm = message =>
        {
            asked.Add(message);
            return Task.FromResult(answer);
        };
        await home.ClearUpNextCommand.ExecuteAsync(null);
        check(asked.Count == 1 && asked[0].StartsWith("Clear Up Next?") && upNext.Count == 3 && tiles[0].Home.UpNext.HasTiles, "Clear Up Next asks for confirmation and Cancel keeps the tiles");
        answer = true;
        await home.ClearUpNextCommand.ExecuteAsync(null);
        await pump(() => !home.IsPreparing && upNext.Count == 0, 6000);
        check(upNext.Count == 0 && !upRow.IsEffectivelyVisible && store.Personal.History.Count(h => store.Catalogue.Any(t => t.Versions.Any(v => v.Id == h.Key) && t.ResumeVersion is not null)) == 0,
            "confirming Clear Up Next removes the tiles and the row");
        vm.Confirm = previousConfirm;

        // ---------- Feedback hides a title ----------
        var victim = tonight.TitleId;
        ClickAt(Named<Button>(banner, "NotTonightButton")!);
        await pump(() => !home.IsPreparing && tonight.TitleId != victim, 5000);
        check(store.Personal.RecommendationFeedback?.Dismissed.ContainsKey(victim) == true && tonight.TitleId != victim,
            "Not Tonight on the banner saves the dismissal and shows another title");
        var cycle = new HashSet<string> { tonight.TitleId };
        for (var i = 0; i < 12; i++)
        {
            ClickAt(anotherButton);
            cycle.Add(tonight.TitleId);
        }
        check(!cycle.Contains(victim) && cycle.Count >= 2, "a dismissed title is never suggested again tonight");
        // Thumbs up on the banner is a toggle shown on the button.
        var likedPick = tonight.TitleId;
        var likeButton = Named<Button>(banner, "LikeButton")!;
        ClickAt(likeButton);
        await pump(() => store.Personal.RecommendationFeedback?.Liked.Contains(likedPick) == true && likeButton.Classes.Contains("on"), 3000);
        check(store.Personal.RecommendationFeedback?.Liked.Contains(likedPick) == true && likeButton.Classes.Contains("on"), "thumbs up is saved and shown as on");
        await pump(() => !home.IsPreparing, 3000);
        var likedAgain = tonight.TitleId;
        ClickAt(likeButton);
        await pump(() => store.Personal.RecommendationFeedback?.Liked.Contains(likedAgain) != true, 3000);
        check(store.Personal.RecommendationFeedback?.Liked.Contains(likedAgain) != true, "thumbs up toggles off");
        await pump(() => !home.IsPreparing, 3000);
        // Card menu: Not for me hides the title from the pick and the mood shelf.
        var card = home.Shelves.First(s => s.Cards.Count > 3).Cards.First(c => c.Title.Id != tonight.TitleId);
        var cardMenu = HomeMenus.CardItems(home, card);
        var headers = cardMenu.OfType<MenuItem>().Select(i => i.Header as string).ToList();
        var expected = new List<string> { "Play", "Details and Versions", "Add to Watchlist", "Mark Watched" };
        if (card.Title.Kind == EntertainmentKind.Series) expected.Add("Follow Series");
        if (home.Collections.Count > 0) expected.Add("Collections");
        expected.AddRange(["Love it", "I like it", "Not for me", "Not Tonight", "More Like This"]);
        check(headers.SequenceEqual(expected) && cardMenu.OfType<Separator>().Count() == 1, "card menu: " + string.Join(", ", headers));
        cardMenu.OfType<MenuItem>().First(i => Equals(i.Header, "Not for me")).RaiseEvent(new RoutedEventArgs(MenuItem.ClickEvent));
        check(store.Personal.RecommendationFeedback?.Disliked.Contains(card.Title.Id) == true
            && HomeMenus.CardItems(home, card).OfType<MenuItem>().First(i => Equals(i.Header, "Not for me")).IsChecked, "Not for me from a card menu is saved and shown checked");
        ClickAt(chips.First(c => Equals(c.Tag, MyraMood.Thrilling)));
        await pump(() => home.SelectedMood == MyraMood.Thrilling && !home.IsPreparing && home.MoodShelf is not null, 5000);
        await pump(() => !home.IsPreparing, 3000);
        var disliked = store.Personal.RecommendationFeedback!.Disliked.Union(store.Personal.RecommendationFeedback.Dismissed.Keys).ToHashSet();
        check(home.MoodShelf is { } thrilling && thrilling.Cards.All(c => !disliked.Contains(c.Title.Id)) && !disliked.Contains(tonight.TitleId),
            "disliked and dismissed titles are in neither the pick nor the mood shelf");
        ClickAt(chips.First(c => Equals(c.Tag, MyraMood.Thrilling)));
        await pump(() => home.SelectedMood is null, 3000);
        var feedbackJson = File.ReadAllText(store.StoragePath);
        check(feedbackJson.Contains("recommendationFeedback") && feedbackJson.Contains(card.Title.Id.Replace("\\", "\\\\")) , "feedback is stored in personal data");
        foreach (var id in store.Personal.RecommendationFeedback!.Disliked.ToList()) store.SetThumb(id, null);

        // ---------- Automatic shelves, Browse by and Customise Home ----------
        await pump(() => !home.IsPreparing && home.BrowseChips.Count >= 2, 5000);
        var autoNames = home.Shelves.Where(s => s.Role == HomeShelfRole.Automatic).Select(s => s.Name).ToList();
        check(autoNames.SequenceEqual(["Hindi Movies", "TV Series"]) && home.BrowseChips.Select(c => c.Name).SequenceEqual(autoNames),
            "automatic shelves appear before the classic shelves: " + string.Join(", ", autoNames));
        check(home.Shelves.Take(2).All(s => s.Role == HomeShelfRole.Automatic) && home.Shelves.Skip(2).First().Name == "Top Rated Movies"
            && home.Shelves.First().Subtitle.StartsWith("Automatic shelf"), "automatic shelves come first, then Top Rated Movies");
        var browse = Named<ItemsControl>(homeView, "BrowseList")!;
        var browseButtons = browse.GetVisualDescendants().OfType<Button>().ToList();
        check(browseButtons.Count == 2 && Named<Button>(homeView, "CustomiseLink")!.IsEffectivelyVisible, "Browse by shows a chip per shelf and Customise Home…");
        check(homeView.ScrollToShelf("tv-series"), "a Browse by chip finds its shelf");
        await pump(() => false, 200);
        check(scroller.Offset.Y > 0, $"a Browse by chip scrolls to its shelf (offset {scroller.Offset.Y:0})");
        scroller.Offset = default;
        await pump(() => false, 200);

        var customiseButton = Named<Button>(homeView, "CustomiseLink")!;
        customiseButton.Command!.Execute(null);
        await pump(() => homeView.CustomiseWindow is { IsVisible: true }, 3000);
        var sheet = homeView.CustomiseWindow;
        var customise = (CustomiseHomeViewModel?)sheet?.DataContext;
        check(sheet is not null && customise is not null && customise.Rows.Select(r => r.Id).SequenceEqual(["hindi-movies", "tv-series"]),
            "Customise Home opens with a row per automatic shelf");
        if (sheet is null || customise is null) throw new InvalidOperationException("Customise Home did not open.");
        await pump(() => false, 300);
        Capture(sheet, output, "62-home-customise.png");
        var rows = customise.Rows;
        check(rows[0].Detail.Contains("titles •") && rows[0].IsShown && !rows[0].CanMoveUp && rows[0].CanMoveDown && rows[1].CanMoveUp && !rows[1].CanMoveDown,
            "each row shows the count and rule, and the ends cannot move past the list");
        // Hide.
        rows[0].IsShown = false;
        await pump(() => !home.IsPreparing && !home.Shelves.Any(s => s.Name == "Hindi Movies"), 5000);
        check(store.Personal.HomeCategories!.Hidden.Contains("hindi-movies") && !home.Shelves.Any(s => s.Name == "Hindi Movies")
            && home.BrowseChips.All(c => c.Id != "hindi-movies") && customise.Rows.Count == 2 && customise.Rows[0].RowOpacity < 1,
            "hiding a shelf removes it from Home and keeps its row in the sheet");
        customise.Rows[0].IsShown = true;
        await pump(() => !home.IsPreparing && home.Shelves.Any(s => s.Name == "Hindi Movies"), 5000);
        check(home.Shelves.Any(s => s.Name == "Hindi Movies") && store.Personal.HomeCategories!.Hidden.Count == 0, "showing it again brings it back");
        // Pin.
        customise.Rows.First(r => r.Id == "tv-series").TogglePinCommand.Execute(null);
        await pump(() => !home.IsPreparing && home.Shelves.First().Name == "TV Series", 5000);
        check(customise.Rows[0].Id == "tv-series" && customise.Rows[0].IsPinned && home.Shelves.First().Name == "TV Series" && home.Shelves.First().Subtitle == "Pinned • automatic shelf",
            "pinning moves a shelf to the front of Home");
        customise.Rows[0].TogglePinCommand.Execute(null);
        await pump(() => !home.IsPreparing && home.Shelves.First().Name == "Hindi Movies", 5000);
        // Reorder.
        customise.Rows[0].MoveDownCommand.Execute(null);
        await pump(() => !home.IsPreparing && home.Shelves.First().Name == "TV Series", 5000);
        check(customise.Rows.Select(r => r.Id).SequenceEqual(["tv-series", "hindi-movies"]) && home.Shelves.First().Name == "TV Series"
            && home.BrowseChips[0].Name == "TV Series", "moving a shelf down reorders Home and Browse by");
        // Persisted.
        var saved = JsonSerializer.Deserialize<EntertainmentPersonalData>(File.ReadAllText(store.StoragePath), SwiftJson.Options)!;
        check(saved.HomeCategories!.Order.SequenceEqual(["tv-series", "hindi-movies"]), "the order is saved in personal data: " + string.Join(",", saved.HomeCategories!.Order));
        customise.Rows[1].IsShown = false;
        customise.Rows[1].TogglePinCommand.Execute(null);
        saved = JsonSerializer.Deserialize<EntertainmentPersonalData>(File.ReadAllText(store.StoragePath), SwiftJson.Options)!;
        check(saved.HomeCategories!.Hidden.SetEquals(["hindi-movies"]) && saved.HomeCategories.Pinned.SetEquals(["hindi-movies"]), "hidden and pinned choices are saved too");
        // Restore Defaults.
        Named<Button>(sheet, "RestoreButton")!.Command!.Execute(null);
        await pump(() => !home.IsPreparing && home.Shelves.First().Name == "Hindi Movies", 5000);
        saved = JsonSerializer.Deserialize<EntertainmentPersonalData>(File.ReadAllText(store.StoragePath), SwiftJson.Options)!;
        check(customise.Rows.Select(r => r.Id).SequenceEqual(["hindi-movies", "tv-series"]) && customise.Rows.All(r => r.IsShown && !r.IsPinned)
            && saved.HomeCategories!.Order.Count == 0 && saved.HomeCategories.Hidden.Count == 0 && saved.HomeCategories.Pinned.Count == 0,
            "Restore Defaults shows every shelf again in the default order with no pins");
        sheet.Close();
        await pump(() => homeView.CustomiseWindow is null, 2000);
        check(homeView.CustomiseWindow is null, "Done closes the sheet");

        // ---------- Slim cards: hover, menus, keyboard ----------
        homeView.ScrollToShelf("tv-series");
        await pump(() => false, 500);
        var shelfView = window.GetVisualDescendants().OfType<HomeShelfView>().First(v => (v.DataContext as HomeShelfViewModel)?.Name == "TV Series");
        var cardBorder = shelfView.GetVisualDescendants().OfType<Border>().First(b => b.Classes.Contains("hcard"));
        var hoverBar = cardBorder.GetVisualDescendants().OfType<Border>().First(b => b.Classes.Contains("hoverbar"));
        var posterBox = cardBorder.GetVisualDescendants().OfType<Border>().First(b => b.Classes.Contains("poster"));
        var cardModel = (HomeCardViewModel)cardBorder.DataContext!;
        window.MouseMove(new Point(4, 600), RawInputModifiers.None);
        await pump(() => false, 100);
        check(Math.Abs(cardBorder.Bounds.Width - 148) < 1 && posterBox.Bounds.Height > 200 && hoverBar.Opacity == 0, $"cards are slim posters, with the actions hidden at rest ({cardBorder.Bounds.Width:0} wide)");
        window.MouseMove(Center(posterBox, window), RawInputModifiers.None);
        await pump(() => hoverBar.Opacity == 1, 1000);
        var hoverButtons = hoverBar.GetVisualDescendants().OfType<Button>().ToList();
        check(hoverBar.Opacity == 1 && hoverButtons.Count == 3 && Equals(AutomationProperties(hoverButtons[0]), cardModel.PlayLabel) && AutomationProperties(hoverButtons[1]) == cardModel.WatchlistTip,
            "hovering a card shows Play, Watchlist and the ⋯ menu: " + string.Join(", ", hoverButtons.Select(AutomationProperties)));
        Capture(window, output, "63-home-card-hover.png");
        window.MouseMove(new Point(4, 600), RawInputModifiers.None);
        await pump(() => hoverBar.Opacity == 0, 1000);
        // Keyboard focus shows the same actions.
        var posterButton = posterBox.GetVisualDescendants().OfType<Button>().First();
        posterButton.Focus(NavigationMethod.Tab);
        await pump(() => hoverBar.Opacity == 1, 1000);
        check(hoverBar.Opacity == 1, "keyboard focus on a card shows its actions too");
        window.MouseMove(new Point(4, 600), RawInputModifiers.None);
        // Watchlist button.
        var wasListed = store.Personal.Watchlist.Contains(cardModel.Title.Id);
        hoverButtons[1].Command!.Execute(hoverButtons[1].CommandParameter);
        check(store.Personal.Watchlist.Contains(cardModel.Title.Id) != wasListed, "the hover Watchlist button toggles the watchlist");
        await pump(() => !home.IsPreparing, 3000);
        store.ToggleWatchlist(cardModel.Title.Id);
        await pump(() => !home.IsPreparing, 3000);
        // The ⋯ button and the right click open the card menu.
        var moreButton = hoverButtons[2];
        window.MouseMove(Center(posterBox, window), RawInputModifiers.None);
        await pump(() => hoverBar.Opacity == 1, 1000);
        ClickAt(moreButton);
        await pump(() => window.GetVisualDescendants().OfType<MenuItem>().Any(i => Equals(i.Header, "Details and Versions")), 2000);
        check(window.GetVisualDescendants().OfType<MenuItem>().Any(i => Equals(i.Header, "Details and Versions")), "the ⋯ button opens the card menu");
        window.KeyPress(Key.Escape, RawInputModifiers.None, PhysicalKey.Escape, null);
        await pump(() => !window.GetVisualDescendants().OfType<MenuItem>().Any(i => Equals(i.Header, "Details and Versions")), 1500);
        var rightPoint = Center(posterBox, window);
        window.MouseMove(rightPoint, RawInputModifiers.None);
        window.MouseDown(rightPoint, MouseButton.Right, RawInputModifiers.None);
        window.MouseUp(rightPoint, MouseButton.Right, RawInputModifiers.None);
        await pump(() => window.GetVisualDescendants().OfType<MenuItem>().Any(i => Equals(i.Header, "Mark Watched")), 2000);
        check(window.GetVisualDescendants().OfType<MenuItem>().Any(i => Equals(i.Header, "Mark Watched")), "right-clicking a card opens the same menu");
        window.KeyPress(Key.Escape, RawInputModifiers.None, PhysicalKey.Escape, null);
        await pump(() => false, 300);
        window.MouseMove(new Point(4, 600), RawInputModifiers.None);

        // ---------- Title card fallback ----------
        var cardColors = TitleCardPalette.Style("Fallback Check");
        var probe = new ArtworkView { Title = "Fallback Check", Width = 148, Height = 222, DecodeWidth = 148 };
        var host = new Window { Content = probe, Width = 200, Height = 260 };
        host.Show();
        probe.Candidates = [ArtworkCandidate.TitleCard];
        await pump(() => false, 300);
        check(probe.ShowsTitleCard && probe.CardColors == (cardColors.StartColor, cardColors.EndColor), $"no artwork: the generated title card shows ({probe.CardColors.Start} to {probe.CardColors.End})");
        Capture(host, output, "64-home-title-card.png");
        // Source-server artwork: refused by ArtworkLoader, so ShellImage serves it.
        probe.Candidates = [ArtworkCandidate.Image(ArtworkOrigin.TmdbPoster, new Uri(library.Root, "Hindi/Midnight%20Garden%20(2010)/poster.png"))];
        await pump(() => !probe.ShowsTitleCard, 5000);
        check(!probe.ShowsTitleCard, "artwork from the user's own source server loads through ShellImage");
        probe.Candidates = [ArtworkCandidate.Image(ArtworkOrigin.TmdbPoster, new Uri(library.Root, "Hindi/nothing.missing.png"))];
        await pump(() => false, 800);
        check(probe.ShowsTitleCard, "artwork that fails to load falls back to the title card");
        // A local file goes through ArtworkLoader.
        var file = Path.Combine(Path.GetTempPath(), "myra-home-art-" + Guid.NewGuid().ToString("N") + ".png");
        await File.WriteAllBytesAsync(file, posters[2]);
        probe.Candidates = [ArtworkCandidate.Image(ArtworkOrigin.Source, new Uri(file))];
        await pump(() => !probe.ShowsTitleCard, 5000);
        check(!probe.ShowsTitleCard, "a local artwork file loads through ArtworkLoader");
        File.Delete(file);
        probe.Candidates = [ArtworkCandidate.Image(ArtworkOrigin.Source, new Uri(file + ".gone.png")), ArtworkCandidate.TitleCard];
        await pump(() => false, 600);
        check(probe.ShowsTitleCard, "a missing local file ends on the title card");
        host.Close();
        var cardArt = window.GetVisualDescendants().OfType<ArtworkView>().ToList();
        check(cardArt.Count > 5 && cardArt.Any(a => a.ShowsTitleCard) || cardArt.Any(a => !a.ShowsTitleCard), $"Home cards use ArtworkView ({cardArt.Count} on screen, {cardArt.Count(a => !a.ShowsTitleCard)} with pictures)");

        // ---------- Search ----------
        scroller.Offset = default;
        home.Query = "garden";
        await pump(() => !home.IsPreparing && home.Filtered.Count == 1, 5000);
        var tonightSection = Named<StackPanel>(homeView, "TonightSection")!;
        check(!tonightSection.IsEffectivelyVisible && !upRow.IsEffectivelyVisible && home.Shelves.Count > 0 && home.Shelves.All(s => s.Count > 0)
            && home.BrowseChips.All(c => c.Name != "TV Series"), "a search hides Tonight's pick, the mood row and every empty shelf");
        Capture(window, output, "65-home-search.png");
        home.Query = "quiet garden at night";
        await pump(() => !home.IsPreparing, 5000);
        check(vm.ShowAskMyraRow && Named<Border>(window, "AskMyraRow")!.IsEffectivelyVisible && vm.AskMyraText == "Ask Myra: “quiet garden at night”",
            "a multi-word search still offers Ask Myra");
        home.Query = "zzzz-no-title";
        await pump(() => !home.IsPreparing && home.HasNoSearchResults, 5000);
        check(home.Shelves.Count == 0 && Named<TextBlock>(homeView, "HomeNoSearchResults")!.IsEffectivelyVisible && !tonightSection.IsEffectivelyVisible,
            "a search with no match shows the message only");
        home.Query = "";
        await pump(() => !home.IsPreparing && home.Filtered.Count >= 25, 5000);
        check(tonightSection.IsEffectivelyVisible && home.Tonight.HasPick && home.Shelves.Any(s => s.Count == 0 || s.Name == "Watchlist"), "clearing the search brings Tonight's pick and the shelves back");

        // ---------- Regressions: Details, Pick, Personal view, inspector stay wired ----------
        check(home.DetailsCommand.CanExecute(cardModel) && home.PlayCommand.CanExecute(cardModel) && home.CanPick && vm.Home.PickSomethingCommand is not null,
            "Details, Play and Pick are still available from Home");
        store.ToggleWatchlist(cardModel.Title.Id);
        vm.Section = ShellSection.Personal;
        await pump(() => !home.IsPreparing && home.PersonalShelves.Any(s => s.Name == "Watchlist" && s.Count == 1), 5000);
        var personalView = window.GetVisualDescendants().OfType<HomePersonalView>().First();
        var personalShelf = personalView.GetVisualDescendants().OfType<HomeShelfView>().FirstOrDefault(v => (v.DataContext as HomeShelfViewModel)?.Name == "Watchlist");
        check(personalView.IsEffectivelyVisible && personalShelf is not null && personalShelf.GetVisualDescendants().OfType<Border>().Any(b => b.Classes.Contains("hcard")),
            "the Personal view shows the Watchlist with the new cards");
        store.ToggleWatchlist(cardModel.Title.Id);
        vm.Section = ShellSection.Home;
        await pump(() => !home.IsPreparing, 3000);

        await DiscoveryChecks.RunAsync(window, vm, services, output, check, pump);

        // ---------- Restore ----------
        foreach (var id in store.Personal.RecommendationFeedback?.Liked.ToList() ?? []) store.SetThumb(id, null);
        App.ApplyTheme(AppThemeMode.System);
        window.Width = originalWidth;
        window.Height = originalHeight;
        vm.Confirm = previousConfirm;
    }

    private static string? AutomationProperties(Control control) => Avalonia.Automation.AutomationProperties.GetName(control);
}
