using System.Security.Cryptography;
using System.Text.Json;

namespace Myra.Core.Updates;

public sealed record UpdateManifest(string Version, string MinimumWindowsVersion, string Architecture,
    string ArchiveUrl, string ArchiveSha256, string ReleaseNotesUrl, string Signature = "")
{
    // A fixed JSON array avoids object-property order and delimiter ambiguities.
    public byte[] SignedBytes() => JsonSerializer.SerializeToUtf8Bytes(new[]
        { "Myra.Windows.Update.v1", Version, MinimumWindowsVersion, Architecture, ArchiveUrl, ArchiveSha256, ReleaseNotesUrl });

    public void Verify(string publicKey)
    {
        using var key = ECDsa.Create();
        key.ImportFromPem(publicKey);
        if (key.KeySize != 256 || !key.VerifyData(SignedBytes(), Convert.FromBase64String(Signature),
                HashAlgorithmName.SHA256, DSASignatureFormat.IeeeP1363FixedFieldConcatenation))
            throw new CryptographicException("The Windows update signature is invalid.");
        if (!System.Version.TryParse(Version, out _) || !System.Version.TryParse(MinimumWindowsVersion, out _)
            || ArchiveSha256.Length != 64 || !ArchiveSha256.All(Uri.IsHexDigit))
            throw new InvalidDataException("The update manifest is invalid.");
        ValidateUrl(ArchiveUrl);
        ValidateUrl(ReleaseNotesUrl);
        var uri = new Uri(ArchiveUrl);
        if (!uri.IsFile && (uri.AbsolutePath.Contains("/latest/", StringComparison.OrdinalIgnoreCase)
            || uri.Query.Length != 0 || uri.Fragment.Length != 0))
            throw new InvalidDataException("Use an immutable versioned archive URL, without a query or fragment.");
    }

    internal static void ValidateUrl(string value)
    {
        if (!Uri.TryCreate(value, UriKind.Absolute, out var uri)
            || !(uri.IsFile || uri.Scheme == "https" || (uri.Scheme == "http" && uri.IsLoopback)))
            throw new InvalidDataException("Update URLs require HTTPS (or a local fixture URL).");
    }
}

/// Release builds must deliberately supply both values before enabling published checks.
public static class WindowsUpdateBuild
{
    public static bool LiveChecksEnabled => false;
    public static Uri? FeedUri => null;
    public static string TrustedPublicKey => "";
}
