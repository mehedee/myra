using System.Globalization;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;
using Myra.App.Controls;
using Myra.App.ViewModels;
using Myra.Core;

namespace Myra.App.Pages;

/// Library > Insights: what was watched, from the profile's own history. Nothing is sent anywhere.
public sealed class InsightsPage : LibraryPage
{
    private readonly StackPanel _body = new() { Spacing = 14, Margin = new Thickness(26, 10, 26, 30) };
    private InsightsPeriod _period = InsightsPeriod.ThisYear;
    private string? _drawn;

    /// The clock, for checks.
    public Func<DateTimeOffset> Now { get; set; } = () => DateTimeOffset.Now;

    public InsightsSummary? Summary { get; private set; }

    public void ShowPeriod(InsightsPeriod period)
    {
        _period = period;
        Request();
    }

    protected override bool IsShown(MainViewModel main) => main.IsInsights;

    protected override void Attach() => Content = new ScrollViewer
    {
        HorizontalScrollBarVisibility = Avalonia.Controls.Primitives.ScrollBarVisibility.Disabled,
        Content = _body,
    };

    protected override void OnMainPropertyChanged(string name)
    {
        if (name == nameof(MainViewModel.InsightsQuery)) Request();
    }

    protected override async Task RefreshAsync()
    {
        var catalogue = Main.Entertainment.Catalogue;
        var watched = Main.Entertainment.Personal.Watched;
        var period = _period;
        var now = Now();
        var summary = await Task.Run(() => InsightsSummary.Make(
            InsightsHistory.Samples(catalogue, watched), watched, period, now, TimeZoneInfo.Local));
        Summary = summary;
        var query = Main.InsightsQuery.Trim();
        // Playback saves often: redraw only when something on the page changed.
        var key = summary.ShareText() + "|" + query + "|" + period + "|" + string.Join(',', summary.HoursByMonth.Select(h => h.ToString("R", CultureInfo.InvariantCulture)));
        if (key == _drawn) return;
        _drawn = key;
        Draw(summary, query);
    }

    private static string Hours(double hours) => hours.ToString(hours >= 10 ? "0" : "0.0", CultureInfo.InvariantCulture);

    private void Draw(InsightsSummary summary, string query)
    {
        _body.Children.Clear();

        var banner = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto"), ColumnSpacing = 12 };
        var headline = new StackPanel { Spacing = 4 };
        headline.Children.Add(Text(summary.Period == InsightsPeriod.AllTime ? "Your whole history" : "Your " + summary.PeriodLabel, 22, FontWeight.SemiBold));
        headline.Children.Add(Text(
            $"You watched {Hours(summary.HoursWatched)} hours across {summary.TitlesFinished} finished {(summary.TitlesFinished == 1 ? "title" : "titles")}.",
            style: "muted"));
        banner.Children.Add(headline);
        var share = Button("Share Summary", () => _ = ShareAsync());
        share.VerticalAlignment = VerticalAlignment.Center;
        Grid.SetColumn(share, 1);
        banner.Children.Add(share);
        _body.Children.Add(banner);

        var periods = new SegmentedControl<InsightsPeriod>(
            Enum.GetValues<InsightsPeriod>().Select(p => (p, InsightsSummary.PeriodTitle(p))), summary.Period, ShowPeriod)
        { HorizontalAlignment = HorizontalAlignment.Left };
        _body.Children.Add(periods);

        if (!summary.HasHistory)
        {
            _body.Children.Add(Empty("IconChart", "No watch history yet", "Play a title and your hours, streak and favourites appear here."));
            return;
        }

        var tiles = new WrapPanel { ItemSpacing = 12, LineSpacing = 12 };
        tiles.Children.Add(Tile(Hours(summary.HoursWatched) + " h", "Hours watched"));
        tiles.Children.Add(Tile(summary.TitlesFinished.ToString("N0"), "Titles finished"));
        tiles.Children.Add(Tile(summary.CurrentStreakDays + (summary.CurrentStreakDays == 1 ? " day" : " days"), "Current watch streak"));
        tiles.Children.Add(summary.TopGenre is { } genre
            ? Tile(genre.Name, $"Top genre · {(int)Math.Round(genre.Share * 100, MidpointRounding.AwayFromZero)}% of hours")
            : Tile("None yet", "Top genre"));
        _body.Children.Add(tiles);

        _body.Children.Add(Text("Hours per month", 15, FontWeight.SemiBold));
        _body.Children.Add(summary.HoursByMonth.Count == 0
            ? Text("Monthly hours are shown for a single year.", style: "muted")
            : Chart(summary.HoursByMonth));

        _body.Children.Add(Text("Most watched", 15, FontWeight.SemiBold));
        var rows = summary.MostWatched
            .Where(t => query.Length == 0 || t.Name.Contains(query, StringComparison.CurrentCultureIgnoreCase))
            .Select(t => new RowCardItem(t.Id, t.Name, "IconMovie",
                Tags: [t.Kind == EntertainmentKind.Series ? "Series" : "Movie"], Meta: [Hours(t.Hours) + " h"]))
            .ToList();
        _body.Children.Add(rows.Count > 0 ? new RowCard(rows)
            : Text(query.Length > 0 ? "No watched title matches the search." : "Nothing was played in this period.", style: "muted"));

        _body.Children.Add(Text(
            "Insights are computed on this computer from your watch history. Nothing is uploaded. Hours count the furthest point each file reached.",
            11, style: "muted"));
    }

