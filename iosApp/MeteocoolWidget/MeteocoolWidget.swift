import CoreLocation
import MeteocoolShared
import SwiftUI
import WidgetKit

/// One timeline entry: the nowcast, or nil when there is no position to forecast for.
struct NowcastEntry: TimelineEntry {
    let date: Date
    let nowcast: WidgetNowcast?
    let peak: String?
    /// Each bar's colour in the radar palette chosen in the app; nil where the bar is dry.
    var colours: [Color?] = []
}

struct NowcastProvider: TimelineProvider {
    private let bridge = WidgetBridge()

    func placeholder(in context: Context) -> NowcastEntry {
        NowcastEntry(date: Date(), nowcast: nil, peak: nil)
    }

    func getSnapshot(in context: Context, completion: @escaping (NowcastEntry) -> Void) {
        // The widget gallery must not wait on the network: show the cached nowcast, else a sample.
        if context.isPreview {
            let fix = bridge.lastFix()
            let cached = fix.flatMap { $0.count == 2 ? bridge.cached(lat: $0[0].doubleValue, lon: $0[1].doubleValue) : nil }
            completion(entry(cached ?? bridge.sample()))
            return
        }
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
        // Only while the app may use the location: revoking it also stops the stored fix being sent.
        let manager = CLLocationManager()
        let allowed = [.authorizedAlways, .authorizedWhenInUse].contains(manager.authorizationStatus)
        if allowed, let location = manager.location, Date().timeIntervalSince(location.timestamp) < 3600 {
            bridge.saveFix(lat: location.coordinate.latitude, lon: location.coordinate.longitude)
        }
        guard allowed, let fix = bridge.lastFix(), fix.count == 2 else {
            completion(NowcastEntry(date: Date(), nowcast: nil, peak: nil))
            return
        }
        bridge.load(lat: fix[0].doubleValue, lon: fix[1].doubleValue) { nowcast in
            completion(entry(nowcast))
        }
    }

    private func entry(_ nowcast: WidgetNowcast) -> NowcastEntry {
        let colours: [Color?] = bridge.barColours(nowcast: nowcast).map { argb in
            let value = argb.int64Value
            guard value >= 0 else { return nil }
            return Color(
                .sRGB,
                red: Double((value >> 16) & 0xFF) / 255,
                green: Double((value >> 8) & 0xFF) / 255,
                blue: Double(value & 0xFF) / 255,
                opacity: Double((value >> 24) & 0xFF) / 255
            )
        }
        return NowcastEntry(date: Date(), nowcast: nowcast, peak: bridge.peakRate(nowcast: nowcast), colours: colours)
    }
}

struct NowcastWidgetView: View {
    let entry: NowcastEntry

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(headline).font(.subheadline.weight(.semibold)).lineLimit(2)
            if let nowcast = entry.nowcast, !nowcast.bars.isEmpty {
                bars(nowcast)
                HStack {
                    // The first bar is the latest observation, which can be a few steps old: label it with its clock time then, not "now".
                    if Date().timeIntervalSince1970 - Double(nowcast.start) > Double(nowcast.interval) {
                        Text(Date(timeIntervalSince1970: TimeInterval(nowcast.start)).formatted(date: .omitted, time: .shortened))
                    } else {
                        Text("widget.now")
                    }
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
                ForEach(Array(nowcast.bars.enumerated()), id: \.offset) { index, bar in
                    let colour = index < entry.colours.count ? entry.colours[index] : nil
                    Rectangle()
                        .fill(colour ?? Color.secondary.opacity(0.25))
                        .frame(height: max(2, CGFloat(bar.height) * geo.size.height))
                }
            }.frame(maxHeight: .infinity, alignment: .bottom)
        }.frame(height: 44)
    }

    private var headline: String {
        guard let nowcast = entry.nowcast else { return String(localized: "widget.no_location") }
        let level = nowcast.level >= 0 ? levelName(Int(nowcast.level)) : ""
        switch nowcast.kind {
        case .startsIn:
            return nowcast.minutes <= 0
                ? String(format: String(localized: "widget.starts_now"), level)
                : String(format: String(localized: "widget.starts_in"), level, Int(nowcast.minutes))
        case .rainingNow: return String(format: String(localized: "widget.raining"), level)
        case .dry: return String(localized: "widget.dry")
        default: return String(localized: "widget.unavailable")
        }
    }

    private var footer: String {
        var parts: [String] = []
        if let peak = entry.peak { parts.append(String(format: String(localized: "widget.peak"), peak)) }
        if let updated = entry.nowcast?.updated {
            let updated = Date(timeIntervalSince1970: TimeInterval(updated.int64Value))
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
