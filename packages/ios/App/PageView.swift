import OdinCore
import SwiftUI
import WebKit

/** A page that the model made. It has neither network nor storage, and it cannot lead anywhere else. */
struct PageView: View {
    let page: Attachment
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            SandboxedPage(html: page.text)
                .ignoresSafeArea(edges: .bottom)
                .navigationTitle(page.name)
                .navigationBarTitleDisplayMode(.inline)
                .toolbar { Button("Close") { dismiss() } }
        }
        .interactiveDismissDisabled()  // Dragging belongs to the page.
    }
}

private struct SandboxedPage: UIViewRepresentable {
    private static let policy = """
        <!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><meta http-equiv="Content-Security-Policy" \
        content="default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data: blob:; font-src data:; media-src data: blob:; base-uri 'none'; form-action 'none'">
        """
    let html: String

    func makeCoordinator() -> Guard { Guard() }

    func makeUIView(context: Context) -> WKWebView {
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = .nonPersistent()
        let view = WKWebView(frame: .zero, configuration: configuration)
        view.navigationDelegate = context.coordinator
        view.loadHTMLString(Self.policy + html, baseURL: nil)
        return view
    }

    func updateUIView(_ view: WKWebView, context: Context) {}

    final class Guard: NSObject, WKNavigationDelegate {
        private var isLoaded = false

        func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction) async -> WKNavigationActionPolicy {
            defer { isLoaded = true }
            let isInside = action.request.url?.absoluteString.hasPrefix("about:blank#") == true
            return !isLoaded || isInside ? .allow : .cancel
        }
    }
}
