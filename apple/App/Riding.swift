import AVFoundation
import CoreLocation
import Foundation
import UserNotifications

// The riding extras' logic, the same as Android's rides/ package: offline track, spoken alerts,
// costs, mileage, rain and reminders.

/// Points of a trip the server doesn't have yet, one JSON line each, so a stretch without signal
/// loses nothing. Each keeps its own time; the server counts a point once (`share_points`).
@MainActor final class OfflineTrack {
  struct Point: Codable, Hashable { var t: String; var a: Double; var o: Double; var s: Double?; var at: Date }
  private let file: URL
  private(set) var waiting: [Point]

  init(file: URL = URL.applicationSupportDirectory.appending(path: "track-queue.jsonl")) {
    self.file = file
    try? FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
    let text = (try? String(contentsOf: file, encoding: .utf8)) ?? ""
    waiting = text.split(separator: "\n").compactMap { try? JSONDecoder().decode(Point.self, from: Data($0.utf8)) }
  }

  func add(_ p: Point) {
    waiting.append(p)
    guard var line = try? JSONEncoder().encode(p) else { return }
    line.append(10)
    if let h = try? FileHandle(forWritingTo: file) { defer { try? h.close() }; _ = try? h.seekToEnd(); try? h.write(contentsOf: line) }
    else { try? line.write(to: file, options: .completeFileProtectionUntilFirstUserAuthentication) }
  }

  /// The oldest waiting points of one trip (a request takes 500).
  func batch(_ max: Int = 400) -> [Point] {
    guard let trip = waiting.first?.t else { return [] }
    return Array(waiting.filter { $0.t == trip }.prefix(max))
  }

  func remove(_ sent: [Point]) {
    let gone = Set(sent)
    waiting.removeAll { gone.contains($0) }
    var out = Data()
    for p in waiting { if let d = try? JSONEncoder().encode(p) { out.append(d); out.append(10) } }
    try? out.write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
  }
}

/// Says ride alerts out loud, with the music turned down meanwhile.
@MainActor final class Speaker: NSObject, AVSpeechSynthesizerDelegate {
  static let shared = Speaker()
  private let synth = AVSpeechSynthesizer()
  static var on: Bool { UserDefaults.standard.object(forKey: "motoplay.spoken") as? Bool ?? true }

  override init() { super.init(); synth.delegate = self }

  func say(_ text: String) {
    guard Self.on, !text.isEmpty, !Demo.on else { return }
    // During a group call the call owns the audio session; speech plays into it.
    if VoiceCall.shared.groupId == nil {
      let session = AVAudioSession.sharedInstance()
      try? session.setCategory(.playback, mode: .voicePrompt, options: [.duckOthers, .interruptSpokenAudioAndMixWithOthers])
      try? session.setActive(true)
    }
    let u = AVSpeechUtterance(string: text)
    u.voice = AVSpeechSynthesisVoice(language: "en-IN") ?? AVSpeechSynthesisVoice(language: "en-GB")
    synth.speak(u)
  }

  nonisolated func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didFinish utterance: AVSpeechUtterance) {
    Task { @MainActor in
      if !synth.isSpeaking, VoiceCall.shared.groupId == nil {
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
      }
    }
  }
}

enum HazardKind: String, CaseIterable, Hashable {
  case pothole, gravel, water, accident, roadwork, animals, checkpoint
  var label: String {
    switch self {
    case .pothole: "Pothole"; case .gravel: "Gravel"; case .water: "Water on road"; case .accident: "Accident"
    case .roadwork: "Roadwork"; case .animals: "Animals"; case .checkpoint: "Police check"
    }
  }
}

/// Something on the road a rider reported; the group sees it for 12 hours.
struct Hazard: Identifiable, Hashable { var id: Int; var userId: String; var kind: HazardKind; var lat: Double; var lng: Double }

/// A shared cost of a trip, split equally between `shares`.
struct Expense: Identifiable, Hashable { var id: String; var paidBy: String; var title: String; var paise: Int; var shares: [String] }

