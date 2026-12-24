import Foundation

/// The Rides data, the same as Android's rides/RidesModels.kt.
enum Role: String, Codable { case owner, admin, rider
  var canManage: Bool { self != .rider }
  var label: String { switch self { case .owner: "Owner"; case .admin: "Admin"; case .rider: "Rider" } }
}

enum TripStatus: String, Codable { case planned, live, done }

enum Rsvp: String, Codable, CaseIterable { case going, maybe, no
  var label: String { switch self { case .going: "Going"; case .maybe: "Maybe"; case .no: "Not going" } }
}

enum AlertKind: String, Codable { case regroup, fuel, behind, stop, custom }

struct Place: Codable, Hashable {
  var name: String
  var lat: Double?
  var lng: Double?
  var hasPoint: Bool { lat != nil && lng != nil }
}

struct Profile: Hashable { var id: String; var name: String; var bike: String?; var upi: String? }

struct RideGroup: Identifiable, Hashable {
  var id: String
  var name: String
  var description: String?
  var icon: String
  var inviteCode: String
  var role: Role
  var members: Int
}

struct Member: Identifiable, Hashable {
  var userId: String
  var name: String
  var bike: String?
  var role: Role
  var upi: String?
  var id: String { userId }
}

struct Trip: Identifiable, Hashable {
  var id: String
  var groupId: String
  var title: String
  var notes: String?
  var startsAt: Date
  var meet: Place?
  var dest: Place?
  var stops: [Place]
  var status: TripStatus
  var startedAt: Date?
  var endedAt: Date?
  var createdBy: String?
  var rsvps: [String: Rsvp] = [:]
  /// The rider in front and the one at the back, chosen by the organisers.
  var leadId: String?
  var sweepId: String?
  /// The route's places with a point, in riding order.
  var route: [Place] { ([meet].compactMap { $0 } + stops + [dest].compactMap { $0 }).filter(\.hasPoint) }
  var going: Int { rsvps.values.filter { $0 == .going }.count }
}

struct RiderPosition: Identifiable, Hashable {
  var userId: String
  var groupId: String
  var name: String
  var lat: Double
  var lng: Double
  var speed: Double?
  var tripId: String?
  var shareUntil: Date?
  var updatedAt: Date
  var id: String { userId }
  var kmh: Int { Int(max(0, (speed ?? 0) * 3.6)) }
  func age(_ now: Date = .now) -> TimeInterval { max(0, now.timeIntervalSince(updatedAt)) }
  /// No update for two minutes: shown as "last seen".
  func stale(_ now: Date = .now) -> Bool { age(now) > 120 }
}

struct RideAlert: Identifiable, Hashable {
  var id: Int
  var groupId: String
  var tripId: String?
  var userId: String
  var name: String
  var kind: AlertKind
  var text: String?
  var createdAt: Date

  var title: String {
    switch kind {
    case .regroup: "\(name): regroup"
    case .fuel: "\(name): fuel stop"
    case .stop: "\(name) is stopping"
    case .behind: "\(name) fell behind"
    case .custom: name
    }
  }
  var body: String {
    if let text, !text.isEmpty { return text }
    switch kind {
    case .regroup: return "Stop at the next safe place and wait for the group."
    case .fuel: return "Next fuel station."
    case .stop: return "They pulled over."
    case .behind: return "More than 2 km from the rest of the group."
    case .custom: return ""
    }
  }
}

struct RiderStat: Identifiable, Hashable {
  var userId: String; var name: String; var distanceKm: Double; var movingMin: Double; var topKmh: Double; var points: Int
  var id: String { userId }
}

struct TrackPoint: Hashable { var userId: String; var lat: Double; var lng: Double }

struct InvitePeek: Hashable { var id: String; var name: String; var icon: String; var members: Int }

/// A position share in progress: for a live trip, or a manual share until `until`.
struct Sharing: Codable, Hashable { var groupId: String; var tripId: String?; var until: Date? }

// MARK: - Parsing PostgREST rows

typealias JSON = [String: Any]

enum Rows {
  static func str(_ o: JSON, _ k: String) -> String? { (o[k] as? String).flatMap { $0.isEmpty ? nil : $0 } }
  static func num(_ o: JSON, _ k: String) -> Double? { (o[k] as? NSNumber)?.doubleValue }

