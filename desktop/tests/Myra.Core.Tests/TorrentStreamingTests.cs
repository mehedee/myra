using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using Myra.Core.Torrents;

namespace Myra.Core.Tests;

/// Byte ranges, the authenticated loopback server and verified piece reads, with an in-memory piece source.
public sealed class TorrentStreamingTests
{
    private const int PieceLength = 1024;

    /// Serves pieces of data only after they are marked verified. Records every piece it returned.
    private sealed class FakePieces(byte[] data) : IVerifiedPieceSource
    {
        private readonly HashSet<int> _verified = [];
        private readonly List<int> _served = [];

        public void Verify(params int[] pieces)
        {
            lock (_verified) foreach (var piece in pieces) _verified.Add(piece);
        }

        public void VerifyAll() => Verify([.. Enumerable.Range(0, (data.Length + PieceLength - 1) / PieceLength)]);

        public IReadOnlyList<int> Served
        {
            get { lock (_verified) return [.. _served]; }
        }

        public int Waiting;

        public async Task<ReadOnlyMemory<byte>> ReadPieceAsync(int piece, CancellationToken cancellationToken)
        {
            Interlocked.Increment(ref Waiting);
            try
            {
                while (true)
                {
                    lock (_verified)
                    {
                        if (_verified.Contains(piece))
                        {
                            _served.Add(piece);
                            var start = piece * PieceLength;
                            return data.AsMemory(start, Math.Min(PieceLength, data.Length - start));
                        }
                    }
                    await Task.Delay(10, cancellationToken);
                }
            }
            finally
            {
                Interlocked.Decrement(ref Waiting);
            }
        }
    }

    private sealed record Response(int Status, Dictionary<string, string> Headers, byte[] Body);

    private static byte[] Data(int length = 10 * PieceLength + 100)
    {
        var data = new byte[length];
        for (var i = 0; i < data.Length; i++) data[i] = (byte)(i * 7 % 251);
        return data;
    }

    private static (LoopbackStreamServer Server, FakePieces Source, byte[] Data) Server(TimeSpan? pieceTimeout = null, TimeSpan? headerTimeout = null)
    {
        var data = Data();
        var source = new FakePieces(data);
        // File 1 starts 300 bytes into the torrent, so file offsets and piece offsets differ.
        var server = new LoopbackStreamServer(source, PieceLength,
            [new StreamFile(1, 300, data.Length - 300, "video/mp4", ".mp4"), new StreamFile(2, 0, 200, "video/x-matroska", ".mkv")])
        {
            PieceTimeout = pieceTimeout ?? TimeSpan.FromSeconds(10),
            HeaderTimeout = headerTimeout ?? TimeSpan.FromSeconds(3),
        };
        return (server, source, data);
    }

    private static async Task<Response?> SendAsync(int port, string request, TimeSpan? timeout = null)
    {
        using var client = new TcpClient();
        await client.ConnectAsync("127.0.0.1", port);
        var stream = client.GetStream();
        await stream.WriteAsync(Encoding.ASCII.GetBytes(request));
        using var buffer = new MemoryStream();
        using var cancellation = new CancellationTokenSource(timeout ?? TimeSpan.FromSeconds(10));
        try
        {
            await stream.CopyToAsync(buffer, cancellation.Token);
        }
        catch (IOException)
        {
        }
        var bytes = buffer.ToArray();
        var end = bytes.AsSpan().IndexOf("\r\n\r\n"u8);
        if (end < 0) return null;
        var lines = Encoding.ASCII.GetString(bytes, 0, end).Split("\r\n");
        var headers = lines.Skip(1).Select(l => l.Split(": ", 2)).ToDictionary(p => p[0].ToLowerInvariant(), p => p[1]);
        return new Response(int.Parse(lines[0].Split(' ')[1]), headers, bytes[(end + 4)..]);
    }

    private static string Get(Uri url, string extra = "", string method = "GET") =>
        $"{method} {url.AbsolutePath} HTTP/1.1\r\nHost: 127.0.0.1:{url.Port}\r\n{extra}\r\n";

