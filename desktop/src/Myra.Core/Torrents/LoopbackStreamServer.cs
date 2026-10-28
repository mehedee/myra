using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Threading.Channels;

namespace Myra.Core.Torrents;

/// Hash-verified torrent pieces. Implementations never return raw (sparse or unverified) disk bytes:
/// a read waits until the piece is verified, or fails.
public interface IVerifiedPieceSource
{
    /// The whole piece. Throws on timeout, cancellation or a failed verification.
    Task<ReadOnlyMemory<byte>> ReadPieceAsync(int piece, CancellationToken cancellationToken);
}

/// A streamable file: its offset in the torrent's byte space (v1 piece mapping) and size.
public sealed record StreamFile(int Index, long Offset, long Size, string ContentType, string Extension);

/// Loopback HTTP for the libVLC player: 127.0.0.1 only, a random 256-bit bearer token in the route,
/// GET and HEAD, single byte ranges (anything else is 416), and access only to the selected file.
/// Four workers and four queued connections bound the work an abandoned connection can hold; reads,
/// writes and request headers have finite timeouts; disconnects, deselection and shutdown cancel
/// blocked reads. Only verified piece bytes are sent; it never opens a library file.
public sealed class LoopbackStreamServer : IDisposable
{
    public const int WorkerCount = 4;
    public const int QueueLimit = 4;
    public const int MaximumHeaderBytes = 8192;

    private readonly IVerifiedPieceSource _source;
    private readonly int _pieceLength;
    private readonly IReadOnlyDictionary<int, StreamFile> _files;
    private readonly TcpListener _listener;
    private readonly Channel<TcpClient> _queue = Channel.CreateBounded<TcpClient>(QueueLimit);
    private readonly CancellationTokenSource _stop = new();
    private readonly Lock _lock = new();
    private readonly HashSet<TcpClient> _active = [];
    private readonly Task[] _workers;
    private readonly Task _acceptor;
    private CancellationTokenSource _selection = new();
    private int _selected = -1;
    private long _playhead;
    private long _generation;
    private int _disposed;

    public LoopbackStreamServer(IVerifiedPieceSource source, int pieceLength, IEnumerable<StreamFile> files)
    {
        _source = source;
        _pieceLength = pieceLength;
        _files = files.ToDictionary(f => f.Index);
        if (pieceLength is <= 0 or > TorrentMetadata.MaximumPieceLength || _files.Count == 0)
            throw new ArgumentException("Invalid stream metadata.");
        foreach (var file in _files.Values)
        {
            if (file.Index < 0 || file.Offset < 0 || file.Size <= 0 || file.Offset > long.MaxValue - file.Size
                || file.ContentType.Any(c => c is '\r' or '\n') || file.Extension.Length is < 2 or > 11 || file.Extension[0] != '.'
                || !file.Extension[1..].All(char.IsAsciiLetterOrDigit))
                throw new ArgumentException("Invalid stream file.");
        }
        Token = Convert.ToHexStringLower(RandomNumberGenerator.GetBytes(32));
        _listener = new TcpListener(IPAddress.Loopback, 0);
        _listener.Start(QueueLimit);
        Port = ((IPEndPoint)_listener.LocalEndpoint).Port;
        _workers = Enumerable.Range(0, WorkerCount).Select(_ => Task.Run(WorkAsync)).ToArray();
        _acceptor = Task.Run(AcceptAsync);
    }

    public int Port { get; }

    internal string Token { get; }

    /// Header and body timeouts. Tests shorten them.
    internal TimeSpan HeaderTimeout { get; init; } = TimeSpan.FromSeconds(3);
    internal TimeSpan PieceTimeout { get; init; } = TimeSpan.FromSeconds(60);
    internal TimeSpan WriteTimeout { get; init; } = TimeSpan.FromSeconds(30);

    /// File-relative offset of the latest read and a counter that advances on every new request
    /// (the player seeks by opening a new range). Used for read-ahead and the buffer estimate.
    public (long Offset, long Generation) Playhead => (Interlocked.Read(ref _playhead), Interlocked.Read(ref _generation));

    /// Raised (on a worker thread) with the selected file index and the offset being served.
    public event Action<int, long>? PlayheadMoved;

    public int SelectedIndex => Volatile.Read(ref _selected);

    /// Makes index the only reachable file and returns its URL. Requests for another file are cancelled.
    public Uri Select(int index)
    {
        if (!_files.TryGetValue(index, out var file)) throw new ArgumentException("Unknown video file.", nameof(index));
        lock (_lock)
        {
            if (_selected != index)
            {
                _selection.Cancel();
                _selection.Dispose();
                _selection = new CancellationTokenSource();
                _selected = index;
            }
        }
        Interlocked.Exchange(ref _playhead, 0);
        Interlocked.Increment(ref _generation);
        return new Uri($"http://127.0.0.1:{Port}/{Token}/{index}{file.Extension}");
    }

