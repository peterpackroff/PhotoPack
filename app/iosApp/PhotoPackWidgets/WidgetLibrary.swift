import Foundation
import ImageIO
import Security
import UIKit

/// What a widget shows.
enum WidgetSource {
    /// Photos taken on this day in earlier years, and else favorites, and else the newest.
    case featured
    case favourites(title: String)
    case album(folderId: String, path: String, title: String)

    var key: String {
        switch self {
        case .featured: return "featured"
        case .favourites: return "favourites"
        case let .album(folderId, path, _): return "album-\(folderId)-\(path)"
        }
    }
}

struct WidgetPicture {
    let image: UIImage
    let id: String
    let caption: String
}

struct WidgetAlbumInfo {
    let folderId: String
    let path: String
    let title: String
}

/// Reads the photos with the login that the app remembers in the Keychain.
enum WidgetLibrary {
    private static let appService = "io.github.vandmollevej.photopack.login"
    private static let ownService = "io.github.vandmollevej.photopack.widgets"
    private static let monthNames = ["January", "February", "March", "April", "May", "June", "July", "August",
                                     "September", "October", "November", "December"]

    /// Nil when there is nothing to show: nobody logged in, the photos locked, or no photos.
    static func picture(_ source: WidgetSource, key: String, pixels: Int) async -> WidgetPicture? {
        if closed() {
            forgetPictures()
            return nil
        }
        do {
            var client = try await login()
            guard let photo = try await choose(source, &client) else {
                forget(key)
                return nil
            }
            let data = try await client.get("/photos/\(encoded(photo.id))/thumbnail", ["size": "large", "fit": "original"])
            guard let image = downsample(data, pixels: pixels) else { throw WidgetError.offline }
            let caption: String
            switch source {
            case .featured: caption = written(photo.taken)
            case let .favourites(title): caption = title
            case let .album(_, _, title): caption = title
            }
            keep(key, image: image, id: photo.id, caption: caption)
            return WidgetPicture(image: image, id: photo.id, caption: caption)
        } catch WidgetError.closed {
            forgetPictures()
            return nil
        } catch {
            // Without the server the widget keeps what it showed.
            return kept(key)
        }
    }

    static func albums() async -> [WidgetAlbumInfo] {
        if closed() { return [] }
        do {
            var client = try await login()
            let data = try await client.get("/albums", [:])
            let items = (try JSONSerialization.jsonObject(with: data) as? [String: Any])?["items"] as? [[String: Any]] ?? []
            return items.compactMap { item in
                guard let folderId = item["folder_id"] as? String, let path = item["path"] as? String,
                      let name = item["name"] as? String else { return nil }
                return WidgetAlbumInfo(folderId: folderId, path: path, title: title(path: path, name: name, day: item["day"] as? String ?? ""))
            }
        } catch {
            return []
        }
    }

    /// As the app names an album: a month goes by its name, a folder named by a number by its day when it has one.
    private static func title(path: String, name: String, day: String) -> String {
        let parts = path.split(separator: "/").map(String.init)
        if let last = parts.last, last.count == 2, let month = Int(last), (1...12).contains(month) {
            let parent = parts.count > 1 ? parts[parts.count - 2] : ""
            if parent.isEmpty || (parent.count == 4 && Int(parent) != nil) { return monthNames[month - 1] }
        }
        return !day.isEmpty && !name.isEmpty && name.allSatisfy(\.isNumber) ? day : name
    }

    private struct Found {
        let id: String
        let taken: Date
    }

    private static func choose(_ source: WidgetSource, _ client: inout Client) async throws -> Found? {
        let asked: [[String: String]]
        switch source {
        case .featured:
            let now = Calendar(identifier: .gregorian).dateComponents([.year, .month, .day], from: Date())
            let day = String(format: "%02d-%02d", now.month ?? 1, now.day ?? 1)
            asked = [["day": day, "to": "\(now.year ?? 2000)-01-01T00:00:00Z"], ["favorite": "true"], [:]]
        case .favourites:
            asked = [["favorite": "true"]]
        case let .album(folderId, path, _):
            asked = [["folder_id": folderId, "album": path]]
        }
        for filter in asked {
            let data = try await client.get("/photos", filter.merging(["limit": "500"]) { first, _ in first })
            guard let items = (try JSONSerialization.jsonObject(with: data) as? [String: Any])?["items"] as? [[String: Any]] else {
                throw WidgetError.offline
            }
            // Still pictures that the server can make: no videos, screenshots or HEIC.
            let found: [Found] = items.compactMap { item in
                guard let id = item["id"] as? String, item["media"] as? String != "video",
                      item["screenshot"] as? Bool != true else { return nil }
                let name = (item["name"] as? String ?? "").lowercased()
                if name.hasSuffix(".heic") || name.hasSuffix(".heif") { return nil }
                return Found(id: id, taken: date(item["taken_at"] as? String ?? ""))
            }
            // A new photo every hour.
            if !found.isEmpty { return found[Int(Date().timeIntervalSince1970 / 3600) % found.count] }
        }
        return nil
    }

