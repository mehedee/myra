using Myra.Core;

namespace Myra.App.ViewModels;

/// Smart collections pinned to Home, one row each. Built with the other rows, off the UI thread.
public sealed partial class HomeViewModel
{
    private static IEnumerable<ShelfSpec> SmartSpecs(HomeCatalogueProjection projection, EntertainmentPersonalData personal)
    {
        var pinned = (personal.SmartCollections ?? SmartCollectionRules.Defaults()).Where(c => c.PinnedToHome).ToList();
        return SmartCollectionRules.Shelves(pinned, projection.Filtered, personal.Watched, DateTimeOffset.Now)
            .Where(shelf => shelf.Titles.Count > 0)
            .Select(shelf => new ShelfSpec("smart|" + shelf.Collection.Id, shelf.Collection.Name,
                SmartCollectionRules.Summary(shelf.Collection.Rules), "", shelf.Titles, HomeShelfRole.Standard));
    }
}
