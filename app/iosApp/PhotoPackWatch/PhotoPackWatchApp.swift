import SwiftUI
import UIKit
import WatchKit

/// The watch app: it only shows photos (all, favourites and albums), with the login of the phone. Screens AW-1 to AW-5
/// of the prototype.
@main
struct PhotoPackWatchApp: App {
    @Environment(\.scenePhase) private var scenePhase
    @StateObject private var model = WatchModel()

    var body: some Scene {
        WindowGroup {
            Group {
                if let client = model.client {
                    NavigationView { StartView(client: client) }
                        // Another login starts from the front again, with nothing of the earlier one.
                        .id(model.login?.session)
                } else {
                    SignedOutView()
                }
            }
            .foregroundColor(Palette.brown)
            .accentColor(Palette.brown)
        }
        .onChange(of: scenePhase) { phase in
            if phase == .active { model.ask() }
        }
    }
}

/// The four colours of PhotoPack (docs/DESIGN.md).
enum Palette {
    static let cream = Color(red: 0xF9 / 255, green: 0xF2 / 255, blue: 0xE6 / 255)
    static let blue = Color(red: 0x02 / 255, green: 0x55 / 255, blue: 0xC9 / 255)
    static let brown = Color(red: 0x62 / 255, green: 0x20 / 255, blue: 0x0C / 255)
    static let edge = Color(red: 0xE0 / 255, green: 0xD0 / 255, blue: 0xC0 / 255)
}

private struct Ground<Content: View>: View {
    @ViewBuilder let content: Content

    var body: some View {
        ZStack {
            Palette.cream.ignoresSafeArea()
            content
        }
    }
}

/// Nobody logged in: the login is made on the phone.
private struct SignedOutView: View {
    var body: some View {
        Ground {
            Text("Open PhotoPack on your iPhone")
                .padding(16)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomLeading)
                .overlay(RoundedRectangle(cornerRadius: 22).stroke(Palette.edge, lineWidth: 1))
                .padding(8)
        }
    }
}

private struct Row: View {
    let title: Text

    var body: some View {
        title
            .lineLimit(1)
            .padding(.horizontal, 22)
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            .overlay(Capsule().stroke(Palette.edge, lineWidth: 1))
            .contentShape(Capsule())
    }
}

private struct StartView: View {
    let client: WatchClient

    var body: some View {
        Ground {
            ScrollView {
                VStack(spacing: 8) {
                    link("Photos", .all)
                    link("Favourites", .favourites)
                    NavigationLink {
                        AlbumsView(client: client)
                    } label: {
                        Row(title: Text("Albums"))
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 8)
            }
        }
    }

    private func link(_ name: LocalizedStringKey, _ list: PhotoList) -> some View {
        NavigationLink {
            GridView(client: client, list: list, title: Text(name))
        } label: {
            Row(title: Text(name))
        }
        .buttonStyle(.plain)
    }
}

/// The sentence of a failure and, where it can help, "Try again".
private struct FailureView: View {
    let failure: WatchFailure
    let retry: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            switch failure {
            case .closed:
                Text("Open PhotoPack on your iPhone")
            case .untrusted:
                Text("This device is not trusted, so your photos are not shown here.")
            case .offline:
                Text("Cannot connect. Check the address and your internet connection, then try again.")
            }
            Button(action: retry) {
                Text("Try again")
                    .foregroundColor(Palette.cream)
                    .padding(.horizontal, 22)
                    .frame(minHeight: 44)
                    .background(Capsule().fill(Palette.blue))
            }
            .buttonStyle(.plain)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 8)
    }
}

private struct AlbumsView: View {
    let client: WatchClient
    @State private var albums: [WatchAlbum] = []
    @State private var failure: WatchFailure?

    init(client: WatchClient) {
        self.client = client
    }

    var body: some View {
        Ground {
            ScrollView {
                LazyVStack(spacing: 8) {
                    ForEach(albums) { album in
                        NavigationLink {
                            GridView(client: client, list: .album(folderId: album.folderId, path: album.path), title: Text(verbatim: album.title))
                        } label: {
                            Row(title: Text(verbatim: album.title))
                        }
                        .buttonStyle(.plain)
                    }
                    if let failure {
                        FailureView(failure: failure) { Task { await load() } }
                    }
                }
                .padding(.horizontal, 8)
            }
        }
        .navigationTitle(Text("Albums"))
        .task { if albums.isEmpty { await load() } }
    }

    private func load() async {
        failure = nil
        do {
            albums = try await client.albums()
        } catch {
            failure = error as? WatchFailure ?? .offline
        }
    }
}

/// One list of photos, fetched page by page.
@MainActor
private final class PhotoPages: ObservableObject {
    @Published private(set) var photos: [WatchPhoto] = []
    @Published private(set) var failure: WatchFailure?
    let client: WatchClient
    private let list: PhotoList
    private var cursor: String?
    private var loading = false
    private var done = false

