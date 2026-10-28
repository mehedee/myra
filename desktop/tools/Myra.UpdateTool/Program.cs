using System.Security.Cryptography;
using System.Text.Json;
using Myra.Core.Updates;

try
{
    switch (args.FirstOrDefault())
    {
        case "keygen" when args.Length == 3:
            using (var key = ECDsa.Create(ECCurve.NamedCurves.nistP256))
            {
                // CreateNew never overwrites an existing signing key.
                var options = new FileStreamOptions { Mode = FileMode.CreateNew, Access = FileAccess.Write };
                if (!OperatingSystem.IsWindows()) options.UnixCreateMode = UnixFileMode.UserRead | UnixFileMode.UserWrite;
                using var file = new FileStream(args[1], options);
                using var writer = new StreamWriter(file);
                writer.Write(key.ExportECPrivateKeyPem());
                using var publicFile = new StreamWriter(new FileStream(args[2], FileMode.CreateNew));
                publicFile.Write(key.ExportSubjectPublicKeyInfoPem());
            }
            break;
        case "sign" when args.Length == 9:
            using (var key = ECDsa.Create())
            {
                key.ImportFromPem(File.ReadAllText(args[1]));
                using var archive = File.OpenRead(args[2]);
                var manifest = new UpdateManifest(args[3], args[4], args[5], args[6],
                    Convert.ToHexString(SHA256.HashData(archive)), args[7]);
                manifest = manifest with { Signature = Convert.ToBase64String(key.SignData(manifest.SignedBytes(),
                    HashAlgorithmName.SHA256, DSASignatureFormat.IeeeP1363FixedFieldConcatenation)) };
                manifest.Verify(key.ExportSubjectPublicKeyInfoPem());
                File.WriteAllText(args[8], JsonSerializer.Serialize(manifest, new JsonSerializerOptions { WriteIndented = true }));
            }
            break;
        case "install" when args.Length == 4:
            await UpdateInstaller.InstallAsync(args[1], args[2], int.Parse(args[3]), WindowsUpdateBuild.TrustedPublicKey);
            break;
        default:
            Console.Error.WriteLine("keygen PRIVATE.pem PUBLIC.pem\nsign PRIVATE.pem ARCHIVE VERSION MIN_WINDOWS ARCH URL NOTES_URL OUTPUT.json\ninstall STAGING INSTALL PARENT_PID");
            return 2;
    }
    return 0;
}
catch (Exception error)
{
    Console.Error.WriteLine(error.Message);
    if (args.FirstOrDefault() == "install")
    {
        File.WriteAllText(Path.Combine(AppContext.BaseDirectory, "update-error.txt"), error.ToString());
        if (OperatingSystem.IsWindows()) ShowError(error.Message);
    }
    return 1;
}

static void ShowError(string message) => MessageBox(IntPtr.Zero, message, "Myra update failed", 0x10);

[System.Runtime.InteropServices.DllImport("user32.dll", EntryPoint = "MessageBoxW", CharSet = System.Runtime.InteropServices.CharSet.Unicode)]
static extern int MessageBox(IntPtr window, string text, string caption, uint type);
