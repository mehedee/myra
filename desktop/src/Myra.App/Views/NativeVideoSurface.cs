using System.Runtime.InteropServices;

namespace Myra.App.Views;

/// Moves libVLC's native video window to another top-level window and back. libVLC 3 takes a new drawable only
/// when it creates a video output, so handing MediaPlayer another handle would need a restart. Moving the same
/// native window keeps the output, the position and the audio, and leaves Avalonia's control tree untouched.
internal static class NativeVideoSurface
{
    public static bool Supported => OperatingSystem.IsWindows() || OperatingSystem.IsLinux();

    /// An X11 desktop without a compositor cannot show a see-through window over the video.
    public static bool LacksCompositor()
    {
        if (!OperatingSystem.IsLinux()) return false;
        var lacks = false;
        WithDisplay(display =>
        {
            lacks = XGetSelectionOwner(display, XInternAtom(display, "_NET_WM_CM_S0", false)) == 0;
            return IntPtr.Zero;
        });
        return lacks;
    }

    /// Puts an X11 window above its siblings. Some window managers leave the overlay under the player window.
    public static void Raise(IntPtr window)
    {
        if (!OperatingSystem.IsLinux() || window == IntPtr.Zero) return;
        WithDisplay(display =>
        {
            XRaiseWindow(display, (nuint)window);
            return IntPtr.Zero;
        });
    }

    /// The window that holds child now, or zero.
    public static IntPtr Parent(IntPtr child)
    {
        if (child == IntPtr.Zero) return IntPtr.Zero;
        if (OperatingSystem.IsWindows()) return GetParent(child);
        if (!OperatingSystem.IsLinux()) return IntPtr.Zero;
        return WithDisplay(display =>
        {
            if (XQueryTree(display, (nuint)child, out _, out var parent, out var children, out _) == 0) return IntPtr.Zero;
            if (children != IntPtr.Zero) XFree(children);
            return (IntPtr)parent;
        });
    }

    /// Size in physical pixels.
    public static (int Width, int Height) Size(IntPtr window)
    {
        if (OperatingSystem.IsWindows())
            return GetClientRect(window, out var rect) ? (rect.Right - rect.Left, rect.Bottom - rect.Top) : (0, 0);
        if (!OperatingSystem.IsLinux()) return (0, 0);
        var size = (0, 0);
        WithDisplay(display =>
        {
            if (XGetGeometry(display, (nuint)window, out _, out _, out _, out var width, out var height, out _, out _) != 0)
                size = ((int)width, (int)height);
            return IntPtr.Zero;
        });
        return size;
    }

    /// Places child at the top left of parent with this size. Returns false when the system refused.
    public static bool Move(IntPtr child, IntPtr parent, int width, int height)
    {
        if (child == IntPtr.Zero || parent == IntPtr.Zero) return false;
        width = Math.Max(1, width);
        height = Math.Max(1, height);
        if (OperatingSystem.IsWindows())
        {
            if (GetParent(child) != parent && SetParent(child, parent) == IntPtr.Zero) return false;
            MoveWindow(child, 0, 0, width, height, true);
            // Above the window's own rendering surface.
            SetWindowPos(child, IntPtr.Zero, 0, 0, 0, 0, 0x0001 | 0x0002 | 0x0010 | 0x0040);
            return true;
        }
        if (!OperatingSystem.IsLinux()) return false;
        if (Parent(child) != parent)
            WithDisplay(display =>
            {
                XReparentWindow(display, (nuint)child, (nuint)parent, 0, 0);
                XSync(display, false);
                return IntPtr.Zero;
            });
        if (Parent(child) != parent) return false;
        WithDisplay(display =>
        {
            XMoveResizeWindow(display, (nuint)child, 0, 0, (uint)width, (uint)height);
            XMapRaised(display, (nuint)child);
            XSync(display, false);
            return IntPtr.Zero;
        });
        return true;
    }

    /// True when the X11 window manager says it can keep a window above the others.
    public static bool WindowManagerSupportsAbove()
    {
        if (!OperatingSystem.IsLinux()) return true;
        var supported = false;
        WithDisplay(display =>
        {
            var list = XInternAtom(display, "_NET_SUPPORTED", false);
            var above = XInternAtom(display, "_NET_WM_STATE_ABOVE", false);
            // AnyPropertyType; 4096 longs hold every supported atom.
            if (XGetWindowProperty(display, XDefaultRootWindow(display), list, 0, 4096, false, 0, out _, out var format,
                    out var count, out _, out var data) != 0 || data == IntPtr.Zero)
                return IntPtr.Zero;
            if (format == 32)
                for (var i = 0; i < (int)count && !supported; i++)
                    supported = (nuint)Marshal.ReadIntPtr(data, i * IntPtr.Size) == above;
            XFree(data);
            return IntPtr.Zero;
        });
        return supported;
    }

    private static IntPtr WithDisplay(Func<IntPtr, IntPtr> action)
    {
        var display = XOpenDisplay(IntPtr.Zero);
        if (display == IntPtr.Zero) return IntPtr.Zero;
        try
        {
            return action(display);
        }
        finally
        {
            XCloseDisplay(display);
        }
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct Rect
    {
        public int Left, Top, Right, Bottom;
    }

    [DllImport("user32.dll")] private static extern IntPtr GetParent(IntPtr window);
    [DllImport("user32.dll")] private static extern IntPtr SetParent(IntPtr child, IntPtr parent);
    [DllImport("user32.dll")] private static extern bool MoveWindow(IntPtr window, int x, int y, int width, int height, bool repaint);
    [DllImport("user32.dll")] private static extern bool SetWindowPos(IntPtr window, IntPtr after, int x, int y, int width, int height, uint flags);
    [DllImport("user32.dll")] private static extern bool GetClientRect(IntPtr window, out Rect rect);

    [DllImport("libX11.so.6")]
    private static extern nuint XGetSelectionOwner(IntPtr display, nuint atom);

    [DllImport("libX11.so.6")]
    private static extern int XRaiseWindow(IntPtr display, nuint window);

    [DllImport("libX11.so.6")] private static extern IntPtr XOpenDisplay(IntPtr name);
    [DllImport("libX11.so.6")] private static extern int XCloseDisplay(IntPtr display);
    [DllImport("libX11.so.6")] private static extern nuint XDefaultRootWindow(IntPtr display);
    [DllImport("libX11.so.6")] private static extern int XQueryTree(IntPtr display, nuint window, out nuint root, out nuint parent, out IntPtr children, out uint count);
    [DllImport("libX11.so.6")] private static extern int XGetGeometry(IntPtr display, nuint drawable, out nuint root, out int x, out int y, out uint width, out uint height, out uint border, out uint depth);
    [DllImport("libX11.so.6")] private static extern int XReparentWindow(IntPtr display, nuint window, nuint parent, int x, int y);
    [DllImport("libX11.so.6")] private static extern int XMoveResizeWindow(IntPtr display, nuint window, int x, int y, uint width, uint height);
    [DllImport("libX11.so.6")] private static extern int XMapRaised(IntPtr display, nuint window);
    [DllImport("libX11.so.6")] private static extern int XSync(IntPtr display, bool discard);
    [DllImport("libX11.so.6")] private static extern int XFree(IntPtr data);
    [DllImport("libX11.so.6")] private static extern nuint XInternAtom(IntPtr display, string name, bool onlyIfExists);
    [DllImport("libX11.so.6")] private static extern int XGetWindowProperty(IntPtr display, nuint window, nuint property, nint offset, nint length,
        bool delete, nuint type, out nuint actualType, out int format, out nuint count, out nuint remaining, out IntPtr data);
}
