using Avalonia;
using Avalonia.Automation;
using Avalonia.Controls;
using Avalonia.Controls.Primitives;
using Avalonia.Controls.Shapes;
using Avalonia.Interactivity;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Threading;
using Avalonia.VisualTree;
using Myra.App.Chrome;
using Myra.App.Controls;
using Myra.App.ViewModels;
using Myra.Core;

namespace Myra.App.Pages;

/// DataContext: TitlePageViewModel. One view per title; the host makes a new one for another title.
public partial class TitlePageView : UserControl
{
    /// Below this width the summary sits above the rest.
    private const double NarrowWidth = 820;

    private readonly TitlePageViewModel _model;
    private bool? _narrow;
    private bool _expandedOverview;
    private string? _openEpisode;

    // Series layout, built in code.
    private readonly StackPanel _episodeHeader = new() { Spacing = 10, Margin = new Thickness(0, 0, 0, 10) };
    private readonly StackPanel _episodeList = new() { Spacing = 6, Name = "EpisodeList" };
    private ScrollViewer? _episodeScroll;
    private ScrollViewer? _summaryScroll;
    private readonly Button _season = new() { Name = "SeasonButton" };

    public TitlePageView() : this(null!) { }

    public TitlePageView(TitlePageViewModel model)
    {
        InitializeComponent();
        _model = model;
        if (model is null) return;
        DataContext = model;
        if (model.IsSeries) BuildSeries();
        else BuildMovie();

        PlayButton.Click += async (_, _) => await model.PlayPrimaryAsync();
        StartOverButton.Click += async (_, _) => await model.PlaySelectedAsync(fromStart: true);
        DownloadButton.Click += async (_, _) =>
        {
            if (model.Selected is { } version) await model.DownloadAsync(version);
        };
        ChangeReleaseButton.Click += (_, _) => ShowReleases();
        ReadMoreButton.Click += (_, _) =>
        {
            _expandedOverview = !_expandedOverview;
            ShowOverview();
        };
        CollectionsButton.Click += (_, _) =>
        {
            var menu = new MenuFlyout();
            foreach (var (id, label) in model.Details.CollectionChoices)
                menu.Items.Add(new MenuItem { Header = label, Command = model.Details.ToggleCollectionCommand, CommandParameter = id });
            menu.ShowAt(CollectionsButton);
        };
        AlwaysUseButton.Click += (_, _) => ShowAlwaysUse(AlwaysUseButton);
        model.Changed += Render;
        SizeChanged += (_, e) => Arrange(e.NewSize.Width < NarrowWidth);
        Arrange(false);
        Render();
    }

    /// The releases of a movie, in the Change popover (for checks).
    public Flyout? Releases { get; private set; }
    public Button MainButton => PlayButton;

    private void Detach(params Control[] parts)
    {
        foreach (var part in parts)
            if (part.Parent is Panel parent) parent.Children.Remove(part);
    }

    // ---------- Movie ----------

    private void BuildMovie()
    {
        Detach(Art, Summary, ReleaseCard, Info, SimilarSection);
        var top = new Grid { ColumnSpacing = 24, RowSpacing = 16 };
        var right = new StackPanel { Spacing = 16, Children = { Summary, ReleaseCard } };
        top.Children.Add(Art);
        top.Children.Add(right);
        var page = new StackPanel { Spacing = 24, Margin = new Thickness(28, 20, 28, 28), Children = { top, Info, SimilarSection } };
        Host.Children.Add(new ScrollViewer
        {
            Name = "TitleScroll", HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled, Content = page,
        });
    }

    // ---------- Series ----------

