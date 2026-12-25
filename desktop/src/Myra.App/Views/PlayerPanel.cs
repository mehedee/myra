using System.ComponentModel;
using System.Globalization;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.Primitives;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Threading;
using Myra.App.ViewModels;
using Myra.Core;

namespace Myra.App.Views;

/// The player's one panel (macOS PlayerPanel): every option is a tab. It floats over the video.
/// A tab is rebuilt only when its own data changes, never on the playback clock, so fields keep what is typed.
public sealed class PlayerPanel : Border
{
    private static readonly string[] Ratios = ["16:9", "4:3", "16:10", "1:1", "2.35:1"];
    private static readonly float[] Rates = [0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f, 4f];

    private readonly TextBlock _title = new() { FontSize = 17, FontWeight = FontWeight.Bold, VerticalAlignment = VerticalAlignment.Center };
    private readonly WrapPanel _tabs = new() { Name = "PanelTabs", ItemSpacing = 4, LineSpacing = 4, Margin = new Thickness(10, 4) };
    private readonly ScrollViewer _scroll = new() { HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled };
    private readonly QueuePanel _queue = new() { IsVisible = false };
    private PlayerViewModel? _vm;
    private bool _rebuildPending;

    /// Set by the view: opens the file picker.
    public Action LoadSubtitleFile { get; set; } = () => { };

    public PlayerPanel()
    {
        Width = 360;
        CornerRadius = new CornerRadius(14);
        BorderThickness = new Thickness(1);
        BorderBrush = new SolidColorBrush(Colors.White, 0.16);
        Background = new SolidColorBrush(Color.Parse("#F5171819"));
        ClipToBounds = true;
        IsVisible = false;

        var close = new Button { Name = "PanelClose", Content = "✕", Background = Brushes.Transparent };
        ToolTip.SetTip(close, "Close (Esc)");
        Avalonia.Automation.AutomationProperties.SetName(close, "Close panel");
        close.Click += (_, _) => { if (_vm is { } vm) vm.OpenTab = null; };
        var heading = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto"), Margin = new Thickness(18, 8, 8, 0) };
        heading.Children.Add(_title);
        Grid.SetColumn(close, 1);
        heading.Children.Add(close);

        var dock = new DockPanel();
        DockPanel.SetDock(heading, Dock.Top);
        DockPanel.SetDock(_tabs, Dock.Top);
        dock.Children.Add(heading);
        dock.Children.Add(_tabs);
        var body = new Panel();
        body.Children.Add(_scroll);
        body.Children.Add(_queue);
        dock.Children.Add(body);
        Child = dock;
    }

    public void Bind(PlayerViewModel? vm)
    {
        if (_vm is { } old)
        {
            old.PropertyChanged -= OnViewModelChanged;
            old.AudioTracks.CollectionChanged -= OnListChanged;
            old.SubtitleTracks.CollectionChanged -= OnListChanged;
            old.Chapters.CollectionChanged -= OnListChanged;
        }
        _vm = vm;
        if (vm is null)
        {
            IsVisible = false;
            return;
        }
        vm.PropertyChanged += OnViewModelChanged;
        vm.AudioTracks.CollectionChanged += OnListChanged;
        vm.SubtitleTracks.CollectionChanged += OnListChanged;
        vm.Chapters.CollectionChanged += OnListChanged;
        Show();
    }

    private void OnListChanged(object? sender, System.Collections.Specialized.NotifyCollectionChangedEventArgs e) => ScheduleRebuild();

    private void OnViewModelChanged(object? sender, PropertyChangedEventArgs e)
    {
        switch (e.PropertyName)
        {
            case nameof(PlayerViewModel.OpenTab):
                Show();
                break;
            case nameof(PlayerViewModel.SelectedAudio) or nameof(PlayerViewModel.SelectedSubtitle) or nameof(PlayerViewModel.SelectedChapter)
                or nameof(PlayerViewModel.AudioDelay) or nameof(PlayerViewModel.SubtitleDelay) or nameof(PlayerViewModel.Aspect)
                or nameof(PlayerViewModel.Crop) or nameof(PlayerViewModel.Deinterlace) or nameof(PlayerViewModel.Speed)
                or nameof(PlayerViewModel.Repeat) or nameof(PlayerViewModel.Autoplay) or nameof(PlayerViewModel.Title)
                or nameof(PlayerViewModel.IsSeekable):
                // The markers editor keeps unsaved input; only a new file or seekability rebuilds it.
                if (_vm?.OpenTab != PlayerTab.Markers || e.PropertyName is nameof(PlayerViewModel.Title) or nameof(PlayerViewModel.IsSeekable))
                    ScheduleRebuild();
                break;
        }
    }

