import CoreLocation
import Foundation
import Observation

/// One entry of the bike log. `data`'s keys are the same on Android and iPhone (supabase `my_items`).
struct LogItem: Identifiable {
  var id: String
  var kind: String
  var at: Date
  var data: JSON
  var deleted = false
  var dirty = false
  func num(_ k: String) -> Double? { Rows.num(data, k) }
  func text(_ k: String) -> String? { Rows.str(data, k) }
  func date(_ k: String) -> Date? { Time.parse(text(k)) }
  var path: [(Double, Double)] { text("path").map(Polyline.decode) ?? [] }
}

/// My bike: fuel, service, papers, the parked spot and solo rides. It lives on the phone, so it works
/// without signing in or signal; signed in, it syncs between the rider's phones (Android: Garage.kt).
@MainActor @Observable final class Garage {
  static let shared = Garage()
  private var stored: [LogItem] = []
  @ObservationIgnored private var cursor: String?
  @ObservationIgnored private var syncing = false
  @ObservationIgnored private let file = URL.applicationSupportDirectory.appending(path: "bike-log.json")

  var items: [LogItem] { stored.filter { !$0.deleted }.sorted { $0.at > $1.at } }
  func of(_ kind: String) -> [LogItem] { items.filter { $0.kind == kind } }
  var bike: LogItem? { of("bike").first }
  var parked: LogItem? { of("park").first }
  var odometer: Double? { items.filter { ["bike", "fuel", "service"].contains($0.kind) }.compactMap { $0.num("odo") }.max() }
  var mileage: Double? {
    BikeMath.mileage(of("fuel").compactMap { f in
      guard let odo = f.num("odo"), let l = f.num("litres") else { return nil }
      return BikeMath.Fill(odo: odo, litres: l, full: f.data["full"] as? Bool ?? true)
    })
  }

  private init() {
    try? FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
    guard !Demo.on, let d = try? Data(contentsOf: file), let o = try? JSONSerialization.jsonObject(with: d) as? JSON else { return }
    cursor = o["cursor"] as? String
    stored = (o["items"] as? [JSON] ?? []).compactMap(Self.item)
  }

  private static func item(_ o: JSON) -> LogItem? {
    guard let id = o["id"] as? String, let kind = o["kind"] as? String, let at = Time.parse(o["at"] as? String) else { return nil }
    return LogItem(id: id, kind: kind, at: at, data: o["data"] as? JSON ?? [:], deleted: o["deleted"] as? Bool ?? false, dirty: o["dirty"] as? Bool ?? false)
  }

  func save(_ kind: String, _ data: JSON, id: String = UUID().uuidString.lowercased(), at: Date = .now) {
    stored.removeAll { $0.id == id }
    stored.append(LogItem(id: id, kind: kind, at: at, data: data, dirty: true))
    changed()
  }

  func delete(_ id: String) {
    guard let i = stored.firstIndex(where: { $0.id == id }) else { return }
    stored[i].deleted = true; stored[i].dirty = true; stored[i].data = [:]
    changed()
  }

  func park(_ l: CLLocation) {
    save("park", ["lat": l.coordinate.latitude, "lng": l.coordinate.longitude], id: parked?.id ?? UUID().uuidString.lowercased())
  }

  private func changed() { write(); Reminders.schedule(Rides.shared); sync() }