    private void BuildSeries()
    {
        Detach(Art, Summary, Info, SimilarSection);
        ReleaseCard.IsVisible = false;
        Art.Width = 150;
        Art.Height = 225;
        var summary = new StackPanel { Spacing = 14, Margin = new Thickness(28, 20, 16, 20), Children = { Art, Summary } };
        _summaryScroll = new ScrollViewer
        {
            Name = "SeriesSummary", HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled, Content = summary,
        };
        // "Always use" moves to the episode header, which it governs.
        Detach(AlwaysUseButton);
        var below = new StackPanel
        {
            Spacing = 24, Margin = new Thickness(0, 24, 0, 0), Children = { Info, SimilarSection },
        };
        _episodeScroll = new ScrollViewer
        {
            Name = "EpisodeScroll", HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled,
            Content = new StackPanel { Margin = new Thickness(0, 0, 14, 28), Children = { _episodeList, below } },
        };
        var right = new DockPanel { Margin = new Thickness(12, 20, 12, 0) };
        DockPanel.SetDock(_episodeHeader, Dock.Top);
        right.Children.Add(_episodeHeader);
        right.Children.Add(_episodeScroll);
        var grid = new Grid();
        grid.Children.Add(_summaryScroll);
        grid.Children.Add(right);
        Host.Children.Add(grid);
    }

    private void Arrange(bool narrow)
    {
        if (narrow == _narrow) return;
        _narrow = narrow;
        if (_model.IsSeries)
        {
            var grid = (Grid)Host.Children[0];
            var (summary, right) = ((Control)grid.Children[0], (Control)grid.Children[1]);
            grid.ColumnDefinitions = new ColumnDefinitions(narrow ? "*" : "360,*");
            grid.RowDefinitions = new RowDefinitions(narrow ? "*,*" : "*");
            Grid.SetColumn(right, narrow ? 0 : 1);
            Grid.SetRow(right, narrow ? 1 : 0);
            Art.IsVisible = !narrow;
        }
        else
        {
            var scroll = (ScrollViewer)Host.Children[0];
            var top = (Grid)((StackPanel)scroll.Content!).Children[0];
            top.ColumnDefinitions = new ColumnDefinitions(narrow ? "*" : "Auto,*");
            top.RowDefinitions = new RowDefinitions(narrow ? "Auto,Auto" : "Auto");
            Grid.SetColumn((Control)top.Children[1], narrow ? 0 : 1);
            Grid.SetRow((Control)top.Children[1], narrow ? 1 : 0);
        }
    }

    // ---------- Render ----------

    private void Render()
    {
        TitleFactsLine.Text = _model.FactsLine;
        TitleMissing.IsVisible = _model.IsMissing;
        DetailActions.IsEnabled = !_model.IsMissing;
        PlayButtonLabel.Text = _model.PrimaryLabel;
        AutomationProperties.SetName(PlayButton, _model.PrimaryLabel);
        ShowOverview();
        if (_model.IsSeries)
        {
            StartOverButton.IsVisible = DownloadButton.IsVisible = false;
            RenderEpisodes();
            return;
        }
        StartOverButton.IsVisible = _model.CanStartOver;
        var row = _model.SelectedRow;
        DownloadButton.IsVisible = row is { CanDownload: true };
        ReleaseCard.IsVisible = row is not null;
        if (row is null) return;
        var many = _model.Details.Title.Versions.Count > 1;
        ReleaseCardHeading.Text = many ? "Selected version" : "Playing from";
        ReleaseCardVersion.Text = row.Heading;
        ReleaseCardDetail.Text = string.Join(" · ", new[]
        {
            row.Version.Media.CategoryName, row.Version.Quality, row.IsLocal ? "On this computer" : null, row.IsAvailable ? null : "File unavailable",
        }.Where(p => !string.IsNullOrEmpty(p))) + "\n" + row.Name + (row.ProgressText.Length > 0 ? "\n" + row.ProgressText : "");
        ChangeReleaseButton.Content = many ? "Change" : "File details";
    }

    private void ShowOverview()
    {
        if (!_model.IsSeries) return;
        TitleOverview.MaxLines = _expandedOverview ? 0 : 3;
        TitleOverview.TextTrimming = TextTrimming.CharacterEllipsis;
        ReadMoreButton.IsVisible = _model.Details.Overview.Length > 180;
        ReadMoreButton.Content = _expandedOverview ? "Show less" : "Read more";
    }

    private void ShowAlwaysUse(Control anchor)
    {
        var menu = new MenuFlyout();
        foreach (var (quality, label) in _model.Details.QualityChoices)
        {
            var item = new MenuItem { Header = label };
            item.Click += (_, _) => _model.AlwaysUse(quality);
            menu.Items.Add(item);
        }
        menu.ShowAt(anchor);
    }

