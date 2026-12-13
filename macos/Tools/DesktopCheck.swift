import AppKit
import Carbon
import ApplicationServices

// This driver only targets an isolated --exercise-ui desktop process and its own Dock item.
let folder = URL(fileURLWithPath:CommandLine.arguments[1])
let bundle = URL(fileURLWithPath:CommandLine.arguments[2]).resolvingSymlinksInPath()
func waitFor(_ name:String) -> Int32 {
    for _ in 0..<160 {
        if let text = try? String(contentsOf:folder.appendingPathComponent(name),encoding:.utf8),
           let pid = Int32(text),pid > 0 { return pid }
        Thread.sleep(forTimeInterval:0.1)
    }
    print("Timeout:",name)
    exit(2)
}
let pid = waitFor("ready")
guard let app = NSRunningApplication(processIdentifier:pid),
      app.bundleIdentifier == "io.github.ilyasyoy.voicedictation.mac",
      app.bundleURL?.resolvingSymlinksInPath().path == bundle.path,
      app.activationPolicy == .regular,
      CGPreflightPostEventAccess(),AXIsProcessTrusted() else { print("Desktop driver unavailable"); exit(3) }
func keyEvent(_ down:Bool) {
    let key = CGEvent(keyboardEventSource:nil,virtualKey:CGKeyCode(kVK_ANSI_J),keyDown:down)!
    key.flags = [.maskCommand,.maskAlternate,.maskControl,.maskShift]
    key.post(tap:.cghidEventTap)
}
for _ in 0..<50 {
    if app.isTerminated || NSWorkspace.shared.frontmostApplication?.processIdentifier == pid { break }
    Thread.sleep(forTimeInterval:0.1)
}
guard !app.isTerminated,NSWorkspace.shared.frontmostApplication?.processIdentifier == pid else { print("Lost fixture focus before key down"); exit(4) }
let toggle = CommandLine.arguments.last == "desktop-toggle"
keyEvent(true)
if toggle {
    Thread.sleep(forTimeInterval:0.08)
    keyEvent(false)
    guard waitFor("latched") == pid, !app.isTerminated,
          NSWorkspace.shared.frontmostApplication?.processIdentifier == pid else { exit(5) }
    keyEvent(true)
    Thread.sleep(forTimeInterval:0.08)
    keyEvent(false)
} else {
    Thread.sleep(forTimeInterval:1.0)
    let started = FileManager.default.fileExists(atPath:folder.appendingPathComponent("recording").path)
    let premature = FileManager.default.fileExists(atPath:folder.appendingPathComponent("closed").path)
    keyEvent(false)
    guard started,!premature,waitFor("recording") == pid else { exit(5) }
}
guard waitFor("closed") == pid else { exit(6) }
func read(_ element:AXUIElement,_ name:String) -> AnyObject? {
    var value:CFTypeRef?
    guard AXUIElementCopyAttributeValue(element,name as CFString,&value) == .success else { return nil }
    return value
}
guard let dock = NSRunningApplication.runningApplications(withBundleIdentifier:"com.apple.dock").first,
      let children = read(AXUIElementCreateApplication(dock.processIdentifier),kAXChildrenAttribute) as? [AXUIElement] else { exit(7) }
for child in children where read(child,kAXRoleAttribute) as? String == kAXListRole {
    for item in (read(child,kAXChildrenAttribute) as? [AXUIElement]) ?? [] {
        guard read(item,kAXSubroleAttribute) as? String == "AXApplicationDockItem",
              read(item,kAXTitleAttribute) as? String == "Voice Dictation",
              let url = read(item,kAXURLAttribute) as? URL,
              url.resolvingSymlinksInPath().path == bundle.path,!app.isTerminated else { continue }
        guard AXUIElementPerformAction(item,kAXPressAction as CFString) == .success else { exit(8) }
        guard waitFor("reopened") == pid else { exit(9) }
        print(toggle ? "PASS two OS presses, recording across release and Dock reopen" : "PASS single OS key down, hold, release and AXPress on exact Dock item")
        exit(0)
    }
}
print("No matching Dock item")
exit(10)
