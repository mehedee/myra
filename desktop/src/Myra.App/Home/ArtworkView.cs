using Avalonia;
using Avalonia.Controls;
using Avalonia.Media;
using Avalonia.Media.Imaging;
using Avalonia.VisualTree;
using Myra.App.Views;
using Myra.Core;

namespace Myra.App.HomeUi;

/// Shows the first artwork candidate that loads, on top of the generated title card (macOS
/// FallbackArtworkView). The title card is visible while loading and whenever nothing loads.
///
/// Metadata-host artwork (TMDB, OMDb) and local files go through ArtworkLoader: HTTPS only, cached on
/// disk. Artwork served by the user's own source server is not metadata-host art, so ArtworkLoader
/// refuses it; that one uses the existing ShellImage path.
public sealed class ArtworkView : Panel
{
    private const int MemoryCacheLimit = 300;
    private static readonly Dictionary<string, Bitmap> Cache = [];
    private static readonly Queue<string> CacheOrder = new();
    private static readonly Lock CacheLock = new();

    public static readonly StyledProperty<string> TitleProperty = AvaloniaProperty.Register<ArtworkView, string>(nameof(Title), "");

    public static readonly StyledProperty<IReadOnlyList<ArtworkCandidate>?> CandidatesProperty =
        AvaloniaProperty.Register<ArtworkView, IReadOnlyList<ArtworkCandidate>?>(nameof(Candidates));

    /// Decode width in pixels (the artwork is scaled down once, off the UI thread).
    public static readonly StyledProperty<int> DecodeWidthProperty = AvaloniaProperty.Register<ArtworkView, int>(nameof(DecodeWidth), 360);

    public static readonly StyledProperty<double> LabelSizeProperty = AvaloniaProperty.Register<ArtworkView, double>(nameof(LabelSize), 14);

    public static readonly StyledProperty<bool> ShowLabelProperty = AvaloniaProperty.Register<ArtworkView, bool>(nameof(ShowLabel), true);

    private readonly TitleCardView _card = new();
    private readonly Image _image = new() { Stretch = Stretch.UniformToFill, IsVisible = false };
    private readonly Image _sourceImage = new() { Stretch = Stretch.UniformToFill, IsVisible = false };
    private CancellationTokenSource? _loading;

    public ArtworkView()
    {
        ClipToBounds = true;
        Children.Add(_card);
        Children.Add(_image);
        Children.Add(_sourceImage);
        _sourceImage.GetObservable(Visual.IsVisibleProperty).Subscribe(new Avalonia.Reactive.AnonymousObserver<bool>(_ => RaiseShown()));
    }

    public string Title
    {
        get => GetValue(TitleProperty);
        set => SetValue(TitleProperty, value);
    }

    public IReadOnlyList<ArtworkCandidate>? Candidates
    {
        get => GetValue(CandidatesProperty);
        set => SetValue(CandidatesProperty, value);
    }

    public int DecodeWidth
    {
        get => GetValue(DecodeWidthProperty);
        set => SetValue(DecodeWidthProperty, value);
    }

    public double LabelSize
    {
        get => GetValue(LabelSizeProperty);
        set => SetValue(LabelSizeProperty, value);
    }

    /// False hides the title text on the generated card.
    public bool ShowLabel
    {
        get => GetValue(ShowLabelProperty);
        set => SetValue(ShowLabelProperty, value);
    }

    /// True while the generated title card is what the user sees.
    public bool ShowsTitleCard => !_image.IsVisible && !_sourceImage.IsVisible;

    /// The generated card colours ("#RRGGBB" pair) for this title.
    public (string Start, string End) CardColors => _card.Colors;

    /// Raised when the visible artwork changes (an image loaded, or the title card came back).
    public event EventHandler? ShownChanged;

    private void RaiseShown() => ShownChanged?.Invoke(this, EventArgs.Empty);