    private static func date(_ text: String) -> Date {
        let format = ISO8601DateFormatter()
        if let date = format.date(from: text) { return date }
        format.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return format.date(from: text) ?? Date(timeIntervalSince1970: 0)
    }

    /// "25 December 2025".
    private static func written(_ date: Date) -> String {
        let format = DateFormatter()
        format.dateFormat = "d MMMM yyyy"
        format.timeZone = TimeZone(identifier: "UTC")
        return format.string(from: date)
    }

    private static func downsample(_ data: Data, pixels: Int) -> UIImage? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            // A widget with a larger picture than this is not drawn.
            kCGImageSourceThumbnailMaxPixelSize: min(max(pixels, 300), 1100),
        ]
        return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary).map(UIImage.init(cgImage:))
    }

    // MARK: - The login

    private enum WidgetError: Error {
        /// Nobody is logged in, or DSM turns the login down.
        case closed
        case offline
    }

    /// True when the photos may not be shown outside the app: they are locked behind Face ID at every opening.
    private static func closed() -> Bool {
        guard let text = read(appService, "settings.sync"),
              let settings = try? JSONSerialization.jsonObject(with: Data(text.utf8)) as? [String: Any] else { return false }
        return settings["setupSeen"] as? Bool == true && settings["faceEvery"] as? Bool == true
    }

    private static func login() async throws -> Client {
        guard read(appService, "remember") != "no", let base = read(appService, "base_url"),
              let account = read(appService, "account"), let appSession = read(appService, "session_id") else {
            write(ownService, "session", nil)
            throw WidgetError.closed
        }
        // A login that the widget made itself, after DSM had ended the one of the app. It holds until the app has another.
        let own = read(ownService, "session")?.components(separatedBy: "\n")
        if let own, own.count == 5, own[0] == base, own[1] == account, own[2] == appSession {
            // Turned down once: not tried again, as DSM blocks an address after a few wrong logins.
            if own[3].isEmpty { throw WidgetError.closed }
            return Client(base: base, account: account, appSession: appSession, sid: own[3], token: own[4])
        }
        return Client(base: base, account: account, appSession: appSession, sid: appSession, token: read(appService, "syno_token") ?? "")
    }

    private struct Client {
        let base: String
        let account: String
        let appSession: String
        var sid: String
        var token: String

        mutating func get(_ path: String, _ query: [String: String]) async throws -> Data {
            var (status, data) = try await send(path, query)
            if status == 401 {
                try await logInAgain()
                (status, data) = try await send(path, query)
            }
            guard status == 200 else { throw WidgetError.offline }
            return data
        }

        private func send(_ path: String, _ query: [String: String]) async throws -> (Int, Data) {
            var address = root + "/photopack/api/v1" + path
            if !query.isEmpty { address += "?" + query.map { "\($0.key)=\(encoded($0.value))" }.joined(separator: "&") }
            guard let url = URL(string: address), url.scheme == "https" || url.scheme == "http" else { throw WidgetError.offline }
            var request = URLRequest(url: url, timeoutInterval: 15)
            request.setValue("id=\(sid)", forHTTPHeaderField: "Cookie")
            if !token.isEmpty { request.setValue(token, forHTTPHeaderField: "X-SYNO-TOKEN") }
            // The same phone as the app: the server only answers a phone that the user trusts.
            if let device = read(appService, "photopack_device") {
                request.setValue(device, forHTTPHeaderField: "X-PhotoPack-Device")
                request.setValue("iPhone", forHTTPHeaderField: "X-PhotoPack-Device-Name")
            }
            return try await answer(request)
        }

        private var root: String { base.hasSuffix("/") ? String(base.dropLast()) : base }

        private mutating func logInAgain() async throws {
            guard let password = read(appService, "password"), let url = URL(string: root + "/webapi/entry.cgi") else {
                throw WidgetError.closed
            }
            var form = ["api": "SYNO.API.Auth", "version": "6", "method": "login", "account": account,
                        "passwd": password, "format": "sid", "enable_syno_token": "yes"]
            if let device = read(appService, "device_id"),
               read(appService, "device_account")?.caseInsensitiveCompare(account) == .orderedSame {
                form["device_name"] = "PhotoPack"
                form["device_id"] = device
            }
            var request = URLRequest(url: url, timeoutInterval: 15)
            request.httpMethod = "POST"
            request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
            request.httpBody = Data(form.map { "\($0.key)=\(encoded($0.value))" }.joined(separator: "&").utf8)
            let (status, data) = try await answer(request)
            guard status == 200, let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                throw WidgetError.offline
            }
            guard json["success"] as? Bool == true, let login = json["data"] as? [String: Any], let new = login["sid"] as? String else {
                write(ownService, "session", [base, account, appSession, "", ""].joined(separator: "\n"))
                throw WidgetError.closed
            }
            sid = new
            token = login["synotoken"] as? String ?? ""
            write(ownService, "session", [base, account, appSession, sid, token].joined(separator: "\n"))
        }

        private func answer(_ request: URLRequest) async throws -> (Int, Data) {
            let (data, response) = try await session.data(for: request)
            return ((response as? HTTPURLResponse)?.statusCode ?? 0, data)
        }
    }

    // As the app: no cookies of its own, and no redirects, so that a login only goes to the address the user chose.
    private final class NoRedirects: NSObject, URLSessionTaskDelegate {
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                        newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
            completionHandler(nil)
        }
    }

    private static let session: URLSession = {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpShouldSetCookies = false
        configuration.httpCookieStorage = nil
        return URLSession(configuration: configuration, delegate: NoRedirects(), delegateQueue: nil)
    }()

    private static func encoded(_ text: String) -> String {
        text.addingPercentEncoding(withAllowedCharacters: CharacterSet(charactersIn: "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._~")) ?? ""
    }

    // MARK: - The Keychain

    private static func query(_ service: String, _ key: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service, kSecAttrAccount as String: key]
    }

    private static func read(_ service: String, _ key: String) -> String? {
        var wanted = query(service, key)
        wanted[kSecReturnData as String] = true
        wanted[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: AnyObject?
        guard SecItemCopyMatching(wanted as CFDictionary, &result) == errSecSuccess, let data = result as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    // Only for the widget's own login; what the app remembers is never written here.
    private static func write(_ service: String, _ key: String, _ value: String?) {
        _ = SecItemDelete(query(service, key) as CFDictionary)
        guard let value else { return }
        var item = query(service, key)
        item[kSecValueData as String] = Data(value.utf8)
        item[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        _ = SecItemAdd(item as CFDictionary, nil)
    }

    // MARK: - The last picture of each widget

    private static var folder: URL {
        let folder = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("pictures")
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return folder
    }

    private static func file(_ key: String, _ kind: String) -> URL {
        folder.appendingPathComponent(Data(key.utf8).base64EncodedString().replacingOccurrences(of: "/", with: "_") + kind)
    }

    private static func keep(_ key: String, image: UIImage, id: String, caption: String) {
        try? image.jpegData(compressionQuality: 0.85)?.write(to: file(key, ".jpg"), options: .completeFileProtectionUntilFirstUserAuthentication)
        try? "\(id)\n\(caption)".write(to: file(key, ".txt"), atomically: true, encoding: .utf8)
    }

    private static func kept(_ key: String) -> WidgetPicture? {
        guard let image = UIImage(contentsOfFile: file(key, ".jpg").path),
              let text = try? String(contentsOf: file(key, ".txt"), encoding: .utf8) else { return nil }
        let parts = text.components(separatedBy: "\n")
        return parts.count == 2 ? WidgetPicture(image: image, id: parts[0], caption: parts[1]) : nil
    }

    private static func forget(_ key: String) {
        try? FileManager.default.removeItem(at: file(key, ".jpg"))
        try? FileManager.default.removeItem(at: file(key, ".txt"))
    }

    private static func forgetPictures() {
        try? FileManager.default.removeItem(at: folder)
    }
}
