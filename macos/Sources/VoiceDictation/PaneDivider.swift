import SwiftUI

struct PaneDivider: NSViewRepresentable {
    static let initial = 0.43
    static let hitWidth: CGFloat = 12
    static let minLeft: CGFloat = 280
    static let minRight: CGFloat = 380

    // Clamping on display keeps the user's preferred split through a narrow resize.
    static func position(in width: CGFloat, fraction: Double) -> CGFloat {
        min(width - minRight, max(minLeft, (width * fraction).rounded()))
    }

    let position: CGFloat
    let width: CGFloat
    let resize: (Double, Bool) -> Void

    func move(to x: CGFloat, commit: Bool) {
        resize(Self.position(in:width,fraction:x/width) / width, commit)
    }

    func makeNSView(context: Context) -> Handle {
        let handle = Handle()
        handle.setAccessibilityElement(true)
        handle.setAccessibilityRole(.splitter)
        handle.setAccessibilityOrientation(.vertical)
        handle.setAccessibilityLabel(tr("Ширина панели диктовки","Dictation pane width"))
        handle.toolTip = tr("Потяни, чтобы изменить ширину. Двойной щелчок вернёт исходные размеры.",
                            "Drag to resize. Double-click to restore the default widths.")
        return handle
    }

    func updateNSView(_ handle: Handle, context: Context) {
        handle.divider = self
        handle.setAccessibilityValue(Int(position))
        handle.setAccessibilityMinValue(Self.minLeft)
        handle.setAccessibilityMaxValue(width - Self.minRight)
    }

    final class Handle: NSView {
        var divider: PaneDivider!
        private var grabOffset: CGFloat?
        private var dragged = false
        override var mouseDownCanMoveWindow: Bool { false }
        override func acceptsFirstMouse(for event: NSEvent?) -> Bool { true }
        override func resetCursorRects() {
            addCursorRect(bounds, cursor: .resizeLeftRight)
        }
        override func draw(_ dirtyRect: NSRect) {
            NSColor.separatorColor.setFill()
            NSRect(x:bounds.midX-0.5,y:0,width:1,height:bounds.height).fill()
            let color = grabOffset == nil ? NSColor.tertiaryLabelColor : NSColor.controlAccentColor
            color.setFill()
            NSBezierPath(roundedRect:NSRect(x:bounds.midX-1.5,y:bounds.midY-16,width:3,height:32),
                         xRadius:1.5,yRadius:1.5).fill()
        }
        override func mouseDown(with event: NSEvent) {
            if event.clickCount == 2 {
                divider.resize(PaneDivider.initial, true)
                return
            }
            dragged = false
            grabOffset = event.locationInWindow.x - divider.position
            needsDisplay = true
        }
        override func mouseDragged(with event: NSEvent) {
            guard let grabOffset else { return }
            dragged = true
            divider.move(to:event.locationInWindow.x - grabOffset, commit:false)
        }
        override func mouseUp(with event: NSEvent) {
            guard let grabOffset else { return }
            self.grabOffset = nil
            needsDisplay = true
            guard dragged else { return }
            let x = event.locationInWindow.x - grabOffset
            divider.move(to:x, commit:true)
        }
        override func accessibilityPerformIncrement() -> Bool {
            divider.move(to:divider.position + 20, commit:true)
            return true
        }
        override func accessibilityPerformDecrement() -> Bool {
            divider.move(to:divider.position - 20, commit:true)
            return true
        }
    }
}
