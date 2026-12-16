import AppKit
import SwiftUI

// Offscreen, synthetic self-test. Keep the actual button action and the process-private pasteboard.
final class HistoryProbe {
    weak var card: NSView?
    var press: (() -> Void)?
    struct Marker: NSViewRepresentable {
        let probe: HistoryProbe
        func makeNSView(context: Context) -> NSView {
            let view = NSView()
            probe.card = view
            return view
        }
        func updateNSView(_ view: NSView, context: Context) {}
    }
    struct CopyStyle: PrimitiveButtonStyle {
        let probe: HistoryProbe
        func makeBody(configuration: Configuration) -> some View {
            probe.press = { configuration.trigger() }
            return Button(configuration)
        }
    }
}

@MainActor func checkHistoryLayout() throws {
    _ = NSApplication.shared
    let tmp = FileManager.default.temporaryDirectory
    let check = try UICheck(fixtures:tmp, output:tmp, id:UUID(), restart:false)
    let probe = HistoryProbe()
    check.historyProbe = probe
    defer {
        probe.press = nil
        check.pasteboard.releaseGlobally()
        check.defaults.removePersistentDomain(forName:check.suite)
        try? FileManager.default.removeItem(at:check.output)
    }
    let app = DictationApp(check:check)
    app.dot.panel.alphaValue = 0
    app.dot.connect(app)
    let store = try History(location:check.storage)
    app.history = store
    let edits = String(repeating:"A long synthetic sentence that wraps onto several lines. Текст 🦋 для проверки. ", count:18) + "\n"
    let row = Entry(id:UUID(), date:Date(), text:"Original synthetic text", manual:edits)
    try store.save(row)
    app.pane = 1
    app.expanded.insert(row.id)
    app.rebuildMenu()
    let window = NSWindow(contentRect:NSRect(x:0,y:0,width:460,height:480), styleMask:.borderless, backing:.buffered, defer:false)
    let host = NSHostingView(rootView:Home(app:app))
    host.sizingOptions = []
    window.contentView = host
    func settle(_ time:TimeInterval = 0.2) {
        host.layoutSubtreeIfNeeded()
        RunLoop.main.run(until:Date().addingTimeInterval(time))
        host.layoutSubtreeIfNeeded()
    }
    func editor(_ root:NSView) -> NSTextView? {
        if let text = root as? NSTextView, text.string == edits { return text }
        for child in root.subviews { if let found = editor(child) { return found } }
        return nil
    }
    func measure(_ stage:String) {
        guard let card = probe.card, let scroll = card.enclosingScrollView, let view = editor(host) else {
            preconditionFailure("Missing expanded card, outer list or editor at \(stage)")
        }
        let field = view.enclosingScrollView === scroll ? view as NSView : view.enclosingScrollView! as NSView
        print("History \(stage) field=\(field.frame.size) card=\(card.frame.size) list=\(scroll.contentView.bounds.origin)")
    }
    settle()
    measure("before")
    guard let press = probe.press else { preconditionFailure("Missing card Copy") }
    press()
    settle()
    measure("card during")
    precondition(check.pasteboard.string(forType:.string) == edits && app.dot.phase == .notice)
    settle(3.4)
    measure("card after")
    precondition(app.dot.phase == .idle)
    let menu = app.actions?.items.compactMap { $0.submenu }.flatMap { $0.items }.compactMap { $0.submenu }.first
    guard let menu, let index = menu.items.firstIndex(where:{ $0.title == tr("Скопировать текст","Copy text") }) else {
        preconditionFailure("Missing history menu Copy")
    }
    check.pasteboard.clearContents()
    menu.performActionForItem(at:index)
    settle()
    measure("menu during")
    precondition(check.pasteboard.string(forType:.string) == edits && app.dot.phase == .notice)
    settle(3.4)
    measure("menu after")
    precondition(app.dot.phase == .idle)
    window.setContentSize(NSSize(width:700,height:480))
    settle()
    measure("resized")
}
