using System.Buffers.Binary;
using System.IO.Pipes;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;

namespace Myra.Core;

/// One running Myra per user and data folder. The first launch holds a lock file next to the data folder and
/// listens; a later launch hands over its argument. The operating system drops the lock after a crash.
/// The channel is a socket in a 0700 folder on Linux and a current-user-only named pipe on Windows.
public sealed class SingleInstance : IDisposable
{
    public const int MaximumMessageBytes = 64 * 1024;
    private static readonly TimeSpan ExchangeTimeout = TimeSpan.FromSeconds(3);

    private readonly FileStream _lock;
    private readonly string _endpoint;
    private readonly CancellationTokenSource _stop = new();
    private readonly Lock _delivery = new();
    private readonly Queue<string> _waiting = new();
    private Action<string>? _handler;
    private Socket? _listener;

    private SingleInstance(FileStream held, string endpoint)
    {
        _lock = held;
        _endpoint = endpoint;
    }

    /// Returns the guard, or null when another process holds this data folder.
    public static SingleInstance? TryAcquire(string dataDirectory)
    {
        var data = Normalize(dataDirectory);
        FileStream held;
        try
        {
            held = OpenLock(data);
        }
        catch (IOException)
        {
            return null;
        }
        var instance = new SingleInstance(held, Endpoint(data));
        instance.Listen();
        return instance;
    }

    /// Becomes the running instance, or hands the message to it. Retries while the other one starts or closes.
    /// Returns null when this process must exit; sent says whether the message arrived.
    public static SingleInstance? AcquireOrSend(string dataDirectory, string message, TimeSpan patience, out bool sent)
    {
        sent = false;
        var deadline = DateTime.UtcNow + patience;
        do
        {
            if (TryAcquire(dataDirectory) is { } instance) return instance;
            if (Send(dataDirectory, message))
            {
                sent = true;
                return null;
            }
            Thread.Sleep(200);
        } while (DateTime.UtcNow < deadline);
        return null;
    }

    /// Delivers messages to the handler, including those that arrived before it was set.
    internal const int MaximumWaiting = 32;

    public void Receive(Action<string> handler)
    {
        lock (_delivery)
        {
            _handler = handler;
            while (_waiting.TryDequeue(out var message)) handler(message);
        }
    }

    /// False when the message was dropped, so the sender never hears that it arrived.
    private bool Deliver(string message)
    {
        lock (_delivery)
        {
            if (_handler is { } handler) handler(message);
            else if (_waiting.Count < MaximumWaiting) _waiting.Enqueue(message);
            else return false;
            return true;
        }
    }

    public static bool Send(string dataDirectory, string message)
    {
        var bytes = Encoding.UTF8.GetBytes(message);
        if (bytes.Length > MaximumMessageBytes) return false;
        try
        {
            var endpoint = Endpoint(Normalize(dataDirectory));
            using var timeout = new CancellationTokenSource(ExchangeTimeout);
            // Task.Run: the caller blocks, and may own a synchronisation context.
            return Task.Run(() => SendAsync(endpoint, bytes, timeout.Token)).GetAwaiter().GetResult();
        }
        catch (Exception error) when (IsChannelError(error))
        {
            return false;
        }
    }

    private static async Task<bool> SendAsync(string endpoint, byte[] message, CancellationToken token)
    {
        await using var stream = await ConnectAsync(endpoint, token).ConfigureAwait(false);
        var number = new byte[4];
        await stream.ReadExactlyAsync(number, token).ConfigureAwait(false);
        // Windows only lets the process the user just started pass the foreground on.
        if (OperatingSystem.IsWindows()) AllowSetForegroundWindow(BinaryPrimitives.ReadInt32LittleEndian(number));
        BinaryPrimitives.WriteInt32LittleEndian(number, message.Length);
        await stream.WriteAsync(number, token).ConfigureAwait(false);
        await stream.WriteAsync(message, token).ConfigureAwait(false);
        await stream.FlushAsync(token).ConfigureAwait(false);
        await stream.ReadExactlyAsync(number.AsMemory(0, 1), token).ConfigureAwait(false);
        return number[0] == 1;
    }

    private static async Task<Stream> ConnectAsync(string endpoint, CancellationToken token)
    {
        if (OperatingSystem.IsWindows())
        {
            var pipe = new NamedPipeClientStream(".", endpoint, PipeDirection.InOut, PipeOptions.Asynchronous | PipeOptions.CurrentUserOnly);
            await pipe.ConnectAsync(token).ConfigureAwait(false);
            return pipe;
        }
        SecureFolder(Path.GetDirectoryName(endpoint)!);
        var socket = new Socket(AddressFamily.Unix, SocketType.Stream, ProtocolType.Unspecified);
        try
        {
            await socket.ConnectAsync(new UnixDomainSocketEndPoint(endpoint), token).ConfigureAwait(false);
            return new NetworkStream(socket, ownsSocket: true);
        }
        catch
        {
            socket.Dispose();
            throw;
        }
    }

    /// A channel that cannot be opened leaves the lock in place: the profile is still opened only once.
    private void Listen()
    {
        try
        {
            if (!OperatingSystem.IsWindows())
            {
                SecureFolder(Path.GetDirectoryName(_endpoint)!);
                // Holding the lock proves that a socket file left here belongs to a process that has ended.
                File.Delete(_endpoint);
                _listener = new Socket(AddressFamily.Unix, SocketType.Stream, ProtocolType.Unspecified);
                _listener.Bind(new UnixDomainSocketEndPoint(_endpoint));
                _listener.Listen(8);
            }
            var token = _stop.Token;
            _ = Task.Run(() => AcceptAsync(token), token);
        }
        catch (Exception error) when (IsChannelError(error))
        {
            Console.Error.WriteLine("Myra cannot receive links from later launches: " + error.Message);
        }
    }

