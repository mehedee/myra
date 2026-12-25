using CommunityToolkit.Mvvm.ComponentModel;
using CommunityToolkit.Mvvm.Input;
using Myra.Core;

namespace Myra.App.ViewModels;

/// Trailer: opens a known trailer host in the default browser. TMDB is asked only when the button is pressed
/// and no link is stored yet. Watch history is never touched.
public sealed partial class DetailViewModel
{
    /// Tests replace this so no browser opens.
    public static Action<string> OpenTrailerLink { get; set; } = ShellLinks.Open;

    private CancellationTokenSource? _trailerSearch;

    [ObservableProperty] [NotifyPropertyChangedFor(nameof(TrailerLabel), nameof(CanPlayTrailer))] private bool _isFindingTrailer;
    [ObservableProperty] [NotifyPropertyChangedFor(nameof(HasTrailerMessage))] private string? _trailerMessage;
    /// Offered when TMDB lists no trailer for the title.
    [ObservableProperty] private bool _canSearchTrailer;

    public string TrailerLabel => IsFindingTrailer ? "Finding trailer…" : "Trailer";
    public bool CanPlayTrailer => !IsFindingTrailer;
    public bool HasTrailerMessage => TrailerMessage is not null;

    [RelayCommand]
    private async Task PlayTrailerAsync()
    {
        if (IsFindingTrailer) return;
        var id = _titleId;
        TrailerMessage = null;
        CanSearchTrailer = false;
        if (Metadata?.TrailerUrl is { } stored)
        {
            Open(stored);
            return;
        }
        using var search = _trailerSearch = new CancellationTokenSource();
        IsFindingTrailer = true;
        try
        {
            var url = await _main.Entertainment.FindTrailerAsync(id, search.Token);
            if (id != _titleId || search.IsCancellationRequested) return;
            if (url is null) Missing();
            else Open(url);
        }
        catch (OperationCanceledException) when (search.IsCancellationRequested)
        {
        }
        catch (DiscoveryException error) when (id == _titleId)
        {
            if (error.Kind == DiscoveryErrorKind.MissingToken) TrailerMessage = "Trailers need your free TMDB token. Add it in Settings.";
            else if (error.Kind == DiscoveryErrorKind.Ambiguous) Missing();
            else TrailerMessage = error.Message;
        }
        catch (Exception error) when (id == _titleId)
        {
            TrailerMessage = "Myra could not get the trailer: " + error.Message;
        }
        finally
        {
            if (_trailerSearch == search) _trailerSearch = null;
            IsFindingTrailer = false;
        }
    }

    private void Missing()
    {
        TrailerMessage = "No trailer was found for this title.";
        CanSearchTrailer = true;
    }

    private void Open(string url)
    {
        if (TrailerLinks.IsAllowed(url)) OpenTrailerLink(url);
        else TrailerMessage = "This trailer link is not from a known trailer site.";
    }

    [RelayCommand]
    private void SearchTrailer() => Open(TrailerLinks.SearchUrl(Title.DisplayName, Title.Year));

    private void ResetTrailer()
    {
        _trailerSearch?.Cancel();
        TrailerMessage = null;
        CanSearchTrailer = false;
    }
}
