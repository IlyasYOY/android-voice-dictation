import AppKit
import ApplicationServices
import Carbon

enum Outcome { case confirmed, skipped, uncertain }

// An observed mismatch is permanent, even when focus subsequently comes back.
// Consume before crossing the AX boundary, including on an ambiguous response.
final class Insertion {
    private let insideText: Bool
    private let readHint: (() -> String?)?
    var contextAvailable: Bool { valid && readHint != nil }
    func context() -> String? {
        validate()
        guard valid, let text = readHint?() else { return nil }
        validate()
        return valid ? text : nil
    }
    private let matches: () -> Bool
    private let write: (String) -> Outcome
    private(set) var valid = true
    private var observer: AXObserver?
    private var inputMonitor: Any?
    private var localMonitor: Any?
    private var pasteTarget:Editor?
    private(set) var issue:InsertionIssue?
    var method:InsertionMode {pasteTarget == nil ? .direct : .paste}

    func usePaste(_ editor:Editor) {
        pasteTarget = editor
        if !editor.hasRange { monitorInput() }
    }

    private func monitorInput() {
        guard inputMonitor == nil else { return }
        // Only event kinds matter. Never inspect key contents.
        let mask: NSEvent.EventTypeMask = [.keyDown,.leftMouseDown,.rightMouseDown,.otherMouseDown]
        inputMonitor = NSEvent.addGlobalMonitorForEvents(matching:mask) { [weak self] _ in
            self?.invalidate()
        }
        localMonitor = NSEvent.addLocalMonitorForEvents(matching:mask) { [weak self] event in
            self?.invalidate()
            return event
        }
        if inputMonitor == nil || localMonitor == nil { invalidate(.unsupported) }
    }
    var verifyEmptyWrite: ((String) -> Bool)?

    init(insideText: Bool = false, hint: (() -> String?)? = nil, matches: @escaping () -> Bool, write: @escaping (String) -> Outcome) {
        self.readHint = hint
        self.insideText = insideText
        self.matches = matches
        self.write = write
    }
    func invalidate(_ reason:InsertionIssue = .changed) { if valid {issue = reason}; valid = false }
    func validate() {
        if valid && !matches() { invalidate() }
    }
    private func prepare(_ text:String, inlineWord:Bool) -> String? {
        validate()
        guard valid else {return nil}
        guard !text.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty,
              !text.contains("<unk>") else {invalidate(.transcript); return nil}
        if inlineWord && insideText {
            let word = text.hasSuffix(".") ? text.dropLast() : text[...]
            if !word.isEmpty && word.allSatisfy({ $0.isLetter }) {return word.lowercased()}
        }
        return text
    }
    func insert(_ text: String, inlineWord: Bool = false) -> Outcome {
        guard pasteTarget == nil,let value = prepare(text,inlineWord:inlineWord) else {return .skipped}
        valid = false
        return write(value)
    }

    @MainActor func insertAndVerify(_ text:String,inlineWord:Bool) async -> Outcome {
        guard !Task.isCancelled else {return .skipped}
        if let editor = pasteTarget {
            guard let value = prepare(text,inlineWord:inlineWord) else {return .skipped}
            guard (!editor.singleLine || value.rangeOfCharacter(from:.newlines) == nil),
                  (!editor.rexPane || Editor.safeRexPaste(value)) else {
                invalidate(.unsupported); return .skipped
            }
            guard let send = TemporaryPaste.commandV(pid:editor.pid) else {
                invalidate(.permission); return .skipped
            }
            guard let lease = TemporaryPaste(value,board:.general) else {
                invalidate(.clipboard); return .skipped
            }
            validate()
            guard valid, !Task.isCancelled, lease.ownsClipboard else {
                invalidate(.clipboard); lease.restore(); return .skipped
            }
            valid = false
            send()
            // Wait even if the task is cancelled after dispatch. The receiving
            // process needs a chance to read the pasteboard. Never send a second V.
            await withCheckedContinuation { (done:CheckedContinuation<Void,Never>) in
                DispatchQueue.main.asyncAfter(deadline:.now()+0.35) {done.resume()}
            }
            let owned = lease.ownsClipboard
            guard lease.restore() else {issue = .restore; return .uncertain}
            guard owned, !Task.isCancelled else {issue = .verification; return .uncertain}
            if editor.confirmPaste(value) {return .confirmed}
            // Allow a delayed accessibility update after the clipboard has
            // already been restored. Retry only the check, never the paste.
            if editor.hasRange {
                try? await Task.sleep(for:.milliseconds(180))
                if !Task.isCancelled && editor.confirmPaste(value) {return .confirmed}
            }
            issue = .verification
            return .uncertain
        }

        let result = insert(text,inlineWord:inlineWord)
        guard result == .uncertain, let verifyEmptyWrite else {return result}
        try? await Task.sleep(for:.milliseconds(120))
        return !Task.isCancelled && verifyEmptyWrite(text) ? .confirmed : .uncertain
    }

