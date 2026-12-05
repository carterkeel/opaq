import SwiftUI

struct ContentView: View {
    @EnvironmentObject private var model: WatchModel

    var body: some View {
        NavigationStack {
            Group {
                if let s = model.snapshot {
                    if s.circles.isEmpty {
                        Text("Open Opaq on your iPhone to create or join a circle.")
                            .multilineTextAlignment(.center)
                    } else {
                        List {
                            SharingSection(snapshot: s)
                            PeopleSection(people: s.people)
                            if s.circles.count > 1 { CirclesSection(circles: s.circles) }
                        }
                    }
                } else {
                    VStack(spacing: 8) {
                        Image(systemName: "iphone.and.arrow.forward")
                        Text("Open Opaq on your iPhone to connect.")
                            .multilineTextAlignment(.center)
                            .font(.footnote)
                    }
                }
            }
            .navigationTitle("Opaq")
            .alert("Opaq", isPresented: Binding(get: { model.notice != nil }, set: { if !$0 { model.notice = nil } })) {
                Button("OK") { model.notice = nil }
            } message: {
                Text(model.notice ?? "")
            }
        }
        .onAppear { model.refresh() }
    }
}

// MARK: - Sharing

private struct SharingSection: View {
    @EnvironmentObject private var model: WatchModel
    let snapshot: Snapshot

    var body: some View {
        Section {
            if snapshot.sharing {
                NavigationLink {
                    PauseChoices(title: "Pause sharing") { minutes in model.setSharing(false, minutes: minutes) }
                } label: {
                    Label("Sharing", systemImage: "location.fill").foregroundStyle(.blue)
                }
            } else {
                Button { model.setSharing(true) } label: {
                    VStack(alignment: .leading) {
                        Label("Paused", systemImage: "location.slash.fill").foregroundStyle(.red)
                        if snapshot.sharingResumeAt > 0 {
                            Text("Until \(Date(timeIntervalSince1970: snapshot.sharingResumeAt), style: .time). Tap to start sharing.")
                                .font(.caption2).foregroundStyle(.secondary)
                        } else {
                            Text("Tap to start sharing.").font(.caption2).foregroundStyle(.secondary)
                        }
                    }
                }
            }
            Button { model.updateLocation() } label: { Label("Update my location", systemImage: "arrow.clockwise") }
                .disabled(!snapshot.sharing)
        }
    }
}

private struct PauseChoices: View {
    @Environment(\.dismiss) private var dismiss
    let title: String
    let choose: (Int) -> Void

    var body: some View {
        List {
            ForEach([(15, "For 15 minutes"), (60, "For 1 hour"), (480, "For 8 hours"), (0, "Until I turn it on")], id: \.0) { minutes, label in
                Button(label) { choose(minutes); dismiss() }
            }
        }
        .navigationTitle(title)
    }
}

// MARK: - Circles

private struct CirclesSection: View {
    @EnvironmentObject private var model: WatchModel
    let circles: [Snapshot.Circle]

    var body: some View {
        Section("Circles") {
            ForEach(circles) { c in
                if c.paused {
                    Button { model.setCircle(c.id, paused: false) } label: {
                        Label("\(c.name): paused", systemImage: "location.slash").foregroundStyle(.red)
                    }
                } else {
                    NavigationLink {
                        PauseChoices(title: c.name) { minutes in model.setCircle(c.id, paused: true, minutes: minutes) }
                    } label: {
                        Label(c.name, systemImage: "location")
                    }
                }
            }
        }
    }
}

// MARK: - People

private struct PeopleSection: View {
    let people: [Snapshot.Person]

    var body: some View {
        Section("People") {
            if people.isEmpty {
                Text("No one else yet.").foregroundStyle(.secondary)
            }
            // Offline is worked out from the time, so it stays right without a new snapshot.
            TimelineView(.periodic(from: .now, by: 60)) { context in
                ForEach(people) { PersonRow(person: $0, now: context.date) }
            }
        }
    }
}

private struct PersonRow: View {
    let person: Snapshot.Person
    let now: Date

    private var offline: Bool { person.state == "offline" || now.timeIntervalSince1970 > person.offlineAt }
    private var live: Bool { !offline && (person.state == "exact" || person.state == "approximate") }

    var body: some View {
        HStack(spacing: 8) {
            Avatar(name: person.name, color: person.color, ring: ring)
            VStack(alignment: .leading, spacing: 1) {
                Text(person.name).font(.headline).lineLimit(1)
                Text(summary).font(.caption2).foregroundStyle(.secondary).lineLimit(2)
            }
            Spacer(minLength: 0)
            if let b = person.battery, live {
                Text("\(b)%").font(.caption2).foregroundStyle(b <= 20 ? .red : .secondary)
            }
        }
        .accessibilityElement(children: .combine)
    }

