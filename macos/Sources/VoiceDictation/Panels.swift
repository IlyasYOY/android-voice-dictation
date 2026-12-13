import AppKit
import Carbon

enum ShortcutMode: CaseIterable {
    case hold, press
    var storageKey: String { self == .hold ? "shortcut" : "pressShortcut" }
    var title: String { self == .hold ? tr("Удержание","Hold") : tr("Нажатие","Toggle") }
    var instructions: String {
        self == .hold
            ? tr("Удерживай сочетание, пока говоришь. Отпусти, чтобы распознать речь и вставить текст.","Hold the shortcut while speaking. Release to transcribe and insert the text.")
            : tr("Нажми один раз, чтобы начать запись. Нажми ещё раз, чтобы распознать речь и вставить текст.","Press once to record. Press again to transcribe and insert the text.")
    }
    var inUse: String {
        tr("Сочетание уже назначено для режима «\(title)». Измени режим в настройках.","Already assigned to \(title). Switch modes in Settings.")
    }
}

extension Hotkey {
    private var keyName: String {
        switch Int(code) {
        case kVK_Space: return "Space"
        case kVK_Escape: return "Esc"
        case kVK_Return: return "Return"
        case kVK_Tab: return "Tab"
        case kVK_Delete: return "Delete"
        case kVK_ForwardDelete: return "⌦"
        case kVK_UpArrow: return "↑"
        case kVK_DownArrow: return "↓"
        case kVK_LeftArrow: return "←"
        case kVK_RightArrow: return "→"
        default:
            if let name, let scalar = name.unicodeScalars.first {
                if (0xF704...0xF726).contains(scalar.value) { return "F\(scalar.value - 0xF704 + 1)" }
                if !CharacterSet.controlCharacters.contains(scalar) && scalar.properties.generalCategory != .privateUse {
                    return name
                }
            }
            return tr("Клавиша \(code)","Key \(code)")
        }
    }

    var title: String {
        let modifiers = [(controlKey, "⌃"), (optionKey, "⌥"), (shiftKey, "⇧"), (cmdKey, "⌘")]
            .filter { mods & UInt32($0.0) != 0 }.map { $0.1 }.joined()
        return modifiers + keyName
    }

    static func failureMessage(_ status: OSStatus) -> String {
        switch Int(status) {
        case eventHotKeyExistsErr: return tr("Сочетание уже занято.","Shortcut already taken.")
        case eventHotKeyInvalidErr: return tr("macOS не принимает это сочетание.","macOS rejected this shortcut.")
        case eventNotHandledErr: return tr("Обработчик клавиш недоступен.","Keyboard handler unavailable.")
        default: return tr("Ошибка регистрации в macOS (\(status)).","macOS registration failed (\(status)).")
        }
    }
}

private final class Surface: NSView {
    var rounded = false
    override func draw(_ dirtyRect: NSRect) {
        let radius: CGFloat = rounded ? 24 : 0
        let path = NSBezierPath(roundedRect: bounds, xRadius: radius, yRadius: radius)
        NSGradient(starting: NSColor(red: 0.21, green: 0.14, blue: 0.30, alpha: 1),
                   ending: NSColor(red: 0.11, green: 0.09, blue: 0.17, alpha: 1))?.draw(in: path, angle: -22)
    }
}

private final class Pill: NSButton {
    override var intrinsicContentSize: NSSize {
        NSSize(width: max(86, super.intrinsicContentSize.width + 10), height: 32)
    }
    override func draw(_ dirtyRect: NSRect) {
        let accent = identifier?.rawValue == "primary"
        let fill = accent ? NSColor(red: 0.78, green: 0.70, blue: 1, alpha: 1) : .white.withAlphaComponent(0.13)
        (isHighlighted ? fill.blended(withFraction: 0.2, of: .black) ?? fill : fill).setFill()
        NSBezierPath(roundedRect: bounds, xRadius: 13, yRadius: 13).fill()
        let attributes: [NSAttributedString.Key: Any] = [
            .font: NSFont.systemFont(ofSize: 13, weight: .medium),
            .foregroundColor: accent ? NSColor.black : NSColor.white
        ]
        let size = title.size(withAttributes: attributes)
        title.draw(at: NSPoint(x: (bounds.width - size.width) / 2, y: (bounds.height - size.height) / 2), withAttributes: attributes)
    }
}

final class ShortcutWindow: NSWindow {
    private let heading = NSTextField(labelWithString:"")
    private let info = NSTextField(wrappingLabelWithString:"")
    var mode: ShortcutMode = .hold
    var record: (Hotkey) -> OSStatus = { _ in OSStatus(eventNotHandledErr) }
    let feedback = NSTextField(wrappingLabelWithString: "")
    let current = NSTextField(labelWithString: "")
    let change: NSButton = Pill(title: tr("Изменить","Change"), target: nil, action: nil)
    let done: NSButton = Pill(title: tr("Готово","Done"), target: nil, action: nil)
    let skip: NSButton = Pill(title: tr("Отключить","Disable"), target: nil, action: nil)
    private(set) var listening = false
    private var selected: Hotkey?
    private(set) var pending: Hotkey?

