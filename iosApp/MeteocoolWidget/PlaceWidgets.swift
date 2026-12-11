import AppIntents
import CoreLocation
import MeteocoolShared
import SwiftUI
import WidgetKit

// The configurable Radar and Forecast widgets. Their place is picked in the widget's own
// edit sheet: the current location (used only while the app may use it) or a place
// found with Apple's geocoder, which needs no location permission. Picking on a map is
// Android only: a widget's edit sheet has no room for a map.

/// A widget's place: the current location, or a fixed position with its name.
struct PlaceEntity: AppEntity {
    static let current = PlaceEntity(id: "current", name: String(localized: "widget.place.current"), lat: nil, lon: nil)

    let id: String
    let name: String
    let lat: Double?
    let lon: Double?

    static var typeDisplayRepresentation: TypeDisplayRepresentation = "widget.place"
    static var defaultQuery = PlaceQuery()
    var displayRepresentation: DisplayRepresentation { DisplayRepresentation(title: "\(name)") }

    init(id: String, name: String, lat: Double?, lon: Double?) {
        self.id = id
        self.name = name
        self.lat = lat
        self.lon = lon
    }

    /// A found place; its id carries the position, so the widget needs no store of its own.
    init(name: String, lat: Double, lon: Double) {
        self.init(id: String(format: "%.4f,%.4f,%@", lat, lon, name), name: name, lat: lat, lon: lon)
    }

    /// The place an id stands for; ids are written by [init(name:lat:lon:)].
    static func from(id: String) -> PlaceEntity? {
        if id == current.id { return current }
        let parts = id.split(separator: ",", maxSplits: 2).map(String.init)
        guard parts.count == 3, let lat = Double(parts[0]), let lon = Double(parts[1]),
              (-90...90).contains(lat), (-180...180).contains(lon) else { return nil }
        return PlaceEntity(name: parts[2], lat: lat, lon: lon)
    }
}

struct PlaceQuery: EntityStringQuery {
    func entities(for identifiers: [String]) async throws -> [PlaceEntity] {
        identifiers.compactMap(PlaceEntity.from(id:))
    }

    func suggestedEntities() async throws -> [PlaceEntity] { [PlaceEntity.current] }

    /// The search field of the edit sheet: Apple's geocoder, up to five places.
    func entities(matching string: String) async throws -> [PlaceEntity] {
        let text = string.trimmingCharacters(in: .whitespaces)
        guard !text.isEmpty else { return [PlaceEntity.current] }
        // No match is an empty list; any other geocoder failure (offline, throttled)
        // surfaces as an error, so the sheet doesn't claim the place doesn't exist.
        let marks: [CLPlacemark]
        do {
            marks = try await CLGeocoder().geocodeAddressString(text)
        } catch let error as CLError where error.code == .geocodeFoundNoResult {
            marks = []
        }
        return marks.prefix(5).compactMap { mark in
            guard let location = mark.location else { return nil }
            let parts = [mark.locality ?? mark.name, mark.administrativeArea, mark.country].compactMap { $0 }
            var seen = Set<String>()
            let name = parts.filter { seen.insert($0).inserted }.joined(separator: ", ")
            return PlaceEntity(name: String((name.isEmpty ? text : name).prefix(200)),
                               lat: location.coordinate.latitude, lon: location.coordinate.longitude)
        }
    }
}

enum AreaOption: String, AppEnum {
    case local, regional, wide, country
    static var typeDisplayRepresentation: TypeDisplayRepresentation = "widget.area"
    static var caseDisplayRepresentations: [AreaOption: DisplayRepresentation] = [
        .local: "widget.area.local", .regional: "widget.area.regional", .wide: "widget.area.wide", .country: "widget.area.country",
    ]
    /// The same zoom levels as WidgetConfig.ZOOMS.
    var zoom: Double {
        switch self {
        case .local: 11
        case .regional: 9.5
        case .wide: 8
        case .country: 6.5
        }
    }
}

enum RangeOption: String, AppEnum {
    case hour, twoHours, aroundNow, all
    static var typeDisplayRepresentation: TypeDisplayRepresentation = "widget.range"
    static var caseDisplayRepresentations: [RangeOption: DisplayRepresentation] = [
        .hour: "widget.range.hour", .twoHours: "widget.range.twoHours", .aroundNow: "widget.range.aroundNow", .all: "widget.range.all",
    ]
    var range: WidgetRange {
        switch self {
        case .hour: .hour
        case .twoHours: .twoHours
        case .aroundNow: .aroundNow
        case .all: .all
        }
    }
}