    private var ring: Color {
        switch person.state {
        case "exact": return offline ? .gray : .blue
        case "approximate": return offline ? .gray : .green
        default: return .gray
        }
    }

    private var when: String {
        let age = max(0, now.timeIntervalSince1970 - person.time)
        if age < 60 { return "just now" }
        if age < 3600 { return "\(Int(age / 60)) min ago" }
        if age < 86_400 { return "\(Int(age / 3600)) h ago" }
        return "\(Int(age / 86_400)) d ago"
    }

    /// "At Home · Still · 3 min ago", "Driving · 40 mph · 2.1 mi NE", "Offline · last seen 2 h ago".
    private var summary: String {
        switch person.state {
        case "none": return "No location yet"
        case "paused": return "Sharing paused · \(when)"
        default: break
        }
        if offline { return "Offline · last seen \(when)" }
        var parts: [String] = []
        if let place = person.place { parts.append("At \(place)") }
        switch person.activity {
        case "still": if person.place == nil { parts.append("Still") }
        case "walking": parts.append("Walking")
        case "driving":
            parts.append("Driving")
            if let v = person.speed { parts.append(v < 1 ? "stopped" : speedText(v)) }
        default: break
        }
        if person.state == "approximate" {
            parts.append("Approximate")
        } else if person.place == nil, let m = person.meters, let b = person.bearing {
            parts.append(m < 100 ? "Nearby" : "\(distanceText(Double(m))) \(compass(b))")
        }
        parts.append(when)
        return parts.joined(separator: " · ")
    }

    private func distanceText(_ meters: Double) -> String {
        let f = MeasurementFormatter()
        f.unitOptions = .naturalScale
        f.numberFormatter.maximumFractionDigits = meters < 10_000 ? 1 : 0
        return f.string(from: Measurement(value: meters, unit: UnitLength.meters))
    }

    private func speedText(_ mps: Double) -> String {
        let f = MeasurementFormatter()
        f.unitOptions = .naturalScale
        f.numberFormatter.maximumFractionDigits = 0
        return f.string(from: Measurement(value: mps, unit: UnitSpeed.metersPerSecond))
    }

    private func compass(_ degrees: Int) -> String {
        let names = ["N", "NE", "E", "SE", "S", "SW", "W", "NW"]
        return names[Int((Double(degrees) / 45).rounded()) % 8]
    }
}

// MARK: - Avatar

/// The letter avatar, in the same twelve hues as the phone (a photo isn't sent to the watch).
private struct Avatar: View {
    let name: String
    let color: Int?
    let ring: Color

    private static let hues: [Color] = [
        Color(red: 0x38 / 255, green: 0x38 / 255, blue: 0xF5 / 255), Color(red: 0x12 / 255, green: 0x51 / 255, blue: 0xD3 / 255),
        Color(red: 0x08 / 255, green: 0x6D / 255, blue: 0xA0 / 255), Color(red: 0x06 / 255, green: 0x79 / 255, blue: 0x06 / 255),
        Color(red: 0x66 / 255, green: 0x1A / 255, blue: 0xFF / 255), Color(red: 0x9F / 255, green: 0x00 / 255, blue: 0xF0 / 255),
        Color(red: 0xB8 / 255, green: 0x05 / 255, blue: 0x7C / 255), Color(red: 0xBE / 255, green: 0x04 / 255, blue: 0x04 / 255),
        Color(red: 0x83 / 255, green: 0x6B / 255, blue: 0x01 / 255), Color(red: 0x7D / 255, green: 0x6F / 255, blue: 0x40 / 255),
        Color(red: 0x4F / 255, green: 0x4F / 255, blue: 0x6D / 255), Color(red: 0x5C / 255, green: 0x5C / 255, blue: 0x5C / 255),
    ]

    var body: some View {
        // Without a chosen colour, one from the name that stays the same between launches.
        let index = color ?? name.unicodeScalars.reduce(0) { ($0 &* 31 &+ Int($1.value)) % 1000 }
        let hue = Self.hues[(index % Self.hues.count + Self.hues.count) % Self.hues.count]
        Text(String(name.trimmingCharacters(in: .whitespaces).first ?? "?").uppercased())
            .font(.system(size: 16, weight: .semibold))
            .foregroundStyle(.white)
            .frame(width: 32, height: 32)
            .background(hue.opacity(0.85), in: Circle())
            .overlay(Circle().stroke(ring, lineWidth: 2))
    }
}
