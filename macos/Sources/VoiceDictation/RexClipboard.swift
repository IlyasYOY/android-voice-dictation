import AppKit

/// An explicitly enabled clipboard handoff. It never sends a key or targets a terminal.
struct RexClipboard {
    let pid: pid_t
    let version: Int
    static let bundle = "com.superlogical.rex"

    func copy(_ text:String,to board:NSPasteboard,activePID:pid_t?,activeBundle:String?) -> Bool {
        guard activePID == pid, activeBundle == Self.bundle, board.changeCount == version,
              !text.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty,
              !text.contains("<unk>") else {return false}
        let item = NSPasteboardItem()
        guard item.setString(text,forType:.string),
              item.setData(Data(),forType:NSPasteboard.PasteboardType("org.nspasteboard.TransientType")) else {return false}
        board.clearContents()
        return board.writeObjects([item])
    }
}