  static func trip(_ o: JSON) -> Trip {
    var rsvps: [String: Rsvp] = [:]
    for r in (o["trip_rsvps"] as? [JSON]) ?? [] {
      if let u = r["user_id"] as? String, let a = (r["answer"] as? String).flatMap(Rsvp.init(rawValue:)) { rsvps[u] = a }
    }
    func place(_ p: String) -> Place? {
      let name = str(o, "\(p)_name"), lat = num(o, "\(p)_lat"), lng = num(o, "\(p)_lng")
      return name == nil && lat == nil ? nil : Place(name: name ?? "", lat: lat, lng: lng)
    }
    let stops = ((o["stops"] as? [JSON]) ?? []).map { Place(name: ($0["name"] as? String) ?? "", lat: num($0, "lat"), lng: num($0, "lng")) }
    return Trip(id: o["id"] as? String ?? "", groupId: o["group_id"] as? String ?? "", title: o["title"] as? String ?? "",
                notes: str(o, "notes"), startsAt: Time.parse(o["starts_at"] as? String) ?? .now,
                meet: place("meet"), dest: place("dest"), stops: stops,
                status: TripStatus(rawValue: o["status"] as? String ?? "") ?? .planned,
                startedAt: Time.parse(o["started_at"] as? String), endedAt: Time.parse(o["ended_at"] as? String),
                createdBy: str(o, "created_by"), rsvps: rsvps, leadId: str(o, "lead_id"), sweepId: str(o, "sweep_id"))
  }

  static func position(_ o: JSON) -> RiderPosition? {
    guard let u = o["user_id"] as? String, let g = o["group_id"] as? String, let lat = num(o, "lat"), let lng = num(o, "lng") else { return nil }
    return RiderPosition(userId: u, groupId: g, name: ((o["profile"] as? JSON)?["name"] as? String) ?? "Rider", lat: lat, lng: lng,
                         speed: num(o, "speed"), tripId: str(o, "trip_id"), shareUntil: Time.parse(o["share_until"] as? String),
                         updatedAt: Time.parse(o["updated_at"] as? String) ?? .distantPast)
  }

  static func alert(_ o: JSON) -> RideAlert? {
    guard let id = (o["id"] as? NSNumber)?.intValue, let g = o["group_id"] as? String, let u = o["user_id"] as? String else { return nil }
    return RideAlert(id: id, groupId: g, tripId: str(o, "trip_id"), userId: u, name: ((o["profile"] as? JSON)?["name"] as? String) ?? "Rider",
                     kind: AlertKind(rawValue: o["kind"] as? String ?? "") ?? .custom, text: str(o, "text"),
                     createdAt: Time.parse(o["created_at"] as? String) ?? .now)
  }
}

/// ISO-8601 timestamps as PostgREST writes them (fractional seconds of any length, +00:00 offsets).
enum Time {
  private static let pattern = try! NSRegularExpression(pattern: #"(\d{4})-(\d\d)-(\d\d)[T ](\d\d):(\d\d)(?::(\d\d)(?:\.(\d+))?)?(Z|[+-]\d\d(?::?\d\d)?)?"#)

  static func parse(_ text: String?) -> Date? {
    guard let text, let m = pattern.firstMatch(in: text, range: NSRange(text.startIndex..., in: text)) else { return nil }
    func g(_ i: Int) -> String { Range(m.range(at: i), in: text).map { String(text[$0]) } ?? "" }
    var c = DateComponents()
    c.year = Int(g(1)); c.month = Int(g(2)); c.day = Int(g(3)); c.hour = Int(g(4)); c.minute = Int(g(5)); c.second = Int(g(6)) ?? 0
    var cal = Calendar(identifier: .gregorian)
    cal.timeZone = TimeZone(identifier: "UTC")!
    guard var date = cal.date(from: c) else { return nil }
    let frac = g(7)
    if !frac.isEmpty { date += (Double("0.\(frac)") ?? 0) }
    let zone = g(8)
    if !zone.isEmpty && zone != "Z" {
      let sign: Double = zone.first == "-" ? -1 : 1
      let digits = zone.dropFirst().replacingOccurrences(of: ":", with: "")
      let h = Double(digits.prefix(2)) ?? 0, mm = Double(digits.dropFirst(2)) ?? 0
      date -= sign * (h * 3600 + mm * 60)
    }
    return date
  }

  static func format(_ date: Date) -> String {
    let f = ISO8601DateFormatter()
    f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
    return f.string(from: date)
  }
}

enum Geo {
  static func km(_ lat1: Double, _ lng1: Double, _ lat2: Double, _ lng2: Double) -> Double {
    let dLat = (lat2 - lat1) * .pi / 180, dLng = (lng2 - lng1) * .pi / 180
    let a = pow(sin(dLat / 2), 2) + cos(lat1 * .pi / 180) * cos(lat2 * .pi / 180) * pow(sin(dLng / 2), 2)
    return 2 * 6371 * asin(sqrt(min(1, max(0, a))))
  }

  /// Riders more than `gap` km from every other fresh rider, while at least two are fresh (Android: Geo.fellBehind).
  static func fellBehind(_ riders: [RiderPosition], gap: Double = 2, now: Date = .now) -> [RiderPosition] {
    let fresh = riders.filter { !$0.stale(now) }
    guard fresh.count >= 2 else { return [] }
    let behind = fresh.filter { r in !fresh.contains { o in o.userId != r.userId && km(r.lat, r.lng, o.lat, o.lng) <= gap } }
    return behind.count == fresh.count ? [] : behind
  }
}
