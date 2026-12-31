import AppKit
import ApplicationServices

// Install observers on the first preflight from the UI thread. A sleep or
// console change invalidates the old generation, even after the user returns.
private final class ConsoleState: @unchecked Sendable {
    static let shared = ConsoleState()
    private let lock = NSLock()
    private var generation: Int32 = 1
    private var observers: [NSObjectProtocol] = []
    private init() {
        let center = NSWorkspace.shared.notificationCenter
        for name in [NSWorkspace.willSleepNotification, NSWorkspace.screensDidSleepNotification,
                     NSWorkspace.sessionDidResignActiveNotification, NSWorkspace.didWakeNotification] {
            observers.append(center.addObserver(forName: name, object: nil, queue: nil) { [weak self] _ in
                self?.invalidate()
            })
        }
    }
    private func invalidate() {
        lock.lock()
        generation &+= 1
        lock.unlock()
    }
    func current() -> Int32 {
        guard let session = CGSessionCopyCurrentDictionary() as? [String: Any],
              session[kCGSessionOnConsoleKey as String] as? Bool == true,
              session["CGSSessionScreenIsLocked"] as? Bool != true else { return 0 }
        lock.lock()
        defer { lock.unlock() }
        return generation
    }
}

// Called serially by the host. No permission requests or shell commands.
@_cdecl("remoteEvent")
public func remoteEvent(_ kind: Int32, _ x: Int32, _ y: Int32,
                       _ value: UnsafePointer<CChar>) -> Int32 {
    if kind == 0 { return 1 } // load check only
    guard AXIsProcessTrusted(), CGPreflightPostEventAccess() else { return 0 }
    if kind == -1 { return 1 }
    if kind == -2 { return autoreleasepool { ConsoleState.shared.current() } }
    return autoreleasepool {
        let text = String(cString: value)
        func send(_ event: CGEvent?) -> Bool {
            guard let event = event else { return false }
            event.post(tap: .cghidEventTap)
            return true
        }
        switch kind {
        case 1, 3:
            guard var point = CGEvent(source: nil)?.location else { return 0 }
            if kind == 1 {
                point.x += CGFloat(x)
                point.y += CGFloat(y)
                return send(CGEvent(mouseEventSource: nil, mouseType: .mouseMoved,
                    mouseCursorPosition: point, mouseButton: .left)) ? 1 : 0
            }
            guard let press = CGEvent(mouseEventSource: nil, mouseType: .leftMouseDown,
                    mouseCursorPosition: point, mouseButton: .left),
                  let release = CGEvent(mouseEventSource: nil, mouseType: .leftMouseUp,
                    mouseCursorPosition: point, mouseButton: .left) else { return 0 }
            for event in [press, release] {
                event.setIntegerValueField(.mouseEventClickState, value: 1)
                if !send(event) { return 0 }
            }
        case 2:
            return send(CGEvent(scrollWheelEvent2Source: nil, units: .line,
                wheelCount: 1, wheel1: x, wheel2: 0, wheel3: 0)) ? 1 : 0
        case 4:
            for scalar in text.unicodeScalars {
                let units = Array(String(scalar).utf16)
                guard let press = CGEvent(keyboardEventSource: nil, virtualKey: 0, keyDown: true),
                      let release = CGEvent(keyboardEventSource: nil, virtualKey: 0, keyDown: false) else { return 0 }
                for key in [press, release] {
                    key.keyboardSetUnicodeString(stringLength: units.count, unicodeString: units)
                    if !send(key) { return 0 }
                }
            }
        case 5:
            // NX_KEYTYPE_SOUND_UP, SOUND_DOWN, MUTE and PLAY.
            let codes = ["up": 0, "down": 1, "mute": 7, "toggle": 16]
            guard let code = codes[text] else { return 0 }
            let events = [0xA00, 0xB00].compactMap { flags in
                NSEvent.otherEvent(with: .systemDefined, location: .zero,
                    modifierFlags: NSEvent.ModifierFlags(rawValue: UInt(flags)), timestamp: 0,
                    windowNumber: 0, context: nil, subtype: 8,
                    data1: (code << 16) | flags, data2: -1)?.cgEvent
            }
            guard events.count == 2 else { return 0 }
            for event in events { if !send(event) { return 0 } }
        default: return 0
        }
        return 1
    }
}
