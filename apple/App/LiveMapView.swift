import SwiftUI

/// The live riders map: everyone sharing with names and speeds ("last seen" when old), the trip's
/// places, Follow me / Fit all, fell-behind warnings, Regroup / Fuel / Stopping messages, and this
/// phone's own sharing switch.
struct LiveMapView: View {
  @Environment(Rides.self) private var rides
  var groupId: String
  var tripId: String?
  @State private var follow = false
  @State private var fitted = false
  @State private var now = Date.now
  @State private var banner: String?
  @State private var shareSheet = false
  @State private var reporting = false
  @State private var camera = MapCamera()
  /// The bottom panel's height: the map keeps its logo and riders above it.
  @State private var panelHeight: CGFloat = 0
  /// The map runs under the status bar and the tab bar; the panel doesn't.
  @State private var safe = EdgeInsets()

  var body: some View {
    let trip = rides.trip(tripId).flatMap { $0.status == .live ? $0 : nil }
    let riders = (rides.positions[groupId] ?? []).filter { trip == nil || $0.tripId == trip?.id || $0.tripId == nil }
    let behind = trip == nil ? Set<String>() : Set(Geo.fellBehind(riders, now: now).map(\.userId))
    let pins = makePins(trip: trip, riders: riders, behind: behind)
    // A hazard far off must not zoom "Fit all" out, so it isn't among the pins.
    let hazards = (rides.hazards[groupId] ?? []).map { MapPin(id: "hazard\($0.id)", lat: $0.lat, lng: $0.lng, label: "!", hex: "#FF453A", kind: .place) }
    ZStack {
      RideMapView(pins: pins + hazards, camera: camera, insets: UIEdgeInsets(top: safe.top + 70, left: 8, bottom: safe.bottom + panelHeight + 20, right: 8),
                  onUserPan: { follow = false }).ignoresSafeArea()
      VStack(spacing: 10) {
        // Who's on the map.
        VStack(alignment: .leading, spacing: 2) {
          Text(trip?.title ?? rides.group(groupId)?.name ?? "").font(.headline).lineLimit(1)
          let fresh = riders.filter { !$0.stale(now) }.count
          if let problem = rides.pollProblem {
            Text("Can't load riders: \(problem)").font(.caption).foregroundStyle(Theme.red).lineLimit(2)
          } else {
            Text((fresh == 1 ? "1 rider on the map" : "\(fresh) riders on the map") + gap(trip, riders)).font(.caption).foregroundStyle(Theme.text2)
          }
        }
        .padding(.horizontal, 16).padding(.vertical, 8).glass(20)
        if let text = banner ?? behindText(behind, riders) {
          Label(text, systemImage: "megaphone.fill").font(.subheadline.weight(.semibold))
            .padding(.horizontal, 14).padding(.vertical, 10).glass(18)
            .transition(.move(edge: .top).combined(with: .opacity))
        }
        Spacer()
        HStack {
          Spacer()
          VStack(spacing: 10) {
            mapButton("location.fill", active: follow, label: "Follow me") {
              follow.toggle()
              if follow, let me = rides.sharer.lastLocation { camera.center(me.coordinate.latitude, me.coordinate.longitude, span: 1200) }
            }
            mapButton("arrow.up.left.and.arrow.down.right", active: false, label: "Show all riders") { follow = false; camera.fit(pins.map { ($0.lat, $0.lng) }) }
          }
        }
        panel(trip: trip)
          .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { panelHeight = $0 }
      }
      .padding(12)
    }
    .onGeometryChange(for: EdgeInsets.self) { $0.safeAreaInsets } action: { safe = $0 }
    .navigationTitle("").navigationBarTitleDisplayMode(.inline)
    .toolbarBackground(.hidden, for: .navigationBar)
    .animation(.snappy, value: banner)
    .onAppear { rides.watch(groupId); rides.sharer.watchMe() }
    .onDisappear { rides.unwatch(groupId) }
    .task {
      while !Task.isCancelled {
        try? await Task.sleep(for: .seconds(5))
        now = .now
        if follow, let me = rides.sharer.lastLocation { camera.center(me.coordinate.latitude, me.coordinate.longitude) }
      }
    }
    // Riders loaded earlier are there from the start, so the first look counts too.
    .onChange(of: pins.count, initial: true) { _, n in
      if !fitted && n > 0 { fitted = true; Task { try? await Task.sleep(for: .milliseconds(400)); camera.fit(pins.map { ($0.lat, $0.lng) }) } }
    }
    .onChange(of: rides.lastAlert) { _, a in
      guard let a, a.groupId == groupId else { return }
      banner = a.title
      Task { try? await Task.sleep(for: .seconds(8)); if banner == a.title { banner = nil } }
    }
    .sheet(isPresented: $shareSheet) { ShareSheet(from: groupId) }
    .sheet(isPresented: $reporting) {
      VStack(alignment: .leading, spacing: 14) {
        Text("What is on the road?").font(.title2.bold())
        Text("Your group sees it on the map for 12 hours and hears it when they get close.").font(.subheadline).foregroundStyle(Theme.text2)
        LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 12) {
          ForEach(HazardKind.allCases, id: \.self) { kind in
            Button {
              reporting = false
              Task { let ok = await rides.report(hazard: kind, group: groupId); banner = ok ? "Sent to the group" : "Waiting for your position" }
            } label: { Text(kind.label).bold().frame(maxWidth: .infinity, minHeight: 44) }.buttonStyle(.bordered).tint(Theme.orange)
          }
        }
      }.padding(20).presentationDetents([.medium])
    }
  }

  /// How far the lead and the sweep are apart.
  private func gap(_ trip: Trip?, _ riders: [RiderPosition]) -> String {
    guard let a = riders.first(where: { $0.userId == trip?.leadId && !$0.stale(now) }),
          let b = riders.first(where: { $0.userId == trip?.sweepId && !$0.stale(now) }) else { return "" }
    return " · Lead to sweep \(BikeMath.short(Geo.km(a.lat, a.lng, b.lat, b.lng)))"
  }

  private func makePins(trip: Trip?, riders: [RiderPosition], behind: Set<String>) -> [MapPin] {
    var pins: [MapPin] = []
    if let t = trip {
      if let m = t.meet, let lat = m.lat, let lng = m.lng { pins.append(MapPin(id: "meet", lat: lat, lng: lng, label: "M", hex: "#30D158", kind: .place)) }
      for (i, s) in t.stops.enumerated() { if let lat = s.lat, let lng = s.lng { pins.append(MapPin(id: "stop\(i)", lat: lat, lng: lng, label: "\(i + 1)", hex: "#FF9F0A", kind: .place)) } }
      if let d = t.dest, let lat = d.lat, let lng = d.lng { pins.append(MapPin(id: "dest", lat: lat, lng: lng, label: "F", hex: "#FF453A", kind: .place)) }
    }
    for r in riders where r.userId != rides.myId {
      let stale = r.stale(now)
      pins.append(MapPin(id: r.userId, lat: r.lat, lng: r.lng, label: r.name + (r.userId == trip?.leadId ? " · Lead" : r.userId == trip?.sweepId ? " · Sweep" : ""),
                         sub: stale ? "last seen \(Fmt.ago(r.age(now)))" : behind.contains(r.userId) ? "fell behind" : "\(r.kmh) km/h",
                         hex: behind.contains(r.userId) ? "#FF453A" : Accent.hexString(Accent.rider(r.userId)), dim: stale))
    }
    return pins
  }

  private func behindText(_ behind: Set<String>, _ riders: [RiderPosition]) -> String? {
    if behind.isEmpty { return nil }
    if let me = rides.myId, behind.contains(me) { return "You fell behind the group" }
    return riders.filter { behind.contains($0.userId) }.map(\.name).joined(separator: ", ") + " fell behind"
  }

  private func mapButton(_ symbol: String, active: Bool, label: String, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      Image(systemName: symbol).font(.title3.weight(.semibold)).foregroundStyle(active ? Accent.color : .primary).frame(width: 50, height: 50)
    }.glassCircle().accessibilityLabel(label)
  }

  @ViewBuilder private func panel(trip: Trip?) -> some View {
    let mine = rides.sharing.flatMap { $0.groupId == groupId ? $0 : nil }
    VStack(spacing: 10) {
      VoiceRow(groupId: groupId)
      if let trip {
        ScrollView(.horizontal, showsIndicators: false) {
          HStack(spacing: 10) {
            quick("person.3.fill", "Regroup") { await rides.send(alert: .regroup, group: groupId, trip: trip.id) }
            quick("fuelpump.fill", "Fuel stop") { await rides.send(alert: .fuel, group: groupId, trip: trip.id) }
            quickButton("exclamationmark.triangle.fill", "Report") { reporting = true }
            quick("pause.circle.fill", "I'm stopping") { await rides.send(alert: .stop, group: groupId, trip: trip.id) }
          }
        }
      }
      HStack {
        VStack(alignment: .leading, spacing: 2) {
          Text(mine != nil ? "You are sharing" : "You aren't sharing").font(.headline)
          Text(shareText(mine)).font(.caption).foregroundStyle(mine != nil && rides.sendProblem != nil ? Theme.red : Theme.text2)
        }
        Spacer()
        if mine != nil {
          Button("Stop", role: .destructive) { rides.stopSharing() }.buttonStyle(.bordered)
        } else {
          Button {
            if let trip { rides.startSharing(group: groupId, trip: trip.id, until: nil) } else { shareSheet = true }
          } label: { Label("Share", systemImage: "location.fill") }
            .buttonStyle(.borderedProminent).foregroundStyle(Accent.onAccent)
        }
      }
    }
    .card(padding: 14)
  }

  private func shareText(_ mine: Sharing?) -> String {
    guard let mine else {
      return rides.sharing.map { "Not here. You are sharing with \(rides.group($0.groupId)?.name ?? "another group")" } ?? "Others can't see you on the map"
    }
    let name = rides.group(mine.groupId)?.name ?? "your group"
    if let problem = rides.sendProblem { return "Your position isn't going out: \(problem)" }
    if rides.sentAt == nil {
      return rides.sharer.imprecise ? "Turn on Precise Location for MotoPlay in the iPhone's Settings"
        : rides.sharer.allowed ? "Finding your position…" : "Allow location for MotoPlay in the iPhone's Settings"
    }
    if mine.tripId != nil { return "With \(name) during the trip" }
    return "With \(name) until \((mine.until ?? .now).formatted(date: .omitted, time: .shortened))"
  }

  private func quick(_ symbol: String, _ label: String, send: @escaping () async -> Bool) -> some View {
    quickButton(symbol, label) { Task { let ok = await send(); if ok { banner = "Sent to the group" } } }
  }

  private func quickButton(_ symbol: String, _ label: String, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      Label(label, systemImage: symbol).font(.subheadline.weight(.semibold)).padding(.horizontal, 14).padding(.vertical, 9)
        .background(Theme.fill, in: Capsule())
    }.buttonStyle(.plain)
  }
}

/// The Map tab: the live trip's map, or pick a group to see who is sharing.
struct MapTabView: View {
  @Environment(Rides.self) private var rides
  var body: some View {
    NavigationStack {
      if let live = rides.liveTrip {
        LiveMapView(groupId: live.groupId, tripId: live.id)
      } else {
        List {
          if !rides.signedIn {
            Text("Sign in on the Rides tab to see your groups' map.").foregroundStyle(Theme.text2)
          } else if rides.groups.isEmpty {
            Text("Join or create a group on the Rides tab.").foregroundStyle(Theme.text2)
          } else {
            Section("No trip is live. See who is sharing in:") {
              ForEach(rides.groups) { g in
                NavigationLink { LiveMapView(groupId: g.id, tripId: nil) } label: { Label(g.name, systemImage: GroupIcon.symbol(g.icon)) }
              }
            }
          }
        }
        .navigationTitle("Map")
      }
    }
  }
}
