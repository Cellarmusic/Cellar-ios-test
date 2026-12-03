import Foundation
import Capacitor
import UIKit
import AVFoundation
import UniformTypeIdentifiers

/// Cellar folder access on iOS.
/// - Folder picked with the system picker; a security-scoped bookmark keeps access across restarts.
/// - Each folder gets a stable id. A track is "<folder id>/<path inside folder>".
/// - Audio is read in place by the web layer through Capacitor's "/_capacitor_file_" route
///   (Range supported). This plugin hands out each folder's current absolute path.
@objc(CellarStoragePlugin)
public class CellarStoragePlugin: CAPPlugin, CAPBridgedPlugin, UIDocumentPickerDelegate {
    public let identifier = "CellarStoragePlugin"
    public let jsName = "CellarStorage"
    public let pluginMethods: [CAPPluginMethod] = [
        CAPPluginMethod(name: "start", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "pickDir", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "scan", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "delete", returnType: CAPPluginReturnPromise)
    ]

    // Formats iOS can play. Ogg/Opus are skipped: iOS WebKit cannot play them.
    private static let audioExtensions: Set<String> = ["mp3", "flac", "wav", "m4a"]
    private static let defaultsKey = "cellar.folderBookmarks"

    private let lock = NSLock()
    private var opened: [String: URL] = [:]
    private var pendingPick: CAPPluginCall?