    init(client: WatchClient, list: PhotoList) {
        self.client = client
        self.list = list
    }

    func more() async {
        if loading || done { return }
        loading = true
        defer { loading = false }
        failure = nil
        do {
            var added = false
            // A page can hold nothing but videos: then the next one is fetched at once.
            while !added && !done {
                let (page, next) = try await client.photos(list, after: cursor)
                photos += page
                cursor = next
                done = next == nil
                added = !page.isEmpty
            }
        } catch {
            failure = error as? WatchFailure ?? .offline
        }
    }
}

/// A picture of the server. Until it has come, and when there is none, the empty field shows.
private struct Picture: View {
    let client: WatchClient
    let id: String
    let size: String
    let fit: String
    let pixels: Int
    @State private var image: UIImage?

    init(client: WatchClient, id: String, size: String, fit: String, pixels: Int) {
        self.client = client
        self.id = id
        self.size = size
        self.fit = fit
        self.pixels = pixels
    }

    var body: some View {
        ZStack {
            Palette.edge
            if let image {
                Image(uiImage: image).resizable().scaledToFill()
            }
        }
        .task(id: id) {
            let key = "\(id) \(size)" as NSString
            if let kept = PictureCache.shared.object(forKey: key) {
                image = kept
                return
            }
            image = nil
            guard let fetched = try? await client.picture(id, size: size, fit: fit, pixels: pixels) else { return }
            PictureCache.shared.setObject(fetched, forKey: key)
            image = fetched
        }
    }
}

private struct GridView: View {
    @StateObject private var pages: PhotoPages
    private let title: Text

    init(client: WatchClient, list: PhotoList, title: Text) {
        _pages = StateObject(wrappedValue: PhotoPages(client: client, list: list))
        self.title = title
    }

    var body: some View {
        Ground {
            ScrollView {
                LazyVGrid(columns: [GridItem(.flexible(), spacing: 4), GridItem(.flexible(), spacing: 4)], spacing: 4) {
                    ForEach(Array(pages.photos.enumerated()), id: \.element.id) { index, photo in
                        NavigationLink {
                            PhotoView(pages: pages, index: index)
                        } label: {
                            Color.clear
                                .aspectRatio(1, contentMode: .fit)
                                .overlay(Picture(client: pages.client, id: photo.id, size: "small", fit: "square", pixels: 200))
                                .clipped()
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .onAppear {
                            if index >= pages.photos.count - 10 { Task { await pages.more() } }
                        }
                    }
                }
                .padding(.horizontal, 8)
                if let failure = pages.failure {
                    FailureView(failure: failure) { Task { await pages.more() } }
                }
            }
        }
        .navigationTitle(title)
        .task { if pages.photos.isEmpty { await pages.more() } }
    }
}

/// One photo on the whole screen, with its date. The crown or a swipe shows the next.
private struct PhotoView: View {
    @ObservedObject var pages: PhotoPages
    @State private var crown: Double

    init(pages: PhotoPages, index: Int) {
        self.pages = pages
        _crown = State(initialValue: Double(index))
    }

    private var index: Int { max(0, min(Int(crown.rounded()), pages.photos.count - 1)) }

    var body: some View {
        GeometryReader { screen in
            if pages.photos.indices.contains(index) {
                let photo = pages.photos[index]
                Picture(client: pages.client, id: photo.id, size: "large", fit: "original", pixels: Self.pixels)
                    .frame(width: screen.size.width, height: screen.size.height)
                    .clipped()
                    .overlay(alignment: .bottomLeading) {
                        Text(verbatim: Self.written(photo.taken))
                            .font(.system(size: 13))
                            .padding(.horizontal, 10)
                            .padding(.vertical, 2)
                            .background(RoundedRectangle(cornerRadius: 12).fill(Palette.cream))
                            .padding(22)
                    }
            }
        }
        .ignoresSafeArea()
        .focusable(true)
        .digitalCrownRotation($crown, from: 0, through: Double(max(pages.photos.count - 1, 1)), by: 1,
                              sensitivity: .low, isContinuous: false, isHapticFeedbackEnabled: true)
        .gesture(DragGesture(minimumDistance: 20).onEnded { drag in
            let step = drag.translation.width + drag.translation.height < 0 ? 1 : -1
            crown = Double(max(0, min(index + step, pages.photos.count - 1)))
        })
        .onChange(of: index) { now in
            if now >= pages.photos.count - 3 { Task { await pages.more() } }
        }
    }

    private static var pixels: Int {
        let watch = WKInterfaceDevice.current()
        return Int(max(watch.screenBounds.width, watch.screenBounds.height) * watch.screenScale)
    }

    /// "25 December 2025".
    private static func written(_ date: Date) -> String {
        let format = DateFormatter()
        format.dateFormat = "d MMMM yyyy"
        format.timeZone = TimeZone(identifier: "UTC")
        return format.string(from: date)
    }
}