    func watch(pid: pid_t, field: AXUIElement) {
        var handle: AXObserver?
        guard AXObserverCreate(pid, { _, _, _, ptr in
            if let ptr { Unmanaged<Insertion>.fromOpaque(ptr).takeUnretainedValue().invalidate() }
        }, &handle) == .success, let handle else { invalidate(.unsupported); return }
        let root = AXUIElementCreateApplication(pid)
        for (element, notification) in [(field, kAXSelectedTextChangedNotification),
                                        (field, kAXValueChangedNotification),
                                        (root, kAXFocusedWindowChangedNotification),
                                        (root, kAXFocusedUIElementChangedNotification)] {
            let result = AXObserverAddNotification(handle, element, notification as CFString,
                Unmanaged.passUnretained(self).toOpaque())
            if result == .notificationUnsupported, pasteTarget != nil, CFEqual(element, field) {
                monitorInput()
                continue
            }
            guard result == .success else { invalidate(.unsupported); return }
        }
        observer = handle
        CFRunLoopAddSource(CFRunLoopGetMain(), AXObserverGetRunLoopSource(handle), .commonModes)
        validate()
    }
    deinit {
        if let inputMonitor {NSEvent.removeMonitor(inputMonitor)}
        if let localMonitor {NSEvent.removeMonitor(localMonitor)}
        if let observer {
            CFRunLoopRemoveSource(CFRunLoopGetMain(), AXObserverGetRunLoopSource(observer), .commonModes)
        }
    }
}

private func attr(_ element: AXUIElement, _ key: String) -> CFTypeRef? {
    var value: CFTypeRef?
    guard AXUIElementCopyAttributeValue(element, key as CFString, &value) == .success else { return nil }
    return value
}
private func element(_ value: CFTypeRef?) -> AXUIElement? {
    guard let value, CFGetTypeID(value) == AXUIElementGetTypeID() else { return nil }
    return (value as! AXUIElement)
}
struct Editor {
    let pid: pid_t
    let window: AXUIElement
    let field: AXUIElement
    let caret: CFRange
    let length: Int
    let scope: AXUIElement
    let identity: Int
    let singleLine: Bool
    let writeAttribute: String
    let hasRange: Bool
    let method: InsertionMode
    let addressBar: Bool
    // A compatibility-only target must never read context for recognition.
    let insertionOnly: Bool
    let genericPaste: Bool
    let rexPane: Bool

    // A terminal can interpret a newline as Enter. Keep the compatibility
    // path to plain, single-line data; leave other transcripts in history.
    static func safeRexPaste(_ text: String) -> Bool {
        !text.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty &&
            text.utf8.count <= 32 * 1024 &&
            !text.unicodeScalars.contains {
                $0.value < 32 || (127...159).contains($0.value) ||
                    $0.value == 0x2028 || $0.value == 0x2029
            }
    }


