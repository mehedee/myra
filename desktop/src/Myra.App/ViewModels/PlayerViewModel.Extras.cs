using System.ComponentModel;
using CommunityToolkit.Mvvm.ComponentModel;
using CommunityToolkit.Mvvm.Input;
using Myra.Core;

namespace Myra.App.ViewModels;

/// The tabs of the player's one options panel (macOS PlayerTab).
public enum PlayerTab
{
    Episodes,
    Subtitles,
    Audio,
    Picture,
    Chapters,
    Markers,
    Playback,
}

/// The options panel, picture choices, chapters, finish time and Picture in Picture.
public sealed partial class PlayerViewModel
{
    /// The open tab of the panel; null while it is closed.
    [ObservableProperty] private PlayerTab? _openTab;
    [ObservableProperty] private string? _aspect;
    [ObservableProperty] private string? _crop;
    [ObservableProperty] private PlayerDeinterlace _deinterlace = PlayerDeinterlace.Automatic;
    [ObservableProperty] private string _finishText = "";
    [ObservableProperty] [NotifyPropertyChangedFor(nameof(ShowPictureInPictureButton))] private bool _isPictureInPicture;

    public PlayerPersonalState Preferences => _preferences;
    public bool IsPlayingEpisode => Current is { } media && MediaIdentity.Parse(media.Entry.Name).Episode is not null;
    public string PreviousLabel => IsPlayingEpisode ? "Previous episode (P)" : "Previous video (P)";
    public string NextLabel => IsPlayingEpisode ? "Next episode (N)" : "Next video (N)";
    /// Episodes always show both, disabled at the ends; other files only when there is a neighbour.
    public bool ShowNavigation => IsPlayingEpisode || HasPrevious || HasNext;
    public bool ShowPictureInPictureButton => !IsPictureInPicture;
    public IReadOnlyList<double> ChapterBreaks => PlayerChapters.Breaks(Chapters, Duration);
    public QueueViewModel? Queue => EpisodeQueue?.Queue;

    // ---------- Panel ----------

    /// Opens a tab, or closes the panel when that tab is already open.
    public void TogglePanel(PlayerTab tab) => OpenTab = OpenTab == tab ? null : tab;

    [RelayCommand]
    private void ShowTab(PlayerTab tab) => TogglePanel(tab);

    [RelayCommand]
    private void ClosePanel() => OpenTab = null;

    partial void OnOpenTabChanged(PlayerTab? value)
    {
        _controls.PanelOpen = value is not null;
        NoteInteraction();
        if (EpisodeQueue is not { } hook) return;
        if (value == PlayerTab.Episodes)
        {
            if (!hook.Queue.IsOpen || hook.Queue.Player != this) hook.OpenQueue(this);
        }
        else if (hook.Queue.IsOpen && hook.Queue.Player == this)
        {
            hook.Queue.IsOpen = false;
        }
    }

    private QueueViewModel? _watchedQueue;

    partial void OnEpisodeQueueChanged(IPlayerQueueHook? value) => WatchQueue(value?.Queue);

    private void WatchQueue(QueueViewModel? queue)
    {
        if (_watchedQueue is not null) _watchedQueue.PropertyChanged -= OnQueueChanged;
        _watchedQueue = queue;
        if (queue is not null) queue.PropertyChanged += OnQueueChanged;
    }

    private void OnQueueChanged(object? sender, PropertyChangedEventArgs e)
    {
        if (e.PropertyName != nameof(QueueViewModel.IsOpen) || sender is not QueueViewModel queue || queue.Player != this) return;
        if (queue.IsOpen) OpenTab = PlayerTab.Episodes;
        else if (OpenTab == PlayerTab.Episodes) OpenTab = null;
    }

    // ---------- Subtitle timing ----------

    private int SubtitleMilliseconds => (int)Math.Round(SubtitleDelay * 1000);

    /// Sets subtitle timing and remembers it for the title. Zero clears the memory.
    public void SetSubtitleSync(int milliseconds)
    {
        milliseconds = PlayerSubtitleSync.Clamped(milliseconds);
        SubtitleDelay = milliseconds / 1000.0;
        ApplyDelays();
        if (Current is null) return;
        PlayerSubtitleSync.Remember(milliseconds, PlayerSubtitleSync.TitleKey(Current.Entry.Name), _preferences);
        SavePreferences();
        NoteInteraction();
    }

    public void SavePreferences()
    {
        try
        {
            _preferences.Save();
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            RaiseNotice("Myra could not save the player settings: " + error.Message);
        }
    }

    // ---------- Chapters, skip and finish time ----------

    [RelayCommand]
    private void PreviousChapter() => StepChapter(-1);

    [RelayCommand]
    private void NextChapter() => StepChapter(1);

    private void StepChapter(int direction)
    {
        if (PlayerChapters.Step(Chapters, Position, direction) is { } chapter) ChooseChapter(chapter.Id);
    }

    /// Manual intro markers come first, then an intro chapter, then the manual outro marker (macOS order).
    private PlayerSkipPrompt? CurrentSkip(double time)
    {
        var marker = SkipMarkers?.ActiveSkip(Current!, time, Duration);
        if (marker?.Label == "Skip Intro") return marker;
        if (PlayerIntroSkip.Range(Chapters, time, Duration) is { } intro) return new PlayerSkipPrompt("Skip Intro", intro.Start, intro.End);
        return marker;
    }

    private void UpdateFinishText() => FinishText = Current is null ? "" : PlayerFinishTime.Label(Position, Duration, Speed, DateTime.Now);

    // ---------- Picture in Picture ----------

    /// The view moves the video into (true) or out of (false) the floating window.
    public event Action<bool>? PictureInPictureRequested;

    [RelayCommand]
    private void TogglePictureInPicture()
    {
        if (IsPictureInPicture)
        {
            LeavePictureInPicture();
            return;
        }
        if (Current is null || IsFullscreen || _fullscreenTransition || _isClosingPlayer || HasError) return;
        OpenTab = null;
        PictureInPictureRequested?.Invoke(true);
    }

    public void LeavePictureInPicture()
    {
        if (IsPictureInPicture) PictureInPictureRequested?.Invoke(false);
    }

    /// Back returns one step (macOS): the panel, then full screen, then the player.
    public bool Back()
    {
        if (IsPictureInPicture) LeavePictureInPicture();
        else if (OpenTab is not null) OpenTab = null;
        else if (IsFullscreen || _fullscreenTransition) ExitFullscreen();
        else RequestClose();
        return true;
    }

    partial void OnErrorMessageChanged(string? value)
    {
        // The floating window has no room for the error: show it in the player.
        if (value is not null) LeavePictureInPicture();
    }

    private void ResetExtras()
    {
        Aspect = null;
        Crop = null;
        Deinterlace = PlayerDeinterlace.Automatic;
        FinishText = "";
        OnPropertyChanged(nameof(ChapterBreaks));
        OnPropertyChanged(nameof(IsPlayingEpisode));
        OnPropertyChanged(nameof(PreviousLabel));
        OnPropertyChanged(nameof(NextLabel));
        OnPropertyChanged(nameof(ShowNavigation));
    }
}
