using System.Globalization;

namespace Myra.Core.Torrents;

/// Display rules for the player's buffering card during a torrent stream (macOS PlayerBufferingPresentation).
public static class PlayerBufferingPresentation
{
    public static string PercentText(double percent)
    {
        var value = double.IsFinite(percent) ? Math.Clamp(percent, 0, 100) : 0;
        return $"{(int)Math.Round(value, MidpointRounding.AwayFromZero)}%";
    }

    public static string SpeedText(long bytesPerSecond)
    {
        var bytes = (double)Math.Max(0, bytesPerSecond);
        return bytes >= 1_000_000
            ? string.Format(CultureInfo.InvariantCulture, "{0:0.0} MB/s", bytes / 1_000_000)
            : string.Format(CultureInfo.InvariantCulture, "{0:0} KB/s", bytes / 1_000);
    }

    public static string StatusLine(string state, int peers, long bytesPerSecond)
    {
        var peerText = peers == 1 ? "1 peer" : $"{Math.Max(0, peers)} peers";
        return $"{state} · {peerText} · {SpeedText(bytesPerSecond)}";
    }

    /// Card title and detail for the streaming row, or Buffering when the row is not known yet.
    public static (string Title, string Detail) Card(TorrentTransferRow? row) =>
        row is null ? ("Buffering…", "Buffering") : (PercentText(row.StreamPercent), StatusLine(row.State, row.Peers, row.DownloadSpeed));
}
