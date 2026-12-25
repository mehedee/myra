namespace Myra.Core.Tests;

/// Launch arguments (myra cases ported from WidgetTests.swift) and the one-instance guard.
public sealed class LaunchLinkTests : IDisposable
{
    private readonly TemporaryDirectory _temp = new();
    private static readonly string Token = new('a', 64);

    public void Dispose() => _temp.Dispose();

    private string Data(string name = "data") => Path.Combine(_temp.Path, name);

    [Fact]
    public void AcceptsFilesAddressesTorrentsAndTitleLinks()
    {
        var movie = Path.Combine(_temp.Path, "My Movie.mkv");
        var movieUrl = new Uri(movie).AbsoluteUri;
        Assert.Equal(new LinkRequest(LinkKind.Play, movie), LinkRequest.Parse(movie));
        Assert.Equal(new LinkRequest(LinkKind.Play, movie), LinkRequest.Parse(movieUrl));
        Assert.Equal(LinkKind.Play, LinkRequest.Parse("https://example.org/a.mkv").Kind);
        Assert.Equal(LinkKind.Torrent, LinkRequest.Parse("magnet:?xt=urn:btih:abc").Kind);
        Assert.Equal(LinkKind.Torrent, LinkRequest.Parse(Path.Combine(_temp.Path, "file.TORRENT")).Kind);
        Assert.Equal(new LinkRequest(LinkKind.Title, Token), LinkRequest.Parse("myra://play?id=" + Token));
        Assert.Equal(new LinkRequest(LinkKind.Title, Token), LinkRequest.Parse("MYRA://PLAY?id=" + Token));
        Assert.Equal(LinkKind.Activate, LinkRequest.Parse(null).Kind);
        Assert.Equal(LinkKind.Activate, LinkRequest.Parse("--verbose").Kind);
    }

    [Theory]
    [InlineData("myra://unknown?id=TOKEN")]
    [InlineData("myra://play/path?id=TOKEN")]
    [InlineData("myra://play?id=file:///tmp/x")]
    [InlineData("myra://play?id=https%3A%2F%2Fexample.org")]
    [InlineData("myra://play?id=TOKEN&id=TOKEN")]
    [InlineData("myra://play?id=TOKEN&extra=1")]
    [InlineData("myra://user@play?id=TOKEN")]
    [InlineData("myra://play:8888?id=TOKEN")]
    [InlineData("myra://play?id=TOKEN#fragment")]
    [InlineData("myra://play")]
    [InlineData("myra://play?id=..%2Fsecret")]
    [InlineData("myra:play?id=TOKEN")]
    [InlineData("javascript:alert(1)")]
    [InlineData("ftp://example.org/a.mkv")]
    [InlineData("relative/name.mkv")]
    [InlineData("https://example.org/a\nb")]
    public void RejectsOtherLinks(string link) =>
        Assert.Equal(LinkKind.Ignored, LinkRequest.Parse(link.Replace("TOKEN", Token)).Kind);

    [Fact]
    public void RejectsOversizedArguments() =>
        Assert.Equal(LinkKind.Ignored, LinkRequest.Parse("https://example.org/" + new string('a', LinkRequest.MaximumLength)).Kind);

    [Fact]
    public async Task SecondLaunchHandsItsArgumentToTheFirst()
    {
        using var first = SingleInstance.TryAcquire(Data())!;
        Assert.Null(SingleInstance.TryAcquire(Data() + Path.DirectorySeparatorChar));
        // Before the window exists, messages wait.
        Assert.Null(SingleInstance.AcquireOrSend(Data(), "magnet:?xt=early", TimeSpan.FromSeconds(5), out var sent));
        Assert.True(sent);
        var received = new List<string>();
        // The queue is full: a dropped message is never reported as delivered.
        for (var i = 1; i < SingleInstance.MaximumWaiting; i++) Assert.True(SingleInstance.Send(Data(), "queued"));
        Assert.False(SingleInstance.Send(Data(), "dropped"));
        first.Receive(message => { lock (received) if (message != "queued") received.Add(message); });
        Assert.True(SingleInstance.Send(Data(), "https://example.org/ü.mkv"));
        Assert.True(SingleInstance.Send(Data(), ""));
        for (var i = 0; i < 200 && received.Count < 3; i++) await Task.Delay(10);
        Assert.Equal(["magnet:?xt=early", "https://example.org/ü.mkv", ""], received);
        Assert.False(SingleInstance.Send(Data(), new string('x', SingleInstance.MaximumMessageBytes + 1)));
        Assert.False(File.Exists(Path.Combine(Data(), ".instance.lock")));
    }

    [Fact]
    public void EachDataFolderHasItsOwnInstanceAndTheLockIsReusedAfterExit()
    {
        var first = SingleInstance.TryAcquire(Data())!;
        using var other = SingleInstance.TryAcquire(Data("other"));
        Assert.NotNull(other);
        first.Dispose();
        Assert.False(SingleInstance.Send(Data(), "gone"));
        // The lock file stays, as after a crash; only a live process holds it.
        Assert.True(File.Exists(Data() + ".lock"));
        using var next = SingleInstance.TryAcquire(Data());
        Assert.NotNull(next);
    }

    [Fact]
    public void APrimaryThatDoesNotAnswerIsNeverOpenedTwice()
    {
        Directory.CreateDirectory(Data());
        using var held = new FileStream(Data() + ".lock", FileMode.Create, FileAccess.ReadWrite, FileShare.None);
        Assert.Null(SingleInstance.AcquireOrSend(Data(), "x", TimeSpan.FromMilliseconds(600), out var sent));
        Assert.False(sent);
    }
}
