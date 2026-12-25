namespace Myra.Core;

/// A daily window in local time when automatic downloads may start. Bounds are minutes after midnight.
/// A window whose end is before its start wraps past midnight.
public readonly record struct OffPeakWindow(int StartMinute, int EndMinute)
{
    /// The default: 01:00 to 07:00.
    public static OffPeakWindow Standard => new(60, 420);

    public bool IsValid => StartMinute is >= 0 and < 1440 && EndMinute is >= 0 and < 1440 && StartMinute != EndMinute;

    public bool Contains(DateTimeOffset date, TimeZoneInfo zone)
    {
        var local = TimeZoneInfo.ConvertTime(date, zone);
        var minute = local.Hour * 60 + local.Minute;
        return StartMinute < EndMinute ? minute >= StartMinute && minute < EndMinute : minute >= StartMinute || minute < EndMinute;
    }

    /// The moment the window next opens: date itself while it is open.
    public DateTimeOffset NextOpening(DateTimeOffset date, TimeZoneInfo zone)
    {
        if (Contains(date, zone)) return date;
        var local = TimeZoneInfo.ConvertTime(date, zone).DateTime;
        var start = DateTime.SpecifyKind(local.Date.AddMinutes(StartMinute), DateTimeKind.Unspecified);
        if (start <= local) start = start.AddDays(1);
        // A start time that the spring clock change skips opens at the first minute that exists.
        while (zone.IsInvalidTime(start)) start = start.AddMinutes(1);
        return new DateTimeOffset(start, zone.GetUtcOffset(start));
    }

    public static string ClockText(int minute) => $"{minute / 60:00}:{minute % 60:00}";

    public string Text => $"{ClockText(StartMinute)}–{ClockText(EndMinute)}";
}
