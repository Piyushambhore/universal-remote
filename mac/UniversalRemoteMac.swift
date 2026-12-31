import AppKit
import ApplicationServices

// Called serially by the host. No permission requests or shell commands.
@_cdecl("remoteEvent")
public func remoteEvent(_ kind: Int32, _ x: Int32, _ y: Int32,
                       _ value: UnsafePointer<CChar>) -> Int32 {
    if kind == 0 { return 1 } // load check only
    guard AXIsProcessTrusted(), CGPreflightPostEventAccess() else { return 0 }
    if kind == -1 { return 1 }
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
            for type in [CGEventType.leftMouseDown, .leftMouseUp] {
                guard let event = CGEvent(mouseEventSource: nil, mouseType: type,
                    mouseCursorPosition: point, mouseButton: .left) else { return 0 }
                event.setIntegerValueField(.mouseEventClickState, value: 1)
                if !send(event) { return 0 }
            }
        case 2:
            return send(CGEvent(scrollWheelEvent2Source: nil, units: .line,
                wheelCount: 1, wheel1: x, wheel2: 0, wheel3: 0)) ? 1 : 0
        case 4:
            for scalar in text.unicodeScalars {
                let units = Array(String(scalar).utf16)
                for down in [true, false] {
                    guard let key = CGEvent(keyboardEventSource: nil,
                        virtualKey: 0, keyDown: down) else { return 0 }
                    key.keyboardSetUnicodeString(stringLength: units.count, unicodeString: units)
                    if !send(key) { return 0 }
                }
            }
        case 5:
            // NX_KEYTYPE_SOUND_UP, SOUND_DOWN, MUTE and PLAY.
            let codes = ["up": 0, "down": 1, "mute": 7, "toggle": 16]
            guard let code = codes[text] else { return 0 }
            for flags in [0xA00, 0xB00] {
                let event = NSEvent.otherEvent(with: .systemDefined, location: .zero,
                    modifierFlags: NSEvent.ModifierFlags(rawValue: UInt(flags)), timestamp: 0,
                    windowNumber: 0, context: nil, subtype: 8,
                    data1: (code << 16) | flags, data2: -1)
                if !send(event?.cgEvent) { return 0 }
            }
        default: return 0
        }
        return 1
    }
}
