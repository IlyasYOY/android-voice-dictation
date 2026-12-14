// Pure policy for paste-only Chrome compatibility. This type does not read or
// return editor content and is not used to collect recognition context.
enum ChromeTextInsertion {
    static func genericAutocomplete(_ purpose:String?,tag:String,type:String?) -> Bool {
        guard purpose == "on" else {return false}
        if tag == "textarea" {return type == nil}
        return tag == "input" && ["text","search"].contains(type ?? "text")
    }

    static func customComposer(tag:String,role:String,type:String?,ownEditableRoot:Bool,editable:Bool) -> Bool {
        // A confirmed in-page AX editor, not an input with unknown type.
        ["div","p"].contains(tag) && role == "AXTextArea" && type == nil && ownEditableRoot && editable
    }
}
