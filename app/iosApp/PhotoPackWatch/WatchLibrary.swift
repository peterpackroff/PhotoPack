import Foundation
import ImageIO
import Security
import UIKit
import WatchConnectivity
import WatchKit

/// What a grid of the watch shows.
enum PhotoList: Hashable {
    case all
    case favourites
    case album(folderId: String, path: String)

    var query: [String: String] {
        switch self {
        case .all: return [:]
        case .favourites: return ["favorite": "true"]
        case let .album(folderId, path): return ["folder_id": folderId, "album": path]
        }
    }
}

struct WatchPhoto: Identifiable, Hashable {
    let id: String
    let taken: Date
}

struct WatchAlbum: Identifiable {
    let folderId: String
    let path: String
    let title: String
    var id: String { folderId + "/" + path }
}

enum WatchFailure: Error {
    /// Nobody is logged in, or DSM turns the login down.
    case closed
    /// The user has not trusted the phone and its watch.
    case untrusted
    case offline
}

/// The login, as the phone remembers it.
struct WatchLogin: Codable, Equatable {
    let base: String
    let account: String
    let session: String
    var token = ""
    var password: String?
    var deviceId: String?
    var deviceAccount: String?
    var phone: String?

    init?(_ values: [String: String]) {
        guard let base = values["base_url"], let account = values["account"], let session = values["session_id"] else { return nil }
        self.base = base
        self.account = account
        self.session = session
        token = values["syno_token"] ?? ""
        password = values["password"]
        deviceId = values["device_id"]
        deviceAccount = values["device_account"]
        phone = values["photopack_device"]
    }
}

/// Holds the login that the phone sends, in the Keychain of the watch, and makes the client that reads the photos.
final class WatchModel: NSObject, ObservableObject, WCSessionDelegate {
    @Published private(set) var login: WatchLogin?
    private(set) var client: WatchClient?

    override init() {
        super.init()
        if let data = Keychain.read("login"), let kept = try? JSONDecoder().decode(WatchLogin.self, from: data) {
            login = kept
            client = WatchClient(kept)
        }
        guard WCSession.isSupported() else { return }
        WCSession.default.delegate = self
        WCSession.default.activate()
    }

    /// Asks the phone, when it is near.
    func ask() {
        let phone = WCSession.default
        guard phone.activationState == .activated, phone.isReachable else { return }
        phone.sendMessage(["login": true], replyHandler: { [weak self] reply in self?.take(reply) }, errorHandler: nil)
    }

    private func take(_ context: [String: Any]) {
        guard let values = context["login"] as? [String: String] else { return }
        let new = WatchLogin(values)
        DispatchQueue.main.async {
            guard new != self.login else { return }
            PictureCache.shared.removeAllObjects()
            if let new, let data = try? JSONEncoder().encode(new) {
                Keychain.write("login", data)
                self.client = WatchClient(new)
            } else {
                Keychain.write("login", nil)
                self.client = nil
            }
            self.login = new
        }
    }

    func session(_ session: WCSession, activationDidCompleteWith activationState: WCSessionActivationState, error: Error?) {
        take(session.receivedApplicationContext)
        DispatchQueue.main.async {
            if self.login == nil { self.ask() }
        }
    }

    func session(_ session: WCSession, didReceiveApplicationContext applicationContext: [String: Any]) {
        take(applicationContext)
    }

    func sessionReachabilityDidChange(_ session: WCSession) {
        DispatchQueue.main.async {
            if self.login == nil { self.ask() }
        }
    }
}