    public override func load() {
        // Keep playing with the screen locked and with the silent switch on.
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .default, options: [])
    }

    // MARK: - JS API

    /// { roots: { <id>: <absolute path> } } for every saved folder that is still reachable.
    @objc func start(_ call: CAPPluginCall) {
        var roots: [String: Any] = [:]
        for id in storedBookmarks().keys {
            if let url = rootURL(id) { roots[id] = url.path }
        }
        call.resolve(["roots": roots])
    }

    /// Resolves { uri: <id>, path: <absolute path> }, or nothing if cancelled.
    @objc func pickDir(_ call: CAPPluginCall) {
        DispatchQueue.main.async {
            guard self.pendingPick == nil else {
                call.reject("A folder picker is already open")
                return
            }
            guard let presenter = self.bridge?.viewController else {
                call.reject("Cannot show the folder picker")
                return
            }
            let picker: UIDocumentPickerViewController
            if #available(iOS 14.0, *) {
                picker = UIDocumentPickerViewController(forOpeningContentTypes: [UTType.folder], asCopy: false)
            } else {
                picker = UIDocumentPickerViewController(documentTypes: ["public.folder"], in: .open)
            }
            picker.allowsMultipleSelection = false
            picker.delegate = self
            self.bridge?.saveCall(call)
            self.pendingPick = call
            presenter.present(picker, animated: true, completion: nil)
        }
    }

    /// Every supported audio file under the given folder ids.
    /// Rejects if a folder can't be opened, so the library never drops tracks on a temporary failure.
    @objc func scan(_ call: CAPPluginCall) {
        let ids = call.getArray("roots", String.self) ?? []
        DispatchQueue.global(qos: .userInitiated).async {
            var files: [[String: Any]] = []
            for id in ids {
                guard let base = self.rootURL(id) else {
                    call.reject("A music folder is no longer accessible. Remove it in Cellar and add it again.")
                    return
                }
                self.walk(base: base, id: id, into: &files)
            }
            call.resolve(["files": files])
        }
    }

    /// Permanent delete (iOS has no per-app trash).
    @objc func delete(_ call: CAPPluginCall) {
        guard let logical = call.getString("uri"), let file = fileURL(for: logical) else {
            call.reject("Delete failed")
            return
        }
        do {
            try FileManager.default.removeItem(at: file)
            call.resolve()
        } catch {
            call.reject("Delete failed: \(error.localizedDescription)")
        }
    }

    // MARK: - UIDocumentPickerDelegate

    public func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        finishPick(urls.first)
    }

    public func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
        finishPick(nil)
    }

    private func finishPick(_ picked: URL?) {
        guard let call = pendingPick else { return }
        pendingPick = nil
        defer { bridge?.releaseCall(call) }

        guard let url = picked else {
            call.resolve()
            return
        }

        let scoped = url.startAccessingSecurityScopedResource()
        let bookmark: Data
        do {
            bookmark = try url.bookmarkData(options: [], includingResourceValuesForKeys: nil, relativeTo: nil)
        } catch {
            if scoped { url.stopAccessingSecurityScopedResource() }
            call.reject("Could not keep access to that folder: \(error.localizedDescription)")
            return
        }

        // Same folder picked again -> same id, no duplicate tracks.
        let canonical = url.standardizedFileURL.path
        for id in storedBookmarks().keys {
            if let existing = rootURL(id), existing.standardizedFileURL.path == canonical {
                if scoped { url.stopAccessingSecurityScopedResource() }
                call.resolve(["uri": id, "path": existing.path])
                return
            }
        }

        let id = UUID().uuidString
        lock.lock()
        storeBookmark(id, bookmark)
        opened[id] = url
        lock.unlock()
        call.resolve(["uri": id, "path": url.path])
    }

    // MARK: - Folder access

    private func storedBookmarks() -> [String: Data] {
        return UserDefaults.standard.dictionary(forKey: CellarStoragePlugin.defaultsKey) as? [String: Data] ?? [:]
    }

    /// Caller holds `lock`.
    private func storeBookmark(_ id: String, _ data: Data) {
        var all = storedBookmarks()
        all[id] = data
        UserDefaults.standard.set(all, forKey: CellarStoragePlugin.defaultsKey)
    }

    /// Folder for an id, with security-scoped access started once per app run.
    private func rootURL(_ id: String) -> URL? {
        lock.lock()
        defer { lock.unlock() }

        if let url = opened[id] { return url }
        guard let data = storedBookmarks()[id] else { return nil }

        var stale = false
        guard let url = try? URL(resolvingBookmarkData: data, options: [], relativeTo: nil, bookmarkDataIsStale: &stale) else {
            return nil
        }
        let scoped = url.startAccessingSecurityScopedResource()
        if !scoped && !FileManager.default.isReadableFile(atPath: url.path) {
            return nil
        }
        if stale, let fresh = try? url.bookmarkData(options: [], includingResourceValuesForKeys: nil, relativeTo: nil) {
            storeBookmark(id, fresh)
        }
        opened[id] = url
        return url
    }

    /// "<id>/<relative path>" -> file URL, only if it stays inside that folder.
    private func fileURL(for logical: String) -> URL? {
        guard let slash = logical.firstIndex(of: "/") else { return nil }
        let id = String(logical[..<slash])
        let relative = String(logical[logical.index(after: slash)...])
        guard !relative.isEmpty, let base = rootURL(id) else { return nil }
        let basePath = base.standardizedFileURL.path
        let file = base.appendingPathComponent(relative).standardizedFileURL
        guard file.path.hasPrefix(basePath + "/") else { return nil }
        return file
    }

    private func walk(base: URL, id: String, into files: inout [[String: Any]]) {
        let basePath = base.standardizedFileURL.path
        let keys: [URLResourceKey] = [.isRegularFileKey, .fileSizeKey]
        guard let walker = FileManager.default.enumerator(
            at: base,
            includingPropertiesForKeys: keys,
            options: [.skipsHiddenFiles, .skipsPackageDescendants]
        ) else { return }

        for case let url as URL in walker {
            guard CellarStoragePlugin.audioExtensions.contains(url.pathExtension.lowercased()) else { continue }
            guard let values = try? url.resourceValues(forKeys: Set(keys)), values.isRegularFile == true else { continue }
            let full = url.standardizedFileURL.path
            guard full.hasPrefix(basePath + "/") else { continue }
            let relative = String(full.dropFirst(basePath.count + 1))
            files.append([
                "uri": id + "/" + relative,
                "name": url.lastPathComponent,
                "size": values.fileSize ?? 0,
                "root": id
            ])
        }
    }
}
