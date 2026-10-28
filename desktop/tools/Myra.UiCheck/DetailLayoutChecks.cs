using Avalonia.Controls;
using Avalonia.Headless;
using Avalonia.Threading;
using Avalonia.VisualTree;
using Myra.App.ViewModels;
using Myra.App.Views;
using Myra.Core;

internal static class DetailLayoutChecks
{
    public static void Run(MainViewModel main, string output, Action<bool, string> check)
    {
        foreach (var title in main.Entertainment.Catalogue.GroupBy(t => t.Kind).Select(g => g.First()))
        {
            using var model = new DetailViewModel(main, title) { CanAskAi = true };
            var view = new DetailView { DataContext = model };
            var window = new Window { Content = view, Width = 820, Height = 720 };
            window.Show();
            Dispatcher.UIThread.RunJobs();
            AvaloniaHeadlessPlatform.ForceRenderTimerTick(2);
            var actions = view.FindControl<WrapPanel>("DetailActions")!;
            var buttons = actions.Children.OfType<Button>().ToList();
            check(buttons.Any(b => b.Command == model.PlayCommand) && buttons.Any(b => b.Command == model.ToggleWatchlistCommand)
                && buttons.Any(b => b.Command == model.ToggleWatchedCommand), $"detail {title.Kind}: play and personal actions remain bound");
            check(view.GetVisualDescendants().OfType<Expander>().Any(e => e.Header as string == "Correct Match / Grouping"),
                $"detail {title.Kind}: metadata correction remains available");
            check(view.GetVisualDescendants().OfType<DetailEpisodeList>().Any(v => v.IsEffectivelyVisible),
                $"detail {title.Kind}: versions or episodes render");
            window.CaptureRenderedFrame()?.Save(Path.Combine(output, $"41-detail-{title.Kind}.png"));
            window.Close();
        }
    }
}
