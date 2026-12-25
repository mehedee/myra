using Myra.App.Controls;
using Myra.Core;

namespace Myra.App.Views;

public sealed partial class SettingsWindow
{
    /// The release Play starts when a title has several.
    private static SettingsGroup VersionsGroup(EntertainmentStore store)
    {
        var group = new SettingsGroup("Versions",
            "Used when a title exists in several qualities. A title's own “Always use” choice wins, and the sheet explains each automatic pick.");
        var options = BestVersionPicker.QualityChoices
            .Select(q => new SettingsOption<string>(q, q == BestVersionPicker.Highest ? "Highest available" : q)).ToList();
        group.Add(new SettingsRow("Preferred quality", "Used when no release matches exactly, the closest is taken",
            SettingsSelect.Create("Preferred quality", options, store.PreferredQuality ?? BestVersionPicker.Highest,
                value => store.SetPreferredQuality(value))));
        return group;
    }
}
