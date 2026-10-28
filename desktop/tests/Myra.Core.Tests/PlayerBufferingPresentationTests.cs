using Myra.Core.Torrents;

namespace Myra.Core.Tests;

public sealed class PlayerBufferingPresentationTests
{
    [Theory]
    [InlineData(0, "0%")]
    [InlineData(42.5, "43%")]
    [InlineData(150, "100%")]
    [InlineData(-3, "0%")]
    [InlineData(double.NaN, "0%")]
    public void PercentIsClampedAndRounded(double percent, string expected) =>
        Assert.Equal(expected, PlayerBufferingPresentation.PercentText(percent));

    [Theory]
    [InlineData(0, "0 KB/s")]
    [InlineData(512_000, "512 KB/s")]
    [InlineData(2_500_000, "2.5 MB/s")]
    [InlineData(-10, "0 KB/s")]
    public void SpeedUsesDecimalUnits(long bytes, string expected) =>
        Assert.Equal(expected, PlayerBufferingPresentation.SpeedText(bytes));

    [Fact]
    public void StatusLineNamesStatePeersAndSpeed()
    {
        Assert.Equal("Streaming · 1 peer · 1.2 MB/s", PlayerBufferingPresentation.StatusLine("Streaming", 1, 1_200_000));
        Assert.Equal("Connecting · 0 peers · 0 KB/s", PlayerBufferingPresentation.StatusLine("Connecting", -1, 0));
    }

    [Fact]
    public void CardFallsBackWithoutStreamingRow()
    {
        Assert.Equal(("Buffering…", "Buffering"), PlayerBufferingPresentation.Card(null));
        var row = new TorrentTransferRow("id", "Movie", "Streaming", 10, 100, 2_000_000, 0, 3, true, false, false, false, 12, 37.4);
        Assert.Equal(("37%", "Streaming · 3 peers · 2.0 MB/s"), PlayerBufferingPresentation.Card(row));
    }
}
