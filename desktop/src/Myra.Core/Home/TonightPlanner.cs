namespace Myra.Core;

/// One title on the Tonight line. Start and Minutes are minutes from now.
public sealed record TonightBlock(EntertainmentTitle Title, int Minutes, int Start, bool IsResume, IReadOnlyList<string> Reasons)
{
    public string Id => Title.Id;
    public int End => Start + Minutes;
}

/// What fits into the evening: titles laid end to end on a four-hour line, starting now (macOS TonightPlan).
public sealed record TonightPlan(DateTimeOffset Now)
{
    public IReadOnlyList<TonightBlock> Blocks { get; init; } = [];
    /// Minutes available: the chosen finish time, or the whole line.
    public int Limit { get; init; } = TonightPlanner.LineMinutes;
    public bool HasLimit { get; init; }
    /// The shortest candidate that does not fit, named when nothing can be planned.
    public TonightBlock? Blocked { get; init; }
    /// Candidates left out because their running time is not known.
    public int UnknownRuntime { get; init; }

    public int EndMinute => Blocks.Count == 0 ? 0 : Blocks[^1].End;
    public DateTimeOffset Ends => Now.AddMinutes(EndMinute);
    public DateTimeOffset At(int minute) => Now.AddMinutes(minute);
}

/// Plans the Tonight line on this computer from known running times. It never starts playback.
public static class TonightPlanner
{
    public const int LineMinutes = 240;
    public const int Step = 15;
    public const int MaximumBlocks = 4;

    /// Minutes a title needs: what is left of an unfinished file, else its known running time.
    public static int? Minutes(EntertainmentTitle title)
    {
        if (title.ResumeVersion is { Duration: > 0 } resume)
            return Math.Max(1, (int)Math.Ceiling((resume.Duration - resume.ProgressSeconds) / 60));
        return title.Metadata?.RuntimeMinutes is > 0 and var minutes ? minutes : null;
    }

    public static TonightPlan Plan(
        EntertainmentTitle? resume, IReadOnlyList<MyraRecommendation> ranked, DateTimeOffset now, DateTimeOffset? finishBy)
    {
        var limit = finishBy is { } finish ? (int)Math.Clamp((finish - now).TotalMinutes, 0, LineMinutes) : LineMinutes;
        var candidates = new List<(EntertainmentTitle Title, IReadOnlyList<string> Reasons)>();
        if (resume is not null) candidates.Add((resume, ["Continue where you left off"]));
        candidates.AddRange(ranked.Where(r => r.Id != resume?.Id).Select(r => (r.Title, r.Reasons)));
        var blocks = new List<TonightBlock>();
        TonightBlock? shortest = null;
        var cursor = 0;
        var unknown = 0;
        foreach (var (title, reasons) in candidates)
        {
            if (Minutes(title) is not { } minutes)
            {
                unknown++;
                continue;
            }
            var resuming = title.ResumeVersion is not null;
            if (blocks.Count < MaximumBlocks && cursor + minutes <= limit)
            {
                blocks.Add(new TonightBlock(title, minutes, cursor, resuming, reasons));
                cursor += minutes;
            }
            else if (shortest is null || minutes < shortest.Minutes) shortest = new TonightBlock(title, minutes, 0, resuming, []);
        }
        return new TonightPlan(now)
        {
            Blocks = blocks,
            Limit = limit,
            HasLimit = finishBy is not null,
            Blocked = blocks.Count == 0 ? shortest : null,
            UnknownRuntime = unknown,
        };
    }

    /// The wall clock at that moment. The offset is looked up for the moment itself, because the clocks may
    /// change during the evening.
    public static string Clock(DateTimeOffset date, TimeZoneInfo zone) =>
        TimeZoneInfo.ConvertTime(date, zone).ToString("HH:mm", System.Globalization.CultureInfo.InvariantCulture);

    /// The next quarter hour at or after date (in its own offset), so finish times read 23:15 and not 23:09.
    public static DateTimeOffset Quarter(DateTimeOffset date) => Hour(date).AddMinutes((date.Minute + Step - 1) / Step * Step);

    /// Finish times offered on the line: every quarter hour from 30 minutes to four hours ahead.
    public static IReadOnlyList<DateTimeOffset> FinishTimes(DateTimeOffset now)
    {
        var first = Quarter(now.AddMinutes(30));
        return Enumerable.Range(0, 16).Select(i => first.AddMinutes(i * Step)).Where(t => (t - now).TotalMinutes <= LineMinutes).ToList();
    }

    /// The next full or half hour after date, where the line draws its first tick.
    public static DateTimeOffset HalfHour(DateTimeOffset date) => Hour(date).AddMinutes(date.Minute < 30 ? 30 : 60);

    /// The finish time offered nearest to minute on the line, or null at the far end, which means no finish time.
    public static DateTimeOffset? Snap(DateTimeOffset now, double minute)
    {
        if (minute >= LineMinutes - 6) return null;
        var wanted = now.AddMinutes(Math.Max(0, minute));
        return FinishTimes(now).MinBy(t => Math.Abs((t - wanted).TotalSeconds));
    }

    /// The next finish time later (+1) or earlier (-1) than the current one. Later than the last is "any time".
    public static DateTimeOffset? Nudge(DateTimeOffset now, DateTimeOffset? finishBy, int direction)
    {
        var times = FinishTimes(now);
        if (finishBy is not { } current) return direction < 0 ? times[^1] : null;
        if (direction > 0) return times.Where(t => t > current).Select(t => (DateTimeOffset?)t).FirstOrDefault();
        return times.Where(t => t < current).Select(t => (DateTimeOffset?)t).LastOrDefault() ?? times[0];
    }

    private static DateTimeOffset Hour(DateTimeOffset date) => new(date.Year, date.Month, date.Day, date.Hour, 0, 0, date.Offset);
}