    private static Border Tile(string value, string label)
    {
        var stack = new StackPanel { Spacing = 4 };
        var number = Text(value, 22, FontWeight.SemiBold);
        number.TextWrapping = TextWrapping.NoWrap;
        number.TextTrimming = TextTrimming.CharacterEllipsis;
        stack.Children.Add(number);
        stack.Children.Add(Text(label, 12, style: "muted"));
        return new Border { Classes = { "panel" }, Padding = new Thickness(16, 12), Width = 210, Child = stack };
    }

    private static Border Chart(IReadOnlyList<double> months)
    {
        const double height = 120;
        var most = Math.Max(months.Max(), 0.001);
        var grid = new Grid { ColumnDefinitions = new ColumnDefinitions(string.Join(',', Enumerable.Repeat("*", 12))), ColumnSpacing = 6 };
        for (var month = 0; month < months.Count; month++)
        {
            var name = CultureInfo.InvariantCulture.DateTimeFormat.GetAbbreviatedMonthName(month + 1);
            var bar = new Border { Height = months[month] <= 0 ? 2 : Math.Max(4, height * months[month] / most), CornerRadius = new CornerRadius(3), VerticalAlignment = VerticalAlignment.Bottom };
            bar.Bind(Border.BackgroundProperty, bar.GetResourceObservable(months[month] <= 0 ? "MyraFill2Brush" : "MyraAccentBrush"));
            var label = Text(name, 11, style: "muted");
            label.HorizontalAlignment = HorizontalAlignment.Center;
            var column = new StackPanel { Spacing = 6, VerticalAlignment = VerticalAlignment.Bottom };
            column.Children.Add(bar);
            column.Children.Add(label);
            var tip = $"{name}: {Hours(months[month])} hours";
            ToolTip.SetTip(column, tip);
            Avalonia.Automation.AutomationProperties.SetName(column, tip);
            Grid.SetColumn(column, month);
            grid.Children.Add(column);
        }
        return new Border { Classes = { "panel" }, Padding = new Thickness(16, 14), Child = grid };
    }

    private async Task ShareAsync()
    {
        if (Summary is not { } summary || Main.CopyText is not { } copy) return;
        await copy(summary.ShareText());
        Main.ShowToast("Copied to the clipboard");
    }
}
