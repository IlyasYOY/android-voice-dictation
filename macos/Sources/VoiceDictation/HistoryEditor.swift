import AppKit
import SwiftUI

/// A document-sized editor. The history list owns scrolling, including wheel events over text.
struct HistoryEditor: NSViewRepresentable {
    @Binding var text: String
    @Environment(\.isEnabled) private var enabled

    init(text: Binding<String>) { _text = text }

    final class Coordinator: NSObject, NSTextViewDelegate {
        var text: Binding<String>
        init(_ text: Binding<String>) { self.text = text }

        func textDidChange(_ notification: Notification) {
            guard let view = notification.object as? NSTextView else { return }
            text.wrappedValue = view.string
            view.invalidateIntrinsicContentSize()
        }
    }

    func makeCoordinator() -> Coordinator { Coordinator($text) }

    func makeNSView(context: Context) -> NSTextView {
        let view = NSTextView()
        view.isRichText = false
        view.allowsUndo = true
        view.isHorizontallyResizable = false
        view.isVerticallyResizable = false
        view.textContainerInset = NSSize(width:0, height:4)
        view.textContainer?.containerSize = NSSize(width:0, height:CGFloat.greatestFiniteMagnitude)
        view.textContainer?.widthTracksTextView = true
        view.textContainer?.heightTracksTextView = false
        view.layoutManager?.usesFontLeading = true
        view.font = NSFont.preferredFont(forTextStyle:.body, options:[:])
        view.delegate = context.coordinator
        return view
    }

    func updateNSView(_ view: NSTextView, context: Context) {
        context.coordinator.text = $text
        view.isEditable = enabled
        // Replacing the string on unrelated updates (including Copy) would reset the selection.
        guard view.string != text, !view.hasMarkedText() else { return }
        view.string = text
        view.invalidateIntrinsicContentSize()
    }

    func sizeThatFits(_ proposal: ProposedViewSize, nsView view: NSTextView, context: Context) -> CGSize? {
        guard let width = proposal.width, width.isFinite, width > 0,
              let source = view.textStorage, let container = view.textContainer else { return nil }
        let inset = view.textContainerInset
        // SwiftUI can propose several widths. Measure without resizing the live text container.
        let storage = NSTextStorage(attributedString:source)
        let layout = NSLayoutManager()
        let box = NSTextContainer(containerSize:NSSize(width:max(1,width - 2 * inset.width),
                                                      height:CGFloat.greatestFiniteMagnitude))
        box.lineFragmentPadding = container.lineFragmentPadding
        storage.addLayoutManager(layout)
        layout.addTextContainer(box)
        layout.ensureLayout(for:box)
        // TextKit reserves an extra line for the insertion point after a final newline.
        let bottom = max(layout.usedRect(for:box).maxY, layout.extraLineFragmentRect.maxY)
        return CGSize(width:width, height:max(90, ceil(bottom + 2 * inset.height)))
    }
}