    init() {
        super.init(contentRect: NSRect(x: 0, y: 0, width: 440, height: 344),
                   styleMask: [.titled, .closable], backing: .buffered, defer: false)
        title = "Voice Dictation"
        contentView = Surface(frame: contentView!.bounds)
        appearance = NSAppearance(named: .darkAqua)
        isReleasedWhenClosed = false
        heading.font = .systemFont(ofSize: 24, weight: .semibold)
        let access = NSTextField(wrappingLabelWithString:
            tr("При первой записи понадобится микрофон. Для вставки в редакторы нужен «Универсальный доступ». Без него текст можно скопировать из истории.","First use requires microphone access. Insertion needs Accessibility. You can also copy from history."))
        access.textColor = .secondaryLabelColor
        current.font = .systemFont(ofSize: 18, weight: .medium)
        change.target = self
        change.action = #selector(listen)
        done.target = self
        done.action = #selector(confirmOrClose)
        skip.target = self
        skip.action = #selector(cancelOrDisable)
        done.identifier = .init("primary")
        current.textColor = NSColor(red: 0.80, green: 0.73, blue: 1, alpha: 1)
        for button in [change, skip, done] { button.isBordered = false }
        let row = NSStackView(views: [change, skip, done])
        row.spacing = 24
        let stack = NSStackView(views: [heading, info, current, feedback, access, row])
        stack.orientation = .vertical
        stack.alignment = .leading
        stack.spacing = 16
        stack.translatesAutoresizingMaskIntoConstraints = false
        contentView!.addSubview(stack)
        NSLayoutConstraint.activate([
            stack.leadingAnchor.constraint(equalTo: contentView!.leadingAnchor, constant: 26),
            stack.topAnchor.constraint(equalTo: contentView!.topAnchor, constant: 20),
            stack.widthAnchor.constraint(equalToConstant: 388),
            info.widthAnchor.constraint(equalTo: stack.widthAnchor),
            feedback.widthAnchor.constraint(equalTo: stack.widthAnchor),
            feedback.heightAnchor.constraint(equalToConstant: 38),
            access.widthAnchor.constraint(equalTo: stack.widthAnchor)
        ])
        center()
    }

    var clear: (() -> Void)?
    @objc private func cancelOrDisable() {
        if pending != nil { display(selected); return }
        clear?()
        close()
    }
    @objc private func confirmOrClose() {
        guard let pending else { close(); return }
        assign(pending)
    }
    @objc func listen() {
        listening = true
        feedback.stringValue = tr("Нажми клавишу или сочетание. Можно пропустить и запускать диктовку из окна.","Press a key or shortcut. You can skip this and use the main window.")
    }
    func display(_ key: Hotkey?) {
        heading.stringValue = mode.title
        info.stringValue = mode.instructions
        pending = nil
        selected = key
        done.title = tr("Готово","Done")
        skip.title = tr("Отключить","Disable")
        current.stringValue = key?.title ?? tr("Горячая клавиша не назначена","No shortcut assigned")
        change.title = key == nil ? tr("Назначить","Assign") : tr("Изменить","Change")
        change.isHidden = key == nil
        listening = key == nil
        if listening { listen() }
        else { feedback.stringValue = tr("Нажми ещё раз для проверки. Микрофон не включится.","Press again to test. The microphone stays off.") }
    }
    func showTestResult() {
        guard pending == nil else { return }
        display(selected)
        feedback.stringValue = tr("Сочетание работает. Нажми «Готово», чтобы начать пользоваться диктовкой.","Shortcut works. Click Done to start dictating.")
    }
    private func assign(_ key: Hotkey) {
        let result = record(key)
        if result == noErr {
            display(key)
        } else {
            display(selected)
            listening = true
            let hint = selected == nil ? tr("Попробуй другое.","Try another shortcut.") : tr("Прежняя клавиша сохранена.","Previous shortcut retained.")
            feedback.stringValue = Hotkey.failureMessage(result) + " " + hint
        }
    }
    override func sendEvent(_ event: NSEvent) {
        if pending != nil && event.type == .keyDown && event.keyCode == UInt16(kVK_Escape) {
            if !event.isARepeat { display(selected) }
            return
        }
        guard event.type == .keyDown, listening else { super.sendEvent(event); return }
        guard !event.isARepeat else { return }
        let key = Hotkey(event)
        if key.needsConfirmation {
            pending = key
            listening = false
            current.stringValue = tr("Назначить \(key.title)?","Assign \(key.title)?")
            feedback.stringValue = key.isPlainEscape
                ? tr("Esc будет управлять записью во всех приложениях. Отменить диктовку можно будет только в меню.","Esc controls recording globally. Use the menu to cancel.")
                : tr("Клавиша будет запускать диктовку во всех приложениях. Это может мешать набору текста.","This key starts dictation in every app and may interfere with typing.")
            change.isHidden = true
            done.title = tr("Назначить","Assign")
            skip.title = tr("Отмена","Cancel")
        } else {
            assign(key)
        }
    }
}