    /// No file is reachable afterwards; open requests are cancelled.
    public void Deselect()
    {
        lock (_lock)
        {
            _selected = -1;
            _selection.Cancel();
            _selection.Dispose();
            _selection = new CancellationTokenSource();
        }
    }

    public void Dispose()
    {
        if (Interlocked.Exchange(ref _disposed, 1) != 0) return;
        _stop.Cancel();
        _listener.Stop();
        _queue.Writer.TryComplete();
        while (_queue.Reader.TryRead(out var queued)) queued.Dispose();
        lock (_lock)
        {
            foreach (var client in _active) client.Client.Close(0);
            _selection.Cancel();
        }
        try
        {
            Task.WaitAll([.. _workers, _acceptor], TimeSpan.FromSeconds(5));
        }
        catch (AggregateException)
        {
        }
    }

    private async Task AcceptAsync()
    {
        while (!_stop.IsCancellationRequested)
        {
            TcpClient client;
            try
            {
                client = await _listener.AcceptTcpClientAsync(_stop.Token).ConfigureAwait(false);
            }
            catch (Exception) when (_stop.IsCancellationRequested)
            {
                return;
            }
            catch (SocketException)
            {
                await Task.Delay(20).ConfigureAwait(false);
                continue;
            }
            // Excess connections are closed instead of queued without bound.
            if (!_queue.Writer.TryWrite(client)) client.Dispose();
        }
    }

    private async Task WorkAsync()
    {
        try
        {
            await foreach (var client in _queue.Reader.ReadAllAsync(_stop.Token).ConfigureAwait(false))
            {
                lock (_lock)
                {
                    if (_stop.IsCancellationRequested)
                    {
                        client.Dispose();
                        continue;
                    }
                    _active.Add(client);
                }
                try
                {
                    await HandleAsync(client).ConfigureAwait(false);
                }
                catch (Exception)
                {
                    // Headers may already have been sent. Close instead of appending a second response
                    // or unverified bytes to the video stream.
                }
                finally
                {
                    lock (_lock) _active.Remove(client);
                    client.Dispose();
                }
            }
        }
        catch (OperationCanceledException)
        {
        }
    }

    private async Task HandleAsync(TcpClient client)
    {
        client.NoDelay = true;
        var stream = client.GetStream();
        var request = await ReadHeaderAsync(stream).ConfigureAwait(false);
        if (request is null)
        {
            await EmptyAsync(stream, 400, "Bad Request").ConfigureAwait(false);
            return;
        }
        var lines = request.Split("\r\n");
        var start = lines[0].Split(' ');
        if (start.Length != 3 || start[2] is not ("HTTP/1.1" or "HTTP/1.0"))
        {
            await EmptyAsync(stream, 400, "Bad Request").ConfigureAwait(false);
            return;
        }
        var (method, route) = (start[0], start[1]);
        int index;
        CancellationToken selection;
        lock (_lock)
        {
            index = _selected;
            selection = _selection.Token;
        }
        if (!_files.TryGetValue(index, out var file) || !RouteMatches(route, $"/{Token}/{index}{file.Extension}"))
        {
            await EmptyAsync(stream, 404, "Not Found").ConfigureAwait(false);
            return;
        }
        if (method is not ("GET" or "HEAD"))
        {
            await EmptyAsync(stream, 405, "Method Not Allowed", "Allow: GET, HEAD\r\n").ConfigureAwait(false);
            return;
        }
        string? rangeHeader = null;
        foreach (var line in lines.Skip(1))
        {
            if (line.Length == 0) continue;
            var colon = line.IndexOf(':');
            if (colon <= 0)
            {
                await EmptyAsync(stream, 400, "Bad Request").ConfigureAwait(false);
                return;
            }
            var name = line[..colon].Trim().ToLowerInvariant();
            var value = line[(colon + 1)..].Trim();
            switch (name)
            {
                case "range" when rangeHeader is not null:
                    await RangeErrorAsync(stream, file.Size).ConfigureAwait(false);
                    return;
                case "range":
                    rangeHeader = value;
                    break;
                // A stream request carries no body; a different Host means the request was not made for this server.
                case "content-length" when value != "0":
                case "transfer-encoding":
                case "host" when value != $"127.0.0.1:{Port}" && value != "127.0.0.1":
                    await EmptyAsync(stream, 400, "Bad Request").ConfigureAwait(false);
                    return;
            }
        }
        if (HttpByteRange.Parse(rangeHeader, file.Size) is not { } range)
        {
            await RangeErrorAsync(stream, file.Size).ConfigureAwait(false);
            return;
        }
        MovePlayhead(index, range.Begin, newRequest: true);

        using var cancellation = CancellationTokenSource.CreateLinkedTokenSource(_stop.Token, selection);
        var watchdog = WatchAsync(client.Client, cancellation);
        try
        {
            ReadOnlyMemory<byte> first = default;
            if (method == "GET") first = await ReadAsync(file.Offset + range.Begin, cancellation.Token).ConfigureAwait(false);
            var header = new StringBuilder(range.Partial ? "HTTP/1.1 206 Partial Content\r\n" : "HTTP/1.1 200 OK\r\n")
                .Append("Content-Type: ").Append(file.ContentType).Append("\r\n")
                .Append("Accept-Ranges: bytes\r\n")
                .Append("Content-Length: ").Append(range.Length).Append("\r\n")
                .Append("Cache-Control: no-store\r\nConnection: close\r\n");
            if (range.Partial) header.Append($"Content-Range: bytes {range.Begin}-{range.End}/{file.Size}\r\n");
            header.Append("\r\n");
            await WriteAsync(stream, Encoding.ASCII.GetBytes(header.ToString()), cancellation.Token).ConfigureAwait(false);
            if (method != "GET") return;
            for (var offset = range.Begin; offset <= range.End;)
            {
                cancellation.Token.ThrowIfCancellationRequested();
                MovePlayhead(index, offset, newRequest: false);
                var absolute = file.Offset + offset;
                var data = first.IsEmpty ? await ReadAsync(absolute, cancellation.Token).ConfigureAwait(false) : first;
                first = default;
                var inPiece = (int)(absolute % _pieceLength);
                var count = (int)Math.Min(data.Length - inPiece, range.End - offset + 1);
                if (count <= 0) throw new InvalidDataException("Invalid verified piece slice.");
                await WriteAsync(stream, data.Slice(inPiece, count), cancellation.Token).ConfigureAwait(false);
                offset += count;
            }
        }
        finally
        {
            cancellation.Cancel();
            await watchdog.ConfigureAwait(false);
        }
    }