extension Rows {
  static func hazard(_ o: JSON) -> Hazard? {
    guard let id = (o["id"] as? NSNumber)?.intValue, let k = (o["kind"] as? String).flatMap(HazardKind.init(rawValue:)),
          let lat = num(o, "lat"), let lng = num(o, "lng") else { return nil }
    return Hazard(id: id, userId: o["user_id"] as? String ?? "", kind: k, lat: lat, lng: lng)
  }
  static func expense(_ o: JSON) -> Expense? {
    guard let id = o["id"] as? String, let paise = (o["paise"] as? NSNumber)?.intValue else { return nil }
    return Expense(id: id, paidBy: o["paid_by"] as? String ?? "", title: o["title"] as? String ?? "", paise: paise, shares: o["shares"] as? [String] ?? [])
  }
}

extension Geo {
  static func bearing(_ lat1: Double, _ lng1: Double, _ lat2: Double, _ lng2: Double) -> Double {
    let a = lat1 * .pi / 180, b = lat2 * .pi / 180, d = (lng2 - lng1) * .pi / 180
    let deg = atan2(sin(d) * cos(b), cos(a) * sin(b) - sin(a) * cos(b) * cos(d)) * 180 / .pi
    return (deg + 360).truncatingRemainder(dividingBy: 360)
  }
  /// In front of someone heading `heading`? Without a heading, near enough counts.
  static func ahead(_ heading: Double?, _ bearing: Double) -> Bool {
    guard let heading else { return true }
    return abs((bearing - heading + 540).truncatingRemainder(dividingBy: 360) - 180) <= 60
  }
}

/// Google's polyline text for a route: small, and the same on Android and iPhone.
enum Polyline {
  static func encode(_ points: [(Double, Double)]) -> String {
    var out = "", lastLat = 0, lastLng = 0
    func put(_ delta: Int) {
      var v = delta < 0 ? ~(delta << 1) : delta << 1
      while v >= 0x20 { out.unicodeScalars.append(UnicodeScalar(UInt8(((v & 0x1f) | 0x20) + 63))); v >>= 5 }
      out.unicodeScalars.append(UnicodeScalar(UInt8(v + 63)))
    }
    for (lat, lng) in points {
      let a = Int((lat * 1e5).rounded()), o = Int((lng * 1e5).rounded())
      put(a - lastLat); put(o - lastLng)
      lastLat = a; lastLng = o
    }
    return out
  }

  static func decode(_ text: String) -> [(Double, Double)] {
    let bytes = Array(text.utf8)
    var i = 0, lat = 0, lng = 0, out: [(Double, Double)] = []
    func next() -> Int? {
      var shift = 0, value = 0
      while i < bytes.count, shift < 60 {
        let b = Int(bytes[i]) - 63
        i += 1
        value |= (b & 0x1f) << shift
        if b < 0x20 { return value & 1 != 0 ? ~(value >> 1) : value >> 1 }
        shift += 5
      }
      return nil
    }
    while let a = next(), let o = next() { lat += a; lng += o; out.append((Double(lat) / 1e5, Double(lng) / 1e5)) }
    return out
  }

  static func thin<T>(_ points: [T], _ max: Int) -> [T] {
    if points.count <= max { return points }
    let step = (points.count + max - 1) / max
    return points.enumerated().filter { $0.offset % step == 0 || $0.offset == points.count - 1 }.map(\.element)
  }
}

/// Who is owed, who owes, and the fewest payments that settle it (Android: Costs).
enum Costs {
  struct Payment: Hashable { var from: String; var to: String; var paise: Int }

  static func balances(_ expenses: [Expense]) -> [String: Int] {
    var out: [String: Int] = [:]
    for e in expenses where !e.shares.isEmpty {
      out[e.paidBy, default: 0] += e.paise
      let each = e.paise / e.shares.count
      var odd = e.paise % e.shares.count
      for u in e.shares.sorted() { out[u, default: 0] -= each + (odd > 0 ? 1 : 0); if odd > 0 { odd -= 1 } }
    }
    return out
  }

  static func settle(_ expenses: [Expense]) -> [Payment] {
    var left = balances(expenses), out: [Payment] = []
    while let debtor = left.filter({ $0.value < 0 }).min(by: { ($0.value, $0.key) < ($1.value, $1.key) }),
          let creditor = left.filter({ $0.value > 0 }).max(by: { ($0.value, $0.key) < ($1.value, $1.key) }) {
      let paise = min(-debtor.value, creditor.value)
      out.append(Payment(from: debtor.key, to: creditor.key, paise: paise))
      left[debtor.key]! += paise
      left[creditor.key]! -= paise
    }
    return out
  }

