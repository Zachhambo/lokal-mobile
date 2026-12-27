import Foundation

private let kBuiltInArtists: [String] = [
    "crosby, stills, nash & young",
    "crosby, stills & nash",
    "emerson, lake & palmer",
    "earth, wind & fire",
    "tyler, the creator",
    "simon & garfunkel",
    "syd barrett",
    "pete & bas",
    "pe & ne",
    "ac/dc"
].sorted { $0.count > $1.count }

private let kBuiltInArtistPatterns: [(String, NSRegularExpression)] = kBuiltInArtists.compactMap { name in
    let escaped = NSRegularExpression.escapedPattern(for: name)
    guard let re = try? NSRegularExpression(pattern: "(?<![\\p{L}\\p{N}])\(escaped)(?![\\p{L}\\p{N}])", options: [.caseInsensitive]) else {
        return nil
    }
    return (name, re)
}

private let kVersionKinds: [String] = [
    "drum and bass", "drum & bass", "bass boosted", "drum n bass", "future bass",
    "jersey club", "bassboosted", "deep house", "tech house", "uk garage",
    "instrumental", "remastered", "orchestral", "electronic", "breakbeat",
    "hardstyle", "hardcore", "nightcore", "brazilian", "synthwave",
    "cinematic", "reggaeton", "acoustic", "extended", "official",
    "original", "remaster", "hyperpop", "amapiano", "festival",
    "hip-hop", "hip hop", "bootleg", "dubstep", "electro",
    "ambient", "russian", "english", "speed up", "sped up",
    "mashup", "techno", "slowed", "reverb", "trance",
    "jungle", "garage", "remake", "radio", "short",
    "house", "phonk", "drill", "lo-fi", "piano",
    "metal", "chill", "club", "edit", "long",
    "live", "trap", "lofi", "jazz", "rock",
    "funk", "rave", "punk", "epic", "bass",
    "vip", "dub", "dnb", "d&b", "edm",
    "pop", "rap", "emo", "8d"
]

private let kKindPattern = (kVersionKinds.map { NSRegularExpression.escapedPattern(for: $0) } + ["\\d{4}"]).joined(separator: "|")
private let kKindList = "(?:\(kKindPattern))(?:[\\s+&/-]+(?:\(kKindPattern)))*"
private let kNotAnArtistRegex = try? NSRegularExpression(pattern: "^\(kKindList)(?:\\s+(?:edit|mix|version))?$", options: [.caseInsensitive])
private let kNotACreditRegex = try? NSRegularExpression(pattern: "^(?:\(kKindList)\\s+)?(?:remix|cover|mix|edit|version|rework|flip)$|^\(kKindList)$", options: [.caseInsensitive])
private let kRoleBeforeRegex = try? NSRegularExpression(pattern: "^(?:feat\\.?|ft\\.?|featuring|remix(?:ed)?(?:\\s+by)?|prod\\.?(?:\\s+by)?|produced\\s+by|instr\\.?(?:\\s+by)?)\\s+(.+)$", options: [.caseInsensitive])
private let kRoleAfterRegex = try? NSRegularExpression(pattern: "^(.+?)\\s+(?:remix|prod\\.?|instr\\.?)$", options: [.caseInsensitive])
private let kBracketRegex = try? NSRegularExpression(pattern: "\\s*[(\\[]([^()\\[\\]]+?)[)\\]]")
private let kBareRolesRegex = try? NSRegularExpression(pattern: "\\s+(?:feat\\.?|ft\\.?|featuring|remixed\\s+by|remix(?:ed)?|produced\\s+by|prod\\.?(?:\\s+by)?|instr\\.?(?:\\s+by)?)\\s+", options: [.caseInsensitive])
private let kListSepRegex = try? NSRegularExpression(pattern: "\\s*[;/\\\\]\\s*", options: [.caseInsensitive])
private let kSmartCommaRegex = try? NSRegularExpression(pattern: "\\s*,(?!\\s*(?:\\d|(?:the|and|of|a|an)\\b))\\s*", options: [.caseInsensitive])
private let kJoinerRegex = try? NSRegularExpression(pattern: "\\s+(?:&|x|vs\\.?)\\s+", options: [.caseInsensitive])

private let kMaxSplitCacheSize = 4096
private let kSplitCacheLock = NSLock()
private var kSplitCache: [String: [String]] = [:]

private func splitWithRegex(_ text: String, regex: NSRegularExpression?, keepIfTiny: Bool = false) -> [String] {
    guard let re = regex else { return [text] }
    let ns = text as NSString
    let matches = re.matches(in: text, range: NSRange(location: 0, length: ns.length))
    if matches.isEmpty { return [text] }
    var parts: [String] = []
    var cursor = 0
    for m in matches {
        let len = m.range.location - cursor
        if len >= 0 {
            parts.append(ns.substring(with: NSRange(location: cursor, length: len)))
        }
        cursor = m.range.location + m.range.length
    }
    if cursor <= ns.length {
        parts.append(ns.substring(from: cursor))
    }
    if keepIfTiny && parts.contains(where: { $0.trimmingCharacters(in: .whitespaces).count < 2 }) {
        return [text]
    }
    return parts
}

