using Avalonia;
using Avalonia.Controls;
using Avalonia.Media;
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
            // The controls live in the window over the video, which is as wide as the player.
            var overlay = view.FindControl<Grid>("OverlayRoot")!;
            check(overlay.Bounds.Width <= host.Bounds.Width && options.Children.OfType<Control>().Where(c => c.IsEffectivelyVisible).All(c =>
                c.TranslatePoint(new Point(), overlay) is { } point && point.X >= 0 && point.X + c.Bounds.Width <= overlay.Bounds.Width),
                $"player {width}: secondary actions stay within the window");
            host.CaptureRenderedFrame()?.Save(Path.Combine(output, $"40-player-{width}.png"));
        }
        var card = view.FindControl<Border>("BufferingCard")!;
        // Native libVLC overlays do not draw in headless mode. Render the actual card in isolation.
        view.FindControl<Grid>("OverlayRoot")!.Children.Remove(card);
        var cardHost = new Window { Content = card, Width = 400, Height = 240, Background = Brushes.Black };
        card.IsVisible = true;
        cardHost.Show();
        Dispatcher.UIThread.RunJobs();
        check(card.CornerRadius.TopLeft == 16 && card.Width == 300, "player buffering card uses the 4.0 presentation");
        AvaloniaHeadlessPlatform.ForceRenderTimerTick(2);
        cardHost.CaptureRenderedFrame()?.Save(Path.Combine(output, "40-player-buffering.png"));
        cardHost.Close();
        host.Close();
    }
}
