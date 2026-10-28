using Avalonia.Controls;
using Avalonia.Input;

namespace Myra.App.HomeUi;

public partial class CustomiseHomeWindow : Window
{
    public CustomiseHomeWindow()
    {
        InitializeComponent();
    }

    public CustomiseHomeWindow(CustomiseHomeViewModel customise) : this()
    {
        DataContext = customise;
        DoneButton.Click += (_, _) => Close();
        KeyDown += (_, e) =>
        {
            if (e.Key != Key.Escape) return;
            Close();
            e.Handled = true;
        };
        Closed += (_, _) => customise.Dispose();
    }
}
