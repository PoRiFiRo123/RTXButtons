import Foundation
import Observation
import Security
import UserNotifications

/// MotoPlay Rides on iPhone: Google sign-in (Supabase's web flow back to motoplay://auth-callback),
/// then plain REST to the tables and functions in supabase/migrations. Same behaviour as Android's
/// rides/Rides.kt. The URL and public key come from CI (Shared/RidesConfig.swift); empty = not set up.
@MainActor @Observable
final class Rides {
  static let shared = Rides()

  struct Session: Codable { var access: String; var refresh: String; var expiresAt: Date; var userId: String }
  struct Failure: LocalizedError { var message: String; var status = 0; var errorDescription: String? { message } }

  private(set) var session: Session?
  private(set) var me: Profile?
  private(set) var groups: [RideGroup] = []
  private(set) var members: [String: [Member]] = [:]
  private(set) var trips: [String: [Trip]] = [:]
  private(set) var positions: [String: [RiderPosition]] = [:]
  private(set) var loading = false
  private(set) var loadedOnce = false
  private(set) var sharing: Sharing?
  /// When the server last took this phone's position (this share); nil: not yet.
  private(set) var sentAt: Date?
  /// Why positions don't go out or come in, for the live map; nil while they do.
  private(set) var sendProblem: String?
  private(set) var pollProblem: String?
  /// The newest alert from another rider (the live map shows it as a banner).
  private(set) var lastAlert: RideAlert?
  /// Reported hazards per watched group.
  private(set) var hazards: [String: [Hazard]] = [:]
  var error: String?
  /// An invite code from a link, waiting for the Join sheet.
  var pendingJoin: String?

  var configured: Bool { Demo.on || (!RidesConfig.url.isEmpty && !RidesConfig.key.isEmpty) }
  var signedIn: Bool { session != nil }
  var myId: String? { session?.userId }
  var allTrips: [Trip] { trips.values.flatMap { $0 } }
  var liveTrip: Trip? { allTrips.filter { $0.status == .live }.max { ($0.startedAt ?? .distantPast) < ($1.startedAt ?? .distantPast) } }
  func group(_ id: String?) -> RideGroup? { groups.first { $0.id == id } }
  func trip(_ id: String?) -> Trip? { allTrips.first { $0.id == id } }
  func canManage(_ trip: Trip) -> Bool { (group(trip.groupId)?.role.canManage ?? false) || trip.createdBy == myId }

  private var watched: [String: Int] = [:]
  private var watchTask: Task<Void, Never>?
  private var refreshTask: Task<Void, Never>?
  private var lastAlertId: [String: Int] = [:]
  private var behindNotified: [String: Date] = [:]
  let sharer = LocationSharer()
  @ObservationIgnored private let track = OfflineTrack()
  @ObservationIgnored private var flushing = false
  @ObservationIgnored private var lastPoint = Date.distantPast
  @ObservationIgnored private var lastSpot: (trip: String, lat: Double, lng: Double)?
  @ObservationIgnored private var hazardsAt: [String: Date] = [:]
  @ObservationIgnored private var hazardsTold: Set<Int> = []
  @ObservationIgnored private var rainChecked = Date.distantPast
  @ObservationIgnored private var rainTold = Date.distantPast

  private init() {
    session = Keychain.get("rides-session").flatMap { try? JSONDecoder().decode(Session.self, from: Data($0.utf8)) }
    sharing = UserDefaults.standard.data(forKey: "rides.sharing").flatMap { try? JSONDecoder().decode(Sharing.self, from: $0) }
    if let s = sharing, s.tripId == nil, (s.until ?? .distantPast) <= .now { sharing = nil }
    sharer.onFix = { [weak self] fix in Task { RideRecorder.shared.add(fix); await self?.send(fix) } }
  }

  func start() {
    if let s = sharing { sharer.start(background: true); _ = s }
    refreshTask?.cancel()
    refreshTask = Task {
      while !Task.isCancelled {
        if signedIn { await load(quiet: loadedOnce) }
        try? await Task.sleep(for: .seconds(30))
      }
    }
  }

  // MARK: Sign-in

  var signInURL: URL? {
    var c = URLComponents(string: RidesConfig.url + "/auth/v1/authorize")
    c?.queryItems = [URLQueryItem(name: "provider", value: "google"), URLQueryItem(name: "redirect_to", value: "motoplay://auth-callback")]
    return c?.url
  }

