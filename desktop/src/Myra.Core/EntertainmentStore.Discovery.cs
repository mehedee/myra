using System.Text.Json;

namespace Myra.Core;

/// Discovery v2 personal data lives in DiscoveryPersonal.json beside the profile. Older versions rewrite
/// the profile without the fields they do not know, and never touch this file.
public sealed partial class EntertainmentStore
{
    public const string DiscoveryFileName = "DiscoveryPersonal.json";
    public const string OriginalBackupSuffix = ".pre-discovery-v2.bak";

    private sealed class DiscoveryData
    {
        public int SchemaVersion { get; set; } = 1;
        public Dictionary<string, string>? Thumbs { get; set; }
        public Dictionary<string, double>? Ratings { get; set; }
        public Dictionary<string, JsonElement>? Notes { get; set; }
    }

    public string DiscoveryPath => Path.Combine(Path.GetDirectoryName(Path.GetFullPath(StoragePath))!, DiscoveryFileName);

    /// True while the profile on disk is still the one an older version wrote.
    private bool _keepOriginal;

    /// The sidecar this run wrote last. Playback progress leaves it unchanged, and then only the profile is written.
    private string? _writtenDiscovery;

    private void LoadDiscovery(EntertainmentPersonalData data)
    {
        if (!File.Exists(DiscoveryPath)) return;
        DiscoveryData? saved;
        try
        {
            saved = JsonSerializer.Deserialize<DiscoveryData>(File.ReadAllText(DiscoveryPath), SwiftJson.Options);
        }
        catch (JsonException)
        {
            // Keep the damaged file for recovery; the profile itself is still usable.
            File.Copy(DiscoveryPath, DiscoveryPath + ".corrupt-" + Guid.NewGuid().ToString("N"));
            return;
        }
        if (saved is not null) MergeDiscovery(data, saved);
    }

    private static void MergeDiscovery(EntertainmentPersonalData data, DiscoveryData saved)
    {
        foreach (var (id, thumb) in saved.Thumbs ?? [])
        {
            // A thumb in the profile was written by another edition after this file. A thumb that no longer
            // matches liked or disliked was changed by an older version. Both are newer than the saved one.
            if (thumb is null || data.Thumbs?.ContainsKey(id) == true || !MyraThumbs.Agrees(data.RecommendationFeedback, id, thumb))
                continue;
            (data.Thumbs ??= [])[id] = thumb;
        }
        data.Ratings ??= saved.Ratings;
        data.Notes ??= saved.Notes;
    }

    /// liked and disliked stay in the profile for older versions.
    private void WriteProfile(EntertainmentPersonalData data)
    {
        // A save must never land between the two halves of a restore. This throws while a file is still locked.
        if (File.Exists(StoragePath + PendingRestoreSuffix)) CompletePendingRestore();
        var backup = StoragePath + OriginalBackupSuffix;
        if (_keepOriginal && File.Exists(StoragePath) && !File.Exists(backup)) File.Copy(StoragePath, backup);
        _keepOriginal = false;
        var (discovery, saved) = Documents(data);
        // Thumbs in the sidecar must match liked and disliked in the profile, so a change to both is one unit.
        if (discovery == _writtenDiscovery && File.Exists(DiscoveryPath)) AtomicFile.WriteAllText(StoragePath, saved);
        else SaveBothFiles(discovery, saved);
    }

    private static (string Discovery, string Profile) Documents(EntertainmentPersonalData data)
    {
        var profile = data.Clone();
        MyraThumbs.Mirror(profile);
        var discovery = JsonSerializer.Serialize(
            new DiscoveryData { Thumbs = profile.Thumbs, Ratings = profile.Ratings, Notes = profile.Notes }, SwiftJson.Options);
        profile.Thumbs = null;
        return (discovery, JsonSerializer.Serialize(profile, SwiftJson.Options));
    }
}
