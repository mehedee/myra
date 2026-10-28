using Avalonia.Controls;
using Myra.App.ViewModels;
using Myra.Core;

namespace Myra.App.HomeUi;

/// The menus on Home cards, Up Next tiles and the Tonight banner (macOS contextMenu and
/// RecommendationFeedbackItems). They are built when opened, so they show the current state.
public static class HomeMenus
{
    /// Card menu, from the card's ⋯ button or a right click: Play, Details, Watchlist, Watched, Follow,
    /// Collections, then the feedback items.
    public static List<Control> CardItems(HomeViewModel home, IHomeTitleItem card)
    {
        var title = card.Title;
        var items = new List<Control>
        {
            new MenuItem { Header = title.ResumeVersion is null ? "Play" : "Resume", Command = home.PlayCommand, CommandParameter = card },
            new MenuItem { Header = "Details and Versions", Command = home.DetailsCommand, CommandParameter = card },
            new MenuItem
            {
                Header = home.InWatchlist(title) ? "Remove from Watchlist" : "Add to Watchlist",
                Command = home.ToggleWatchlistCommand,
                CommandParameter = card,
            },
            new MenuItem { Header = home.IsWatched(title) ? "Mark Unwatched" : "Mark Watched", Command = home.ToggleWatchedCommand, CommandParameter = card },
        };
        if (title.Kind == EntertainmentKind.Series)
            items.Add(new MenuItem
            {
                Header = home.IsFollowed(title) ? "Unfollow Series" : "Follow Series",
                Command = home.ToggleFollowCommand,
                CommandParameter = card,
            });
        if (home.Collections.Count > 0)
        {
            var collections = new MenuItem { Header = "Collections" };
            foreach (var collection in home.Collections)
            {
                var id = collection.Id;
                var item = new MenuItem { Header = (collection.TitleIds.Contains(title.Id) ? "✓ " : "") + collection.Name };
                item.Click += (_, _) => home.ToggleCollection(card, id);
                collections.Items.Add(item);
            }
            items.Add(collections);
        }
        items.Add(new Separator());
        items.AddRange(FeedbackItems(home, title.Id));
        return items;
    }

    /// Up Next tile menu: Resume, Details and Versions, Mark Watched.
    public static List<Control> UpNextItems(HomeViewModel home, IHomeTitleItem tile) =>
    [
        new MenuItem { Header = "Resume", Command = home.PlayCommand, CommandParameter = tile },
        new MenuItem { Header = "Details and Versions", Command = home.DetailsCommand, CommandParameter = tile },
        new MenuItem { Header = home.IsWatched(tile.Title) ? "Mark Unwatched" : "Mark Watched", Command = home.ToggleWatchedCommand, CommandParameter = tile },
    ];

    /// The Tonight banner menu: Another Pick, then the feedback items.
    public static List<Control> BannerItems(HomeViewModel home)
    {
        var tonight = home.Tonight;
        var items = new List<Control>
        {
            new MenuItem { Header = "Another Pick", Command = tonight.AnotherCommand },
            new Separator(),
        };
        if (tonight.HasPick) items.AddRange(FeedbackItems(home, tonight.TitleId));
        return items;
    }

    /// More Like This, Less Like This and Not Tonight. The first two show a check mark while chosen.
    public static List<Control> FeedbackItems(HomeViewModel home, string titleId)
    {
        var like = new MenuItem
        {
            Header = "More Like This",
            ToggleType = MenuItemToggleType.CheckBox,
            IsChecked = home.IsLiked(titleId),
        };
        like.Click += (_, _) => home.React(MyraReaction.Like, titleId);
        var dislike = new MenuItem
        {
            Header = "Less Like This",
            ToggleType = MenuItemToggleType.CheckBox,
            IsChecked = home.IsDisliked(titleId),
        };
        dislike.Click += (_, _) => home.React(MyraReaction.Dislike, titleId);
        var notTonight = new MenuItem { Header = "Not Tonight" };
        notTonight.Click += (_, _) => home.React(MyraReaction.NotTonight, titleId);
        return [like, dislike, notTonight];
    }

    /// Opens a menu on a control (for the ⋯ button and the right click).
    public static void Show(Control anchor, IEnumerable<Control> items, bool atPointer = false)
    {
        var flyout = new MenuFlyout();
        foreach (var item in items) flyout.Items.Add(item);
        flyout.ShowAt(anchor, atPointer);
    }
}