  private func write() {
    guard !Demo.on else { return }
    let o: JSON = ["cursor": nul(cursor), "items": stored.map {
      ["id": $0.id, "kind": $0.kind, "at": Time.format($0.at), "data": $0.data, "deleted": $0.deleted, "dirty": $0.dirty] as JSON }]
    if let d = try? JSONSerialization.data(withJSONObject: o) { try? d.write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication]) }
  }

  /// Send what changed here, then take what changed on the rider's other phone.
  func sync() {
    let rides = Rides.shared
    guard rides.signedIn, !syncing, !Demo.on else { return }
    syncing = true
    Task {
      var again = false
      defer { syncing = false; if again { sync() } }
      do {
        let sending = stored.filter(\.dirty)
        for start in stride(from: 0, to: sending.count, by: 50) {
          let rows: [JSON] = sending[start..<min(start + 50, sending.count)].map {
            ["id": $0.id, "kind": $0.kind, "at": Time.format($0.at), "data": $0.data, "deleted": $0.deleted] }
          try await rides.call("POST", "/rest/v1/my_items?on_conflict=id", rows: rows, prefer: "resolution=merge-duplicates,return=minimal")
        }
        // Anything edited again while it was being sent stays marked.
        for s in sending {
          if let i = stored.firstIndex(where: { $0.id == s.id }), stored[i].at == s.at, stored[i].deleted == s.deleted,
             NSDictionary(dictionary: stored[i].data).isEqual(to: s.data) { stored[i].dirty = false }
        }
        let before = cursor
        let since = cursor.flatMap { $0.addingPercentEncoding(withAllowedCharacters: .alphanumerics) }.map { "&updated_at=gte.\($0)" } ?? ""
        let rows = try await rides.select("my_items?select=*&order=updated_at.asc&limit=500\(since)")
        for r in rows {
          cursor = r["updated_at"] as? String ?? cursor
          guard let new = Self.item(r) else { continue }
          if let i = stored.firstIndex(where: { $0.id == new.id }) { if !stored[i].dirty { stored[i] = new } } else { stored.append(new) }
        }
        again = rows.count == 500 && cursor != before
        write()
        Reminders.schedule(rides)
      } catch {}
    }
  }

  /// Signing out takes the account's log off this phone; anything not sent yet stays.
  func signedOut() { stored.removeAll { !$0.dirty }; cursor = nil; write() }

  func preview(_ items: [LogItem]) { stored = items }

  struct Due: Hashable {
    var title: String; var days: Int?; var km: Int?
    var overdue: Bool { (days ?? 1) < 0 || (km ?? 1) < 0 }
    var text: String {
      if let d = days { return d < 0 ? "\(title) ran out \(-d == 1 ? "1 day" : "\(-d) days") ago" : d == 0 ? "\(title) is due today" : d == 1 ? "\(title) is due tomorrow" : "\(title) in \(d) days" }
      let k = km ?? 0
      return k < 0 ? "\(title) is \(-k) km overdue" : "\(title) in \(k) km"
    }
  }

  /// Papers running out within 30 days, and service due by date or distance.
  func due(now: Date = .now) -> [Due] {
    let odo = odometer
    var out = of("paper").compactMap { p -> Due? in
      guard let end = p.date("expires") else { return nil }
      let d = BikeMath.daysUntil(end, now)
      return d <= 30 ? Due(title: p.text("title") ?? "Paper", days: d) : nil
    }
    // The newest entry of each kind of service counts; older ones are history.
    var seen = Set<String>()
    for s in of("service") where seen.insert((s.text("title") ?? "").lowercased()).inserted {
      var km: Int?, days: Int?
      if let every = s.num("everyKm"), let done = s.num("odo"), let odo { km = Int(done + every - odo) }
      if let m = s.num("everyMonths"), let end = Calendar.current.date(byAdding: .month, value: Int(m), to: s.at) { days = BikeMath.daysUntil(end, now) }
      if let d = days, d > 14 { days = nil }
      if let k = km, k > 300 { km = nil }
      if km != nil || days != nil { out.append(Due(title: s.text("title") ?? "Service", days: days, km: km)) }
    }
    return out.sorted { ($0.days ?? 0) < ($1.days ?? 0) }
  }
}

/// Records a ride of one's own, with the screen off too, into the bike log. Points go to a file as they come.
@MainActor @Observable final class RideRecorder {
  static let shared = RideRecorder()
  private(set) var km: Double?
  @ObservationIgnored private var points: [(Double, Double, Date)] = []
  @ObservationIgnored private let file = URL.applicationSupportDirectory.appending(path: "ride-now.csv")

  private init() {
    // A ride left over from a killed app: saved now.
    points = ((try? String(contentsOf: file, encoding: .utf8)) ?? "").split(separator: "\n").compactMap { line in
      let p = line.split(separator: ",").compactMap { Double($0) }
      return p.count == 3 ? (p[0], p[1], Date(timeIntervalSince1970: p[2])) : nil
    }
    if !points.isEmpty { save() }
  }

  func start() {
    guard km == nil, Rides.shared.sharing?.tripId == nil else { return }
    points = []; km = 0
    Rides.shared.sharer.start(background: true)
  }

  func add(_ f: LocationSharer.Fix) {
    guard let sum = km, f.accuracy <= 40 else { return }
    if let last = points.last {
      let d = Geo.km(last.0, last.1, f.lat, f.lng), hours = f.at.timeIntervalSince(last.2) / 3600
      // Every 3 s is plenty, and a jump faster than any bike is a bad fix.
      // Under 5 m is GPS wobble of a parked bike.
      if hours < 3.0 / 3600 || d / hours > 250 || d < 0.005 { return }
      km = sum + d
    }
    points.append((f.lat, f.lng, f.at))
    let line = Data("\(f.lat),\(f.lng),\(f.at.timeIntervalSince1970)\n".utf8)
    if let h = try? FileHandle(forWritingTo: file) { defer { try? h.close() }; _ = try? h.seekToEnd(); try? h.write(contentsOf: line) }
    else { try? line.write(to: file, options: .completeFileProtectionUntilFirstUserAuthentication) }
  }

  func stop() {
    guard km != nil else { return }
    km = nil
    if Rides.shared.sharing == nil { Rides.shared.sharer.stop() }
    save()
  }

  private func save() {
    defer { points = []; try? FileManager.default.removeItem(at: file) }
    let legs = zip(points, points.dropFirst())
    let km = legs.reduce(0) { $0 + Geo.km($1.0.0, $1.0.1, $1.1.0, $1.1.1) }
    guard km >= 0.5, let first = points.first, let last = points.last else { return }
    // Time on the move: gaps over two minutes are stops.
    let moving = legs.reduce(0.0) { let t = $1.1.2.timeIntervalSince($1.0.2); return $0 + (t < 120 ? t : 0) }
    Garage.shared.save("ride", ["km": (km * 100).rounded() / 100, "min": (moving / 6).rounded() / 10, "end": Time.format(last.2),
                                "path": Polyline.encode(Polyline.thin(points, 2000).map { ($0.0, $0.1) })], at: first.2)
  }
}