    // Rex can reuse the same AX text area's identity on tab switches. Match
    // the selected native radio button as well, without reading names or text.
    private static func rexTab(_ window:AXUIElement) -> AXUIElement? {
        var queue = [window]
        var offset = 0
        var selected:AXUIElement?
        while offset < queue.count {
            guard offset < 100 else {return nil}
            let node=queue[offset]
            offset += 1
            let role=attr(node,kAXRoleAttribute) as? String
            if role == kAXRadioButtonRole {
                if attr(node,kAXSelectedAttribute) as? Bool == true {
                    guard selected == nil else {return nil}
                    selected=node
                }
                continue
            }
            if role == kAXTextAreaRole || role == kAXTextFieldRole ||
                role == "AXWebArea" || role == kAXOutlineRole || role == kAXScrollAreaRole {continue}
            guard let children=attr(node,kAXChildrenAttribute) as? [AXUIElement] else {continue}
            guard children.count <= 100 - queue.count else {return nil}
            queue.append(contentsOf:children)
        }
        return selected
    }

    private static func captureRex() -> Editor? {
        guard AXIsProcessTrusted(), !IsSecureEventInputEnabled(),
              CGSessionCopyCurrentDictionary().map({
                  ($0 as NSDictionary)["CGSSessionScreenIsLocked"] as? Bool != true
              }) == true,
              let app = NSWorkspace.shared.frontmostApplication,
              app.bundleIdentifier == "com.superlogical.rex" else {return nil}
        let root = AXUIElementCreateApplication(app.processIdentifier)
        AXUIElementSetMessagingTimeout(root,0.18)
        guard let window = element(attr(root,kAXFocusedWindowAttribute)),
              attr(window,kAXSubroleAttribute) as? String == kAXStandardWindowSubrole,
              attr(window,kAXModalAttribute) as? Bool != true,
              let tab = rexTab(window),
              let field = element(attr(root,kAXFocusedUIElementAttribute)),
              let owner = element(attr(field,kAXWindowAttribute)),CFEqual(owner,window),
              attr(field,kAXRoleAttribute) as? String == kAXTextAreaRole,
              attr(field,kAXEnabledAttribute) as? Bool != false,
              attr(field,"AXReadOnly") as? Bool != true,
              attr(field,"AXProtectedContent") as? Bool != true,
              (attr(field,kAXSubroleAttribute) as? String ?? "").isEmpty,
              attr(field,kAXInsertionPointLineNumberAttribute) as? Int != nil,
              let count = attr(field,kAXNumberOfCharactersAttribute) as? Int,
              let raw = attr(field,kAXSelectedTextRangeAttribute),
              CFGetTypeID(raw) == AXValueGetTypeID() else {return nil}
        var position = CFRange()
        guard AXValueGetValue(raw as! AXValue,.cfRange,&position),
              safeRange(position,length:count,allowReplacement:false) else {return nil}
        return Editor(pid:app.processIdentifier,window:window,field:field,caret:position,length:count,
                      scope:tab,identity:0,singleLine:true,writeAttribute:kAXSelectedTextAttribute,
                      hasRange:true,method:.paste,addressBar:false,insertionOnly:true,genericPaste:false,rexPane:true)
    }

