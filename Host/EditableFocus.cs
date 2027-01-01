using System.Runtime.InteropServices;

namespace UniversalRemote;

// Pure fail-closed policy for whether a remotely tapped Windows control should
// prompt the optional Android soft keyboard. Never inspects text values, names,
// titles, or document contents.
public static class EditableFocusPolicy
{
    public const int ControlTypeComboBox = 50003;
    public const int ControlTypeEdit = 50004;
    public const int ControlTypeDocument = 50030;

    public static bool ShouldAutoOpenKeyboard(
        bool optIn,
        bool hasFocusedControl,
        int controlType,
        bool isPassword,
        bool isReadOnly,
        bool isEnabled) =>
        optIn &&
        hasFocusedControl &&
        isEnabled &&
        !isPassword &&
        !isReadOnly &&
        controlType is ControlTypeEdit or ControlTypeDocument or ControlTypeComboBox;
}

// Zero-dependency Windows UI Automation probe returning a single boolean only.
// Verified vtable slots against C:\Windows\System32\UIAutomationCore.dll TypeLib (x64):
//   IUIAutomation (30cbe57d-d9d0-452a-ab13-7ac5ac4825ee):
//     slot 2  = Release
//     slot 8  = GetFocusedElement
//   IUIAutomationElement (d22108aa-8ac5-49a5-837b-37bbb3d7591e):
//     slot 2  = Release
//     slot 14 = GetCurrentPatternAs
//     slot 21 = get_CurrentControlType
//     slot 28 = get_CurrentIsEnabled
//     slot 35 = get_CurrentIsPassword
//   IUIAutomationValuePattern (a94cd8b1-0844-4cd6-9d2d-640537ab39e9):
//     slot 2  = Release
//     slot 5  = get_CurrentIsReadOnly
internal static class EditableFocus
{
    static readonly Guid ClsidCUIAutomation = new("ff48dba4-60ef-4201-aa87-54103eef594e");
    static readonly Guid IidUIAutomation = new("30cbe57d-d9d0-452a-ab13-7ac5ac4825ee");
    static readonly Guid IidUIAutomationValuePattern = new("a94cd8b1-0844-4cd6-9d2d-640537ab39e9");
    const int UiaValuePatternId = 10002;
    const uint ClsctxInprocServer = 1;
    const uint CoinitMultithreaded = 0;

    [DllImport("ole32.dll")]
    [DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    static extern int CoInitializeEx(nint reserved, uint coInit);

    [DllImport("ole32.dll")]
    [DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    static extern void CoUninitialize();

    [DllImport("ole32.dll")]
    [DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    static extern int CoCreateInstance(in Guid rclsid, nint pUnkOuter, uint dwClsContext, in Guid riid, out nint ppv);

    [UnmanagedFunctionPointer(CallingConvention.StdCall)]
    delegate int GetFocusedElementFn(nint self, out nint element);

    [UnmanagedFunctionPointer(CallingConvention.StdCall)]
    delegate int GetIntFn(nint self, out int value);

    [UnmanagedFunctionPointer(CallingConvention.StdCall)]
    delegate int GetCurrentPatternAsFn(nint self, int patternId, in Guid riid, out nint pattern);

    static T VTable<T>(nint obj, int slot) where T : Delegate
    {
        nint vtbl = Marshal.ReadIntPtr(obj);
        nint fn = Marshal.ReadIntPtr(vtbl, slot * IntPtr.Size);
        return Marshal.GetDelegateForFunctionPointer<T>(fn);
    }

    public static bool IsFocusedEditable()
    {
        if (!OperatingSystem.IsWindows()) return false;
        int initHr = -1;
        bool shouldUninit = false;
        nint uia = 0, elem = 0, valuePattern = 0;
        try
        {
            initHr = CoInitializeEx(0, CoinitMultithreaded);
            shouldUninit = initHr is 0 or 1; // S_OK or S_FALSE
            if (initHr < 0 && initHr != unchecked((int)0x80010106)) // RPC_E_CHANGED_MODE is fine on STA thread
                return false;

            if (CoCreateInstance(ClsidCUIAutomation, 0, ClsctxInprocServer, IidUIAutomation, out uia) < 0 || uia == 0)
                return false;

            if (VTable<GetFocusedElementFn>(uia, 8)(uia, out elem) < 0 || elem == 0)
                return false;

            if (VTable<GetIntFn>(elem, 21)(elem, out int controlType) < 0)
                return false;

            // Reject non-editable control types before querying additional properties.
            if (controlType is not (EditableFocusPolicy.ControlTypeEdit or
                EditableFocusPolicy.ControlTypeDocument or
                EditableFocusPolicy.ControlTypeComboBox))
                return false;

            if (VTable<GetIntFn>(elem, 35)(elem, out int isPasswordRaw) < 0)
                return false;
            bool isPassword = isPasswordRaw != 0;
            if (isPassword) return false;

            if (VTable<GetIntFn>(elem, 28)(elem, out int isEnabledRaw) < 0)
                return false;
            bool isEnabled = isEnabledRaw != 0;
            if (!isEnabled) return false;

            bool isReadOnly = false;
            if (VTable<GetCurrentPatternAsFn>(elem, 14)(elem, UiaValuePatternId, IidUIAutomationValuePattern, out valuePattern) >= 0 &&
                valuePattern != 0)
            {
                if (VTable<GetIntFn>(valuePattern, 5)(valuePattern, out int isReadOnlyRaw) >= 0)
                    isReadOnly = isReadOnlyRaw != 0;
            }

            return EditableFocusPolicy.ShouldAutoOpenKeyboard(
                optIn: true,
                hasFocusedControl: true,
                controlType: controlType,
                isPassword: isPassword,
                isReadOnly: isReadOnly,
                isEnabled: isEnabled);
        }
        catch
        {
            return false;
        }
        finally
        {
            if (valuePattern != 0) try { Marshal.Release(valuePattern); } catch { }
            if (elem != 0) try { Marshal.Release(elem); } catch { }
            if (uia != 0) try { Marshal.Release(uia); } catch { }
            if (shouldUninit) try { CoUninitialize(); } catch { }
        }
    }
}