  /// motoplay://auth-callback#access_token=…, or motoplay://join/CODE.
  func handle(_ url: URL) {
    guard url.scheme == "motoplay" else { return }
    if url.host == "join" {
      let code = url.pathComponents.last { $0 != "/" } ?? ""
      if !code.isEmpty { pendingJoin = code.uppercased() }
      return
    }
    guard url.host == "auth-callback" else { return }
    var values: [String: String] = [:]
    for part in (url.fragment ?? url.query ?? "").split(separator: "&") {
      let kv = part.split(separator: "=", maxSplits: 1).map(String.init)
      if kv.count == 2 { values[kv[0]] = kv[1].removingPercentEncoding ?? kv[1] }
    }
    guard let access = values["access_token"], let refresh = values["refresh_token"], let user = Self.subject(access) else {
      error = values["error_description"]?.replacingOccurrences(of: "+", with: " ") ?? "Sign-in didn't finish. Try again."
      return
    }
    save(Session(access: access, refresh: refresh, expiresAt: .now.addingTimeInterval(Double(values["expires_in"] ?? "") ?? 3600), userId: user))
    Task { await load(quiet: false) }
  }

  nonisolated static func subject(_ jwt: String) -> String? {
    let parts = jwt.split(separator: ".")
    guard parts.count > 1 else { return nil }
    var b64 = parts[1].replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
    while b64.count % 4 != 0 { b64 += "=" }
    guard let data = Data(base64Encoded: b64), let o = try? JSONSerialization.jsonObject(with: data) as? JSON else { return nil }
    return o["sub"] as? String
  }

  private func save(_ s: Session?) {
    session = s
    Keychain.set("rides-session", s.flatMap { try? String(data: JSONEncoder().encode($0), encoding: .utf8) })
  }

  func signOut() async {
    stopSharing()
    await flushTrack()
    _ = try? await http("POST", "/auth/v1/logout", nil, auth: true)
    clear()
  }

  func deleteAccount() async -> Bool {
    do { try await rpc("delete_me"); stopSharing(); clear(); return true } catch { report(error); return false }
  }

  private func clear() {
    save(nil)
    Garage.shared.signedOut()
    me = nil; groups = []; members = [:]; trips = [:]; positions = [:]; loadedOnce = false
  }

  // MARK: HTTP

  private struct Unauthorized: Error {}

  private func http(_ method: String, _ path: String, _ body: Any?, auth: Bool, prefer: String? = nil) async throws -> Any? {
    guard configured, let url = URL(string: RidesConfig.url + path) else { throw Failure(message: "Rides isn't set up in this build.") }
    var r = URLRequest(url: url, timeoutInterval: 20)
    r.httpMethod = method
    r.setValue(RidesConfig.key, forHTTPHeaderField: "apikey")
    r.setValue("Bearer \(auth ? (session?.access ?? RidesConfig.key) : RidesConfig.key)", forHTTPHeaderField: "Authorization")
    r.setValue("application/json", forHTTPHeaderField: "Accept")
    if let prefer { r.setValue(prefer, forHTTPHeaderField: "Prefer") }
    if let body {
      r.setValue("application/json", forHTTPHeaderField: "Content-Type")
      r.httpBody = try JSONSerialization.data(withJSONObject: body)
    }
    let (data, resp) = try await URLSession.shared.data(for: r)
    let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
    let json = data.isEmpty ? nil : try? JSONSerialization.jsonObject(with: data, options: [.fragmentsAllowed])
    guard (200..<300).contains(code) else {
      if code == 401 && auth { throw Unauthorized() }
      let o = json as? JSON
      throw Failure(message: (o?["message"] ?? o?["msg"] ?? o?["error_description"]) as? String ?? "Server error (\(code))", status: code)
    }
    return json
  }

  private func fresh(force: Bool = false) async throws {
    guard let s = session else { throw Failure(message: "Please sign in.", status: 401) }
    if !force && Date.now < s.expiresAt.addingTimeInterval(-60) { return }
    do {
      let r = try await http("POST", "/auth/v1/token?grant_type=refresh_token", ["refresh_token": s.refresh], auth: false) as? JSON ?? [:]
      guard let a = r["access_token"] as? String, let f = r["refresh_token"] as? String else { throw Failure(message: "Please sign in again.", status: 401) }
      save(Session(access: a, refresh: f, expiresAt: .now.addingTimeInterval((r["expires_in"] as? Double) ?? 3600), userId: s.userId))
    } catch let e as Failure where e.status == 400 || e.status == 401 {
      clear(); throw Failure(message: "Please sign in again.", status: 401)
    }
  }

