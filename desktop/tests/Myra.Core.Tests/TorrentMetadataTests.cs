using System.Security.Cryptography;
using MonoTorrent;
using MonoTorrent.BEncoding;
using Myra.Core.Torrents;
using TorrentException = Myra.Core.Torrents.TorrentException;

namespace Myra.Core.Tests;

/// .torrent validation. Hostile names are rejected from the raw bencoded data, before MonoTorrent joins
/// them into platform paths.
public sealed class TorrentMetadataTests : IDisposable
{
    private readonly string _root = Path.Combine(Path.GetTempPath(), "Myra-torrent-metadata-" + Guid.NewGuid());

    public void Dispose()
    {
        if (Directory.Exists(_root)) Directory.Delete(_root, true);
    }

    /// A v1 torrent dictionary. Piece hashes are zero: validation does not need real data.
    internal static byte[] TorrentBytes(string name, IReadOnlyList<(string[] Path, long Length, string? Attr)>? files = null, long length = 1000,
        int pieceLength = 16384)
    {
        var info = new BEncodedDictionary { ["name"] = (BEncodedString)name, ["piece length"] = new BEncodedNumber(pieceLength) };
        long total = length;
        if (files is not null)
        {
            var list = new BEncodedList();
            foreach (var (path, size, attr) in files)
            {
                var components = new BEncodedList();
                foreach (var component in path) components.Add((BEncodedString)component);
                var file = new BEncodedDictionary { ["length"] = new BEncodedNumber(size), ["path"] = components };
                if (attr is not null) file["attr"] = (BEncodedString)attr;
                list.Add(file);
            }
            info["files"] = list;
            total = files.Sum(f => f.Length);
        }
        else info["length"] = new BEncodedNumber(length);
        info["pieces"] = new BEncodedString(new byte[20 * (int)Math.Max(1, (total + pieceLength - 1) / pieceLength)]);
        return new BEncodedDictionary { ["info"] = info }.Encode();
    }

    [Fact]
    public void MultiFileTorrentKeepsVideosBelowItsNameAndUsesTheV1InfoHash()
    {
        var data = TorrentBytes("Show", [(["Season 1", "S01E01.mkv"], 5000, null), (["poster.jpg"], 100, null), (["Season 1", "S01E02.mp4"], 6000, null)]);
        var metadata = TorrentMetadata.Parse(data);
        Assert.Equal("Show", metadata.Name);
        Assert.Equal(["Show/Season 1/S01E01.mkv", "Show/Season 1/S01E02.mp4"], metadata.Files.Select(f => f.Path));
        Assert.Equal([0, 2], metadata.Files.Select(f => f.Index));
        var info = BEncodedValue.Decode<BEncodedDictionary>(data)["info"];
        Assert.Equal("btih-" + Convert.ToHexStringLower(SHA1.HashData(info.Encode())), metadata.Identity.RawValue);
    }

    [Fact]
    public void SingleFileTorrentUsesItsName()
    {
        var metadata = TorrentMetadata.Parse(TorrentBytes("movie.mp4", length: 40_000));
        Assert.Equal("movie.mp4", Assert.Single(metadata.Files).Path);
    }

    public static TheoryData<string[]> HostileComponents => new()
    {
        new[] { "..", "x.mkv" },
        new[] { "Show", "..", "x.mkv" },
        new[] { "Show", ".." },
        new[] { "\\evil", "x.mkv" },
        new[] { "a\\b.mkv" },
        new[] { "a/b.mkv" },
        new[] { "C:", "x.mkv" },
        new[] { "x.mkv:stream" },
        new[] { "CON.mkv" },
        new[] { "aux", "x.mkv" },
        new[] { "", "x.mkv" },
        new[] { ".", "x.mkv" },
        new[] { "x.mkv." },
        new[] { "x\u0001.mkv" },
    };

    [Theory]
    [MemberData(nameof(HostileComponents))]
    public void HostileFilePathsAreRejected(string[] path)
    {
        var data = TorrentBytes("Show", [(path, 1000, null), (["ok.mkv"], 1000, null)]);
        Assert.Equal(TorrentErrorKind.UnsafePath, Assert.Throws<TorrentException>(() => TorrentMetadata.Parse(data)).Kind);
    }

    [Theory]
    [InlineData("..")]
    [InlineData("a/b")]
    [InlineData("C:\\Windows")]
    [InlineData("/etc")]
    [InlineData("NUL")]
    public void HostileTorrentNamesAreRejected(string name)
    {
        Assert.Equal(TorrentErrorKind.UnsafePath, Assert.Throws<TorrentException>(() => TorrentMetadata.Parse(TorrentBytes(name, [(["a.mkv"], 10, null), (["b.mkv"], 10, null)]))).Kind);
        Assert.Throws<TorrentException>(() => TorrentMetadata.Parse(TorrentBytes(name)));
    }

    [Fact]
    public void SymbolicLinksCaseAliasesAndNonVideosAreRejected()
    {
        Assert.Equal(TorrentErrorKind.UnsafePath,
            Assert.Throws<TorrentException>(() => TorrentMetadata.Parse(TorrentBytes("Show", [(["a.mkv"], 10, "l"), (["b.mkv"], 10, null)]))).Kind);
        Assert.Equal(TorrentErrorKind.UnsafePath,
            Assert.Throws<TorrentException>(() => TorrentMetadata.Parse(TorrentBytes("Show", [(["A.mkv"], 10, null), (["a.mkv"], 10, null)]))).Kind);
        Assert.Equal(TorrentErrorKind.Unsupported,
            Assert.Throws<TorrentException>(() => TorrentMetadata.Parse(TorrentBytes("Show", [(["a.txt"], 10, null), (["b.jpg"], 10, null)]))).Kind);
        Assert.Equal(TorrentErrorKind.Unsupported,
            Assert.Throws<TorrentException>(() => TorrentMetadata.Parse(TorrentBytes("movie.mp4", pieceLength: 32 * 1024 * 1024))).Kind);
    }

    [Fact]
    public void MalformedDataIsRejected()
    {
        Assert.Equal(TorrentErrorKind.InvalidIdentity, Assert.Throws<TorrentException>(() => TorrentMetadata.Parse("not bencode"u8)).Kind);
        Assert.Equal(TorrentErrorKind.InvalidIdentity, Assert.Throws<TorrentException>(() => TorrentMetadata.Parse("de"u8)).Kind);
        Assert.Throws<TorrentException>(() => TorrentMetadata.Parse([]));
    }

    [Fact]
    public async Task V2OnlyTorrentsAreReportedAsUnsupported()
    {
        Directory.CreateDirectory(_root);
        var file = Path.Combine(_root, "movie.mp4");
        File.WriteAllBytes(file, RandomNumberGenerator.GetBytes(64 * 1024));
        var data = (await new TorrentCreator(TorrentType.V2Only).CreateAsync(new TorrentFileSource(file))).Encode();
        var error = Assert.Throws<TorrentException>(() => TorrentMetadata.Parse(data));
        Assert.Equal(TorrentErrorKind.Unsupported, error.Kind);
        Assert.Contains("v2", error.Message);
        var hybrid = (await new TorrentCreator(TorrentType.V1V2Hybrid).CreateAsync(new TorrentFileSource(file))).Encode();
        Assert.StartsWith("btih-", TorrentMetadata.Parse(hybrid).Identity.RawValue);
    }
}
