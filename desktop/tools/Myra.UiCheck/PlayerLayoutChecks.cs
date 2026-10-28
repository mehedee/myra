using Avalonia.Controls;
using Avalonia.Headless;
using Avalonia.Threading;
using Myra.App.Views;

internal static class PlayerLayoutChecks
{
    public static void Run(string output, Action<bool, string> check)
    {
        var view = new PlayerView();
        var host = new Window { Content = view, Width = 1100, Height = 700 };
        host.Show();
        foreach (var width in new[] { 1100, 640 })
        {
            host.Width = width;
            Dispatcher.UIThread.RunJobs();
            AvaloniaHeadlessPlatform.ForceRenderTimerTick(2);
            var transport = view.FindControl<StackPanel>("TransportGroup")!;
            var volume = view.FindControl<StackPanel>("VolumeGroup")!;
            var options = view.FindControl<WrapPanel>("OptionsGroup")!;
            check(transport.Bounds.Width > 0 && volume.Bounds.Width > 0 && options.Bounds.Width > 0,
                $"player {width}: transport, volume and secondary groups render");
            check(width == 1100 ? Grid.GetRow(transport) == Grid.GetRow(volume) : Grid.GetRow(transport) < Grid.GetRow(volume),
                $"player {width}: control groups use the expected rows");
            check(new[] { "AudioMenuButton", "SubtitleMenuButton", "SpeedMenuButton", "VideoMenuButton" }
                .All(name => view.FindControl<Button>(name) is { IsEffectivelyVisible: true } button && button.Bounds.Width > 0),
                $"player {width}: all track and video menus remain reachable");
            host.CaptureRenderedFrame()?.Save(Path.Combine(output, $"40-player-{width}.png"));
        }
        var card = view.FindControl<Border>("BufferingCard")!;
        // Exercise the card without starting libVLC or a network stream.
        card.IsVisible = true;
        Dispatcher.UIThread.RunJobs();
        check(card.CornerRadius.TopLeft == 16 && card.Width == 300, "player buffering card uses the 4.0 presentation");
        AvaloniaHeadlessPlatform.ForceRenderTimerTick(2);
        host.CaptureRenderedFrame()?.Save(Path.Combine(output, "40-player-buffering.png"));
        host.Close();
    }
}
