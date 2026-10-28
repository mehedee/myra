using System.Text.Json;

namespace Myra.Core.Updates;

public sealed class UpdatePreferences
{
    public bool AutomaticChecks { get; set; } = true;
    public DateTimeOffset? LastCheckUtc { get; set; }

    public static UpdatePreferences Load(string path) => File.Exists(path)
        ? JsonSerializer.Deserialize<UpdatePreferences>(File.ReadAllText(path)) ?? new() : new();

    public void Save(string path)
    {
        Directory.CreateDirectory(Path.GetDirectoryName(Path.GetFullPath(path))!);
        var temporary = path + "." + Guid.NewGuid().ToString("N") + ".tmp";
        try
        {
            File.WriteAllText(temporary, JsonSerializer.Serialize(this));
            File.Move(temporary, path, true);
        }
        finally { if (File.Exists(temporary)) File.Delete(temporary); }
    }
}
