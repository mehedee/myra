using System.Net;
using System.Text;
using System.Text.Json.Nodes;
using Avalonia.Controls;
using Avalonia.Headless;
using Avalonia.Threading;
using Myra.App.ViewModels;
using Myra.App.Views;
using Myra.Core;

internal static class AiPresentationChecks
{
    private sealed class EmptyPicksHandler : HttpMessageHandler
    {
        public int Count { get; private set; }
        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken token)
        {
            Count++;
            var payload = new JsonObject { ["output"] = new JsonArray(new JsonObject
            {
                ["content"] = new JsonArray(new JsonObject { ["type"] = "output_text",
                    ["text"] = """{"summary":"No picks","recommendations":[],"actions":[],"tags":[]}""" })
            }) };
            // An empty intent object and the empty answer use the same harmless JSON object.
            return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)
                { Content = new StringContent(payload.ToJsonString(), Encoding.UTF8, "application/json") });
        }
    }

    public static async Task RunAsync(MainViewModel main, string output, Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        var handler = new EmptyPicksHandler();
        using var client = new HttpClient(handler);
        var folder = Path.Combine(Path.GetTempPath(), "myra-ai-presentation-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(folder);
        using var ai = new AiService(new InMemorySecretStore(), [new OpenAiProvider(client)],
            Path.Combine(folder, "settings.json"), Path.Combine(folder, "usage.json"));
        ai.Settings = ai.Settings with { Provider = AiProviderIds.OpenAI, Model = "fixture" };
        ai.SaveKey("fixture-key");
        using var model = new AiWorkspaceViewModel(main, ai: ai) { Prompt = "Pick a movie" };
        var window = new AiWorkspaceWindow(model);
        window.Show();
        await pump(() => window.IsVisible, 1000);
        var beforeHeight = window.Bounds.Height;
        var consent = new TaskCompletionSource<bool>();
        model.AskConsent = (_, _) => consent.Task;
        var request = model.RunCommand.ExecuteAsync(null);
        check(handler.Count == 0 && !request.IsCompleted, "Ask Myra sheet waits for consent before sending any request");
        consent.SetResult(false);
        await request;
        check(handler.Count == 0 && !model.HasResult, "declining sheet consent sends nothing");
        model.AskConsent = (_, _) => Task.FromResult(true);
        await model.RunCommand.ExecuteAsync(null);
        await pump(() => model.HasResult || model.HasError, 3000);
        check(model.Result?.Path == AiResponsePath.FixedRules && model.Cards.Count > 0 && handler.Count == 2,
            "Ask Myra sheet replaces empty picks with local cards without another cloud request");
        check(window.Bounds.Height > beforeHeight && window.Width == 680, "Ask Myra sheet grows vertically with its answer");
        check(window.FindControl<Button>("RunButton")?.Content as string == "Ask Again", "sheet offers Ask Again after an answer");
        AvaloniaHeadlessPlatform.ForceRenderTimerTick(2);
        window.CaptureRenderedFrame()?.Save(Path.Combine(output, "42-ask-myra.png"));
        window.Close();
    }
}