    private ContextMenu ReleaseMenu(ReleaseRow row)
    {
        var menu = new ContextMenu();
        void Add(string header, Func<Task> run, bool enabled = true)
        {
            var item = new MenuItem { Header = header, IsEnabled = enabled };
            item.Click += async (_, _) => await run();
            menu.Items.Add(item);
        }
        Add("Play", () => _model.PlayAsync(row.Version), row.IsAvailable);
        Add("Download", () => _model.DownloadAsync(row.Version), row.CanDownload);
        Add("Copy Link", () => _model.CopyLinkAsync(row.Version), !row.IsLocal);
        return menu;
    }

    private static TextBlock Caption(string text) => new() { Text = text, Classes = { "caption" }, TextWrapping = TextWrapping.Wrap };

    /// What a release says about itself, the same for a movie and an episode.
    private static StackPanel ReleaseText(ReleaseRow row)
    {
        var heading = new WrapPanel { ItemSpacing = 8 };
        heading.Children.Add(new TextBlock { Text = row.Heading, FontWeight = FontWeight.SemiBold });
        if (row.IsRecommended) heading.Children.Add(Badge("Recommended"));
        if (row.IsLastPlayed) heading.Children.Add(Badge("Previously played"));
        if (row.MinutesLeft is { } left) heading.Children.Add(Caption($"{left}m left"));
        if (!row.IsAvailable) heading.Children.Add(Badge("Unavailable"));
        var panel = new StackPanel { Spacing = 2, Children = { heading } };
        panel.Children.Add(Caption(row.Name));
        panel.Children.Add(Caption(row.QualityText));
        panel.Children.Add(Caption(row.SourceText));
        panel.Children.Add(Caption(row.RelativePath));
        if (row.ProgressText.Length > 0) panel.Children.Add(Caption(row.ProgressText));
        return panel;
    }

    private static Border Badge(string text) => new()
    {
        Padding = new Thickness(6, 1), CornerRadius = new CornerRadius(4), VerticalAlignment = VerticalAlignment.Center,
        [!Border.BackgroundProperty] = new Avalonia.Markup.Xaml.MarkupExtensions.DynamicResourceExtension("MyraFill2Brush"),
        Child = new TextBlock { Text = text, FontSize = 10.5, FontWeight = FontWeight.Bold },
    };

    /// Change: every release side by side. A click selects; a double click plays.
    private void ShowReleases()
    {
        var list = new StackPanel { Spacing = 4, Width = 520, Name = "ReleaseList" };
        var flyout = new Flyout
        {
            Placement = PlacementMode.BottomEdgeAlignedRight,
            Content = new ScrollViewer { MaxHeight = 380, Content = list },
        };
        foreach (var row in _model.Rows(_model.Details.Title.Versions))
        {
            var option = new RadioButton
            {
                GroupName = "Release", IsChecked = row.IsSelected, Content = ReleaseText(row), Tag = row.Id,
                HorizontalAlignment = HorizontalAlignment.Stretch, ContextMenu = ReleaseMenu(row),
            };
            AutomationProperties.SetName(option, row.Heading + " " + row.Name);
            option.IsCheckedChanged += (_, _) =>
            {
                if (option.IsChecked == true) _model.Select(row.Id);
            };
            option.DoubleTapped += async (_, _) =>
            {
                flyout.Hide();
                await _model.PlayAsync(row.Version);
            };
            list.Children.Add(option);
        }
        Releases = flyout;
        flyout.ShowAt(ChangeReleaseButton);
    }

    // ---------- Episodes ----------

    private void RenderEpisodes()
    {
        RenderHeader();
        _episodeList.Children.Clear();
        var season = _model.CurrentSeason;
        Control? target = null;
        if (_model.Season == TitlePageViewModel.OtherFiles)
        {
            foreach (var row in _model.Rows(_model.Outline.OtherFiles)) _episodeList.Children.Add(FileRow(row));
        }
        else if (season is { IsMissing: true })
        {
            _episodeList.Children.Add(new TextBlock
            {
                Text = $"{season.Title} is not in your library.", Classes = { "muted" }, Margin = new Thickness(0, 30), HorizontalAlignment = HorizontalAlignment.Center,
            });
        }
        else
        {
            foreach (var entry in _model.Episodes)
            {
                var row = EpisodeRow(entry);
                if (entry.Number == _model.TargetEpisode) target = row;
                _episodeList.Children.Add(row);
            }
        }
        if (target is not null) Dispatcher.UIThread.Post(target.BringIntoView, DispatcherPriority.Loaded);
    }

