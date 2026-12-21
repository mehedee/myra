namespace Myra.Core;

/// How much of a video was really played in one session: the sum of the position advances during playback,
/// so seeking forward does not count.
public sealed class PlayedTime
{
    /// libVLC reports its time in coarse steps.
    private const double Slack = 1.5;

    private (double Position, double Clock)? _last;

    public double Seconds { get; private set; }

    /// position is the media time, clock a monotonic time, both in seconds.
    public void Observe(double position, double clock, bool playing, double speed)
    {
        if (playing && _last is { } last)
        {
            var advance = position - last.Position;
            if (advance > 0 && advance <= (clock - last.Clock) * speed + Slack) Seconds += advance;
        }
        _last = playing ? (position, clock) : null;
    }

    /// A seek: the next position starts a new stretch.
    public void Interrupt() => _last = null;

    public void Reset()
    {
        _last = null;
        Seconds = 0;
    }

    /// 0 to 1; 0 when the runtime is unknown.
    public double Fraction(double runtime) => runtime > 0 ? Math.Min(Seconds / runtime, 1) : 0;
}