    private void Show()
    {
        var tab = _vm?.OpenTab;
        IsVisible = tab is not null;
        if (tab is null) return;
        _scroll.Offset = default;
        Rebuild();
    }

    private void ScheduleRebuild()
    {
        if (_rebuildPending || !IsVisible) return;
        _rebuildPending = true;
        Dispatcher.UIThread.Post(() =>
        {
            _rebuildPending = false;
            if (IsVisible) Rebuild();
        });
    }

    private void Rebuild()
    {
        if (_vm is not { OpenTab: { } tab } vm) return;
        _title.Text = tab.ToString();
        _tabs.Children.Clear();
        foreach (var item in Enum.GetValues<PlayerTab>())
        {
            if (item == PlayerTab.Episodes && !vm.HasEpisodeQueue) continue;
            var chip = Chip(item.ToString(), item == tab, () => vm.OpenTab = item);
            chip.Name = "Tab" + item;
            _tabs.Children.Add(chip);
        }
        _queue.IsVisible = tab == PlayerTab.Episodes;
        _scroll.IsVisible = tab != PlayerTab.Episodes;
        if (tab == PlayerTab.Episodes)
        {
            _queue.DataContext = vm.Queue;
            return;
        }
        var content = new StackPanel { Spacing = 4, Margin = new Thickness(12) };
        switch (tab)
        {
            case PlayerTab.Subtitles: Subtitles(vm, content); break;
            case PlayerTab.Audio: Audio(vm, content); break;
            case PlayerTab.Picture: Picture(vm, content); break;
            case PlayerTab.Chapters: Chapters(vm, content); break;
            case PlayerTab.Markers: Markers(vm, content); break;
            default: Playback(vm, content); break;
        }
        _scroll.Content = content;
    }

    // ---------- Tabs ----------

    private void Subtitles(PlayerViewModel vm, StackPanel content)
    {
        content.Children.Add(Option("Off", vm.SelectedSubtitle?.Id is null or -1, () => vm.ChooseSubtitle(-1)));
        foreach (var track in vm.SubtitleTracks.Where(t => t.Id >= 0))
            content.Children.Add(Option(track.Name, track.Id == vm.SelectedSubtitle?.Id, () => vm.ChooseSubtitle(track.Id)));
        content.Children.Add(Heading("Add"));
        content.Children.Add(Action("FindSubtitles", "Find Online Subtitles…", vm.FindOnlineSubtitles));
        content.Children.Add(Action("LoadSubtitles", "Load Subtitle File…", () => LoadSubtitleFile()));
        content.Children.Add(Heading("Timing"));
        var milliseconds = (int)Math.Round(vm.SubtitleDelay * 1000);
        content.Children.Add(Stepper("Subtitle", PlayerSubtitleSync.Label(milliseconds), milliseconds != 0,
            () => vm.ShiftSubtitleDelay(-0.1), () => vm.ShiftSubtitleDelay(0.1), vm.ResetSubtitleDelay));
        content.Children.Add(Note("Remembered for this title."));
    }

    private static void Audio(PlayerViewModel vm, StackPanel content)
    {
        if (vm.AudioTracks.Count == 0) content.Children.Add(Note("This video has no other audio tracks."));
        foreach (var track in vm.AudioTracks)
            content.Children.Add(Option(track.Name, track.Id == vm.SelectedAudio?.Id, () => vm.ChooseAudio(track.Id)));
        content.Children.Add(Heading("Timing"));
        var milliseconds = (int)Math.Round(vm.AudioDelay * 1000);
        content.Children.Add(Stepper("Audio", PlayerSubtitleSync.Label(milliseconds), milliseconds != 0,
            () => vm.ShiftAudioDelay(-0.1), () => vm.ShiftAudioDelay(0.1), vm.ResetAudioDelay));
        content.Children.Add(Note("Applies to this video only."));
    }

