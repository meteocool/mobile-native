import CoreLocation
import MeteocoolShared
import SwiftUI
import WidgetKit

/// One timeline entry: the nowcast, or nil when there is no position to forecast for.
struct NowcastEntry: TimelineEntry {
    let date: Date
    let nowcast: WidgetNowcast?
    let peak: String?
}

struct NowcastProvider: TimelineProvider {
    private let bridge = WidgetBridge()

    func placeholder(in context: Context) -> NowcastEntry {
        NowcastEntry(date: Date(), nowcast: nil, peak: nil)
    }

    func getSnapshot(in context: Context, completion: @escaping (NowcastEntry) -> Void) {
        load(completion)
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<NowcastEntry>) -> Void) {
        load { entry in
            // The radar updates every five minutes; WidgetKit budgets refreshes, so ask for one every 15.
            completion(Timeline(entries: [entry], policy: .after(Date().addingTimeInterval(15 * 60))))
        }
    }

    private func load(_ completion: @escaping (NowcastEntry) -> Void) {
        // Prefer the widget's own location (NSWidgetUsesLocation), else the last fix the app shared.
        if let location = CLLocationManager().location, Date().timeIntervalSince(location.timestamp) < 3600 {
            bridge.saveFix(lat: location.coordinate.latitude, lon: location.coordinate.longitude)
        }
        guard let fix = bridge.lastFix(), fix.count == 2 else {
            completion(NowcastEntry(date: Date(), nowcast: nil, peak: nil))
            return
        }
        bridge.load(lat: fix[0].doubleValue, lon: fix[1].doubleValue) { nowcast in
            completion(NowcastEntry(date: Date(), nowcast: nowcast, peak: bridge.peakRate(nowcast: nowcast)))
        }
    }
}

/// Bar colours per rain level, light rain to extreme; the same as the Android widget.
private let levelColours: [Color] = [
    Color(red: 0.55, green: 0.72, blue: 0.91), Color(red: 0.16, green: 0.44, blue: 0.77),
    Color(red: 0.11, green: 0.27, blue: 0.50), Color(red: 0.48, green: 0.18, blue: 0.75),
    Color(red: 0.75, green: 0.15, blue: 0.18),
]

struct NowcastWidgetView: View {
    let entry: NowcastEntry

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(headline).font(.subheadline.weight(.semibold)).lineLimit(2)
            if let nowcast = entry.nowcast, !nowcast.bars.isEmpty {
                bars(nowcast)
                HStack {
                    Text("widget.now")
                    Spacer()
                    Text(String(format: String(localized: "widget.in_minutes"), Int(nowcast.bars.count) * Int(nowcast.interval) / 60))
                }.font(.caption2).foregroundStyle(.secondary)
            }
            Spacer(minLength: 0)
            Text(footer).font(.caption2).foregroundStyle(.secondary).lineLimit(1)
        }
        .containerBackground(.background, for: .widget)
    }

    private func bars(_ nowcast: WidgetNowcast) -> some View {
        GeometryReader { geo in
            HStack(alignment: .bottom, spacing: 1) {
                ForEach(Array(nowcast.bars.enumerated()), id: \.offset) { _, bar in
                    let level = bar.level?.intValue
                    Rectangle()
                        .fill(level.map { levelColours[min(max($0, 0), levelColours.count - 1)] } ?? Color.secondary.opacity(0.25))
                        .frame(height: max(2, CGFloat(bar.height) * geo.size.height))
                }
            }.frame(maxHeight: .infinity, alignment: .bottom)
        }.frame(height: 44)
    }

    private var headline: String {
        guard let nowcast = entry.nowcast else { return String(localized: "widget.no_location") }
        let level = nowcast.level >= 0 ? levelName(Int(nowcast.level)) : ""
        switch nowcast.kind {
        case "STARTS_IN":
            return nowcast.minutes <= 0
                ? String(format: String(localized: "widget.starts_now"), level)
                : String(format: String(localized: "widget.starts_in"), level, Int(nowcast.minutes))
        case "RAINING_NOW": return String(format: String(localized: "widget.raining"), level)
        case "DRY": return String(localized: "widget.dry")
        default: return String(localized: "widget.unavailable")
        }
    }

    private var footer: String {
        var parts: [String] = []
        if let peak = entry.peak { parts.append(String(format: String(localized: "widget.peak"), peak)) }
        if let nowcast = entry.nowcast {
            let updated = Date(timeIntervalSince1970: TimeInterval(nowcast.updated))
            parts.append(String(format: String(localized: "widget.updated"), updated.formatted(date: .omitted, time: .shortened)))
        }
        return parts.joined(separator: " · ")
    }

    private func levelName(_ level: Int) -> String {
        switch level {
        case 0: return String(localized: "widget.level.light")
        case 1: return String(localized: "widget.level.rain")
        case 2: return String(localized: "widget.level.heavy")
        default: return String(localized: "widget.level.intense")
        }
    }
}

@main
struct MeteocoolWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "NowcastWidget", provider: NowcastProvider()) { entry in
            NowcastWidgetView(entry: entry)
        }
        .configurationDisplayName("widget.name")
        .description("widget.description")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}