struct RadarIntent: WidgetConfigurationIntent {
    static var title: LocalizedStringResource = "widget.radar.name"
    @Parameter(title: "widget.place") var place: PlaceEntity?
    @Parameter(title: "widget.area", default: .regional) var area: AreaOption
}

struct ForecastIntent: WidgetConfigurationIntent {
    static var title: LocalizedStringResource = "widget.forecast.name"
    @Parameter(title: "widget.place") var place: PlaceEntity?
    @Parameter(title: "widget.range", default: .twoHours) var range: RangeOption
    @Parameter(title: "widget.showMap", default: true) var showMap: Bool
    @Parameter(title: "widget.area", default: .regional) var area: AreaOption
}

struct PlaceEntry: TimelineEntry {
    let date: Date
    let name: String
    /// nil without a position: the current location without the permission.
    let position: (Double, Double)?
    let forecast: WidgetForecast?
    let map: UIImage?
    let zoom: Double
}

private let bridge = WidgetBridge()

/// Loads one place's forecast, and its map when [mapWide] says which shape to fetch.
private func loadEntry(place: PlaceEntity?, range: WidgetRange, zoom: Double, mapWide: Bool?) async -> PlaceEntry {
    let place = place ?? PlaceEntity.current
    var position: (Double, Double)?
    if let lat = place.lat, let lon = place.lon {
        position = (lat, lon)
    } else {
        let manager = CLLocationManager()
        let allowed = [.authorizedAlways, .authorizedWhenInUse].contains(manager.authorizationStatus)
        if allowed, let location = manager.location {
            position = (location.coordinate.latitude, location.coordinate.longitude)
        } else if allowed, let fix = bridge.lastFix(), fix.count == 2 {
            position = (fix[0].doubleValue, fix[1].doubleValue)
        }
    }
    guard let (lat, lon) = position else {
        return PlaceEntry(date: Date(), name: place.name, position: nil, forecast: nil, map: nil, zoom: zoom)
    }
    let forecast: WidgetForecast? = await withCheckedContinuation { done in
        bridge.loadForecast(lat: lat, lon: lon, range: range) { done.resume(returning: $0) }
    }
    var map: UIImage?
    if let wide = mapWide, forecast != nil {
        let data: Data? = await withCheckedContinuation { done in
            bridge.loadMap(lat: lat, lon: lon, zoom: zoom, wide: wide) { done.resume(returning: $0) }
        }
        map = data.flatMap { UIImage(data: $0) }?.preparingThumbnail(of: CGSize(width: 600, height: wide ? 300 : 600))
    }
    return PlaceEntry(date: Date(), name: place.name, position: position, forecast: forecast, map: map, zoom: zoom)
}

/// Made-up content for the gallery and placeholders; [mapWide] picks the bundled sample map's shape, nil for none.
private func sampleEntry(range: WidgetRange, mapWide: Bool?) -> PlaceEntry {
    let map = mapWide.flatMap { UIImage(named: $0 ? "SampleMapWide" : "SampleMapSquare") }
    return PlaceEntry(date: Date(), name: "Berlin", position: (52.52, 13.41), forecast: bridge.sampleForecast(range: range), map: map, zoom: 9.5)
}

/// WidgetKit budgets refreshes; ask for one every 15 minutes, as the nowcast does.
private func refreshing(_ entry: PlaceEntry) -> Timeline<PlaceEntry> {
    Timeline(entries: [entry], policy: .after(Date().addingTimeInterval(15 * 60)))
}

struct RadarProvider: AppIntentTimelineProvider {
    func placeholder(in context: Context) -> PlaceEntry { sampleEntry(range: .hour, mapWide: context.family != .systemSmall) }
    func snapshot(for configuration: RadarIntent, in context: Context) async -> PlaceEntry {
        context.isPreview ? placeholder(in: context) : await load(configuration, context)
    }
    func timeline(for configuration: RadarIntent, in context: Context) async -> Timeline<PlaceEntry> {
        refreshing(await load(configuration, context))
    }
    private func load(_ c: RadarIntent, _ context: Context) async -> PlaceEntry {
        await loadEntry(place: c.place, range: .hour, zoom: c.area.zoom, mapWide: context.family != .systemSmall)
    }
}

struct ForecastProvider: AppIntentTimelineProvider {
    func placeholder(in context: Context) -> PlaceEntry { sampleEntry(range: .twoHours, mapWide: true) }
    func snapshot(for configuration: ForecastIntent, in context: Context) async -> PlaceEntry {
        context.isPreview ? sampleEntry(range: configuration.range.range, mapWide: configuration.showMap ? true : nil) : await load(configuration)
    }
    func timeline(for configuration: ForecastIntent, in context: Context) async -> Timeline<PlaceEntry> {
        refreshing(await load(configuration))
    }
    private func load(_ c: ForecastIntent) async -> PlaceEntry {
        await loadEntry(place: c.place, range: c.range.range, zoom: c.area.zoom, mapWide: c.showMap ? true : nil)
    }
}

