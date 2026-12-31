import AppIntents
import WidgetKit

private let favouritesId = "favourites"

/// What the album widget can be set to: the favorites, or an album.
struct AlbumEntity: AppEntity {
    static var typeDisplayRepresentation: TypeDisplayRepresentation = "Album"
    static var defaultQuery = AlbumQuery()

    /// "favourites", or the attached folder and the path below it with a slash between.
    let id: String
    let title: String

    var displayRepresentation: DisplayRepresentation { DisplayRepresentation(title: "\(title)") }

    static var favourites: AlbumEntity { AlbumEntity(id: favouritesId, title: String(localized: "Favourites")) }
}

struct AlbumQuery: EntityQuery {
    func entities(for identifiers: [AlbumEntity.ID]) async throws -> [AlbumEntity] {
        let all = try await suggestedEntities()
        // An album that cannot be listed now stays chosen, under the name of its folder.
        return identifiers.map { id in
            all.first { $0.id == id } ?? AlbumEntity(id: id, title: id.split(separator: "/").last.map(String.init) ?? id)
        }
    }

    func suggestedEntities() async throws -> [AlbumEntity] {
        let albums = await WidgetLibrary.albums()
        return [AlbumEntity.favourites] + albums.map { AlbumEntity(id: "\($0.folderId)/\($0.path)", title: $0.title) }
    }

    func defaultResult() async -> AlbumEntity? { AlbumEntity.favourites }
}

struct AlbumIntent: WidgetConfigurationIntent {
    static var title: LocalizedStringResource = "Album"

    @Parameter(title: "Album")
    var album: AlbumEntity?

    var source: WidgetSource {
        let chosen = album ?? AlbumEntity.favourites
        let parts = chosen.id.split(separator: "/", maxSplits: 1).map(String.init)
        if chosen.id == favouritesId || parts.count != 2 { return .favourites(title: AlbumEntity.favourites.title) }
        return .album(folderId: parts[0], path: parts[1], title: chosen.title)
    }
}