  /// An authenticated call, refreshing the token first and once more after a 401.
  @discardableResult
  func call(_ method: String, _ path: String, _ body: JSON? = nil, prefer: String? = nil) async throws -> Any? { try await send(method, path, body, prefer) }

  private func send(_ method: String, _ path: String, _ body: Any?, _ prefer: String?) async throws -> Any? {
    try await fresh()
    do { return try await http(method, path, body, auth: true, prefer: prefer) }
    catch is Unauthorized {
      try await fresh(force: true)
      do { return try await http(method, path, body, auth: true, prefer: prefer) }
      catch is Unauthorized { clear(); throw Failure(message: "Please sign in again.", status: 401) }
    }
  }

  @discardableResult
  func call(_ method: String, _ path: String, rows: [JSON], prefer: String) async throws -> Any? { try await send(method, path, rows, prefer) }

  @discardableResult
  func rpc(_ name: String, _ args: JSON = [:]) async throws -> Any? { try await call("POST", "/rest/v1/rpc/\(name)", args) }

  func select(_ path: String) async throws -> [JSON] { (try await call("GET", "/rest/v1/\(path)") as? [JSON]) ?? [] }

  private func report(_ e: Error) { error = (e as? Failure)?.message ?? "No connection" }

  // MARK: Refresh

  func refresh() { Task { await load(quiet: false) } }

  func load(quiet: Bool) async {
    guard let me = myId else { return }
    if !quiet { loading = true }
    defer { loading = false; loadedOnce = true }
    do {
      if let p = try await select("profiles?select=id,name,bike,upi&id=eq.\(me)").first {
        self.me = Profile(id: me, name: p["name"] as? String ?? "Rider", bike: Rows.str(p, "bike"), upi: Rows.str(p, "upi"))
      }
      let mine = try await select("group_members?select=role,group:groups(*)&user_id=eq.\(me)")
      let ids = mine.compactMap { ($0["group"] as? JSON)?["id"] as? String }
      var members: [String: [Member]] = [:]
      var trips: [String: [Trip]] = [:]
      if !ids.isEmpty {
        let list = ids.joined(separator: ",")
        for m in try await select("group_members?select=group_id,user_id,role,profile:profiles(name,bike,upi)&group_id=in.(\(list))&order=joined_at.asc") {
          let p = m["profile"] as? JSON
          members[m["group_id"] as? String ?? "", default: []].append(Member(userId: m["user_id"] as? String ?? "", name: p?["name"] as? String ?? "Rider",
            bike: p.flatMap { Rows.str($0, "bike") }, role: Role(rawValue: m["role"] as? String ?? "") ?? .rider,
            upi: p.flatMap { Rows.str($0, "upi") }))
        }
        for t in try await select("trips?select=*,trip_rsvps(user_id,answer)&group_id=in.(\(list))&order=starts_at.desc&limit=300") {
          let trip = Rows.trip(t)
          trips[trip.groupId, default: []].append(trip)
        }
      }
      groups = mine.compactMap { row in
        guard let g = row["group"] as? JSON, let id = g["id"] as? String else { return nil }
        return RideGroup(id: id, name: g["name"] as? String ?? "", description: Rows.str(g, "description"), icon: g["icon"] as? String ?? "moto",
                         inviteCode: g["invite_code"] as? String ?? "", role: Role(rawValue: row["role"] as? String ?? "") ?? .rider,
                         members: members[id]?.count ?? 0)
      }.sorted { $0.name.lowercased() < $1.name.lowercased() }
      self.members = members
      self.trips = trips
      if !quiet { error = nil }
      followLiveTrip()
      Reminders.schedule(self)
      Garage.shared.sync()
      await flushTrack()
    } catch {
      if !quiet { report(error) }
    }
  }

  /// Share automatically while a trip I'm on is live; stop when it ends.
  private func followLiveTrip() {
    if let live = liveTrip, live.rsvps[myId ?? ""] != Rsvp.no,
       sharing == nil || (sharing?.tripId == nil && sharing?.groupId == live.groupId), sharer.allowed {
      startSharing(group: live.groupId, trip: live.id, until: nil)
    }
    if let s = sharing, let t = s.tripId, trip(t)?.status != .live {
      if let until = s.until, until > .now { startSharing(group: s.groupId, trip: nil, until: until) } else { stopSharing() }
    }
  }