    [Theory]
    [InlineData(null, 0, 999, false)]
    [InlineData("bytes=0-99", 0, 99, true)]
    [InlineData("bytes=100-", 100, 999, true)]
    [InlineData("bytes=-100", 900, 999, true)]
    [InlineData("bytes=-5000", 0, 999, true)]
    [InlineData("bytes=900-5000", 900, 999, true)]
    [InlineData("  bytes=5-5\t", 5, 5, true)]
    public void SingleRangesAreParsed(string? header, long begin, long end, bool partial) =>
        Assert.Equal(new HttpByteRange(begin, end, partial), HttpByteRange.Parse(header, 1000));

    [Theory]
    [InlineData("bytes=0-1,5-6")]
    [InlineData("bytes=1000-")]
    [InlineData("bytes=5-4")]
    [InlineData("bytes=-0")]
    [InlineData("bytes=-")]
    [InlineData("bytes=a-b")]
    [InlineData("bytes=+1-2")]
    [InlineData("bytes= 1-2")]
    [InlineData("bytes=1-2-3")]
    [InlineData("items=0-1")]
    [InlineData("bytes=99999999999999999999-")]
    [InlineData("")]
    public void MalformedMultiAndUnsatisfiableRangesAreRejected(string header) => Assert.Null(HttpByteRange.Parse(header, 1000));

    [Fact]
    public void EmptyFilesHaveNoRange() => Assert.Null(HttpByteRange.Parse(null, 0));

    [Fact]
    public async Task FullAndRangedRequestsReturnTheSelectedFile()
    {
        var (server, source, data) = Server();
        using var _ = server;
        source.VerifyAll();
        var url = server.Select(1);
        Assert.Equal("127.0.0.1", url.Host);
        Assert.Matches("^/[0-9a-f]{64}/1\\.mp4$", url.AbsolutePath);

        var full = await SendAsync(server.Port, Get(url));
        Assert.Equal(200, full!.Status);
        Assert.Equal(data[300..], full.Body);
        Assert.Equal("bytes", full.Headers["accept-ranges"]);
        Assert.Equal("video/mp4", full.Headers["content-type"]);
        Assert.Equal("no-store", full.Headers["cache-control"]);

        var ranged = await SendAsync(server.Port, Get(url, "Range: bytes=1000-2999\r\n"));
        Assert.Equal(206, ranged!.Status);
        Assert.Equal(data[1300..3300], ranged.Body);
        Assert.Equal($"bytes 1000-2999/{data.Length - 300}", ranged.Headers["content-range"]);
        Assert.InRange(server.Playhead.Offset, 1000, 2999);

        var suffix = await SendAsync(server.Port, Get(url, "Range: bytes=-10\r\n"));
        Assert.Equal(data[^10..], suffix!.Body);

        var head = await SendAsync(server.Port, Get(url, "Range: bytes=0-9\r\n", "HEAD"));
        Assert.Equal(206, head!.Status);
        Assert.Equal("10", head.Headers["content-length"]);
        Assert.Empty(head.Body);
    }

    [Fact]
    public async Task WrongTokensFilesMethodsAndHostsAreRejected()
    {
        var (server, source, _) = Server();
        using var _ = server;
        source.VerifyAll();
        var url = server.Select(1);
        var token = url.AbsolutePath.Split('/')[1];
        var wrongToken = token[..^1] + (token[^1] == '0' ? '1' : '0');
        Assert.Equal(404, (await SendAsync(server.Port, $"GET /{wrongToken}/1.mp4 HTTP/1.1\r\n\r\n"))!.Status);
        Assert.Equal(404, (await SendAsync(server.Port, $"GET /{token}/2.mkv HTTP/1.1\r\n\r\n"))!.Status);
        Assert.Equal(404, (await SendAsync(server.Port, $"GET /{token}/1.mkv HTTP/1.1\r\n\r\n"))!.Status);
        Assert.Equal(404, (await SendAsync(server.Port, "GET /1.mp4 HTTP/1.1\r\n\r\n"))!.Status);
        Assert.Equal(404, (await SendAsync(server.Port, $"GET /{token}/../1.mp4 HTTP/1.1\r\n\r\n"))!.Status);
        Assert.Equal(405, (await SendAsync(server.Port, Get(url, method: "POST")))!.Status);
        Assert.Equal(400, (await SendAsync(server.Port, $"GET {url.AbsolutePath} HTTP/1.1\r\nHost: evil.example\r\n\r\n"))!.Status);
        Assert.Equal(400, (await SendAsync(server.Port, Get(url, "Content-Length: 5\r\n")))!.Status);
        Assert.Equal(400, (await SendAsync(server.Port, $"GET {url.AbsolutePath} HTTP/2\r\n\r\n"))!.Status);
        Assert.Equal(400, (await SendAsync(server.Port, Get(url, "NoColon\r\n")))!.Status);
        Assert.Equal(400, (await SendAsync(server.Port, "GET " + new string('a', 9000) + " HTTP/1.1\r\n\r\n"))!.Status);
        // Deselection makes the old URL unreachable.
        server.Deselect();
        Assert.Equal(404, (await SendAsync(server.Port, Get(url)))!.Status);
        Assert.Empty(source.Served);
    }