    private static func ancestor(_ field:AXUIElement,role:String) -> AXUIElement? {
        var node = field
        for _ in 0..<18 {
            guard let parent = element(attr(node,kAXParentAttribute)) else { return nil }
            if attr(parent,kAXRoleAttribute) as? String == role { return parent }
            node = parent
        }
        return nil
    }
    // Telegram for Mac 13.5 exposes the composer directly under the window.
    // Keep the AX list itself as the conversation scope, without reading any messages.
    private static func telegramScope(window:AXUIElement,field:AXUIElement) -> AXUIElement? {
        func bounds(_ node:AXUIElement) -> CGRect? {
            guard let p = attr(node,kAXPositionAttribute), let s = attr(node,kAXSizeAttribute),
                  CFGetTypeID(p) == AXValueGetTypeID(),CFGetTypeID(s) == AXValueGetTypeID() else { return nil }
            var origin = CGPoint.zero
            var size = CGSize.zero
            guard AXValueGetValue(p as! AXValue,.cgPoint,&origin), AXValueGetValue(s as! AXValue,.cgSize,&size),
                  size.width > 0,size.height > 0 else { return nil }
            return CGRect(origin:origin,size:size)
        }
        guard let parent = element(attr(field,kAXParentAttribute)),CFEqual(parent,window),
              let area = bounds(field),let children = attr(window,kAXChildrenAttribute) as? [AXUIElement] else { return nil }
        let lists = children.filter {
            guard attr($0,kAXRoleAttribute) as? String == kAXListRole,let rect = bounds($0) else {return false}
            return rect.contains(area) && area.midY > rect.midY
        }
        return lists.count == 1 ? lists[0] : nil
    }
    static func safeRange(_ range:CFRange, length:Int, allowReplacement:Bool) -> Bool {
        guard range.location >= 0, range.location <= length, range.length >= 0,
              range.length <= length-range.location else { return false }
        return range.length == 0 || allowReplacement
    }
    // The address bar is shared by tabs. Bind it to the selected tab without
    // retrieving its title, URL or the contents of any web page.
    private static func selectedTab(_ window:AXUIElement) -> AXUIElement? {
        var queue = [window]
        var offset = 0
        while offset < queue.count && offset < 100 {
            let node = queue[offset]
            offset += 1
            let role = attr(node,kAXRoleAttribute) as? String
            if role == "AXWebArea" || role == "AXScrollArea" || role == "AXToolbar" {continue}
            guard let children = attr(node,kAXChildrenAttribute) as? [AXUIElement] else {continue}
            if role == "AXTabGroup" {
                let active = children.filter {
                    attr($0,kAXRoleAttribute) as? String == "AXRadioButton" &&
                    (attr($0,kAXValueAttribute) as? NSNumber)?.boolValue == true
                }
                return active.count == 1 ? active.first : nil
            }
            queue.append(contentsOf:children.prefix(100))
        }
        return nil
    }

    static func capture(allowReplacement:Bool = false,mode:InsertionMode = .automatic,forContext:Bool = false) -> Editor? {
        let app = NSWorkspace.shared.frontmostApplication
        let start = app?.processIdentifier
        if app?.bundleIdentifier == "com.superlogical.rex" {
            guard !forContext,mode == .automatic || mode == .paste,
                  let editor = captureRex(),editor.pid == start else {return nil}
            return editor
        }
        var initialField: AXUIElement?
        if !forContext, (mode == .automatic || mode == .paste), let start, AXIsProcessTrusted() {
            let root = AXUIElementCreateApplication(start)
            AXUIElementSetMessagingTimeout(root,0.18)
            initialField = element(attr(root,kAXFocusedUIElementAttribute))
        }
        if let editor = captureTarget(allowReplacement:allowReplacement,mode:mode,forContext:forContext,genericPaste:false) {
            return start == editor.pid ? editor : nil
        }
        // Never retry after an attempted write. This fallback just chooses a
        // method before dictation; an explicit direct mode stays clipboard-free.
        guard (mode == .automatic || mode == .paste), !forContext, let start, let initialField,
              let editor = captureTarget(allowReplacement:allowReplacement,mode:.paste,forContext:false,genericPaste:true),
              start == editor.pid, CFEqual(initialField,editor.field) else { return nil }
        return editor
    }