    private static void Picture(PlayerViewModel vm, StackPanel content)
    {
        content.Children.Add(Heading("Aspect ratio"));
        content.Children.Add(Chips("Aspect", vm.Aspect, vm.SetAspect));
        content.Children.Add(Heading("Crop"));
        content.Children.Add(Chips("Crop", vm.Crop, vm.SetCrop));
        content.Children.Add(Heading("Deinterlace"));
        foreach (var mode in Enum.GetValues<PlayerDeinterlace>())
            content.Children.Add(Option(mode.ToString(), vm.Deinterlace == mode, () => vm.SetDeinterlace(mode)));
    }

    private static WrapPanel Chips(string prefix, string? current, Action<string?> choose)
    {
        var panel = new WrapPanel { ItemSpacing = 6, LineSpacing = 6 };
        foreach (var ratio in new string?[] { null }.Concat(Ratios))
        {
            var chip = Chip(ratio ?? "Default", current == ratio, () => choose(ratio));
            chip.Name = prefix + (ratio ?? "Default");
            panel.Children.Add(chip);
        }
        return panel;
    }

    private static void Chapters(PlayerViewModel vm, StackPanel content)
    {
        if (vm.Chapters.Count == 0)
        {
            content.Children.Add(Note("This video has no chapters."));
            return;
        }
        var steps = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 6 };
        steps.Children.Add(new Button { Name = "PreviousChapter", Content = "Previous chapter", Command = vm.PreviousChapterCommand });
        steps.Children.Add(new Button { Name = "NextChapter", Content = "Next chapter", Command = vm.NextChapterCommand });
        content.Children.Add(steps);
        foreach (var chapter in vm.Chapters)
            content.Children.Add(Option(chapter.Name, chapter.Id == vm.SelectedChapter, () => vm.ChooseChapter(chapter.Id),
                chapter.StartSeconds is { } start ? PlayerTime.Format(start) : null));
    }

    private static void Markers(PlayerViewModel vm, StackPanel content)
    {
        if (vm.Current is not { } media) return;
        var state = vm.Preferences;
        var current = PlayerMarkers.Current(state, media);
        var defaults = PlayerMarkers.EditorDefaults(current, vm.Duration);
        var (intro, introStart, introEnd) = Range(vm, content, "Intro", current.Intro is not null, defaults.Intro!);
        var (outro, outroStart, outroEnd) = Range(vm, content, "Outro", current.Outro is not null, defaults.Outro!);
        var series = new CheckBox
        {
            Name = "MarkersSeries", Content = "Use for every episode of this series", IsVisible = vm.IsPlayingEpisode,
            IsChecked = vm.IsPlayingEpisode && !state.Markers.ContainsKey(PlayerMarkers.EpisodeKey(media))
                && state.Markers.ContainsKey(PlayerMarkers.SeriesKey(media)),
        };
        content.Children.Add(series);
        var message = Note("");
        message.Name = "MarkersMessage";
        void Store(string done)
        {
            try
            {
                state.Save();
                message.Text = done;
            }
            catch (Exception error) when (error is IOException or UnauthorizedAccessException)
            {
                message.Text = "Myra could not save the markers: " + error.Message;
            }
        }
        var save = new Button { Name = "SaveMarkers", Content = "Save Markers", Classes = { "accent" } };
        save.Click += (_, _) =>
        {
            var markers = new PlayerSkipMarkers(
                intro.IsChecked == true ? new PlayerSkipRange((double)(introStart.Value ?? 0), (double)(introEnd.Value ?? 0)) : null,
                outro.IsChecked == true ? new PlayerSkipRange((double)(outroStart.Value ?? 0), (double)(outroEnd.Value ?? 0)) : null);
            if (SkipMarkersDialog.Validate(markers, vm.Duration) is { } problem) message.Text = problem;
            else if (PlayerMarkers.Set(state, media, markers, series.IsChecked == true, vm.Duration))
                Store("Saved. Playback can skip these on its own when that is on in Playback.");
        };
        var clear = new Button { Name = "ClearMarkers", Content = "Clear" };
        clear.Click += (_, _) =>
        {
            PlayerMarkers.Clear(state, media, series.IsChecked == true);
            intro.IsChecked = outro.IsChecked = false;
            Store("Cleared.");
        };
        var buttons = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
        buttons.Children.Add(save);
        buttons.Children.Add(clear);
        content.Children.Add(buttons);
        content.Children.Add(message);
        content.Children.Add(Note("Markers on one episode are used before the markers of its series."));
        content.IsEnabled = vm.IsSeekable;
    }

    private static (CheckBox, NumericUpDown, NumericUpDown) Range(PlayerViewModel vm, StackPanel content, string name, bool enabled, PlayerSkipRange range)
    {
        var toggle = new CheckBox { Name = "Markers" + name, Content = name, IsChecked = enabled, FontWeight = FontWeight.SemiBold };
        content.Children.Add(toggle);
        NumericUpDown Field(string label, string field, double value)
        {
            var input = new NumericUpDown
            {
                Name = "Markers" + name + field, Minimum = 0, Increment = 1, FormatString = "0.##", ShowButtonSpinner = false,
                Value = (decimal)Math.Round(value, 1),
            };
            var now = new Button { Content = "Use Now" };
            now.Click += (_, _) => input.Value = (decimal)Math.Round(vm.Position);
            var row = new Grid { ColumnDefinitions = new ColumnDefinitions("52,*,Auto"), ColumnSpacing = 8 };
            row.Children.Add(new TextBlock { Text = label, VerticalAlignment = VerticalAlignment.Center });
            Grid.SetColumn(input, 1);
            row.Children.Add(input);
            Grid.SetColumn(now, 2);
            row.Children.Add(now);
            row.Bind(IsVisibleProperty, new Avalonia.Data.Binding(nameof(CheckBox.IsChecked)) { Source = toggle });
            content.Children.Add(row);
            return input;
        }
        return (toggle, Field("Starts", "Start", range.Start), Field("Ends", "End", range.End));
    }

    private static void Playback(PlayerViewModel vm, StackPanel content)
    {
        var state = vm.Preferences;
        content.Children.Add(Heading("Speed"));
        var speeds = new WrapPanel { ItemSpacing = 6, LineSpacing = 6 };
        foreach (var rate in Rates)
            speeds.Children.Add(Chip(rate.ToString("0.##", CultureInfo.InvariantCulture) + "×", Math.Abs(vm.Speed - rate) < 0.001f, () =>
            {
                vm.SetSpeed(rate);
                vm.SavePreferences();
            }));
        content.Children.Add(speeds);
        content.Children.Add(Heading("This video"));
        content.Children.Add(Toggle("RepeatToggle", "Repeat", vm.Repeat, on => vm.Repeat = on));
        content.Children.Add(Heading("Every video"));
        content.Children.Add(Toggle("AutoplayToggle", "Play the next video automatically", vm.Autoplay, on =>
        {
            vm.Autoplay = on;
            vm.SavePreferences();
        }));
        content.Children.Add(Toggle("SkippingToggle", "Skip marked intros and outros", state.AutomaticSkipping, on =>
        {
            state.AutomaticSkipping = on;
            vm.SavePreferences();
        }));
        (string Code, string Label)[] audio = [("default", "Source default"), .. PlayerLanguagePreference.Choices.Where(c => c.Code != "default")];
        (string Code, string Label)[] subtitles = [("off", "Off"), .. audio];
        content.Children.Add(Language("AudioLanguage", "Audio language", audio, state.AudioLanguage, code =>
        {
            state.AudioLanguage = code;
            vm.SavePreferences();
        }));
        content.Children.Add(Language("SubtitleLanguage", "Subtitle language", subtitles, state.SubtitleLanguage, code =>
        {
            state.SubtitleLanguage = code;
            vm.SavePreferences();
        }));
        content.Children.Add(Note("Languages apply from the next video. Tracks you choose by hand stay for this one."));
    }

    // ---------- Pieces ----------

    private static StackPanel Language(string name, string label, (string Code, string Label)[] choices, string current, Action<string> choose)
    {
        var box = new ComboBox
        {
            Name = name, ItemsSource = choices.Select(c => c.Label).ToList(),
            SelectedIndex = Math.Max(0, Array.FindIndex(choices, c => c.Code == current)), HorizontalAlignment = HorizontalAlignment.Stretch,
        };
        box.SelectionChanged += (_, _) => choose(choices[Math.Max(0, box.SelectedIndex)].Code);
        var row = new StackPanel { Spacing = 4, Margin = new Thickness(0, 4) };
        row.Children.Add(new TextBlock { Text = label });
        row.Children.Add(box);
        return row;
    }

    private static CheckBox Toggle(string name, string text, bool value, Action<bool> changed)
    {
        var box = new CheckBox { Name = name, Content = text, IsChecked = value };
        box.IsCheckedChanged += (_, _) => changed(box.IsChecked == true);
        return box;
    }

    private static TextBlock Heading(string text) =>
        new() { Text = text, FontSize = 12, FontWeight = FontWeight.SemiBold, Opacity = 0.65, Margin = new Thickness(4, 10, 4, 2) };

    private static TextBlock Note(string text) =>
        new() { Text = text, FontSize = 12, Opacity = 0.65, TextWrapping = TextWrapping.Wrap, Margin = new Thickness(4, 4, 4, 0) };

    private static Button Action(string name, string text, Action action)
    {
        var button = new Button
        {
            Name = name, Content = text, HorizontalAlignment = HorizontalAlignment.Stretch,
            HorizontalContentAlignment = HorizontalAlignment.Left, Background = Brushes.Transparent,
        };
        button.Click += (_, _) => action();
        return button;
    }

    private static Button Option(string name, bool selected, Action action, string? detail = null)
    {
        var row = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto,20"), ColumnSpacing = 8 };
        row.Children.Add(new TextBlock { Text = name, TextWrapping = TextWrapping.Wrap, FontWeight = selected ? FontWeight.SemiBold : FontWeight.Normal });
        var extra = new TextBlock { Text = detail, Opacity = 0.65 };
        Grid.SetColumn(extra, 1);
        row.Children.Add(extra);
        var mark = new TextBlock { Text = selected ? "✓" : "" };
        Grid.SetColumn(mark, 2);
        row.Children.Add(mark);
        var button = new Button
        {
            Content = row, MinHeight = 34, HorizontalAlignment = HorizontalAlignment.Stretch, HorizontalContentAlignment = HorizontalAlignment.Stretch,
            Background = selected ? new SolidColorBrush(Colors.White, 0.15) : Brushes.Transparent, Tag = name,
        };
        Avalonia.Automation.AutomationProperties.SetName(button, selected ? name + ", selected" : name);
        button.Click += (_, _) => action();
        return button;
    }

    private static ToggleButton Chip(string name, bool on, Action action)
    {
        var chip = new ToggleButton { Content = name, IsChecked = on, Padding = new Thickness(9, 5), CornerRadius = new CornerRadius(7) };
        chip.Click += (_, _) =>
        {
            // The selection is shown from the player's state, not from the button's own toggle.
            chip.IsChecked = true;
            action();
        };
        return chip;
    }

    private static StackPanel Stepper(string name, string value, bool canReset, Action earlier, Action later, Action reset)
    {
        Button Make(string id, string text, Action action, bool enabled = true)
        {
            var button = new Button { Name = name + id, Content = text, IsEnabled = enabled };
            button.Click += (_, _) => action();
            return button;
        }
        var row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 6 };
        row.Children.Add(Make("Earlier", "−100 ms", earlier));
        row.Children.Add(new TextBlock { Name = name + "Delay", Text = value, MinWidth = 70, TextAlignment = TextAlignment.Center, VerticalAlignment = VerticalAlignment.Center });
        row.Children.Add(Make("Later", "+100 ms", later));
        row.Children.Add(Make("Reset", "Reset", reset, canReset));
        return row;
    }
}