    protected override void OnPropertyChanged(AvaloniaPropertyChangedEventArgs change)
    {
        base.OnPropertyChanged(change);
        if (change.Property == TitleProperty) _card.Title = Title;
        else if (change.Property == LabelSizeProperty) _card.LabelSize = LabelSize;
        else if (change.Property == ShowLabelProperty) _card.ShowLabel = ShowLabel;
        else if (change.Property == CandidatesProperty || change.Property == DecodeWidthProperty) Restart();
    }

    protected override void OnAttachedToVisualTree(VisualTreeAttachmentEventArgs e)
    {
        base.OnAttachedToVisualTree(e);
        if (_loading is null) Restart();
    }

    protected override void OnDetachedFromVisualTree(VisualTreeAttachmentEventArgs e)
    {
        base.OnDetachedFromVisualTree(e);
        _loading?.Cancel();
        _loading = null;
    }

    private void Restart()
    {
        _loading?.Cancel();
        _loading = null;
        _image.Source = null;
        _image.IsVisible = false;
        ShellImage.SetUrl(_sourceImage, null);
        _sourceImage.IsVisible = false;
        RaiseShown();
        var candidates = Candidates;
        if (!this.IsAttachedToVisualTree() || candidates is not { Count: > 0 }) return;
        var cancellation = _loading = new CancellationTokenSource();
        _ = LoadAsync(candidates, DecodeWidth, cancellation);
    }

    private async Task LoadAsync(IReadOnlyList<ArtworkCandidate> candidates, int width, CancellationTokenSource cancellation)
    {
        var token = cancellation.Token;
        // ArtworkLoader only serves metadata hosts and local files. Anything else that is http(s) is
        // artwork from the user's own source server: ShellImage loads it.
        var loadable = candidates.Where(c => c.Url is { } url && (url.IsFile || ArtworkHostPolicy.AllowsRemote(url))).ToList();
        var source = candidates.Select(c => c.Url).FirstOrDefault(url => url is { IsFile: false } && !ArtworkHostPolicy.AllowsRemote(url) && url.Scheme is "http" or "https");
        Bitmap? bitmap = null;
        if (loadable.Count > 0)
        {
            var key = loadable[0].Url!.AbsoluteUri + "|" + width;
            lock (CacheLock) Cache.TryGetValue(key, out bitmap);
            if (bitmap is null)
            {
                try
                {
                    bitmap = await Task.Run(async () =>
                    {
                        Bitmap? decoded = null;
                        var loaded = await ArtworkLoader.Shared.FirstAvailableAsync(loadable, data =>
                        {
                            try
                            {
                                using var stream = new MemoryStream(data);
                                decoded = width > 0 ? Bitmap.DecodeToWidth(stream, width) : new Bitmap(stream);
                                return true;
                            }
                            catch (Exception)
                            {
                                return false;
                            }
                        }, token).ConfigureAwait(false);
                        if (loaded is not null && decoded is not null) Remember(loaded.Candidate.Url!.AbsoluteUri + "|" + width, decoded);
                        return loaded is null ? null : decoded;
                    }, token);
                }
                catch (OperationCanceledException)
                {
                    return;
                }
            }
        }
        if (token.IsCancellationRequested || !ReferenceEquals(_loading, cancellation)) return;
        if (bitmap is not null)
        {
            _image.Source = bitmap;
            _image.IsVisible = true;
            RaiseShown();
        }
        else if (source is not null)
        {
            ShellImage.SetDecodeWidth(_sourceImage, width);
            ShellImage.SetUrl(_sourceImage, source);
        }
    }

    private static void Remember(string key, Bitmap bitmap)
    {
        lock (CacheLock)
        {
            if (!Cache.TryAdd(key, bitmap)) return;
            CacheOrder.Enqueue(key);
            while (CacheOrder.Count > MemoryCacheLimit && CacheOrder.TryDequeue(out var old)) Cache.Remove(old);
        }
    }
}