  // MARK: Live positions and alerts

  /// The live map watches a group: positions and alerts every 5 s.
  func watch(_ groupId: String) {
    watched[groupId, default: 0] += 1
    if watchTask == nil {
      watchTask = Task {
        while !Task.isCancelled && !watched.isEmpty {
          for g in watched.keys { await poll(g) }
          try? await Task.sleep(for: .seconds(5))
        }
        watchTask = nil
      }
    }
  }

  func unwatch(_ groupId: String) {
    let n = (watched[groupId] ?? 1) - 1
    if n <= 0 { watched[groupId] = nil } else { watched[groupId] = n }
  }

  func poll(_ groupId: String) async {
    guard signedIn, !Demo.on else { return }
    do {
      positions[groupId] = try await select("positions?select=*,profile:profiles(name)&group_id=eq.\(groupId)").compactMap(Rows.position)
      pollProblem = nil
      let since = lastAlertId[groupId]
      let rows = try await select(since == nil
        ? "alerts?select=*,profile:profiles(name)&group_id=eq.\(groupId)&order=id.desc&limit=1"
        : "alerts?select=*,profile:profiles(name)&group_id=eq.\(groupId)&id=gt.\(since!)&order=id.asc").compactMap(Rows.alert)
      if let top = rows.map(\.id).max() { lastAlertId[groupId] = max(top, since ?? 0) }
      if since != nil {
        for a in rows where a.userId != myId { 
          lastAlert = a
          notify(a.title, a.body, id: "alert-\(a.id)")
          if sharing?.groupId == groupId { Speaker.shared.say(a.title) }
        }
      }
      if let s = sharing, s.groupId == groupId, let t = s.tripId {
        let riders = (positions[groupId] ?? []).filter { $0.tripId == t }
        for r in Geo.fellBehind(riders) where Date.now.timeIntervalSince(behindNotified[r.userId] ?? .distantPast) > 600 {
          behindNotified[r.userId] = .now
          Speaker.shared.say(r.userId == myId ? "You fell behind" : "\(r.name) fell behind")
          notify(r.userId == myId ? "You fell behind" : "\(r.name) fell behind", "More than 2 km from the rest of the group.", id: "behind-\(r.userId)")
        }
      }
      if Date.now.timeIntervalSince(hazardsAt[groupId] ?? .distantPast) > 20 { try await loadHazards(groupId) }
      if sharing?.groupId == groupId { tellAhead(groupId) }
    } catch is CancellationError {
    } catch { pollProblem = (error as? Failure)?.message ?? "No connection" }
  }

  private func loadHazards(_ groupId: String) async throws {
    hazards[groupId] = try await select("hazards?select=*&group_id=eq.\(groupId)&order=id.desc&limit=100").compactMap(Rows.hazard)
    hazardsAt[groupId] = .now
  }

  func report(hazard: HazardKind, group: String) async -> Bool {
    guard let l = sharer.lastLocation else { return false }
    do {
      try await call("POST", "/rest/v1/hazards", ["group_id": group, "user_id": myId ?? "", "kind": hazard.rawValue,
                                                  "lat": l.coordinate.latitude, "lng": l.coordinate.longitude], prefer: "return=minimal")
      try? await loadHazards(group)
      return true
    } catch { report(error); return false }
  }

  /// Hazards within 800 m ahead, once each, and rain within the hour, at most every two hours.
  private func tellAhead(_ groupId: String) {
    guard let l = sharer.lastLocation else { return }
    let c = l.coordinate
    let heading = l.course >= 0 && l.speed > 2 ? l.course : nil
    for h in hazards[groupId] ?? [] where !hazardsTold.contains(h.id) && h.userId != myId {
      let km = Geo.km(c.latitude, c.longitude, h.lat, h.lng)
      guard km <= 0.8, Geo.ahead(heading, Geo.bearing(c.latitude, c.longitude, h.lat, h.lng)) else { continue }
      hazardsTold.insert(h.id)
      Speaker.shared.say("\(h.kind.label) ahead, \(BikeMath.spoken(km))")
    }
    guard Date.now.timeIntervalSince(rainChecked) > 900, Date.now.timeIntervalSince(rainTold) > 7200 else { return }
    rainChecked = .now
    Task {
      let spots = [0.0, 3600].map { RideWeather.Spot(name: nil, lat: c.latitude, lng: c.longitude, at: .now + $0) }
      if await RideWeather.forecast(spots)?.contains(where: \.wet) == true { rainTold = .now; Speaker.shared.say("Rain is likely within the hour") }
    }
  }