    private void RenderHeader()
    {
        _episodeHeader.Children.Clear();
        var parts = _model.Parts;
        var heading = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto") };
        heading.Children.Add(new TextBlock
        {
            Text = _model.Outline.Seasons.Count == 0 && _model.Outline.Specials is null ? "Files" : "Episodes",
            Classes = { "sectionTitle" }, VerticalAlignment = VerticalAlignment.Center,
        });
        Grid.SetColumn(AlwaysUseButton, 1);
        if (AlwaysUseButton.Parent is Panel old) old.Children.Remove(AlwaysUseButton);
        heading.Children.Add(AlwaysUseButton);
        _episodeHeader.Children.Add(heading);

        var index = parts.ToList().IndexOf(_model.Season);
        var previous = new Button { Content = "‹", IsEnabled = index > 0, Name = "PreviousSeason" };
        AutomationProperties.SetName(previous, "Previous season");
        previous.Click += (_, _) => _model.StepSeason(-1);
        var next = new Button { Content = "›", IsEnabled = index >= 0 && index < parts.Count - 1, Name = "NextSeason" };
        AutomationProperties.SetName(next, "Next season");
        next.Click += (_, _) => _model.StepSeason(1);
        var seasons = _model.Outline.Seasons.Count;
        _season.Content = _model.Season > 0 && seasons > 1
            ? $"Season {_model.Season} of {seasons} ▾" : TitlePageViewModel.PartTitle(_model.Season) + " ▾";
        AutomationProperties.SetName(_season, "Choose a season");
        if (_season.Parent is Panel holder) holder.Children.Remove(_season);
        _season.Flyout = SeasonMenu();
        var controls = new WrapPanel { ItemSpacing = 6, LineSpacing = 6, Children = { previous, _season, next } };
        var season = _model.CurrentSeason;
        var ranges = season is null ? [] : SeriesOutline.Ranges(season);
        if (ranges.Count > 0)
        {
            var box = new ComboBox
            {
                Name = "EpisodeRange", ItemsSource = ranges.Select(r => "Episodes " + r.Title).ToList(),
                SelectedIndex = Math.Clamp(_model.Range, 0, ranges.Count - 1),
            };
            AutomationProperties.SetName(box, "Episode range");
            box.SelectionChanged += (_, _) =>
            {
                if (box.SelectedIndex >= 0 && box.SelectedIndex != _model.Range) _model.ShowRange(box.SelectedIndex);
            };
            controls.Children.Add(box);
        }
        if (season is { IsMissing: false })
        {
            controls.Children.Add(new TextBlock
            {
                Text = $"{season.Watched(_model.Details.IsWatched)} of {season.Available} watched"
                    + (season.Missing > 0 ? $" · {season.Missing} not in your library" : ""),
                Classes = { "caption" }, VerticalAlignment = VerticalAlignment.Center,
            });
        }
        _episodeHeader.Children.Add(controls);
        if (season is { IsMissing: false }) _episodeHeader.Children.Add(Strip(season));
    }

    /// One cell per episode of the shown range: watched tinted, next outlined, missing faint.
    private WrapPanel Strip(SeriesOutline.Season season)
    {
        var strip = new WrapPanel { ItemSpacing = 4, LineSpacing = 4, Name = "EpisodeStrip" };
        var nextUp = _model.Outline.NextUp?.Id;
        foreach (var entry in _model.Episodes)
        {
            var watched = !entry.IsMissing && (entry.IsFinished || _model.Details.IsWatched);
            var cell = new Button
            {
                Content = entry.Number.ToString(), FontSize = 11, MinWidth = 30, Padding = new Thickness(4, 2),
                HorizontalContentAlignment = HorizontalAlignment.Center, Opacity = entry.IsMissing ? 0.4 : 1,
                BorderThickness = new Thickness(entry.Id == nextUp ? 2 : 1), Tag = entry.Id,
            };
            if (watched) cell.Classes.Add("accent");
            if (entry.Id == nextUp) cell[!BorderBrushProperty] = new Avalonia.Markup.Xaml.MarkupExtensions.DynamicResourceExtension("MyraAccentBrush");
            var tip = entry.IsMissing ? $"Episode {entry.Number} is not in your library" : entry.NumberedName;
            ToolTip.SetTip(cell, tip);
            AutomationProperties.SetName(cell, tip);
            cell.Click += (_, _) => _episodeList.Children.FirstOrDefault(c => Equals(c.Tag, entry.Id))?.BringIntoView();
            strip.Children.Add(cell);
        }
        return strip;
    }