    [Theory]
    [InlineData("Range: bytes=0-1,5-6\r\n")]
    [InlineData("Range: bytes=999999-\r\n")]
    [InlineData("Range: bytes=9-1\r\n")]
    [InlineData("Range: chunks=0-1\r\n")]
    [InlineData("Range: bytes=0-1\r\nRange: bytes=2-3\r\n")]
    public async Task BadRangesGet416(string header)
    {
        var (server, source, data) = Server();
        using var _ = server;
        source.VerifyAll();
        var response = await SendAsync(server.Port, Get(server.Select(1), header));
        Assert.Equal(416, response!.Status);
        Assert.Equal($"bytes */{data.Length - 300}", response.Headers["content-range"]);
        Assert.Empty(response.Body);
    }

    [Fact]
    public async Task UnverifiedPiecesAreNeverServed()
    {
        var (server, source, data) = Server(pieceTimeout: TimeSpan.FromMilliseconds(500));
        using var _ = server;
        // Pieces 0 and 1 are verified; piece 2 is not. File 1 starts at byte 300 of the torrent.
        source.Verify(0, 1);
        var url = server.Select(1);
        // The first piece of a response is read before the headers: an unverified start gives no response at all.
        Assert.Null(await SendAsync(server.Port, Get(url, "Range: bytes=2000-2100\r\n")));
        // A response that reaches an unverified piece stops at the verified boundary and closes.
        var partial = await SendAsync(server.Port, Get(url, "Range: bytes=0-2999\r\n"));
        Assert.Equal(206, partial!.Status);
        Assert.Equal(data[300..2048], partial.Body);
        Assert.DoesNotContain(2, source.Served);
    }

    [Fact]
    public async Task DisconnectDeselectionAndShutdownCancelBlockedReads()
    {
        var (server, source, _) = Server(pieceTimeout: TimeSpan.FromSeconds(30));
        var url = server.Select(1);
        // Disconnect: the player closes the socket while the read waits.
        using (var client = new TcpClient())
        {
            await client.ConnectAsync("127.0.0.1", server.Port);
            await client.GetStream().WriteAsync(Encoding.ASCII.GetBytes(Get(url)));
            await WaitUntil(() => Volatile.Read(ref source.Waiting) == 1);
        }
        await WaitUntil(() => Volatile.Read(ref source.Waiting) == 0);
        // Deselection cancels a waiting read.
        var pending = SendAsync(server.Port, Get(url), TimeSpan.FromSeconds(20));
        await WaitUntil(() => Volatile.Read(ref source.Waiting) == 1);
        server.Deselect();
        Assert.Null(await pending);
        await WaitUntil(() => Volatile.Read(ref source.Waiting) == 0);
        // Shutdown cancels a waiting read.
        url = server.Select(2);
        pending = SendAsync(server.Port, Get(url), TimeSpan.FromSeconds(20));
        await WaitUntil(() => Volatile.Read(ref source.Waiting) == 1);
        server.Dispose();
        Assert.Null(await pending);
        await WaitUntil(() => Volatile.Read(ref source.Waiting) == 0);
        Assert.Empty(source.Served);
    }

