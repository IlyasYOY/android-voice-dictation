import Foundation

enum Language {
    static var russian: Bool = CommandLine.arguments.contains("--exercise-ui") ||
        (UserDefaults.standard.string(forKey:"language") ?? Locale.preferredLanguages.first ?? "ru").hasPrefix("ru")
}

func tr(_ ru:String,_ en:String) -> String { Language.russian ? ru : en }