    /// The season menu: go to an episode, then every part with its progress.
    private Flyout SeasonMenu()
    {
        var flyout = new Flyout { Placement = PlacementMode.BottomEdgeAlignedLeft };
        var goTo = new TextBox { Watermark = "Go to episode: 312 or S14E3", Name = "GoToEpisode" };
        AutomationProperties.SetName(goTo, "Go to episode");
        var missing = Caption("No such episode.");
        missing.IsVisible = false;
        goTo.KeyDown += (_, e) =>
        {
            if (e.Key != Avalonia.Input.Key.Enter) return;
            e.Handled = true;
            if (_model.GoTo(goTo.Text ?? "")) flyout.Hide();
            else missing.IsVisible = true;
        };
        var list = new StackPanel { Spacing = 2, Name = "SeasonList" };
        foreach (var number in _model.Parts)
        {
            var text = new StackPanel { Spacing = 3 };
            text.Children.Add(new TextBlock { Text = TitlePageViewModel.PartTitle(number) });
            if (number == TitlePageViewModel.OtherFiles)
                text.Children.Add(Caption($"{_model.Outline.OtherFiles.Count} {(_model.Outline.OtherFiles.Count == 1 ? "file" : "files")}"));
            else if (_model.Outline.SeasonNumbered(number) is { } season)
            {
                if (season.IsMissing) text.Children.Add(Caption($"{season.Title} is not in your library"));
                else
                {
                    var watched = season.Watched(_model.Details.IsWatched);
                    text.Children.Add(Caption($"{watched} of {season.Available} watched"));
                    text.Children.Add(new ProgressBar { Classes = { "slim" }, Maximum = season.Available, Value = watched, Width = 220 });
                }
            }
            var choice = new Button
            {
                Content = text, Classes = { "toolbar" }, HorizontalAlignment = HorizontalAlignment.Stretch, Tag = number,
                FontWeight = number == _model.Season ? FontWeight.Bold : FontWeight.Normal,
            };
            AutomationProperties.SetName(choice, TitlePageViewModel.PartTitle(number));
            choice.Click += (_, _) =>
            {
                flyout.Hide();
                _model.ShowSeason(number);
            };
            list.Children.Add(choice);
        }
        flyout.Content = new StackPanel { Width = 260, Spacing = 8, Children = { goTo, missing, new ScrollViewer { MaxHeight = 360, Content = list } } };
        return flyout;
    }

    private Button PlayIcon(string name, bool enabled, Func<Task> play)
    {
        var button = new Button { Content = ShellIcon.Create("IconPlay", 12), IsEnabled = enabled, VerticalAlignment = VerticalAlignment.Center };
        AutomationProperties.SetName(button, name);
        ToolTip.SetTip(button, name);
        button.Click += async (_, _) => await play();
        return button;
    }

