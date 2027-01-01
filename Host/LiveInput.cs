namespace UniversalRemote;

// Session-owned input. A phone must arm a desktop focus target before typing.
// No edit history. The only persistent down event is a bounded left drag.
internal sealed class LiveInput(IDesktop desktop) : IDisposable
{
    readonly object gate = new();
    bool armed, disposed;
    public bool Dragging { get; private set; }

    public bool TryApply(Command cmd)
    {
        lock (gate)
        {
            ObjectDisposedException.ThrowIf(disposed, this);
            if (Dragging && cmd.Op is not ("move" or "abs" or "drag")) throw new InvalidDataException();
            if (cmd.Op is "text" or "key")
            {
                if (cmd is { Op: "key", Value: "arm" }) return armed = desktop.Focus(true);
                if (!armed || !desktop.Focus(false)) return armed = false;
            }
            if (cmd.Op is "click" or "rclick" or "launch" or "drag") armed = false;
            if (cmd.Op == "drag")
            {
                if (Dragging == (cmd.Value == "down")) throw new InvalidDataException();
                if (!Dragging) Dragging = true;
                desktop.Apply(cmd);
                Dragging = cmd.Value == "down";
            }
            else desktop.Apply(cmd);
            return true;
        }
    }

    public void Dispose()
    {
        lock (gate)
        {
            if (disposed) return;
            disposed = true;
            try
            {
                if (Dragging) desktop.Apply(new Command("drag", Value: "up"));
            }
            finally
            {
                Dragging = false;
                desktop.ForgetFocus();
            }
        }
    }
}