    private static func captureTarget(allowReplacement:Bool,mode:InsertionMode,forContext:Bool,genericPaste:Bool) -> Editor? {
        guard AXIsProcessTrusted(), CGSessionCopyCurrentDictionary().map({
            ($0 as NSDictionary)["CGSSessionScreenIsLocked"] as? Bool != true
        }) == true, let app = NSWorkspace.shared.frontmostApplication,
        let bundle = app.bundleIdentifier,
        genericPaste || EditorPolicy.native.contains(bundle) || bundle == "com.google.Chrome" else {return nil}
        if genericPaste && IsSecureEventInputEnabled() { return nil }
        let method = mode.resolved(for:bundle)
        let webApp = EditorPolicy.webApps.contains(bundle)
        let root = AXUIElementCreateApplication(app.processIdentifier)
        AXUIElementSetMessagingTimeout(root,0.18)
        guard let window = element(attr(root,kAXFocusedWindowAttribute)),
              let field = element(attr(root,kAXFocusedUIElementAttribute)),
              let owner = element(attr(field,kAXWindowAttribute)),CFEqual(owner,window),
              let role = attr(field,kAXRoleAttribute) as? String,
              role == kAXTextAreaRole || role == kAXTextFieldRole || role == "AXComboBox",
              attr(field,kAXEnabledAttribute) as? Bool != false,
              attr(field,"AXEditable") as? Bool != false,
              attr(field,"AXReadOnly") as? Bool != true else {return nil}
        let subrole = attr(field,kAXSubroleAttribute) as? String ?? ""
        let protected = attr(field,"AXProtectedContent") as? Bool == true
        var composing = attr(field,"AXHasMarkedText") as? Bool == true
        if let marked = attr(field,"AXMarkedTextRange"),CFGetTypeID(marked) == AXValueGetTypeID() {
            var r = CFRange()
            if !AXValueGetValue(marked as! AXValue,.cfRange,&r) || r.length > 0 {composing = true}
        }

        var scope = window
        var identity = 0
        var type = ""
        var addressBar = false
        var insertionOnly = genericPaste
        if genericPaste {
            // Terminal panes need a separate native adapter. Never synthesize a
            // paste just because a terminal exposes its screen as text.
            let page = ancestor(field,role:"AXWebArea")
            let tag = (attr(field,"AXDOMNodeName") as? String ?? "").lowercased()
            let pairs = attr(field,"AXDOMAttributes") as? [[String]] ?? []
            var attributes = [String:String]()
            for pair in pairs where pair.count == 2 {attributes[pair[0].lowercased()] = pair[1].lowercased()}
            let editable = attr(field,"AXEditable") as? Bool == true
            guard PasteFallback.accepts(bundle:bundle,role:role,subrole:subrole,protected:protected,composing:composing,
                  editable:editable,inWebPage:page != nil,tag:tag,attributes:attributes),
                  ancestor(field,role:"AXToolbar") == nil else { return nil }
            scope = page ?? window
        } else if webApp {
            let web = ancestor(field,role:"AXWebArea")
            let isChrome = bundle == "com.google.Chrome"
            if let web {
                scope = web
            } else if isChrome {
                guard !forContext,role == kAXTextFieldRole,ancestor(field,role:"AXToolbar") != nil,
                      let selected = selectedTab(window) else {return nil}
                scope = selected
                addressBar = true
            } else {
                // Older native versions of the ChatGPT composer have no AXWebArea.
                scope = ancestor(field,role:"AXScrollArea") ?? window
            }
            let tag = (attr(field,"AXDOMNodeName") as? String ?? "").lowercased()
            let pairs = attr(field,"AXDOMAttributes") as? [[String]] ?? []
            var attributes = [String:String]()
            for pair in pairs where pair.count == 2 {attributes[pair[0].lowercased()] = pair[1].lowercased()}
            guard !["numeric","decimal","tel"].contains(attributes["inputmode"] ?? ""),
                  attributes["readonly"] == nil, attributes["disabled"] == nil,
                  attributes["contenteditable"] != "false" else {return nil}
            let autocomplete = attributes["autocomplete"]
            if autocomplete != nil && autocomplete != "off" {
                // Do not broaden cursor-context capture or access to autofill fields.
                guard !forContext,!addressBar,isChrome,method == .paste,
                      ChromeTextInsertion.genericAutocomplete(autocomplete,tag:tag,type:attributes["type"]) else {return nil}
                insertionOnly = true
            }
            if tag == "textarea" {type = "textarea"}
            if tag == "input" {type = attributes["type"] ?? "text"}
            if attributes["contenteditable"] == "true" {type = "contenteditable"}
            if tag.isEmpty {
                if let editable = element(attr(field,"AXHighestEditableAncestor")), !CFEqual(editable,field) {return nil}
                type = attributes["type"] ?? (role == kAXTextAreaRole ? "contenteditable" : "text")
            } else if type.isEmpty && !forContext && !addressBar && isChrome && method == .paste {
                let owner = element(attr(field,"AXHighestEditableAncestor")) ?? element(attr(field,"AXEditableAncestor"))
                let ownEditableRoot = owner.map { CFEqual($0,field) } == true
                if ChromeTextInsertion.customComposer(tag:tag,role:role,type:attributes["type"],
                    ownEditableRoot:ownEditableRoot,editable:attr(field,"AXEditable") as? Bool == true) {
                    type = "contenteditable"
                    insertionOnly = true
                }
            }

        } else if bundle == "ru.keepcoder.Telegram" {
            if let identifier = attr(field,kAXIdentifierAttribute) as? String,
               identifier.lowercased().contains("chat"),identifier.contains(where:\.isNumber) {
                identity = identifier.hashValue
            } else {
                guard let list = telegramScope(window:window,field:field) else {return nil}
                scope = list
            }
        } else if bundle != "com.apple.TextEdit" {
            guard let container = ancestor(field,role:"AXScrollArea") ?? ancestor(field,role:"AXWebArea") else { return nil }
            scope = container
        }
        guard genericPaste || EditorPolicy.accepts(bundle:bundle,role:role,subrole:subrole,protected:protected,composing:composing,type:type,identity:true) else { return nil }
        let count = attr(field,kAXNumberOfCharactersAttribute) as? Int
        var position = CFRange(location:-1,length:0)
        var ranged = false
        if let raw = attr(field,kAXSelectedTextRangeAttribute) {
            guard CFGetTypeID(raw) == AXValueGetTypeID(), AXValueGetValue(raw as! AXValue,.cfRange,&position),
                  Self.safeRange(position,length:count ?? Int.max,allowReplacement:allowReplacement) else {return nil}
            ranged = true
        } else {
            // Missing cursor information is only tolerated on a known editable
            // web target with no selection and continuous input monitoring.
            guard !insertionOnly,!forContext,webApp,method == .paste,attr(field,kAXSelectedTextAttribute) as? String == "" else {return nil}
        }
        // New compatibility cases require an actual caret/range, not the
        // older allowlisted fallback for an unobservable cursor.
        if insertionOnly && !ranged {return nil}
        let length = count ?? -1
        let chromium = bundle == "com.google.Chrome" || attr(field,"ChromeAXNodeId") != nil
        let writeAttribute = chromium && length == 0 ? kAXValueAttribute : kAXSelectedTextAttribute
        func writable(_ name:String) -> Bool {
            var canSet = DarwinBoolean(false)
            return AXUIElementIsAttributeSettable(field,name as CFString,&canSet) == .success && canSet.boolValue
        }
        if method == .direct {
            guard length >= 0,ranged,writable(writeAttribute) else {return nil}
        } else {
            guard writable(kAXSelectedTextAttribute) || writable(kAXValueAttribute) ||
                    attr(field,"AXEditable") as? Bool == true ||
                    element(attr(field,"AXEditableAncestor")).map({CFEqual($0,field)}) == true else {return nil}
        }
        return Editor(pid:app.processIdentifier,window:window,field:field,caret:position,length:length,
                      scope:scope,identity:identity,singleLine:role != kAXTextAreaRole,writeAttribute:writeAttribute,
                      hasRange:ranged,method:method,addressBar:addressBar,insertionOnly:insertionOnly,genericPaste:genericPaste,rexPane:false)
    }
    private func sameField(_ other:Editor) -> Bool {
        pid == other.pid && CFEqual(window,other.window) && CFEqual(field,other.field) &&
        CFEqual(scope,other.scope) && identity == other.identity && addressBar == other.addressBar &&
        singleLine == other.singleLine && insertionOnly == other.insertionOnly &&
        genericPaste == other.genericPaste && rexPane == other.rexPane
    }
    func matches(_ other: Editor?) -> Bool {
        guard let other else {return false}
        return sameField(other) && length == other.length && hasRange == other.hasRange &&
            caret.location == other.caret.location && caret.length == other.caret.length
    }
    func confirmPaste(_ text:String) -> Bool {
        // A terminal AX text area describes its display, not the editor's
        // buffer. Do not read it back or claim that the paste was confirmed.
        guard !rexPane,hasRange,
              let after = Self.captureTarget(allowReplacement:false,mode:.paste,forContext:false,genericPaste:genericPaste),
              sameField(after) else { return false }
        // Verify a compatibility-only paste from the caret and length alone.
        // Never read text back from a newly accepted composer.
        if insertionOnly {
            return Self.matchesPaste(text,before:caret,length:length,after:after.hasRange ? after.caret : nil,
                                     newLength:after.length) { _, _ in nil }
        }
        return Self.matchesPaste(text, before:caret, length:length,
            after:after.hasRange ? after.caret : nil, newLength:after.length) { start, count in
                // Only compare the span just pasted. Never request the whole value.
                guard !addressBar else { return nil }
                return after.substring(start,count)
            }
    }

