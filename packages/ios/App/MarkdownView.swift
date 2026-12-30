import OdinCore
import SwiftUI

struct MarkdownView: View {
    let text: String

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            ForEach(Array(Block.parse(text).enumerated()), id: \.offset) { view(of: $1) }
        }
        .textSelection(.enabled)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder
    private func view(of block: Block) -> some View {
        switch block {
        case let .paragraph(text): Text(inline(text))
        case let .heading(text): Text(inline(text)).font(.title3.bold()).accessibilityAddTraits(.isHeader)
        case let .item(text, marker, level):
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Text(marker).foregroundStyle(Look.ice)
                Text(inline(text))
            }
            .padding(.leading, CGFloat(level) * 18)
        case let .code(code):
            ScrollView(.horizontal) { Text(code).font(.callout.monospaced()).padding(12) }
                .background(Look.panel, in: .rect(cornerRadius: 12))
        case let .table(rows):
            ScrollView(.horizontal) {
                Grid(alignment: .topLeading, horizontalSpacing: 16, verticalSpacing: 8) {
                    ForEach(Array(rows.enumerated()), id: \.offset) { index, row in
                        GridRow {
                            ForEach(Array(row.enumerated()), id: \.offset) { Text(inline($1)).fontWeight(index == 0 ? .bold : nil).frame(maxWidth: 220, alignment: .leading) }
                        }
                        if index == 0 { Divider().gridCellUnsizedAxes(.horizontal) }
                    }
                }
                .padding(12)
            }
            .background(Look.panel, in: .rect(cornerRadius: 12))
        case .rule: Divider()
        }
    }

    private func inline(_ text: String) -> AttributedString {
        (try? AttributedString(markdown: text, options: .init(interpretedSyntax: .inlineOnlyPreservingWhitespace))) ?? AttributedString(text)
    }
}