    private Control EpisodeRow(SeriesOutline.Entry entry)
    {
        var still = new Image { Stretch = Stretch.UniformToFill };
        Views.ShellImage.SetDecodeWidth(still, 240);
        Views.ShellImage.SetUrl(still, entry.Info?.StillUrl);
        var art = new Border
        {
            Width = 112, Height = 63, CornerRadius = new CornerRadius(6), ClipToBounds = true,
            [!Border.BackgroundProperty] = new Avalonia.Markup.Xaml.MarkupExtensions.DynamicResourceExtension("MyraFill2Brush"),
            Child = new Panel { Children = { new TextBlock { Text = entry.Number.ToString(), Opacity = 0.5, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center }, still } },
        };
        var text = new StackPanel { Spacing = 3, VerticalAlignment = VerticalAlignment.Center };
        text.Children.Add(new TextBlock { Text = entry.NumberedName, FontWeight = FontWeight.SemiBold, TextTrimming = TextTrimming.CharacterEllipsis });
        text.Children.Add(Caption(_model.EpisodeDetail(entry)));
        if (entry.Progress is { } progress) text.Children.Add(new ProgressBar { Classes = { "slim" }, Maximum = 1, Value = progress, Width = 180, HorizontalAlignment = HorizontalAlignment.Left });

        var controls = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8, VerticalAlignment = VerticalAlignment.Center };
        var releases = new StackPanel { Spacing = 8, Margin = new Thickness(124, 6, 0, 4), IsVisible = _openEpisode == entry.Id };
        var rows = entry.IsMissing ? [] : _model.Rows(entry.Versions);
        if (rows.Count > 0)
        {
            var toggle = new ToggleButton
            {
                Classes = { "chip" }, IsChecked = releases.IsVisible,
                Content = rows.Count == 1 ? rows[0].Resolution : $"{rows[0].Resolution} · {rows.Count} releases",
            };
            AutomationProperties.SetName(toggle, $"Releases of {entry.Code}");
            toggle.IsCheckedChanged += (_, _) =>
            {
                releases.IsVisible = toggle.IsChecked == true;
                _openEpisode = releases.IsVisible ? entry.Id : null;
            };
            controls.Children.Add(toggle);
            controls.Children.Add(PlayIcon($"Play {entry.Code}", true, () => _model.PlayEpisodeAsync(entry)));
        }
        foreach (var row in rows) releases.Children.Add(FileRow(row, inEpisode: true));

        var line = new Grid { ColumnDefinitions = new ColumnDefinitions("Auto,*,Auto"), ColumnSpacing = 12, Background = Brushes.Transparent };
        Grid.SetColumn(text, 1);
        Grid.SetColumn(controls, 2);
        line.Children.Add(art);
        line.Children.Add(text);
        line.Children.Add(controls);
        line.DoubleTapped += async (_, _) => await _model.PlayEpisodeAsync(entry);
        return new Border
        {
            Classes = { "group" }, Padding = new Thickness(8), Opacity = entry.IsMissing ? 0.55 : 1, Tag = entry.Id,
            Child = new StackPanel { Children = { line, releases } },
        };
    }

    /// A release of an episode, or a file without an episode number.
    private Control FileRow(ReleaseRow row, bool inEpisode = false)
    {
        var text = ReleaseText(row);
        if (!inEpisode) text.Children.Insert(1, Caption("No episode number in the file name"));
        var actions = new WrapPanel { ItemSpacing = 6 };
        void Add(string label, Func<Task> run, bool enabled = true)
        {
            var button = new Button { Content = label, IsEnabled = enabled, FontSize = 12 };
            AutomationProperties.SetName(button, $"{label}: {row.Name}");
            button.Click += async (_, _) => await run();
            actions.Children.Add(button);
        }
        Add(inEpisode ? "Play This Release" : row.CanResume ? "Resume" : "Play", () => _model.PlayAsync(row.Version), row.IsAvailable);
        if (row.CanDownload) Add("Download", () => _model.DownloadAsync(row.Version));
        if (inEpisode && BestVersionPicker.Height(row.Version) is var height and > 0)
            Add($"Always Use {height}p", () =>
            {
                _model.AlwaysUse(height + "p");
                return Task.CompletedTask;
            });
        text.Children.Add(actions);
        text.Background = Brushes.Transparent;
        text.ContextMenu = ReleaseMenu(row);
        text.DoubleTapped += async (_, e) =>
        {
            e.Handled = true;
            await _model.PlayAsync(row.Version);
        };
        return inEpisode ? text : new Border { Classes = { "group" }, Padding = new Thickness(10), Child = text };
    }

    private async void OnSimilarClick(object? sender, RoutedEventArgs e)
    {
        if (sender is Button { DataContext: SimilarTitle similar }) await _model.ShowAsync(similar.Title);
    }
}
