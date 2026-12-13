import AVFoundation
import Foundation

struct Revision: Codable {
    let source: String?
    let text: String
    let processed: String?
    let manual: String?
    let model: String?
}

struct Entry: Codable, Identifiable {
    let id: UUID
    let date: Date
    var text: String?
    var source: String?
    var recognitionMS: Int?
    var fallback: Bool?
    var duration: Double?
    var processed: String?
    var editingMS: Int?
    var model: String?
    var manual: String?
    var status: String?
    var prior: [Revision]?
    var result: String? { manual ?? processed ?? text }
    mutating func snapshot() {
        guard let text else { return }
        var versions = prior ?? []
        versions.insert(Revision(source:source,text:text,processed:processed,manual:manual,model:model),at:0)
        prior = versions
    }
}

final class History {
    private struct Ledger: Codable {
        var entries: [Entry]
        var removed: [UUID]
        var capture: Entry?
    }
    let location: URL
    private var index: URL { location.appendingPathComponent("history.json") }
    private var ledger = Ledger(entries:[],removed:[])
    var rows: [Entry] { ledger.entries }
    var limit = 100
    init(location: URL) throws {
        self.location = location
        try FileManager.default.createDirectory(at:location,withIntermediateDirectories:true,attributes:[.posixPermissions:0o700])
        guard FileManager.default.fileExists(atPath:index.path) else { return }
        let bytes = try Data(contentsOf:index)
        if let legacy = try? JSONDecoder().decode([Entry].self,from:bytes) { ledger.entries = legacy }
        else { ledger = try JSONDecoder().decode(Ledger.self,from:bytes) }
        var next = ledger
        var changed = false
        if var interrupted = next.capture {
            interrupted.status = "interrupted"
            next.entries.insert(interrupted,at:0)
            next.capture = nil
            changed = true
        }
        for i in next.entries.indices where ["working","editing"].contains(next.entries[i].status ?? "") {
            next.entries[i].status = "interrupted"
            changed = true
        }
        for i in next.entries.indices where next.entries[i].status == "interrupted" {
            if let duration = try? AudioRecovery.restore(audio(next.entries[i].id)) {
                next.entries[i].duration = duration
                changed = true
            }
        }
        if changed || !next.removed.isEmpty { try commit(next) }
    }
    func audio(_ id:UUID) -> URL { location.appendingPathComponent(id.uuidString+".m4a") }
    private func commit(_ next:Ledger) throws {
        try JSONEncoder().encode(next).write(to:index,options:.atomic)
        ledger = next
        // Commit tombstones first. A crash or failed unlink only leaves cleanup for next launch.
        ledger.removed = next.removed.filter { id in
            guard !next.entries.contains(where:{ $0.id == id }), next.capture?.id != id else { return false }
            let paths = AudioRecovery.files(audio(id))
            for path in paths { try? FileManager.default.removeItem(at:path) }
            return paths.contains { FileManager.default.fileExists(atPath:$0.path) }
        }
        if ledger.removed.count != next.removed.count { try? JSONEncoder().encode(ledger).write(to:index,options:.atomic) }
    }
    func begin(_ entry:Entry) throws {
        guard ledger.capture == nil else { throw CocoaError(.fileWriteUnknown) }
        var next = ledger
        next.capture = entry
        try commit(next)
    }
    func delete(_ id:UUID) throws {
        var next = ledger
        guard next.capture?.id == id || rows.contains(where:{ $0.id == id }) else { return }
        if next.capture?.id == id { next.capture = nil }
        next.entries.removeAll { $0.id == id }
        next.removed.append(id)
        try commit(next)
    }
    func save(_ entry:Entry) throws {
        var next = ledger
        if next.capture?.id == entry.id { next.capture = nil }
        if let i = next.entries.firstIndex(where:{ $0.id == entry.id }) {
            next.entries[i] = entry
        } else {
            next.entries.append(entry)
            next.entries.sort { $0.date > $1.date }
            let cap = max(1,limit)
            next.removed.append(contentsOf:next.entries.dropFirst(cap).map(\.id))
            next.entries = Array(next.entries.prefix(cap))
        }
        try commit(next)
    }
}
