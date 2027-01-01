import AppKit
import WebKit
import Foundation

final class Probe: NSObject, WKNavigationDelegate, WKUIDelegate {
    let url: URL
    let view: WKWebView
    var result = 1
    var done = false
    init(_ url: URL) {
        self.url = url
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        config.mediaTypesRequiringUserActionForPlayback = .all
        view = WKWebView(frame: CGRect(x: 0,y: 0,width: 320,height: 240), configuration: config)
        super.init()
        view.navigationDelegate = self
        view.uiDelegate = self
    }
    func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        decisionHandler(action.request.url == url && action.targetFrame?.isMainFrame == true ? .allow : .cancel)
    }
    func webView(_ webView: WKWebView, requestMediaCapturePermissionFor origin: WKSecurityOrigin, initiatedByFrame frame: WKFrameInfo, type: WKMediaCaptureType, decisionHandler: @escaping (WKPermissionDecision) -> Void) {
        decisionHandler(.deny)
    }
    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        finish("navigation-failed", 1)
    }
    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) { finish("web-content-exited", 1) }
    func finish(_ category: String, _ status: Int) {
        guard !done else { return }
        done = true; result = status
        print(category); fflush(stdout)
    }
    func run() -> Int {
        view.load(URLRequest(url: url))
        let deadline = Date().addingTimeInterval(110)
        while !done && Date() < deadline {
            var completed = false
            view.evaluateJavaScript("JSON.stringify(globalThis.webkitProof || null)") { value, error in
                defer { completed = true }
                guard let string = value as? String, let data = string.data(using: .utf8),
                      let row = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                      let stage = row["stage"] as? String else { return }
                if stage == "pass", let proof = row["value"] as? [String: Int],
                   proof == ["fileUnits": 17, "liveUnits": 17, "calls": 3] {
                    self.finish("PASS WKWebView FILE17 LIVE17 Auto/exact calls=3", 0)
                } else if ["import-failed", "sdk-failed", "invalid-receipt"].contains(stage) {
                    let kind = row["kind"] as? String ?? "other"
                    let safe = ["CompileError", "LinkError", "RuntimeError", "TypeError", "Error"].contains(kind) ? kind : "other"
                    self.finish("FAIL " + stage + " " + safe, 1)
                }
            }
            while !completed && !done && Date() < deadline { RunLoop.current.run(until: Date().addingTimeInterval(0.05)) }
            RunLoop.current.run(until: Date().addingTimeInterval(0.15))
        }
        if !done { finish("timeout", 1) }
        view.stopLoading()
        return result
    }
}
guard CommandLine.arguments.count == 2,
      let url = URL(string: CommandLine.arguments[1]), url.scheme == "http", url.host == "127.0.0.1",
      url.port != nil, url.path == "/", url.query == nil, url.fragment == nil else { exit(2) }
let app = NSApplication.shared
app.setActivationPolicy(.prohibited)
exit(Int32(Probe(url).run()))