    private async Task AcceptAsync(CancellationToken token)
    {
        while (!token.IsCancellationRequested)
        {
            try
            {
                if (OperatingSystem.IsWindows())
                {
                    await using var pipe = new NamedPipeServerStream(_endpoint, PipeDirection.InOut, 1, PipeTransmissionMode.Byte,
                        PipeOptions.Asynchronous | PipeOptions.CurrentUserOnly);
                    await pipe.WaitForConnectionAsync(token).ConfigureAwait(false);
                    await ServeAsync(pipe, token).ConfigureAwait(false);
                }
                else
                {
                    var client = await _listener!.AcceptAsync(token).ConfigureAwait(false);
                    await using var stream = new NetworkStream(client, ownsSocket: true);
                    await ServeAsync(stream, token).ConfigureAwait(false);
                }
            }
            catch (Exception error) when (IsChannelError(error))
            {
                // One bad or slow sender must not end the channel.
                if (!token.IsCancellationRequested) await Task.Delay(200, CancellationToken.None).ConfigureAwait(false);
            }
        }
    }

    private async Task ServeAsync(Stream stream, CancellationToken stop)
    {
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(stop);
        timeout.CancelAfter(ExchangeTimeout);
        var number = new byte[4];
        BinaryPrimitives.WriteInt32LittleEndian(number, Environment.ProcessId);
        await stream.WriteAsync(number, timeout.Token).ConfigureAwait(false);
        await stream.ReadExactlyAsync(number, timeout.Token).ConfigureAwait(false);
        var length = BinaryPrimitives.ReadInt32LittleEndian(number);
        if (length is < 0 or > MaximumMessageBytes) return;
        var bytes = new byte[length];
        await stream.ReadExactlyAsync(bytes, timeout.Token).ConfigureAwait(false);
        if (!Deliver(Encoding.UTF8.GetString(bytes))) return;
        await stream.WriteAsync(new byte[] { 1 }, timeout.Token).ConfigureAwait(false);
        await stream.FlushAsync(timeout.Token).ConfigureAwait(false);
    }

    private static bool IsChannelError(Exception error) => error is IOException or SocketException
        or UnauthorizedAccessException or OperationCanceledException or TimeoutException or ObjectDisposedException
        or InvalidOperationException or ArgumentException;

    private static string Normalize(string dataDirectory)
    {
        var full = Path.TrimEndingDirectorySeparator(Path.GetFullPath(dataDirectory));
        try
        {
            if (new DirectoryInfo(full).ResolveLinkTarget(returnFinalTarget: true) is { } target)
                full = Path.TrimEndingDirectorySeparator(target.FullName);
        }
        catch (IOException)
        {
        }
        return full;
    }

    /// Next to the data folder, not in it, so that copies and backups of the folder never meet a locked file.
    private static FileStream OpenLock(string data)
    {
        static FileStream Open(string path) => new(path, FileMode.OpenOrCreate, FileAccess.ReadWrite, FileShare.None);
        Directory.CreateDirectory(data);
        try
        {
            return Open(data + ".lock");
        }
        catch (UnauthorizedAccessException)
        {
            return Open(Path.Combine(data, ".instance.lock"));
        }
    }

    private static string Endpoint(string data)
    {
        var key = Environment.UserName + "\n" + (OperatingSystem.IsWindows() ? data.ToUpperInvariant() : data);
        var name = Convert.ToHexStringLower(SHA256.HashData(Encoding.UTF8.GetBytes(key)))[..32];
        if (OperatingSystem.IsWindows()) return "Myra-" + name;
        var runtime = Environment.GetEnvironmentVariable("XDG_RUNTIME_DIR");
        var folder = !string.IsNullOrWhiteSpace(runtime) && Path.IsPathRooted(runtime) && runtime.Length < 60
            ? Path.Combine(runtime, "myra")
            : "/tmp/myra-" + Environment.UserName;
        return Path.Combine(folder, name + ".sock");
    }

    /// Only this user may reach the socket. Changing the mode fails for a folder that another user made.
    private static void SecureFolder(string folder)
    {
        if (OperatingSystem.IsWindows()) return;
        const UnixFileMode Private = UnixFileMode.UserRead | UnixFileMode.UserWrite | UnixFileMode.UserExecute;
        Directory.CreateDirectory(folder, Private);
        if (new DirectoryInfo(folder).LinkTarget is not null) throw new IOException(folder + " is a link.");
        File.SetUnixFileMode(folder, Private);
    }

    /// Call when the app starts to close: a later launch then waits for the lock instead of handing its
    /// argument to a process that will not act on it.
    public void StopListening()
    {
        if (_stop.IsCancellationRequested) return;
        _stop.Cancel();
        _listener?.Dispose();
        try
        {
            if (_listener is not null) File.Delete(_endpoint);
        }
        catch (IOException)
        {
        }
    }

    public void Dispose()
    {
        StopListening();
        // Last: the next instance may start as soon as this closes. The file stays, so that nobody races on it.
        _lock.Dispose();
    }

    [DllImport("user32.dll")]
    private static extern bool AllowSetForegroundWindow(int processId);
}
