using System.Security.Cryptography;
using Microsoft.Win32.SafeHandles;
using MonoTorrent;
using MonoTorrent.Client;

namespace Myra.Core.Torrents;

/// A file's place in the torrent byte space. Padding (BEP 47) bytes follow the file and are zero.
internal readonly record struct PieceFileSpan(string FullPath, long OffsetInTorrent, long Length, long Padding);

internal static class PieceLayout
{
    /// Reads length bytes at start of the torrent byte space from the files on disk. Missing or short files
    /// and links fail; uncovered bytes (padding) stay zero.
    public static byte[] Read(IReadOnlyList<PieceFileSpan> files, long start, int length)
    {
        var buffer = new byte[length];
        var end = start + length;
        foreach (var file in files)
        {
            var fileEnd = file.OffsetInTorrent + file.Length;
            if (file.Length == 0 || fileEnd <= start || file.OffsetInTorrent >= end) continue;
            var from = Math.Max(start, file.OffsetInTorrent);
            var to = Math.Min(end, fileEnd);
            if (TorrentPaths.IsLink(file.FullPath)) throw new IOException("A torrent file was replaced by a link.");
            using SafeFileHandle handle = File.OpenHandle(file.FullPath, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
            var target = buffer.AsSpan((int)(from - start), (int)(to - from));
            var position = from - file.OffsetInTorrent;
            while (!target.IsEmpty)
            {
                var read = RandomAccess.Read(handle, target, position);
                if (read == 0) throw new IOException("A verified torrent piece is missing from the cache.");
                target = target[read..];
                position += read;
            }
        }
        return buffer;
    }

    /// SHA-1 of the whole piece against the v1 piece hash from the metadata.
    public static bool Verify(ReadOnlySpan<byte> piece, ReadOnlySpan<byte> expectedSha1) =>
        expectedSha1.Length == 20 && CryptographicOperations.FixedTimeEquals(SHA1.HashData(piece), expectedSha1);
}

/// Verified piece reads from a MonoTorrent download. A read waits until MonoTorrent has hash-checked the
/// piece, flushes its write cache, reads the piece from the cache folder and checks the SHA-1 again
/// before returning it. Raw sparse bytes are never an allowed fallback. At most four distinct pieces
/// are read at once; the four most recent verified pieces are kept for overlapping requests.
internal sealed class VerifiedPieceReader : IVerifiedPieceSource, IDisposable
{
    private const int MaximumConcurrentReads = 4;
    private const int RecentPieces = 4;

    private readonly TorrentManager _manager;
    private readonly IPieceHashes _hashes;
    private readonly IReadOnlyList<PieceFileSpan> _files;
    private readonly int _pieceCount;
    private readonly SemaphoreSlim _reads = new(MaximumConcurrentReads, MaximumConcurrentReads);
    private readonly CancellationTokenSource _stop = new();
    private readonly Lock _lock = new();
    private readonly LinkedList<(int Piece, byte[] Data)> _recent = new();

    public VerifiedPieceReader(TorrentManager manager)
    {
        _manager = manager;
        var torrent = manager.Torrent ?? throw new InvalidOperationException("Torrent metadata is missing.");
        if (torrent.InfoHashes.V1 is null || torrent.PieceLength is <= 0 or > TorrentMetadata.MaximumPieceLength)
            throw new TorrentException(TorrentErrorKind.Unsupported, "Invalid or unsupported torrent piece.");
        _hashes = torrent.CreatePieceHashes();
        _pieceCount = torrent.PieceCount;
        _files = manager.Files
            .Select(f => new PieceFileSpan(f.FullPath, f.OffsetInTorrent, f.Length, f.Padding))
            .OrderBy(f => f.OffsetInTorrent)
            .ToList();
        _torrent = torrent;
        PieceLength = torrent.PieceLength;
    }

    private readonly Torrent _torrent;

    public int PieceLength { get; }

    /// Raised when a verified piece fails the second check (for example after the cache was changed on disk).
    public event Action<int>? VerificationFailed;

    public bool HasPiece(int piece) => piece >= 0 && piece < _pieceCount && _manager.Bitfield[piece];

    public async Task<ReadOnlyMemory<byte>> ReadPieceAsync(int piece, CancellationToken cancellationToken)
    {
        if (piece < 0 || piece >= _pieceCount) throw new ArgumentOutOfRangeException(nameof(piece));
        using var linked = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken, _stop.Token);
        var token = linked.Token;
        lock (_lock)
        {
            for (var node = _recent.First; node is not null; node = node.Next)
                if (node.Value.Piece == piece) return node.Value.Data;
        }
        while (!_manager.Bitfield[piece])
        {
            if (_manager.State is TorrentState.Error) throw new IOException("The torrent stopped with an error.");
            await Task.Delay(50, token).ConfigureAwait(false);
        }
        await _reads.WaitAsync(token).ConfigureAwait(false);
        try
        {
            var engine = _manager.Engine ?? throw new ObjectDisposedException(nameof(VerifiedPieceReader));
            await engine.DiskManager.FlushAsync(_manager, piece, piece).WaitAsync(token).ConfigureAwait(false);
            var start = (long)piece * PieceLength;
            var length = _torrent.BytesPerPiece(piece);
            var data = await Task.Run(() => PieceLayout.Read(_files, start, length), token).ConfigureAwait(false);
            if (!PieceLayout.Verify(data, _hashes.GetHash(piece).V1Hash.Span) || !_manager.Bitfield[piece])
            {
                VerificationFailed?.Invoke(piece);
                throw new InvalidDataException("A verified torrent piece could not be read.");
            }
            lock (_lock)
            {
                _recent.AddFirst((piece, data));
                while (_recent.Count > RecentPieces) _recent.RemoveLast();
            }
            return data;
        }
        finally
        {
            _reads.Release();
        }
    }

    public void Dispose()
    {
        _stop.Cancel();
        lock (_lock) _recent.Clear();
    }
}