/// Reads the photos from the server with the login of the phone.
actor WatchClient {
    private let login: WatchLogin
    private var sid: String
    private var token: String
    private var renewing: Task<Void, Error>?
    /// Turned down once: not tried again, as DSM blocks an address after a few wrong logins.
    private var refused = false

    init(_ login: WatchLogin) {
        self.login = login
        sid = login.session
        token = login.token
    }

    /// One page of a list, newest first, and where the next page starts. Only still pictures that the server can make:
    /// no videos and no HEIC.
    func photos(_ list: PhotoList, after cursor: String?) async throws -> ([WatchPhoto], String?) {
        var query = list.query
        query["limit"] = "100"
        query["cursor"] = cursor
        let answer = try json(await get("/photos", query))
        let photos: [WatchPhoto] = (answer["items"] as? [[String: Any]] ?? []).compactMap { item in
            guard let id = item["id"] as? String, item["media"] as? String != "video" else { return nil }
            let name = (item["name"] as? String ?? "").lowercased()
            if name.hasSuffix(".heic") || name.hasSuffix(".heif") { return nil }
            return WatchPhoto(id: id, taken: date(item["taken_at"] as? String ?? ""))
        }
        return (photos, answer["next_cursor"] as? String)
    }

    func albums() async throws -> [WatchAlbum] {
        let answer = try json(await get("/albums", [:]))
        return (answer["items"] as? [[String: Any]] ?? []).compactMap { item in
            guard let folderId = item["folder_id"] as? String, let path = item["path"] as? String,
                  let name = item["name"] as? String else { return nil }
            return WatchAlbum(folderId: folderId, path: path, title: title(path: path, name: name, day: item["day"] as? String ?? ""))
        }
    }

    /// The picture of a photo, no larger than the watch can show.
    func picture(_ id: String, size: String, fit: String, pixels: Int) async throws -> UIImage {
        let data = try await get("/photos/\(encoded(id))/thumbnail", ["size": size, "fit": fit])
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: pixels,
        ]
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else { throw WatchFailure.offline }
        return UIImage(cgImage: image)
    }

    /// As the app names an album: a month goes by its name, a folder named by a number by its day when it has one.
    private func title(path: String, name: String, day: String) -> String {
        let parts = path.split(separator: "/").map(String.init)
        if let last = parts.last, last.count == 2, let month = Int(last), (1...12).contains(month) {
            let parent = parts.count > 1 ? parts[parts.count - 2] : ""
            if parent.isEmpty || (parent.count == 4 && Int(parent) != nil) { return DateFormatter().standaloneMonthSymbols[month - 1] }
        }
        return !day.isEmpty && !name.isEmpty && name.allSatisfy(\.isNumber) ? day : name
    }

    private func date(_ text: String) -> Date {
        let format = ISO8601DateFormatter()
        if let date = format.date(from: text) { return date }
        format.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return format.date(from: text) ?? Date(timeIntervalSince1970: 0)
    }

    private func json(_ data: Data) throws -> [String: Any] {
        guard let json = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else { throw WatchFailure.offline }
        return json
    }

    private func get(_ path: String, _ query: [String: String]) async throws -> Data {
        if refused { throw WatchFailure.closed }
        let used = sid
        var (status, data) = try await send(path, query)
        if status == 401 {
            // Many pictures are asked for at once: only one of them logs in again.
            if used == sid { try await renew() }
            (status, data) = try await send(path, query)
        }
        if status == 403, String(decoding: data, as: UTF8.self).contains("not trusted") { throw WatchFailure.untrusted }
        guard status == 200 else { throw WatchFailure.offline }
        return data
    }

    private func send(_ path: String, _ query: [String: String]) async throws -> (Int, Data) {
        var address = root + "/photopack/api/v1" + path
        if !query.isEmpty { address += "?" + query.map { "\($0.key)=\(encoded($0.value))" }.joined(separator: "&") }
        guard let url = URL(string: address), url.scheme == "https" || url.scheme == "http" else { throw WatchFailure.offline }
        var request = URLRequest(url: url, timeoutInterval: 30)
        request.setValue("id=\(sid)", forHTTPHeaderField: "Cookie")
        if !token.isEmpty { request.setValue(token, forHTTPHeaderField: "X-SYNO-TOKEN") }
        // The same device as the phone: the server only answers one that the user trusts.
        if let phone = login.phone {
            request.setValue(phone, forHTTPHeaderField: "X-PhotoPack-Device")
            request.setValue("iPhone", forHTTPHeaderField: "X-PhotoPack-Device-Name")
        }
        return try await answer(request)
    }

    private var root: String { login.base.hasSuffix("/") ? String(login.base.dropLast()) : login.base }

    private func renew() async throws {
        if let renewing { return try await renewing.value }
        let task = Task { try await logIn() }
        renewing = task
        defer { renewing = nil }
        try await task.value
    }

    private func logIn() async throws {
        guard let password = login.password, let url = URL(string: root + "/webapi/entry.cgi") else { throw WatchFailure.closed }
        var form = ["api": "SYNO.API.Auth", "version": "6", "method": "login", "account": login.account,
                    "passwd": password, "format": "sid", "enable_syno_token": "yes"]
        if let device = login.deviceId, login.deviceAccount?.caseInsensitiveCompare(login.account) == .orderedSame {
            form["device_name"] = "PhotoPack"
            form["device_id"] = device
        }
        var request = URLRequest(url: url, timeoutInterval: 30)
        request.httpMethod = "POST"
        request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        request.httpBody = Data(form.map { "\($0.key)=\(encoded($0.value))" }.joined(separator: "&").utf8)
        let (status, data) = try await answer(request)
        guard status == 200, let json = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else { throw WatchFailure.offline }
        guard json["success"] as? Bool == true, let answered = json["data"] as? [String: Any], let new = answered["sid"] as? String else {
            refused = true
            throw WatchFailure.closed
        }
        sid = new
        token = answered["synotoken"] as? String ?? ""
    }

    private func answer(_ request: URLRequest) async throws -> (Int, Data) {
        do {
            let (data, response) = try await Self.web.data(for: request)
            return ((response as? HTTPURLResponse)?.statusCode ?? 0, data)
        } catch {
            throw WatchFailure.offline
        }
    }

    // As the app: no cookies of its own, and no redirects, so that a login only goes to the address the user chose.
    private final class NoRedirects: NSObject, URLSessionTaskDelegate {
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                        newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
            completionHandler(nil)
        }
    }

    private static let web: URLSession = {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpShouldSetCookies = false
        configuration.httpCookieStorage = nil
        return URLSession(configuration: configuration, delegate: NoRedirects(), delegateQueue: nil)
    }()

    private func encoded(_ text: String) -> String {
        text.addingPercentEncoding(withAllowedCharacters: CharacterSet(charactersIn: "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._~")) ?? ""
    }
}

/// Pictures are kept in memory only: nothing of the photos stays on the watch.
enum PictureCache {
    static let shared: NSCache<NSString, UIImage> = {
        let cache = NSCache<NSString, UIImage>()
        cache.countLimit = 60
        return cache
    }()
}

private enum Keychain {
    private static func query(_ key: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: "io.github.vandmollevej.photopack.watch",
         kSecAttrAccount as String: key]
    }

    static func read(_ key: String) -> Data? {
        var wanted = query(key)
        wanted[kSecReturnData as String] = true
        wanted[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: AnyObject?
        guard SecItemCopyMatching(wanted as CFDictionary, &result) == errSecSuccess else { return nil }
        return result as? Data
    }

    static func write(_ key: String, _ value: Data?) {
        _ = SecItemDelete(query(key) as CFDictionary)
        guard let value else { return }
        var item = query(key)
        item[kSecValueData as String] = value
        item[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        _ = SecItemAdd(item as CFDictionary, nil)
    }
}