  static func rupees(_ paise: Int) -> String {
    "₹" + (Double(paise) / 100).formatted(.number.precision(.fractionLength(paise % 100 == 0 ? 0 : 2)))
  }

  /// A UPI payment link; the rider's own UPI app opens and asks for their PIN.
  static func upiURL(_ upi: String, name: String, paise: Int, note: String) -> URL? {
    var c = URLComponents()
    c.scheme = "upi"; c.host = "pay"
    c.queryItems = [URLQueryItem(name: "pa", value: upi), URLQueryItem(name: "pn", value: name),
                    URLQueryItem(name: "am", value: String(format: "%ld.%02ld", paise / 100, paise % 100)),
                    URLQueryItem(name: "cu", value: "INR"), URLQueryItem(name: "tn", value: String(note.prefix(50)))]
    return c.url
  }
}

/// Mileage, range and fuel stops (Android: BikeMath).
enum BikeMath {
  struct Fill { var odo: Double; var litres: Double; var full: Bool }

  static func mileages(_ fills: [Fill]) -> [Double] {
    var out: [Double] = [], start: Fill?, litres = 0.0
    for f in fills.sorted(by: { $0.odo < $1.odo }) {
      guard let from = start else { if f.full { start = f }; continue }
      litres += f.litres
      if f.full {
        let km = f.odo - from.odo
        if km > 0 && litres > 0 { out.append(km / litres) }
        start = f; litres = 0
      }
    }
    return out
  }

  static func mileage(_ fills: [Fill]) -> Double? {
    let last = mileages(fills).suffix(3)
    return last.isEmpty ? nil : last.reduce(0, +) / Double(last.count)
  }

  /// Fuel stops a ride needs, filling up at the start and keeping a fifth of the tank in reserve.
  static func fuelStops(_ rideKm: Double, tank: Double, mileage: Double) -> Int {
    let range = tank * mileage * 0.8
    return range <= 0 || rideKm <= range ? 0 : Int((rideKm / range).rounded(.up)) - 1
  }

  static func daysUntil(_ date: Date, _ now: Date) -> Int { Int((date.timeIntervalSince(now) / 86_400).rounded(.up)) }

  /// Roads run about 30% longer than the straight line.
  static func roadKm(_ p: [Place]) -> Double {
    zip(p, p.dropFirst()).reduce(0) { $0 + Geo.km($1.0.lat ?? 0, $1.0.lng ?? 0, $1.1.lat ?? 0, $1.1.lng ?? 0) } * 1.3
  }

  static func spoken(_ km: Double) -> String { km < 1 ? "\(max(100, Int((km * 10).rounded()) * 100)) metres" : String(format: "%.1f kilometres", km) }
  static func short(_ km: Double) -> String { km < 1 ? "\(Int((km * 100).rounded()) * 10) m" : String(format: "%.1f km", km) }
}

/// Rain along a trip at the time the riders get there, from Open-Meteo (no key, non-commercial use, credited on screen).
enum RideWeather {
  struct Spot: Hashable { var name: String?; var lat: Double; var lng: Double; var at: Date }
  struct Forecast: Hashable { var spot: Spot; var chance: Int; var mm: Double; var temp: Double; var wet: Bool { chance >= 50 || mm >= 0.5 } }

  static func spots(_ places: [Place], from start: Date) -> [Spot] {
    var out: [Spot] = [], km = 0.0, last: (Double, Double)?
    for p in places {
      guard let lat = p.lat, let lng = p.lng else { continue }
      if let (a, o) = last {
        let leg = Geo.km(a, o, lat, lng) * 1.3
        if leg > 40 { out.append(Spot(name: nil, lat: (a + lat) / 2, lng: (o + lng) / 2, at: start + (km + leg / 2) / 45 * 3600)) }
        km += leg
      }
      out.append(Spot(name: p.name, lat: lat, lng: lng, at: start + km / 45 * 3600))
      last = (lat, lng)
    }
    return out
  }

