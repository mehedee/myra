using MonoTorrent.BEncoding;

namespace Myra.Core.Torrents;

/// Checked torrent metadata. Files lists only the playable videos; every file (videos or not) passed
/// the path rules before MonoTorrent saw the data.
public sealed class TorrentMetadata
{
    public const int MaximumFiles = 4096;
    public const int MaximumPieceLength = 16 * 1024 * 1024;

    private TorrentMetadata(TorrentIdentity identity, string name, IReadOnlyList<TorrentFile> files, MonoTorrent.Torrent torrent, byte[] data)
    {
        Identity = identity;
        Name = name;
        Files = files;
        Torrent = torrent;
        Data = data;
    }

    public TorrentIdentity Identity { get; }
    public string Name { get; }
    public IReadOnlyList<TorrentFile> Files { get; }
    public int PieceLength => Torrent.PieceLength;
    internal MonoTorrent.Torrent Torrent { get; }
    /// The bencoded torrent as received. Saved to Imports/{identity}.torrent.
    internal byte[] Data { get; }

    /// Validates raw .torrent data (or metadata downloaded for a magnet). Throws TorrentException:
    /// UnsafePath for hostile names or links, InvalidIdentity for malformed data, Unsupported for
    /// v2-only torrents, oversized pieces or torrents without supported videos.
    public static TorrentMetadata Parse(ReadOnlySpan<byte> data)
    {
        if (data.Length is 0 or > TorrentLinkRouter.MaximumTorrentFileBytes) throw new TorrentException(TorrentErrorKind.UnsafePath);
        BEncodedDictionary root;
        try
        {
            root = BEncodedValue.Decode<BEncodedDictionary>(data);
        }
        catch (Exception error)
        {
            throw new TorrentException(TorrentErrorKind.InvalidIdentity, inner: error);
        }
        if (!root.TryGetValue("info", out var infoValue) || infoValue is not BEncodedDictionary info)
            throw new TorrentException(TorrentErrorKind.InvalidIdentity);
        CheckRawInfo(info);

        MonoTorrent.Torrent torrent;
        try
        {
            torrent = MonoTorrent.Torrent.Load(data);
        }
        catch (Exception error)
        {
            throw new TorrentException(TorrentErrorKind.InvalidIdentity, inner: error);
        }
        if (torrent.InfoHashes.V1 is null)
            throw new TorrentException(TorrentErrorKind.Unsupported, "This torrent uses BitTorrent v2 only. Myra supports v1 and hybrid torrents.");
        if (torrent.PieceLength is <= 0 or > MaximumPieceLength || torrent.Files.Count is 0 or > MaximumFiles)
            throw new TorrentException(TorrentErrorKind.Unsupported, "Torrent metadata exceeds supported limits.");

        var name = torrent.Name ?? "";
        // MonoTorrent stores a one-file torrent directly in the save folder, whatever its format.
        var multiFile = torrent.Files.Count > 1;
        var paths = torrent.Files.Select(f => RelativePath(name, f.Path, multiFile)).ToList();
        if (!TorrentPaths.IsSafeComponent(name) || !TorrentPaths.AreSafeAndDistinct(paths))
            throw new TorrentException(TorrentErrorKind.UnsafePath);

        var files = torrent.Files
            .Select((file, index) => new TorrentFile(index, paths[index], file.Length))
            .Where(f => f.IsPlayable)
            .ToList();
        if (files.Count == 0) throw new TorrentException(TorrentErrorKind.Unsupported, "This torrent has no supported video files.");
        var identity = TorrentIdentity.Parse("btih-" + torrent.InfoHashes.V1.ToHex().ToLowerInvariant());
        return new TorrentMetadata(identity, name, files, torrent, data.ToArray());
    }

    /// Cache-relative path. Multi-file torrents keep their name as the top folder (as libtorrent and MonoTorrent do).
    internal static string RelativePath(string name, string monoTorrentPath, bool multiFile)
    {
        var path = monoTorrentPath.Replace('\\', '/');
        return multiFile ? name + "/" + path : path;
    }

    /// Checks names as stored in the bencoded data, before MonoTorrent joins them with the platform
    /// separator. A component such as "\evil", "a/b", "C:" or "file:stream" is rejected here.
    private static void CheckRawInfo(BEncodedDictionary info)
    {
        foreach (var key in new[] { "name", "name.utf-8" })
            if (info.TryGetValue(key, out var value) && (value is not BEncodedString name || !TorrentPaths.IsSafeComponent(name.Text)))
                throw new TorrentException(TorrentErrorKind.UnsafePath);
        if (info.TryGetValue("piece length", out var pieceLength)
            && (pieceLength is not BEncodedNumber number || number.Number is <= 0 or > MaximumPieceLength))
            throw new TorrentException(TorrentErrorKind.Unsupported, "Torrent metadata exceeds supported limits.");

        if (info.TryGetValue("files", out var filesValue))
        {
            if (filesValue is not BEncodedList list || list.Count > MaximumFiles * 2) throw new TorrentException(TorrentErrorKind.UnsafePath);
            foreach (var entry in list)
            {
                if (entry is not BEncodedDictionary file) throw new TorrentException(TorrentErrorKind.UnsafePath);
                if (file.TryGetValue("attr", out var attr) && attr is BEncodedString attributes && attributes.Text.Contains('l'))
                    throw new TorrentException(TorrentErrorKind.UnsafePath);
                if (file.TryGetValue("length", out var length) && (length is not BEncodedNumber size || size.Number < 0))
                    throw new TorrentException(TorrentErrorKind.UnsafePath);
                var hasPath = false;
                foreach (var key in new[] { "path", "path.utf-8" })
                {
                    if (!file.TryGetValue(key, out var pathValue)) continue;
                    hasPath = true;
                    if (pathValue is not BEncodedList components || components.Count == 0
                        || components.Any(c => c is not BEncodedString text || !TorrentPaths.IsSafeComponent(text.Text)))
                        throw new TorrentException(TorrentErrorKind.UnsafePath);
                }
                if (!hasPath) throw new TorrentException(TorrentErrorKind.UnsafePath);
            }
        }
        if (info.TryGetValue("file tree", out var tree))
        {
            var count = 0;
            CheckTree(tree, 0, ref count);
        }
    }

    private static void CheckTree(BEncodedValue value, int depth, ref int count)
    {
        if (value is not BEncodedDictionary node || depth > 64) throw new TorrentException(TorrentErrorKind.UnsafePath);
        foreach (var (key, child) in node)
        {
            if (++count > MaximumFiles * 4) throw new TorrentException(TorrentErrorKind.UnsafePath);
            if (key.Text.Length == 0)
            {
                if (child is BEncodedDictionary leaf && leaf.TryGetValue("attr", out var attr) && attr is BEncodedString text && text.Text.Contains('l'))
                    throw new TorrentException(TorrentErrorKind.UnsafePath);
                continue;
            }
            if (!TorrentPaths.IsSafeComponent(key.Text)) throw new TorrentException(TorrentErrorKind.UnsafePath);
            CheckTree(child, depth + 1, ref count);
        }
    }
}