/// 1:1 port of Flutter's `splitArtistCredits` (`lib/core/utils/artist_credits.dart`).
/// Splits multi-artist credits safely while preserving names like "Tyler, the Creator",
/// "Earth, Wind & Fire", and "AC/DC".
func splitArtistCredits(_ raw: String?, keepNames: [String] = []) -> [String] {
    guard let raw else { return [] }
    let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
    if trimmed.isEmpty { return [] }

    if keepNames.isEmpty {
        kSplitCacheLock.lock()
        let cached = kSplitCache[trimmed]
        kSplitCacheLock.unlock()
        if let cached { return cached }
    }

    var work = trimmed
    let workLower = work.lowercased()
    var restored: [String] = []

    for (name, re) in kBuiltInArtistPatterns {
        if !workLower.contains(name) { continue }
        let ns = work as NSString
        let matches = re.matches(in: work, range: NSRange(location: 0, length: ns.length))
        if !matches.isEmpty {
            let mutable = NSMutableString(string: work)
            for m in matches.reversed() {
                let idx = restored.count
                restored.append(ns.substring(with: m.range))
                mutable.replaceCharacters(in: m.range, with: "\u{E000}\(idx)\u{E001}")
            }
            work = mutable as String
        }
    }

    if !keepNames.isEmpty {
        let extra = Array(Set(keepNames.map { $0.trimmingCharacters(in: .whitespaces).lowercased() }.filter { !$0.isEmpty && !kBuiltInArtists.contains($0) }))
            .sorted { $0.count > $1.count }
        for name in extra {
            if !workLower.contains(name) { continue }
            let escaped = NSRegularExpression.escapedPattern(for: name)
            guard let re = try? NSRegularExpression(pattern: "(?<![\\p{L}\\p{N}])\(escaped)(?![\\p{L}\\p{N}])", options: [.caseInsensitive]) else { continue }
            let ns = work as NSString
            let matches = re.matches(in: work, range: NSRange(location: 0, length: ns.length))
            if !matches.isEmpty {
                let mutable = NSMutableString(string: work)
                for m in matches.reversed() {
                    let idx = restored.count
                    restored.append(ns.substring(with: m.range))
                    mutable.replaceCharacters(in: m.range, with: "\u{E000}\(idx)\u{E001}")
                }
                work = mutable as String
            }
        }
    }

    var featured: [String] = []
    if let bracketRe = kBracketRegex, work.contains("(") || work.contains("[") {
        let mutable = NSMutableString(string: work)
        let matches = bracketRe.matches(in: work, range: NSRange(location: 0, length: mutable.length))
        for m in matches.reversed() {
            let inner = (work as NSString).substring(with: m.range(at: 1)).trimmingCharacters(in: .whitespaces)
            let innerRange = NSRange(location: 0, length: (inner as NSString).length)
            var extracted: String? = nil
            if let r1 = kRoleBeforeRegex?.firstMatch(in: inner, range: innerRange) {
                extracted = (inner as NSString).substring(with: r1.range(at: 1)).trimmingCharacters(in: .whitespaces)
            } else if let r2 = kRoleAfterRegex?.firstMatch(in: inner, range: innerRange) {
                extracted = (inner as NSString).substring(with: r2.range(at: 1)).trimmingCharacters(in: .whitespaces)
            }
            if let ex = extracted, !ex.isEmpty {
                let exRange = NSRange(location: 0, length: (ex as NSString).length)
                let isNoise = (kNotAnArtistRegex?.firstMatch(in: ex, range: exRange) != nil)
                if !isNoise {
                    featured.insert(ex, at: 0)
                    mutable.replaceCharacters(in: m.range, with: " ")
                    continue
                }
            }
            if kNotACreditRegex?.firstMatch(in: inner, range: innerRange) != nil {
                mutable.replaceCharacters(in: m.range, with: " ")
            }
        }
        work = mutable as String
    }

    let bareSeeds = splitWithRegex(work, regex: kBareRolesRegex)
    var result: [String] = []
    var seen = Set<String>()
    for seed in bareSeeds + featured {
        for p1 in splitWithRegex(seed, regex: kListSepRegex, keepIfTiny: true) {
            for p2 in splitWithRegex(p1, regex: kSmartCommaRegex) {
                for p3 in splitWithRegex(p2, regex: kJoinerRegex, keepIfTiny: true) {
                    var name = p3
                    for (idx, orig) in restored.enumerated() {
                        name = name.replacingOccurrences(of: "\u{E000}\(idx)\u{E001}", with: orig)
                    }
                    let clean = name.trimmingCharacters(in: .whitespacesAndNewlines)
                    if !clean.isEmpty && seen.insert(clean).inserted {
                        result.append(clean)
                    }
                }
            }
        }
    }

    if keepNames.isEmpty {
        kSplitCacheLock.lock()
        if kSplitCache.count >= kMaxSplitCacheSize {
            kSplitCache.removeAll(keepingCapacity: true)
        }
        kSplitCache[trimmed] = result
        kSplitCacheLock.unlock()
    }
    return result
}