  static func forecast(_ spots: [Spot]) async -> [Forecast]? {
    guard let first = spots.first, let last = spots.last, last.at < .now + 15 * 86_400, first.at > .now - 86_400 else { return nil }
    func list(_ v: (Spot) -> Double) -> String { spots.map { String(format: "%.3f", v($0)) }.joined(separator: ",") }
    guard let url = URL(string: "https://api.open-meteo.com/v1/forecast?latitude=\(list(\.lat))&longitude=\(list(\.lng))&hourly=precipitation_probability,precipitation,temperature_2m&timeformat=unixtime&timezone=GMT&forecast_days=16"),
          let (data, _) = try? await URLSession.shared.data(from: url) else { return nil }
    return read(data, spots)
  }

  static func read(_ data: Data, _ spots: [Spot]) -> [Forecast]? {
    guard let json = try? JSONSerialization.jsonObject(with: data) else { return nil }
    let places = json as? [JSON] ?? [json as? JSON ?? [:]]
    return zip(spots, places).compactMap { spot, o in
      guard let h = o["hourly"] as? JSON, let times = h["time"] as? [NSNumber],
            let i = times.lastIndex(where: { $0.doubleValue <= spot.at.timeIntervalSince1970 }) else { return nil }
      func value(_ k: String) -> Double { ((h[k] as? [Any]).flatMap { $0.indices.contains(i) ? $0[i] as? NSNumber : nil })?.doubleValue ?? 0 }
      return Forecast(spot: spot, chance: Int(value("precipitation_probability")), mm: value("precipitation"), temp: value("temperature_2m"))
    }
  }
}

/// Reminders set on the phone itself: half an hour before a trip and at its start, and papers and
/// service running out. (A free Apple ID gets no server push, so they go by the planned times.)
@MainActor enum Reminders {
  static func schedule(_ rides: Rides) {
    guard !Demo.on else { return }
    var requests: [UNNotificationRequest] = []
    func add(_ id: String, _ at: Date, _ title: String, _ body: String) {
      guard at > .now else { return }
      let c = UNMutableNotificationContent()
      c.title = title; c.body = body; c.sound = .default
      let parts = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute], from: at)
      requests.append(UNNotificationRequest(identifier: "plan-" + id, content: c, trigger: UNCalendarNotificationTrigger(dateMatching: parts, repeats: false)))
    }
    for t in rides.allTrips.filter({ $0.status == .planned && $0.rsvps[rides.myId ?? ""] != Rsvp.no }).sorted(by: { $0.startsAt < $1.startsAt }).prefix(10) {
      let time = t.startsAt.formatted(date: .omitted, time: .shortened)
      let meet = t.meet?.name ?? ""
      add("soon-\(t.id)", t.startsAt - 1800, "\(t.title) starts at \(time)", meet.isEmpty ? "Fuel up and get ready." : "Meet at \(meet).")
      add("go-\(t.id)", t.startsAt, "Time to ride: \(t.title)", "Open MotoPlay to share your position with the group.")
    }
    for i in Garage.shared.items {
      if i.kind == "paper", let end = i.date("expires") {
        for d in [30, 7, 1] { if let at = nine(end, before: d) { add("paper-\(i.id)-\(d)", at, "\(i.text("title") ?? "Paper") runs out in \(d == 1 ? "1 day" : "\(d) days")", "Renew it before your next ride.") } }
      } else if i.kind == "service", let m = i.num("everyMonths"), let end = Calendar.current.date(byAdding: .month, value: Int(m), to: i.at), let at = nine(end, before: 0) {
        add("service-\(i.id)", at, "\(i.text("title") ?? "Service") is due", "Last done on \(i.at.formatted(date: .abbreviated, time: .omitted)).")
      }
    }
    let center = UNUserNotificationCenter.current()
    if !requests.isEmpty { center.requestAuthorization(options: [.alert, .sound]) { _, _ in } }
    let new = requests
    center.getPendingNotificationRequests { old in
      center.removePendingNotificationRequests(withIdentifiers: old.map(\.identifier).filter { $0.hasPrefix("plan-") })
      new.prefix(50).forEach { center.add($0) }
    }
  }

  private static func nine(_ day: Date, before: Int) -> Date? {
    Calendar.current.date(byAdding: .day, value: -before, to: day).flatMap { Calendar.current.date(bySettingHour: 9, minute: 0, second: 0, of: $0) }
  }
}