    static func matchesPaste(_ text:String, before:CFRange, length:Int, after:CFRange?,
                             newLength:Int, readSpan:(Int,Int) -> String?) -> Bool {
        guard let after, after.length == 0 else { return false }
        let count = text.utf16.count
        guard count > 0, before.location >= 0, before.location <= Int.max - count else { return false }
        let end = before.location + count
        let cursorMatches = after.location == end
        let sizeMatches = length >= before.length && newLength >= count &&
            newLength - count == length - before.length
        if cursorMatches && (length < 0 || sizeMatches) { return true }

        // Rich editors can normalize trailing line breaks or report a caret
        // relative to the paragraph. Require independent evidence of a change.
        guard count <= 4096, cursorMatches || (sizeMatches && newLength != length) else { return false }
        return readSpan(before.location,count) == text
    }
    func insertion() -> Insertion {
        var names: CFArray?
        let readable = !insertionOnly && !addressBar && hasRange && length >= 0 &&
            AXUIElementCopyParameterizedAttributeNames(field,&names) == .success &&
            (names as? [String] ?? []).contains(kAXStringForRangeParameterizedAttribute)
        let replacing = caret.length > 0
        let session = Insertion(insideText:!addressBar && !replacing && caret.location > 0 && caret.location < length,
                                hint:readable && !replacing ? self.hint : nil,
                                matches: {
            self.matches(rexPane ? Self.captureRex() : Self.captureTarget(
                allowReplacement:replacing,mode:method,forContext:false,genericPaste:genericPaste))
        }, write: { text in
            if singleLine && text.rangeOfCharacter(from:.newlines) != nil { return .skipped }
            if writeAttribute == kAXValueAttribute {
                guard length == 0,caret.location == 0,caret.length == 0,
                      attr(field,kAXNumberOfCharactersAttribute) as? Int == 0 else {return .skipped}
            }
            guard AXUIElementSetAttributeValue(field, writeAttribute as CFString,
                                               text as CFString) == .success,
                  let after = Self.capture(mode:method), pid == after.pid,
                  CFEqual(scope,after.scope), identity == after.identity, CFEqual(window, after.window), CFEqual(field, after.field),
                  after.length == length - caret.length + text.utf16.count,
                  after.caret.location == caret.location + text.utf16.count else { return .uncertain }
            return .confirmed
        })
        if writeAttribute == kAXValueAttribute {
            session.verifyEmptyWrite = { text in
                guard let after = Self.capture(mode:method),pid == after.pid,
                      CFEqual(scope,after.scope),identity == after.identity,
                      CFEqual(window,after.window),CFEqual(field,after.field) else {return false}
                return after.length == text.utf16.count && after.caret.location == text.utf16.count
            }
        }
        if method == .paste {session.usePaste(self)}
        session.watch(pid: pid, field: field)
        return session
    }
}
