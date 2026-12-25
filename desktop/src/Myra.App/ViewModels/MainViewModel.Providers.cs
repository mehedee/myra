using Myra.Core;

namespace Myra.App.ViewModels;

public sealed partial class MainViewModel
{
    /// Saves every source of a verified provider selection together, then indexes only those when asked.
    public void AddProvider(ProviderSelection selection, bool indexNow)
    {
        if (indexNow && _services.IndexRefresh.IsRefreshing)
            throw new ProviderException("A scan is running. Wait for it to finish or turn off immediate indexing.");
        var additions = selection.NewSources(Categories);
        if (additions.Count == 0) throw new ProviderException("No library or selection available.");
        foreach (var category in additions) Categories.Add(category);
        try
        {
            Store.Save();
        }
        catch
        {
            foreach (var category in additions) Categories.Remove(category);
            throw;
        }
        NotifySources();
        if (indexNow)
            RefreshIndex(manual: true, IndexRefreshMode.Selected,
                additions.Select(c => c.SearchRoot).OfType<GlobalSearchRoot>().Select(IndexScope.ForRoot).ToList());
        ShowToast($"Added {additions.Count} {(additions.Count == 1 ? "source" : "sources")}.");
    }

    private string SourceSignature() =>
        string.Join('\n', Categories.Select(c => $"{c.Id}|{c.RootUrlString}|{c.ExcludedDirectories}"));
}
