import AppKit
import ApplicationServices

enum CursorHint {
    static func prompt(before:String, after:String) -> String? {
        func clean(_ input:Substring) -> String {
            String(input.unicodeScalars.compactMap { scalar -> Character? in
                if CharacterSet.whitespacesAndNewlines.contains(scalar) || scalar == "‹" || scalar == "›" { return " " }
                if CharacterSet.controlCharacters.contains(scalar) || (0x202a...0x202e).contains(scalar.value)
                    || (0x2066...0x2069).contains(scalar.value) || scalar.value == 0xfffd { return nil }
                return Character(scalar)
            }).trimmingCharacters(in:.whitespaces)
        }
        let left = clean(String(decoding:before.utf16.suffix(160),as:UTF16.self)[...])
        let right = clean(String(decoding:after.utf16.prefix(80),as:UTF16.self)[...])
        guard (left+right).contains(where:{ $0.isLetter || $0.isNumber }) else { return nil }
        return "Nearby existing text for spelling/context only; do not copy it unless spoken. Before cursor: ‹\(left)›. After cursor: ‹\(right)›."
    }
}

enum EditorPolicy {
    static let webApps = ["com.google.Chrome","com.openai.chat","com.openai.codex","com.openai.Codex"]
    static let native = ["com.apple.TextEdit","com.apple.Notes","com.openai.chat","com.openai.codex","com.openai.Codex","ru.keepcoder.Telegram"]
    static func accepts(bundle:String,role:String,subrole:String,protected:Bool,composing:Bool,
                        type:String,identity:Bool) -> Bool {
        guard !protected,!composing,identity,!subrole.localizedCaseInsensitiveContains("secure"),
              !subrole.localizedCaseInsensitiveContains("password") else { return false }
        if webApps.contains(bundle) {
            return (role == "AXTextArea" && ["textarea","contenteditable"].contains(type)) ||
                   (["AXTextField","AXComboBox"].contains(role) && ["text","search"].contains(type))
        }
        return native.contains(bundle) && role == "AXTextArea"
    }
}

extension Editor {
    func substring(_ location:Int,_ count:Int) -> String? {
        if count == 0 { return "" }
        var range = CFRange(location:location,length:count)
        guard let value = AXValueCreate(.cfRange,&range) else { return nil }
        var result:CFTypeRef?
        guard AXUIElementCopyParameterizedAttributeValue(field,kAXStringForRangeParameterizedAttribute as CFString,value,&result) == .success,
              let string = result as? String,string.utf16.count == count else { return nil }
        return string
    }
    func hint() -> String? {
        guard !addressBar, hasRange, caret.length == 0,
              Self.safeRange(caret,length:length,allowReplacement:false) else {return nil}
        let start = max(0,caret.location-160)
        guard let left = substring(start,caret.location-start),
              let right = substring(caret.location,min(80,length-caret.location)) else { return nil }
        return CursorHint.prompt(before:left,after:right)
    }
}

// A preview has no insertion target and retains no sampled text. Coalesce
// Accessibility events so typing does not cause a read on every keystroke.
final class CursorPreview {
    private var observer: AXObserver?
    private var pending: Timer?
    private var update: (() -> Void)?

    func start(pid:pid_t?, update:@escaping () -> Void) {
        stop()
        self.update = update
        if let pid {
            var handle: AXObserver?
            guard AXObserverCreate(pid, { _, _, _, ptr in
                guard let ptr else { return }
                Unmanaged<CursorPreview>.fromOpaque(ptr).takeUnretainedValue().schedule()
            }, &handle) == .success, let handle else {return}
            let root = AXUIElementCreateApplication(pid)
            AXUIElementSetMessagingTimeout(root,0.18)
            for name in [kAXFocusedWindowChangedNotification,kAXFocusedUIElementChangedNotification,
                         kAXSelectedTextChangedNotification,kAXValueChangedNotification] {
                guard AXObserverAddNotification(handle,root,name as CFString,
                    Unmanaged.passUnretained(self).toOpaque()) == .success else {return}
            }
            observer = handle
            CFRunLoopAddSource(CFRunLoopGetMain(),AXObserverGetRunLoopSource(handle),.commonModes)
        }
        schedule()
    }
    private func schedule() {
        pending?.invalidate()
        let timer = Timer(timeInterval:0.18,repeats:false) { [weak self] _ in self?.update?() }
        pending = timer
        RunLoop.main.add(timer,forMode:.common)
    }
    func stop() {
        pending?.invalidate()
        pending = nil
        update = nil
        if let observer {
            CFRunLoopRemoveSource(CFRunLoopGetMain(),AXObserverGetRunLoopSource(observer),.commonModes)
            self.observer = nil
        }
    }
    deinit {stop()}
}