  func send(alert kind: AlertKind, group: String, trip: String?) async -> Bool {
    do {
      _ = try await call("POST", "/rest/v1/alerts", ["group_id": group, "user_id": myId ?? "", "kind": kind.rawValue, "trip_id": nul(trip)],
                     prefer: "return=minimal")
      return true
    } catch { report(error); return false }
  }

  private func notify(_ title: String, _ body: String, id: String) {
    let c = UNMutableNotificationContent()
    c.title = title; c.body = body; c.sound = .default
    UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: id, content: c, trigger: nil))
  }

  // MARK: Sharing

  func startSharing(group: String, trip: String?, until: Date?) {
    // A group trip records its own track; a solo recording ends here.
    if trip != nil { RideRecorder.shared.stop() }
    // One group at a time: the one before stops seeing this phone now, not when its timer ends.
    if let old = sharing?.groupId, old != group { Task { _ = try? await rpc("stop_sharing", ["p_group": old]) } }
    sharing = Sharing(groupId: group, tripId: trip, until: until)
    UserDefaults.standard.set(try? JSONEncoder().encode(sharing), forKey: "rides.sharing")
    sentAt = nil; sendProblem = nil; lastSent = .distantPast
    sharer.start(background: true)
    // iOS gives no new fix for a phone that already has one: send where it is now.
    if let here = sharer.recent(60) { Task { await send(here) } }
    UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _, _ in }
  }

  func stopSharing() {
    let s = sharing
    sharing = nil
    UserDefaults.standard.removeObject(forKey: "rides.sharing")
    if RideRecorder.shared.km == nil { sharer.stop() }
    if let s { Task { await flushTrack(); _ = try? await rpc("stop_sharing", ["p_group": s.groupId]) } }
  }

  private var lastSent = Date.distantPast
  private var ticks = 0

  /// A new fix from the sharer: send it at most every 5 s; check alerts and the trip now and then.
  private func send(_ fix: LocationSharer.Fix) async {
    // Every few seconds of a trip go to the phone's own file first (flushTrack sends them).
    if let t = sharing?.tripId, fix.accuracy <= 50, fix.at.timeIntervalSince(lastPoint) >= 4,
       // Standing still adds nothing: GPS wobble would count as distance.
       lastSpot.map({ $0.trip != t || Geo.km($0.lat, $0.lng, fix.lat, fix.lng) >= 0.005 }) ?? true {
      lastPoint = fix.at
      lastSpot = (t, fix.lat, fix.lng)
      track.add(OfflineTrack.Point(t: t, a: fix.lat, o: fix.lng, s: fix.speed, at: fix.at))
    }
    guard let s = sharing, Date.now.timeIntervalSince(lastSent) >= 5 else { return }
    if let until = s.until, until <= .now, s.tripId == nil { stopSharing(); return }
    lastSent = .now
    var args: JSON = ["p_group": s.groupId, "p_lat": fix.lat, "p_lng": fix.lng, "p_track": false,
                      "p_speed": nul(fix.speed), "p_heading": nul(fix.heading),
                      "p_accuracy": fix.accuracy, "p_trip": nul(s.tripId)]
    args["p_until"] = nul(s.until.map { Time.format($0) })
    do { try await rpc("share_position", args); sentAt = .now; sendProblem = nil }
    catch let e as Failure where e.status >= 400 && e.status < 500 { report(e); stopSharing(); return }
    catch { sendProblem = (error as? Failure)?.message ?? "No connection" }
    ticks += 1
    if ticks % 3 == 0 { await flushTrack(); if watched[s.groupId] == nil { await poll(s.groupId) } }
    if ticks % 12 == 0, let t = s.tripId {
      let rows = (try? await select("trips?select=status&id=eq.\(t)")) ?? []
      if let status = rows.first?["status"] as? String, status != "live" { stopSharing(); await load(quiet: true) }
    }
  }

  /// Sends the waiting points, oldest first. Offline they stay; a trip the server refuses is dropped.
  func flushTrack() async {
    guard !flushing, signedIn, !Demo.on else { return }
    flushing = true
    defer { flushing = false }
    while true {
      let batch = track.batch()
      guard let trip = batch.first?.t else { return }
      let points = batch.map { ["lat": $0.a, "lng": $0.o, "speed": nul($0.s), "at": Time.format($0.at)] as JSON }
      do { try await rpc("share_points", ["p_trip": trip, "p_points": points]) }
      catch let e as Failure where (400..<500).contains(e.status) && e.status != 401 && e.status != 429 {}
      catch { return }
      track.remove(batch)
    }
  }

  // MARK: Groups

  private func act(_ work: () async throws -> Void) async -> Bool {
    do { try await work(); await load(quiet: true); return true } catch { report(error); await load(quiet: true); return false }
  }

  func createGroup(name: String, description: String?, icon: String) async -> Bool {
    await act { _ = try await rpc("create_group", ["p_name": name, "p_description": nul(description), "p_icon": icon]) }
  }

  func updateGroup(_ id: String, name: String, description: String?, icon: String) async -> Bool {
    await act { _ = try await call("PATCH", "/rest/v1/groups?id=eq.\(id)", ["name": name, "description": nul(description), "icon": icon], prefer: "return=minimal") }
  }

  func deleteGroup(_ id: String) async -> Bool {
    if sharing?.groupId == id { stopSharing() }
    return await act { _ = try await call("DELETE", "/rest/v1/groups?id=eq.\(id)", prefer: "return=minimal") }
  }

  func leaveGroup(_ id: String) async -> Bool {
    if sharing?.groupId == id { stopSharing() }
    return await act { _ = try await call("DELETE", "/rest/v1/group_members?group_id=eq.\(id)&user_id=eq.\(myId ?? "")", prefer: "return=minimal") }
  }

  func peek(_ code: String) async -> InvitePeek? {
    guard let rows = try? await rpc("peek_invite", ["p_code": code.uppercased()]) as? [JSON], let o = rows.first else { return nil }
    return InvitePeek(id: o["id"] as? String ?? "", name: o["name"] as? String ?? "", icon: o["icon"] as? String ?? "moto",
                      members: (o["members"] as? NSNumber)?.intValue ?? 0)
  }

  func join(_ code: String) async -> Bool { await act { _ = try await rpc("join_group", ["p_code": code.uppercased()]) } }
  func newCode(_ group: String) async -> Bool { await act { _ = try await rpc("new_group_code", ["p_group": group]) } }
  func setRole(_ group: String, _ user: String, _ role: Role) async -> Bool {
    await act { _ = try await rpc("set_member_role", ["p_group": group, "p_user": user, "p_role": role.rawValue]) }
  }
  func transfer(_ group: String, to user: String) async -> Bool { await act { _ = try await rpc("transfer_group", ["p_group": group, "p_user": user]) } }
  func remove(_ group: String, _ user: String) async -> Bool {
    await act { _ = try await call("DELETE", "/rest/v1/group_members?group_id=eq.\(group)&user_id=eq.\(user)", prefer: "return=minimal") }
  }
  func updateProfile(name: String, bike: String?, upi: String?) async -> Bool {
    await act { _ = try await call("PATCH", "/rest/v1/profiles?id=eq.\(myId ?? "")", ["name": name, "bike": nul(bike), "upi": nul(upi)], prefer: "return=minimal") }
  }

  // MARK: Trips

  func saveTrip(group: String, id: String?, title: String, notes: String?, startsAt: Date, meet: Place?, dest: Place?, stops: [Place]) async -> Bool {
    var body: JSON = ["title": title, "notes": nul(notes), "starts_at": Time.format(startsAt),
                      "meet_name": nul(meet?.name), "meet_lat": nul(meet?.lat), "meet_lng": nul(meet?.lng),
                      "dest_name": nul(dest?.name), "dest_lat": nul(dest?.lat), "dest_lng": nul(dest?.lng),
                      "stops": stops.map { ["name": $0.name, "lat": nul($0.lat), "lng": nul($0.lng)] as JSON }]
    if let id {
      return await act { _ = try await call("PATCH", "/rest/v1/trips?id=eq.\(id)", body, prefer: "return=minimal") }
    }
    body["group_id"] = group
    body["created_by"] = myId ?? ""
    return await act { _ = try await call("POST", "/rest/v1/trips", body, prefer: "return=minimal") }
  }

  func deleteTrip(_ id: String) async -> Bool { await act { _ = try await call("DELETE", "/rest/v1/trips?id=eq.\(id)", prefer: "return=minimal") } }

  func rsvp(_ trip: String, _ answer: Rsvp) async {
    _ = await act {
      _ = try await call("POST", "/rest/v1/trip_rsvps?on_conflict=trip_id,user_id", ["trip_id": trip, "user_id": myId ?? "", "answer": answer.rawValue],
                     prefer: "resolution=merge-duplicates,return=minimal")
    }
  }

  func startTrip(_ trip: Trip) async -> Bool {
    let ok = await act { _ = try await rpc("start_trip", ["p_trip": trip.id]) }
    if ok { startSharing(group: trip.groupId, trip: trip.id, until: nil) }
    return ok
  }

  func endTrip(_ trip: Trip) async -> Bool {
    let ok = await act { _ = try await rpc("end_trip", ["p_trip": trip.id]) }
    if ok && sharing?.tripId == trip.id { stopSharing() }
    return ok
  }

  func setRoles(_ trip: String, lead: String?, sweep: String?) async {
    _ = await act { _ = try await call("PATCH", "/rest/v1/trips?id=eq.\(trip)", ["lead_id": nul(lead), "sweep_id": nul(sweep)], prefer: "return=minimal") }
  }

  /// Nil when they couldn't be loaded.
  func expenses(_ trip: String) async -> [Expense]? {
    if Demo.on { return Demo.expenses }
    return try? await select("trip_expenses?select=*&trip_id=eq.\(trip)&order=created_at.asc").compactMap(Rows.expense)
  }
  func addExpense(_ trip: String, title: String, paise: Int, shares: [String]) async -> Bool {
    await act { _ = try await call("POST", "/rest/v1/trip_expenses", ["trip_id": trip, "paid_by": myId ?? "", "title": title, "paise": paise, "shares": shares], prefer: "return=minimal") }
  }
  func deleteExpense(_ id: String) async -> Bool { await act { _ = try await call("DELETE", "/rest/v1/trip_expenses?id=eq.\(id)", prefer: "return=minimal") } }
  func deleteMyTrack(_ trip: String) async -> Bool { await act { _ = try await rpc("delete_my_track", ["p_trip": trip]) } }

  func stats(_ trip: String) async -> [RiderStat] {
    let rows = (try? await rpc("trip_stats", ["p_trip": trip]) as? [JSON]) ?? []
    return rows.map { RiderStat(userId: $0["user_id"] as? String ?? "", name: $0["name"] as? String ?? "", distanceKm: Rows.num($0, "distance_km") ?? 0,
                                movingMin: Rows.num($0, "moving_min") ?? 0, topKmh: Rows.num($0, "top_kmh") ?? 0,
                                points: (($0["points"] as? NSNumber)?.intValue) ?? 0) }
  }

  func track(_ trip: String) async -> [TrackPoint] {
    let rows = (try? await rpc("trip_track", ["p_trip": trip]) as? [JSON]) ?? []
    return rows.compactMap { o in
      guard let u = o["user_id"] as? String, let lat = Rows.num(o, "lat"), let lng = Rows.num(o, "lng") else { return nil }
      return TrackPoint(userId: u, lat: lat, lng: lng)
    }
  }

  /// Screenshots and previews: fixed data.
  func preview(me: Profile, groups: [RideGroup], members: [String: [Member]], trips: [String: [Trip]],
               positions: [String: [RiderPosition]] = [:]) {
    session = Session(access: "", refresh: "", expiresAt: .distantFuture, userId: me.id)
    self.me = me; self.groups = groups; self.members = members; self.trips = trips; self.positions = positions; loadedOnce = true
  }
}

/// A JSON value or null.
func nul(_ v: Any?) -> Any { v ?? NSNull() }

/// The session's tokens in the Keychain.
enum Keychain {
  static func get(_ key: String) -> String? {
    let q: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrAccount as String: key, kSecReturnData as String: true]
    var out: AnyObject?
    guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let d = out as? Data else { return nil }
    return String(data: d, encoding: .utf8)
  }

  static func set(_ key: String, _ value: String?) {
    let q: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrAccount as String: key]
    SecItemDelete(q as CFDictionary)
    guard let value else { return }
    var add = q
    add[kSecValueData as String] = Data(value.utf8)
    add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlock
    SecItemAdd(add as CFDictionary, nil)
  }
}