    [Fact]
    public async Task SlowHeadersTimeOutAndExcessConnectionsAreBounded()
    {
        var (server, source, _) = Server(headerTimeout: TimeSpan.FromMilliseconds(300));
        using var _ = server;
        var url = server.Select(1);
        using (var slow = new TcpClient())
        {
            await slow.ConnectAsync("127.0.0.1", server.Port);
            await slow.GetStream().WriteAsync("GET / HTTP/1.1\r\n"u8.ToArray());
            var buffer = new byte[64];
            using var cancellation = new CancellationTokenSource(TimeSpan.FromSeconds(5));
            var read = await slow.GetStream().ReadAsync(buffer, cancellation.Token);
            Assert.StartsWith("HTTP/1.1 400", Encoding.ASCII.GetString(buffer, 0, read));
        }
        // Four workers block on unverified data; four more wait in the queue; the rest are closed.
        var blocked = new List<TcpClient>();
        try
        {
            for (var i = 0; i < 12; i++)
            {
                var client = new TcpClient();
                blocked.Add(client);
                try
                {
                    await client.ConnectAsync("127.0.0.1", server.Port);
                    await client.GetStream().WriteAsync(Encoding.ASCII.GetBytes(Get(url)));
                }
                catch (Exception error) when (error is IOException or SocketException)
                {
                    // Excess connections may be closed before the request is written.
                }
            }
            await WaitUntil(() => Volatile.Read(ref source.Waiting) == LoopbackStreamServer.WorkerCount);
            await Task.Delay(200);
            Assert.Equal(LoopbackStreamServer.WorkerCount, Volatile.Read(ref source.Waiting));
        }
        finally
        {
            foreach (var client in blocked) client.Dispose();
        }
    }

    [Fact]
    public void TokensAreRandomPerServerAndAtLeast192Bits()
    {
        var (first, _, _) = Server();
        var (second, _, _) = Server();
        using (first)
        using (second)
        {
            Assert.NotEqual(first.Token, second.Token);
            Assert.True(first.Token.Length * 4 >= 192);
            Assert.NotEqual(first.Select(1), second.Select(1));
        }
    }

    [Fact]
    public void InvalidStreamMetadataIsRefused()
    {
        var source = new FakePieces(Data());
        Assert.Throws<ArgumentException>(() => new LoopbackStreamServer(source, PieceLength, []));
        Assert.Throws<ArgumentException>(() => new LoopbackStreamServer(source, 0, [new StreamFile(1, 0, 10, "video/mp4", ".mp4")]));
        Assert.Throws<ArgumentException>(() => new LoopbackStreamServer(source, PieceLength, [new StreamFile(1, 0, 10, "video/mp4\r\nX: y", ".mp4")]));
        Assert.Throws<ArgumentException>(() => new LoopbackStreamServer(source, PieceLength, [new StreamFile(1, 0, 10, "video/mp4", "./../x")]));
        Assert.Throws<ArgumentException>(() => new LoopbackStreamServer(source, PieceLength, [new StreamFile(1, 0, 0, "video/mp4", ".mp4")]));
    }

    [Fact]
    public void PieceReadsAreCheckedAgainstTheSha1AndPaddingStaysZero()
    {
        var root = Path.Combine(Path.GetTempPath(), "Myra-torrent-piece-" + Guid.NewGuid());
        Directory.CreateDirectory(root);
        try
        {
            var a = Path.Combine(root, "a.bin");
            var b = Path.Combine(root, "b.bin");
            File.WriteAllBytes(a, [1, 2, 3]);
            File.WriteAllBytes(b, [4, 5]);
            // a (3 bytes) + 1 padding byte, then b (2 bytes).
            PieceFileSpan[] files = [new(a, 0, 3, 1), new(b, 4, 2, 0)];
            var piece = PieceLayout.Read(files, 0, 6);
            Assert.Equal([1, 2, 3, 0, 4, 5], piece);
            Assert.Equal([3, 0, 4], PieceLayout.Read(files, 2, 3));
            Assert.True(PieceLayout.Verify(piece, SHA1.HashData(piece)));
            File.WriteAllBytes(b, [4, 6]);
            Assert.False(PieceLayout.Verify(PieceLayout.Read(files, 0, 6), SHA1.HashData(piece)));
            Assert.False(PieceLayout.Verify(piece, new byte[19]));
            // A short (sparse or truncated) file is an error, never zero-filled data.
            File.WriteAllBytes(b, [4]);
            Assert.Throws<IOException>(() => PieceLayout.Read(files, 0, 6));
        }
        finally
        {
            Directory.Delete(root, true);
        }
    }

    private static async Task WaitUntil(Func<bool> condition)
    {
        var deadline = DateTime.UtcNow + TimeSpan.FromSeconds(10);
        while (!condition())
        {
            if (DateTime.UtcNow > deadline) throw new TimeoutException("Condition was not met.");
            await Task.Delay(20);
        }
    }
}
