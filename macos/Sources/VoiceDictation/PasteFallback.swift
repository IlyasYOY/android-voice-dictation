// Pure eligibility policy; an Accessibility range and original focus are
// independently required. No editor text is read by this fallback.
enum PasteFallback {
    static func accepts(bundle:String,role:String,subrole:String,protected:Bool,composing:Bool,
                        editable:Bool,inWebPage:Bool,tag:String,attributes:[String:String]) -> Bool {
        let noGenericTerminal = ["com.superlogical.rex","com.apple.Terminal","com.googlecode.iterm2",
                                 "com.mitchellh.ghostty","com.github.wez.wezterm","dev.warp.Warp-Stable"]
        guard !noGenericTerminal.contains(bundle),editable,!protected,!composing,
              !subrole.localizedCaseInsensitiveContains("secure"),
              !subrole.localizedCaseInsensitiveContains("password"),
              ["AXTextArea","AXTextField"].contains(role) else { return false }
        let completion = attributes["autocomplete"] ?? ""
        guard ["","off","on"].contains(completion),
              !["numeric","decimal","tel"].contains(attributes["inputmode"] ?? ""),
              attributes["readonly"] == nil, attributes["disabled"] == nil,
              attributes["contenteditable"] != "false" else { return false }
        if !inWebPage { return tag.isEmpty && attributes.isEmpty }
        let type = attributes["type"] ?? ""
        if tag == "input" { return role == "AXTextField" && ["","text","search"].contains(type) }
        if tag == "textarea" { return role == "AXTextArea" && type.isEmpty }
        return role == "AXTextArea" && ["div","p",""].contains(tag) &&
            type.isEmpty && attributes["contenteditable"] == "true"
    }
}
