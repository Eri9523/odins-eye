import OdinCore
import SwiftUI

/** The messages of a talk. */
struct TalkView: View {
    let session: Session
    let openPage: (Attachment) -> Void
    private var talk: Talk { session.talk }

    var body: some View {
        ScrollViewReader { reader in
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    if talk.isEmpty { greeting }
                    ForEach(talk.items) { MessageView(message: $0.message, openPage: openPage) }
                    if let choice, !talk.isWorking { ChoiceView(choice: choice, choose: session.choose) }
                    if !talk.progress.unfinished.isEmpty { MarkdownView(text: talk.progress.unfinished) }
                    if !talk.progress.steps.isEmpty { StepsView(steps: talk.progress.steps, current: talk.progress.current) }
                    if talk.isWorking { Label { Text(doing) } icon: { ProgressView() }.foregroundStyle(Look.soft) }
                    if let notice = talk.notice ?? (session.isOffline ? .offline : nil) { Text(notice.text).foregroundStyle(notice == .signedIn ? Look.ice : Look.bad) }
                    Color.clear.frame(height: 1).id("end")
                }
                .padding(16)
            }
            .defaultScrollAnchor(.bottom)
            .scrollDismissesKeyboard(.interactively)
            .onChange(of: talk.items.count) {
                if talk.items.last?.message.role == .user { reader.scrollTo("end", anchor: .bottom) }
            }
        }
        .id(talk.id)
    }

    private var greeting: some View {
        VStack(spacing: 12) {
            Image("Tree").resizable().frame(width: 96, height: 96).accessibilityHidden(true)
            Text("What can I do for you?").font(.title3)
        }
        .frame(maxWidth: .infinity).padding(.vertical, 120)
    }

    /** Only the last answer can be chosen. */
    private var choice: Choice? { talk.items.last?.message.attachment?.choice }

    private var doing: LocalizedStringKey {
        switch talk.progress.doing {
        case "web": "Looking on the web…"
        case "server": "Working on the server…"
        case "files": "Working with files…"
        case "page": "Making a page…"
        default: "Thinking…"
        }
    }
}

struct MessageView: View {
    let message: Message
    let openPage: (Attachment) -> Void

    var body: some View {
        switch message.role {
        case .task: EmptyView()
        case .user:
            VStack(alignment: .trailing, spacing: 8) {
                if let file = message.attachment {
                    if file.isPicture { PictureView(file: file, label: file.name) } else { Label(file.name, systemImage: "paperclip").foregroundStyle(Look.soft) }
                }
                Text(message.text).textSelection(.enabled)
            }
            .padding(12).background(Look.raised, in: .rect(cornerRadius: 18))
            .frame(maxWidth: .infinity, alignment: .trailing).padding(.leading, 40)
        case .assistant:
            if let file = message.attachment, file.isPicture {
                PictureView(file: file, label: message.text)
                Text(message.text).font(.footnote).foregroundStyle(Look.soft)
            } else if let file = message.attachment, file.isPage {
                Button { openPage(file) } label: {
                    HStack {
                        Image(systemName: "doc.richtext").foregroundStyle(Look.ice)
                        Text(message.text).multilineTextAlignment(.leading)
                        Spacer()
                        Text("Open").foregroundStyle(Look.ice)
                    }
                    .field()
                }
            } else {
                MarkdownView(text: message.text)
            }
        }
    }
}

private struct PictureView: View {
    let file: Attachment
    let label: String

    var body: some View {
        if let picture = UIImage(data: file.data) {
            Image(uiImage: picture).resizable().scaledToFit().frame(maxHeight: 360).clipShape(.rect(cornerRadius: 14)).accessibilityLabel(label)
        }
    }
}

/** Options under an answer. */
private struct ChoiceView: View {
    let choice: Choice
    let choose: (Choice.Option) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(choice.question).fontWeight(.semibold)
            ForEach(choice.options, id: \.title) { option in
                Button { choose(option) } label: {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(option.title)
                        if !option.detail.isEmpty { Text(option.detail).font(.footnote).foregroundStyle(Look.soft) }
                    }
                    .multilineTextAlignment(.leading)
                    .frame(maxWidth: .infinity, alignment: .leading).padding(14)
                    .background(Look.panel, in: .rect(cornerRadius: 14))
                    .overlay(RoundedRectangle(cornerRadius: 14).stroke(option.recommended ? Look.ice : Look.line))
                }
            }
        }
    }
}

private struct StepsView: View {
    let steps: [String]
    let current: Int

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            ForEach(Array(steps.enumerated()), id: \.offset) { index, step in
                Label(step, systemImage: index < current ? "checkmark.circle.fill" : index == current ? "circle.inset.filled" : "circle")
                    .foregroundStyle(index == current ? Look.ink : Look.soft)
                    .accessibilityAddTraits(index == current ? .isSelected : [])
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading).field()
    }
}
