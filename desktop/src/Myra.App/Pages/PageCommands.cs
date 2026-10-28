using Avalonia.Controls;
using Myra.App.Chrome;
using Myra.App.ViewModels;

namespace Myra.App.Pages;

/// Page-owned shell commands (macOS Pages/PageCommands.swift). A page that owns an action subscribes to
/// <see cref="MainViewModel.CommandPosted"/>; the shell has already checked availability and done the common
/// work (navigation, downloads, refresh). Find is the only command every page shares: the shell focuses the
/// toolbar search field.
public static class PageCommands
{
    /// Runs <paramref name="handler"/> whenever <paramref name="command"/> is posted. Dispose the result to stop.
    public static IDisposable On(MainViewModel viewModel, MyraCommand command, Action handler)
    {
        void Handle(MyraCommand posted)
        {
            if (posted == command) handler();
        }
        viewModel.CommandPosted += Handle;
        return new Subscription(() => viewModel.CommandPosted -= Handle);
    }

    /// Whether the page for <paramref name="section"/> is showing, for pages that stay alive underneath.
    public static bool IsShowing(MainViewModel viewModel, ShellSection section) => viewModel.Section == section;

    private sealed class Subscription(Action dispose) : IDisposable
    {
        public void Dispose() => dispose();
    }
}
