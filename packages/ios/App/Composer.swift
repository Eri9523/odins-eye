import ImageIO
import OdinCore
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

/** Where the user writes, attaches a file and chooses who answers. */
struct Composer: View {
    @Bindable var session: Session
    @State private var photo: PhotosPickerItem?
    @State private var isPickingPhoto = false
    @State private var isPickingFile = false
    private var talk: Talk { session.talk }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            if let attachment = session.draft.attachment {
                HStack {
                    Label(attachment.name, systemImage: "paperclip").lineLimit(1)
                    Button("Remove", systemImage: "xmark.circle.fill") { session.draft.attachment = nil }.labelStyle(.iconOnly)
                }
                .foregroundStyle(Look.soft)
            }
            TextField("Ask anything", text: $session.draft.text, axis: .vertical).lineLimit(1...6)
            HStack(spacing: 14) {
                Menu {
                    Button("Photo", systemImage: "photo") { isPickingPhoto = true }
                    Button("File", systemImage: "doc") { isPickingFile = true }
                } label: { Label("Attach a photo or file", systemImage: "plus").labelStyle(.iconOnly).frame(width: 36, height: 36) }
                modelMenu
                Spacer(minLength: 0)
                if session.models.canAuto {
                    Toggle("Auto", isOn: Bindable(session.models).isAuto).toggleStyle(.button).font(.footnote)
                        .accessibilityHint("Ask me only about what looks dangerous")
                }
                if talk.isWorking { RoundButton(label: "Stop", symbol: "stop.fill", isMain: false, action: session.stop).disabled(talk.progress.isStopping) }
                RoundButton(label: "Send", symbol: "arrow.up", isMain: true, action: session.send).disabled(!session.canSend)
            }
        }
        .padding(14)
        .background(Look.panel, in: .rect(cornerRadius: 24))
        .overlay(RoundedRectangle(cornerRadius: 24).stroke(Look.line))
        .photosPicker(isPresented: $isPickingPhoto, selection: $photo, matching: .images)
        .fileImporter(isPresented: $isPickingFile, allowedContentTypes: [.item]) { picked in
            attach { try Attachment(file: picked.get()) }
        }
        .onChange(of: photo) {
            guard let photo else { return }
            self.photo = nil
            attach { try Attachment(photo: await photo.loadTransferable(type: Data.self), name: "photo.jpg") }
        }
    }

    private var modelMenu: some View {
        Menu {
            ForEach(session.models.all) { option in
                Button { session.models.choose(option) } label: {
                    if option == session.models.chosen { Label(option.label, systemImage: "checkmark") } else { Text(option.label) }
                }
            }
        } label: {
            HStack(spacing: 4) {
                Text(session.models.chosen?.label ?? "").lineLimit(1)
                Image(systemName: "chevron.up.chevron.down").imageScale(.small)
            }
            .font(.footnote).foregroundStyle(Look.soft)
        }
        .accessibilityLabel("Model")
        .accessibilityValue(session.models.chosen?.label ?? "")
    }

    private func attach(_ make: @escaping () async throws -> Attachment) {
        Task {
            do { session.draft.attachment = try await make() } catch { talk.notice = .badFile }
        }
    }
}

private struct RoundButton: View {
    let label: LocalizedStringKey
    let symbol: String
    let isMain: Bool
    let action: () -> Void
    @Environment(\.isEnabled) private var isEnabled

    var body: some View {
        Button(action: action) {
            Image(systemName: symbol).fontWeight(.bold).frame(width: 40, height: 40)
                .foregroundStyle(isMain ? Look.ground : Look.ink)
                .background(isMain ? Look.ice : Look.raised, in: .circle)
                .opacity(isEnabled ? 1 : 0.4)
        }
        .accessibilityLabel(label)
    }
}

/** Photos go smaller and as JPEG; other files, as PDF or text. */
extension Attachment {
    private static let maxSide = 1568, maxBytes = 15 * 1024 * 1024

    init(photo: Data?, name: String) throws {
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceCreateThumbnailWithTransform: true, kCGImageSourceThumbnailMaxPixelSize: Self.maxSide,
        ]
        guard let photo, let source = CGImageSourceCreateWithData(photo as CFData, nil),
              let small = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary),
              let data = UIImage(cgImage: small).jpegData(compressionQuality: 0.85) else { throw CocoaError(.fileReadCorruptFile) }
        self.init(name: name, type: "image/jpeg", data: data)
    }

    init(file: URL) throws {
        let isOpen = file.startAccessingSecurityScopedResource()
        defer { if isOpen { file.stopAccessingSecurityScopedResource() } }
        guard let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize, size <= Self.maxBytes else { throw CocoaError(.fileReadTooLarge) }
        let data = try Data(contentsOf: file), type = UTType(filenameExtension: file.pathExtension)
        if type?.conforms(to: .image) == true {
            try self.init(photo: data, name: file.lastPathComponent)
        } else {
            let isPDF = type?.conforms(to: .pdf) == true
            guard isPDF || String(data: data, encoding: .utf8) != nil else { throw CocoaError(.fileReadUnknownStringEncoding) }
            self.init(name: file.lastPathComponent, type: isPDF ? "application/pdf" : "text/plain", data: data)
        }
    }
}
