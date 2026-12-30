import Foundation

/** The parts of an answer in Markdown. What is inside each line stays as it is, for AttributedString. */
public enum Block: Equatable, Sendable {
    case paragraph(String)
    case heading(String)
    case item(String, marker: String, level: Int)
    case code(String)
    case table([[String]])
    case rule

    public static func parse(_ text: String) -> [Block] {
        var blocks: [Block] = [], paragraph: [String] = []
        let lines = text.components(separatedBy: "\n")
        var index = 0

        func endParagraph() {
            if !paragraph.isEmpty { blocks.append(.paragraph(paragraph.joined(separator: "\n"))) }
            paragraph = []
        }
        func isTableRule(_ line: String) -> Bool { line.contains("|") && line.contains("-") && line.allSatisfy { " \t|:-".contains($0) } }

        while index < lines.count {
            let line = lines[index], trimmed = line.trimmingCharacters(in: .whitespaces)
            index += 1
            if trimmed.hasPrefix("```") {
                endParagraph()
                var code: [String] = []
                while index < lines.count, !lines[index].trimmingCharacters(in: .whitespaces).hasPrefix("```") { code.append(lines[index]); index += 1 }
                index += 1
                blocks.append(.code(code.joined(separator: "\n")))
            } else if trimmed.isEmpty {
                endParagraph()
            } else if let heading = heading(trimmed) {
                endParagraph()
                blocks.append(.heading(heading))
            } else if trimmed.count >= 3, let mark = trimmed.first, "-*_".contains(mark), trimmed.allSatisfy({ $0 == mark || $0 == " " }) {
                endParagraph()
                blocks.append(.rule)
            } else if trimmed.contains("|"), index < lines.count, isTableRule(lines[index]) {
                endParagraph()
                var rows = [cells(trimmed)]
                index += 1
                while index < lines.count, lines[index].contains("|") { rows.append(cells(lines[index])); index += 1 }
                blocks.append(.table(rows))
            } else if let item = item(line) {
                endParagraph()
                blocks.append(item)
            } else {
                paragraph.append(trimmed)
            }
        }
        endParagraph()
        return blocks
    }

    private static func heading(_ line: String) -> String? {
        let marks = line.prefix { $0 == "#" }
        guard (1...6).contains(marks.count), line.dropFirst(marks.count).first == " " else { return nil }
        return line.dropFirst(marks.count).trimmingCharacters(in: .whitespaces)
    }

    private static func item(_ line: String) -> Block? {
        let indent = line.prefix { $0 == " " || $0 == "\t" }
        let rest = line.dropFirst(indent.count)
        let level = indent.reduce(0) { $0 + ($1 == "\t" ? 2 : 1) } / 2
        if let first = rest.first, "-*•".contains(first), rest.dropFirst().first == " " {
            return .item(rest.dropFirst(2).trimmingCharacters(in: .whitespaces), marker: "•", level: level)
        }
        let digits = rest.prefix { $0.isASCII && $0.isNumber }
        let after = rest.dropFirst(digits.count)
        guard (1...4).contains(digits.count), let dot = after.first, ".)".contains(dot), after.dropFirst().first == " " else { return nil }
        return .item(after.dropFirst(2).trimmingCharacters(in: .whitespaces), marker: "\(digits).", level: level)
    }

    private static func cells(_ line: String) -> [String] {
        var row = line.trimmingCharacters(in: .whitespaces)[...]
        if row.hasPrefix("|") { row = row.dropFirst() }
        if row.hasSuffix("|") { row = row.dropLast() }
        return row.split(separator: "|", omittingEmptySubsequences: false).map { $0.trimmingCharacters(in: .whitespaces) }
    }
}
