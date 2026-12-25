using CommunityToolkit.Mvvm.ComponentModel;

namespace Myra.App.ViewModels;

/// The Collections, Needs Attention and Insights pages: their sidebar rows, search fields and toolbar state.
public sealed partial class MainViewModel
{
    public bool IsCollections => Section == ShellSection.Collections;
    public bool IsAttention => Section == ShellSection.Attention;
    public bool IsInsights => Section == ShellSection.Insights;

    /// Each page keeps its own toolbar search, as the other pages do.
    [ObservableProperty] private string _collectionsQuery = "";
    [ObservableProperty] private string _attentionQuery = "";
    [ObservableProperty] private string _insightsQuery = "";

    /// Unmatched titles the bulk action would accept. The Needs Attention page sets it.
    [ObservableProperty] private int _confidentMatchCount;

    partial void OnCollectionsQueryChanged(string value) => NotifySearch();
    partial void OnAttentionQueryChanged(string value) => NotifySearch();
    partial void OnInsightsQueryChanged(string value) => NotifySearch();
    partial void OnConfidentMatchCountChanged(int value) => UpdateToolbarAvailability();
}
