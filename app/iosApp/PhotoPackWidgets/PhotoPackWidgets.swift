import SwiftUI
import UIKit
import WidgetKit

// The home screen widgets. They do not use the Kotlin framework of the app: a widget may only use a little memory.

private let cream = Color(red: 0xF9 / 255, green: 0xF2 / 255, blue: 0xE6 / 255)
private let brown = Color(red: 0x62 / 255, green: 0x20 / 255, blue: 0x0C / 255)
private let edge = Color(red: 0xE0 / 255, green: 0xD0 / 255, blue: 0xC0 / 255)

struct PictureEntry: TimelineEntry {
    let date: Date
    let picture: WidgetPicture?
}

private func entry(_ source: WidgetSource, _ context: TimelineProviderContext) async -> PictureEntry {
    // No iPhone has more than three pixels to a point.
    let pixels = max(context.displaySize.width, context.displaySize.height) * 3
    let picture = await WidgetLibrary.picture(source, key: "\(source.key)-\(context.family)", pixels: Int(pixels))
    return PictureEntry(date: Date(), picture: picture)
}

// The next photo after an hour.
private func nextHour(_ entry: PictureEntry) -> Timeline<PictureEntry> {
    Timeline(entries: [entry], policy: .after(Date().addingTimeInterval(60 * 60)))
}

struct FeaturedProvider: TimelineProvider {
    func placeholder(in context: Context) -> PictureEntry { PictureEntry(date: Date(), picture: nil) }

    func getSnapshot(in context: Context, completion: @escaping (PictureEntry) -> Void) {
        Task { completion(await entry(.featured, context)) }
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<PictureEntry>) -> Void) {
        Task { completion(nextHour(await entry(.featured, context))) }
    }
}

struct AlbumProvider: AppIntentTimelineProvider {
    func placeholder(in context: Context) -> PictureEntry { PictureEntry(date: Date(), picture: nil) }

    func snapshot(for configuration: AlbumIntent, in context: Context) async -> PictureEntry {
        await entry(configuration.source, context)
    }

    func timeline(for configuration: AlbumIntent, in context: Context) async -> Timeline<PictureEntry> {
        nextHour(await entry(configuration.source, context))
    }
}

private struct PictureView: View {
    let entry: PictureEntry

    var body: some View {
        ZStack(alignment: .bottomLeading) {
            if let picture = entry.picture {
                Text(picture.caption)
                    .font(.system(size: 13))
                    .foregroundStyle(brown)
                    .lineLimit(1)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 2)
                    .background(cream, in: RoundedRectangle(cornerRadius: 12))
            } else {
                // Nobody is logged in, the photos are locked behind Face ID, or there are none yet.
                Text("Open PhotoPack")
                    .font(.system(size: 16))
                    .foregroundStyle(brown)
            }
        }
        .padding(16)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomLeading)
        .containerBackground(for: .widget) { backdrop }
        .widgetURL(entry.picture.flatMap { URL(string: "photopack://photo/\($0.id)") })
    }

    @ViewBuilder private var backdrop: some View {
        if let picture = entry.picture {
            GeometryReader { space in
                fullColor(Image(uiImage: picture.image).resizable())
                    .scaledToFill()
                    .frame(width: space.size.width, height: space.size.height)
                    .clipped()
            }
        } else {
            ZStack {
                ContainerRelativeShape().fill(cream)
                ContainerRelativeShape().strokeBorder(edge)
            }
        }
    }

    // A tinted home screen must not paint the photo over.
    @ViewBuilder private func fullColor(_ image: Image) -> some View {
        if #available(iOS 18.0, *) {
            image.widgetAccentedRenderingMode(.fullColor)
        } else {
            image
        }
    }
}

// The sizes that Apple's own photo widgets have on an iPhone. The extra large one came with iOS 27.
private var families: [WidgetFamily] {
    var all: [WidgetFamily] = [.systemSmall, .systemMedium, .systemLarge]
    #if compiler(>=6.4)
    if #available(iOS 27.0, *) {
        all.append(.systemExtraLargePortrait)
    }
    #endif
    return all
}

/// Photos taken on this day in earlier years.
struct FeaturedWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "featured", provider: FeaturedProvider()) { PictureView(entry: $0) }
            .configurationDisplayName("Featured")
            .description("Photos from this day in earlier years")
            .supportedFamilies(families)
            .contentMarginsDisabled()
            .containerBackgroundRemovable(false)
    }
}

/// The photos of one album, the favorites to begin with.
struct AlbumWidget: Widget {
    var body: some WidgetConfiguration {
        AppIntentConfiguration(kind: "album", intent: AlbumIntent.self, provider: AlbumProvider()) { PictureView(entry: $0) }
            .configurationDisplayName("Album")
            .description("Photos from an album")
            .supportedFamilies(families)
            .contentMarginsDisabled()
            .containerBackgroundRemovable(false)
    }
}

@main
struct PhotoPackWidgetBundle: WidgetBundle {
    var body: some Widget {
        FeaturedWidget()
        AlbumWidget()
    }
}
