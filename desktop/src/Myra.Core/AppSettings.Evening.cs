using CommunityToolkit.Mvvm.ComponentModel;

namespace Myra.Core;

public sealed partial class AppSettings
{
    /// Download new episodes of followed series in the off-peak window. Off until the user turns it on.
    [ObservableProperty] private bool _automaticDownloads;
    [ObservableProperty] private int _offPeakStartMinute = OffPeakWindow.Standard.StartMinute;
    [ObservableProperty] private int _offPeakEndMinute = OffPeakWindow.Standard.EndMinute;
    /// The tray icon with now playing, indexing and downloads. Off until the user turns it on.
    [ObservableProperty] private bool _trayIcon;
    /// The Tonight section shows a list instead of the time line.
    [ObservableProperty] private bool _tonightAsList;

    [System.Text.Json.Serialization.JsonIgnore]
    public OffPeakWindow OffPeakWindow =>
        new OffPeakWindow(OffPeakStartMinute, OffPeakEndMinute) is { IsValid: true } window ? window : OffPeakWindow.Standard;
}