    private async Task<ReadOnlyMemory<byte>> ReadAsync(long absolute, CancellationToken cancellationToken)
    {
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        timeout.CancelAfter(PieceTimeout);
        return await _source.ReadPieceAsync((int)(absolute / _pieceLength), timeout.Token).ConfigureAwait(false);
    }

    private async Task WriteAsync(NetworkStream stream, ReadOnlyMemory<byte> bytes, CancellationToken cancellationToken)
    {
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        timeout.CancelAfter(WriteTimeout);
        await stream.WriteAsync(bytes, timeout.Token).ConfigureAwait(false);
    }

    private void MovePlayhead(int index, long offset, bool newRequest)
    {
        Interlocked.Exchange(ref _playhead, offset);
        if (newRequest) Interlocked.Increment(ref _generation);
        PlayheadMoved?.Invoke(index, offset);
    }

    /// Cancels the request when the player closes the connection or sends anything more (no pipelining).
    private static async Task WatchAsync(Socket socket, CancellationTokenSource cancellation)
    {
        var buffer = new byte[1];
        try
        {
            await socket.ReceiveAsync(buffer, SocketFlags.None, cancellation.Token).ConfigureAwait(false);
        }
        catch (Exception)
        {
        }
        try
        {
            cancellation.Cancel();
        }
        catch (ObjectDisposedException)
        {
        }
    }

    /// Reads the request head (up to the blank line) within the header timeout and size limit.
    private async Task<string?> ReadHeaderAsync(NetworkStream stream)
    {
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(_stop.Token);
        timeout.CancelAfter(HeaderTimeout);
        var buffer = new byte[MaximumHeaderBytes];
        var length = 0;
        try
        {
            while (length < buffer.Length)
            {
                // One byte at a time: nothing after the head may be consumed (the watchdog reads it).
                var read = await stream.ReadAsync(buffer.AsMemory(length, 1), timeout.Token).ConfigureAwait(false);
                if (read == 0) return null;
                length++;
                if (length >= 4 && buffer.AsSpan(length - 4, 4).SequenceEqual("\r\n\r\n"u8))
                {
                    var text = Encoding.ASCII.GetString(buffer, 0, length - 4);
                    return text.Any(c => c > 127 || c == '\0') ? null : text;
                }
            }
        }
        catch (Exception) when (timeout.IsCancellationRequested)
        {
        }
        return null;
    }

    private static bool RouteMatches(string route, string expected) =>
        CryptographicOperations.FixedTimeEquals(
            SHA256.HashData(Encoding.ASCII.GetBytes(route)), SHA256.HashData(Encoding.ASCII.GetBytes(expected)));

    private Task RangeErrorAsync(NetworkStream stream, long size) =>
        EmptyAsync(stream, 416, "Range Not Satisfiable", $"Content-Range: bytes */{size}\r\n");

    private async Task EmptyAsync(NetworkStream stream, int status, string label, string extra = "")
    {
        var text = $"HTTP/1.1 {status} {label}\r\nContent-Length: 0\r\n{extra}Cache-Control: no-store\r\nConnection: close\r\n\r\n";
        try
        {
            await WriteAsync(stream, Encoding.ASCII.GetBytes(text), _stop.Token).ConfigureAwait(false);
        }
        catch (Exception)
        {
        }
    }
}