private func colour(_ argb: Int64) -> Color? {
    guard argb >= 0 else { return nil }
    return Color(.sRGB, red: Double((argb >> 16) & 0xFF) / 255, green: Double((argb >> 8) & 0xFF) / 255,
                 blue: Double(argb & 0xFF) / 255, opacity: Double((argb >> 24) & 0xFF) / 255)
}

private func clock(_ seconds: Int64) -> String {
    Date(timeIntervalSince1970: TimeInterval(seconds)).formatted(date: .omitted, time: .shortened)
}

private func summary(_ entry: PlaceEntry) -> String {
    guard entry.position != nil else { return String(localized: "widget.no_location") }
    switch entry.forecast?.summary {
    case let s as WidgetForecastSummaryRainUntil:
        if let end = s.end { return String(format: String(localized: "widget.rain.until"), clock(end.int64Value)) }
        return String(localized: "widget.rain.continues")
    case let s as WidgetForecastSummaryRainFrom:
        return String(format: String(localized: "widget.rain.from"), clock(s.start))
    case let s as WidgetForecastSummaryDryThrough:
        return String(format: String(localized: "widget.dry.through"), clock(s.end))
    default:
        return String(localized: "widget.unavailable")
    }
}

/// The app's map at the place, as a shared link opens it.
private func link(_ entry: PlaceEntry) -> URL? {
    guard let (lat, lon) = entry.position else { return nil }
    return URL(string: "meteocool://map?latLonZ=\(lat),\(lon),\(entry.zoom)")
}

struct ChartView: View {
    let forecast: WidgetForecast
    var body: some View {
        let steps = forecast.chart
        let colours = bridge.stepColours(steps: steps).map { colour($0.int64Value) }
        let heights = bridge.stepHeights(steps: steps).map { $0.doubleValue }
        GeometryReader { geo in
            HStack(alignment: .bottom, spacing: 1) {
                ForEach(0..<steps.count, id: \.self) { i in
                    RoundedRectangle(cornerRadius: 1.5)
                        .fill(colours[i] ?? Color.secondary.opacity(0.3))
                        .opacity(steps[i].forecast || colours[i] == nil ? 1 : 0.55)
                        .frame(height: colours[i] == nil ? 2 : max(2, geo.size.height * heights[i]))
                }
            }
            .frame(maxHeight: .infinity, alignment: .bottom)
        }
    }
}

struct PlaceWidgetView: View {
    let entry: PlaceEntry
    let chart: Bool
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(entry.name).font(.subheadline.weight(.semibold)).lineLimit(1)
            Text(summary(entry)).font(.caption).foregroundStyle(.secondary).lineLimit(2)
            if chart, let forecast = entry.forecast {
                ChartView(forecast: forecast).frame(height: 32)
            }
            if let map = entry.map {
                Image(uiImage: map).resizable().aspectRatio(contentMode: .fill)
                    .frame(maxWidth: .infinity, maxHeight: .infinity).clipped()
                    .clipShape(RoundedRectangle(cornerRadius: 10))
            } else {
                Spacer(minLength: 0)
            }
            if let asOf = entry.forecast?.asOf {
                Text(String(format: String(localized: "widget.asOf"), clock(asOf))).font(.caption2).foregroundStyle(.secondary).lineLimit(1)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .containerBackground(.background, for: .widget)
        .widgetURL(link(entry))
    }
}

struct RadarWidget: Widget {
    var body: some WidgetConfiguration {
        AppIntentConfiguration(kind: "RadarWidget", intent: RadarIntent.self, provider: RadarProvider()) { entry in
            PlaceWidgetView(entry: entry, chart: false)
        }
        .configurationDisplayName("widget.radar.name")
        .description("widget.radar.description")
        .supportedFamilies([.systemSmall, .systemMedium, .systemLarge])
    }
}

struct ForecastWidget: Widget {
    var body: some WidgetConfiguration {
        AppIntentConfiguration(kind: "ForecastWidget", intent: ForecastIntent.self, provider: ForecastProvider()) { entry in
            PlaceWidgetView(entry: entry, chart: true)
        }
        .configurationDisplayName("widget.forecast.name")
        .description("widget.forecast.description")
        .supportedFamilies([.systemMedium, .systemLarge])
    }
}

@main
struct MeteocoolWidgets: WidgetBundle {
    var body: some Widget {
        MeteocoolWidget()
        RadarWidget()
        ForecastWidget()
    }
}
