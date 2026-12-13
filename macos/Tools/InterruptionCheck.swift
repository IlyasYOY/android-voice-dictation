import AppKit
import AVFoundation

@main struct InterruptionCheck {
    struct LedgerSnapshot: Decodable { let entries: [Entry] }
    struct Problem: Error { let reason: String; init(_ text:String) { reason = text } }
    @MainActor static func main() async {
        do { try await exercise() }
        catch let problem as Problem { print("FAIL",problem.reason); exit(1) }
        catch { print("FAIL", (error as NSError).code); exit(1) }
    }
    @MainActor private static func exercise() async throws {
        let working = URL(fileURLWithPath:FileManager.default.currentDirectoryPath)
        let app = working.appendingPathComponent(".build/voice/Voice Dictation.app")
        let root = working.appendingPathComponent(".build/preview-check")
        let id = UUID().uuidString
        let output = root.appendingPathComponent(id)
        let storage = output.appendingPathComponent("history")
        let index = storage.appendingPathComponent("history.json")
        let fixture = working.appendingPathComponent(".build/fixtures")
        let identifier = "io.github.ilyasyoy.voicedictation.mac"
        let initial = NSRunningApplication.runningApplications(withBundleIdentifier:identifier)
        let config = NSWorkspace.OpenConfiguration()
        config.createsNewApplicationInstance = true
        config.addsToRecentItems = false
        config.arguments = ["--exercise-ui",fixture.path,root.path,id,"motion"]
        guard !FileManager.default.fileExists(atPath:output.path),
              Bundle(url:app)?.bundleIdentifier == identifier else { throw Problem("Unsafe target") }
        let process = try await NSWorkspace.shared.openApplication(at:app,configuration:config)
        let pid = process.processIdentifier
        guard pid > 0, !initial.contains(where:{$0.processIdentifier == pid}),
              process.bundleIdentifier == identifier, process.bundleURL?.standardizedFileURL.path == app.standardizedFileURL.path else {
            throw Problem("Not an isolated instance")
        }
        let suite = "io.github.ilyasyoy.voicedictation.check."+id
        defer { if process.isTerminated { UserDefaults.standard.removePersistentDomain(forName:suite) } }
        let expected = "A rainbow is a meteorological phenomenon."
        func snapshot() -> Entry? {
            guard let data = try? Data(contentsOf:index),
                  let ledger = try? JSONDecoder().decode(LedgerSnapshot.self,from:data),
                  ledger.entries.count == 1 else {return nil}
            return ledger.entries[0]
        }
        for _ in 0..<600 {
            try await Task.sleep(for:.milliseconds(40))
            if process.isTerminated { throw Problem("Process exited before edit") }
            guard let item = snapshot(),item.status == "editing",item.text == expected,item.processed == nil else {continue}
            // Only the fresh synthetic session may receive a normal Quit.
            guard process.bundleURL?.standardizedFileURL.path == app.standardizedFileURL.path,
                  !initial.contains(where:{$0.processIdentifier == pid}), !process.isTerminated,process.terminate() else {
                throw Problem("Could not quit isolated app")
            }
            for _ in 0..<120 {
                try await Task.sleep(for:.milliseconds(50))
                if process.isTerminated {break}
            }
            guard process.isTerminated,let persisted = snapshot(),persisted.id == item.id,
                  persisted.status == "editing",persisted.text == expected, persisted.processed == nil else {
                throw Problem("Edit interruption not established")
            }
            let history = try History(location:storage)
            guard history.rows.count == 1,let recovered = history.rows.first,recovered.id == item.id,
                  recovered.status == "interrupted",recovered.result == expected,
                  recovered.processed == nil,snapshot()?.status == "interrupted" else {
                throw Problem("Original or state not recovered")
            }
            let before = try Data(contentsOf:fixture.appendingPathComponent("en.m4a"))
            let after = try Data(contentsOf:history.audio(recovered.id))
            guard after == before else {throw Problem("Audio not preserved")}
            let again = try History(location:storage)
            guard again.rows.count == 1,again.rows[0].result == expected,
                  again.rows[0].status == "interrupted" else {throw Problem("Second open changed state")}
            print("PASS isolated app quit during mock edit, durable original, byte-identical M4A, two history opens")
            print("Fixture directory",id)
            return
        }
        throw Problem("Did not observe editing")
    }
}
