import CoreLocation
import SwiftUI

/// A trip: when and where, the route map, RSVP, start/end for organisers, and after it, the stats.
struct TripView: View {
  @Environment(Rides.self) private var rides
  @Environment(\.openURL) private var openURL
  @Environment(\.dismiss) private var dismiss
  var tripId: String
  @State private var stats: [RiderStat]?
  @State private var track: [TrackPoint] = []
  @State private var confirm: String?
  @State private var goLive = false
  @State private var deleteTrack = false
  @State private var camera = MapCamera()

  var body: some View {
    if let trip = rides.trip(tripId) {
      let canManage = rides.canManage(trip)
      let members = rides.members[trip.groupId] ?? []
      ScrollView {
        VStack(alignment: .leading, spacing: 14) {
          VStack(alignment: .leading, spacing: 6) {
            HStack {
              switch trip.status {
              case .live: Pill(text: "LIVE", color: Theme.green, filled: true)
              case .planned: Pill(text: "Planned", color: Theme.orange)
              case .done: Pill(text: "Done", color: .gray)
              }
              Text(rides.group(trip.groupId)?.name ?? "").font(.footnote).foregroundStyle(Theme.text2)
            }
            Text(Fmt.when(trip.startsAt)).font(.title3.bold())
            if let n = trip.notes { Text(n).font(.subheadline).foregroundStyle(Theme.text2) }
          }.card()

          let places = placeList(trip)
          let pins = places.compactMap { p -> MapPin? in
            guard let lat = p.place.lat, let lng = p.place.lng else { return nil }
            return MapPin(id: p.letter + p.place.name, lat: lat, lng: lng, label: p.letter, hex: p.hex, kind: .place)
          }
          let lines = Dictionary(grouping: track, by: \.userId).map { MapLine(points: $0.value, hex: Accent.hexString(Accent.rider($0.key))) }
          if !pins.isEmpty || !lines.isEmpty {
            RideMapView(pins: pins, lines: lines, camera: camera, showsMe: false)
              .frame(height: 240).clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
              .task(id: pins.count + track.count) {
                try? await Task.sleep(for: .milliseconds(300))
                camera.fit(pins.map { ($0.lat, $0.lng) } + track.map { ($0.lat, $0.lng) })
              }
          }
          if !places.isEmpty {
            VStack(spacing: 0) {
              ForEach(Array(places.enumerated()), id: \.offset) { i, p in
                if i > 0 { Divider().padding(.leading, 62) }
                // A tap rides there: Google Maps, turn by turn.
                let link = GoogleMapsApp.routeURL(to: p.place)
                Button { if let link { openURL(link) } } label: {
                  Row(title: p.place.name.isEmpty ? "Pinned place" : p.place.name, subtitle: p.kind, chevron: false) {
                    Badge(letter: p.letter, hex: p.hex)
                  } trailing: {
                    if link != nil { Image(systemName: "arrow.triangle.turn.up.right.circle.fill").font(.title3).foregroundStyle(Accent.color) }
                  }
                }.buttonStyle(.plain).disabled(link == nil).accessibilityHint("Navigate in Google Maps")
              }
            }.background(Theme.surface, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
            let via = [trip.meet].compactMap { $0 } + trip.stops
            if trip.status != .done, !via.isEmpty, let end = trip.dest, let route = GoogleMapsApp.routeURL(to: end, via: via) {
              Button { openURL(route) } label: {
                Label("Ride this route in Google Maps", systemImage: "map").frame(maxWidth: .infinity).padding(.vertical, 6)
              }.buttonStyle(.bordered)
            }
          }

          RouteAhead(trip: trip)

          switch trip.status {
          case .live:
            NavigationLink(value: RideRoute.live(trip.groupId, trip.id)) {
              Label("Open the live map", systemImage: "location.fill").frame(maxWidth: .infinity).padding(.vertical, 6)
            }.buttonStyle(.borderedProminent).tint(Theme.green)
            if canManage {
              Button(role: .destructive) { confirm = "end" } label: { Label("End the trip", systemImage: "flag.checkered").frame(maxWidth: .infinity).padding(.vertical, 6) }
                .buttonStyle(.bordered)
            }
          case .planned:
            if canManage {
              Button { Task { let ok = await rides.startTrip(trip); if ok { goLive = true } } } label: {
                Label("Start the trip", systemImage: "motorcycle").frame(maxWidth: .infinity).padding(.vertical, 6)
              }.buttonStyle(.borderedProminent).foregroundStyle(Accent.onAccent)
            }
          case .done: EmptyView()
          }

          if trip.status != .done {
            Header("Are you going?")
            Picker("RSVP", selection: Binding(get: { trip.rsvps[rides.myId ?? ""] }, set: { a in if let a { Task { await rides.rsvp(trip.id, a) } } })) {
              ForEach(Rsvp.allCases, id: \.self) { Text($0.label).tag(Optional($0)) }
            }.pickerStyle(.segmented)
          }
          if trip.status == .done || !(stats ?? []).isEmpty {
            Header("Ride stats")
            if let stats, !stats.isEmpty {
              VStack(spacing: 0) {
                ForEach(Array(stats.sorted { $0.distanceKm > $1.distanceKm }.enumerated()), id: \.element.id) { i, s in
                  if i > 0 { Divider().padding(.leading, 62) }
                  Row(title: s.name, subtitle: String(format: "%.1f km · %@ · top %ld km/h", s.distanceKm, Fmt.minutes(s.movingMin), Int(s.topKmh)),
                      chevron: false) { Avatar(name: s.name, color: Accent.rider(s.userId)) }
                }
              }.background(Theme.surface, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
            } else {
              Text(stats == nil ? "Loading…" : "No one shared their position on this ride.").font(.subheadline).foregroundStyle(Theme.text2).card()
            }
          }
          let mine = stats?.first { $0.userId == rides.myId }
          if trip.status == .done, let mine, mine.distanceKm > 0 {
            RideCard.ShareButton(title: trip.title, at: trip.startedAt ?? trip.startsAt, km: mine.distanceKm, minutes: mine.movingMin, riders: stats?.count,
                                 path: track.filter { $0.userId == rides.myId }.map { ($0.lat, $0.lng) })
          }
          RolesSection(trip: trip, members: members, canManage: canManage)
          CostsSection(trip: trip, members: members)
          Header("Riders")
          VStack(spacing: 0) {
            let order: [Rsvp?] = [.going, .maybe, nil, .no]
            let sorted = members.sorted { (order.firstIndex(of: trip.rsvps[$0.userId]) ?? 2) < (order.firstIndex(of: trip.rsvps[$1.userId]) ?? 2) }
            ForEach(Array(sorted.enumerated()), id: \.element.id) { i, m in
              if i > 0 { Divider().padding(.leading, 62) }
              Row(title: m.name, chevron: false) { Avatar(name: m.name, color: Accent.rider(m.userId)) } trailing: {
                switch trip.rsvps[m.userId] {
                case .going: Pill(text: "Going", color: Theme.green)
                case .maybe: Pill(text: "Maybe", color: Theme.orange)
                case .no: Pill(text: "Not going", color: .gray)
                case nil: Text("No answer").font(.caption).foregroundStyle(Theme.text2)
                }
              }
            }
          }.background(Theme.surface, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
          if trip.status == .done, mine != nil {
            Button("Delete my track", role: .destructive) { deleteTrack = true }.frame(maxWidth: .infinity)
              .confirmationDialog("Delete your track of this ride?", isPresented: $deleteTrack, titleVisibility: .visible) {
                Button("Delete", role: .destructive) {
                  Task { _ = await rides.deleteMyTrack(trip.id); track = await rides.track(trip.id); stats = await rides.stats(trip.id) }
                }
              } message: { Text("Your route and stats of this ride are removed for everyone. Tracks are deleted by themselves after a year.") }
          }
          if canManage && trip.status != .live {
            Button(role: .destructive) { confirm = "delete" } label: { Label("Delete trip", systemImage: "trash").frame(maxWidth: .infinity) }
              .buttonStyle(.bordered)
          }
        }
        .padding(.horizontal, 16).padding(.bottom, 24)
      }
      .background(Theme.bg)
      .navigationTitle(trip.title)
      .toolbar {
        if canManage && trip.status == .planned {
          ToolbarItem(placement: .topBarTrailing) { NavigationLink(value: RideRoute.edit(trip.groupId, trip.id)) { Text("Edit") } }
        }
      }
      .navigationDestination(isPresented: $goLive) { LiveMapView(groupId: trip.groupId, tripId: trip.id) }
      .task(id: trip.status) {
        if trip.status != .planned {
          track = await rides.track(trip.id)
          stats = await rides.stats(trip.id)
        }
      }
      .confirmationDialog(confirm == "end" ? "End the trip?" : "Delete \(trip.title)?",
                          isPresented: Binding(get: { confirm != nil }, set: { if !$0 { confirm = nil } }), titleVisibility: .visible) {
        Button(confirm == "end" ? "End the trip" : "Delete", role: .destructive) {
          let ending = confirm == "end"
          Task {
            if ending { _ = await rides.endTrip(trip); return }
            let deleted = await rides.deleteTrip(trip.id)
            if deleted { dismiss() }
          }
        }
      } message: {
        Text(confirm == "end" ? "Everyone stops sharing their position for this trip. The ride stats are kept." : "The trip and its RSVPs are deleted for everyone.")
      }
    } else {
      ContentUnavailableView("Trip not found", systemImage: "calendar")
    }
  }

  struct Stop { var letter: String; var place: Place; var hex: String; var kind: String }

  private func placeList(_ t: Trip) -> [Stop] {
    var out: [Stop] = []
    if let m = t.meet { out.append(Stop(letter: "M", place: m, hex: "#30D158", kind: "Meeting point")) }
    for (i, s) in t.stops.enumerated() { out.append(Stop(letter: "\(i + 1)", place: s, hex: "#FF9F0A", kind: "Stop \(i + 1)")) }
    if let d = t.dest { out.append(Stop(letter: "F", place: d, hex: "#FF453A", kind: "Destination")) }
    return out
  }
}

struct Badge: View {
  var letter: String
  var hex: String
  var body: some View {
    Text(letter).font(.subheadline.bold()).foregroundStyle(.white).frame(width: 32, height: 32).background(Color(hex: hex), in: Circle())
  }
}

/// New or edited trip: name, date and time, meeting point, stops, destination, notes.
struct TripEditor: View {
  @Environment(Rides.self) private var rides
  @Environment(\.dismiss) private var dismiss
  var groupId: String
  var tripId: String?
  @State private var title = ""
  @State private var notes = ""
  @State private var startsAt = Calendar.current.date(bySettingHour: 6, minute: 0, second: 0, of: .now.addingTimeInterval(86_400)) ?? .now
  @State private var meet: Place?
  @State private var dest: Place?
  @State private var stops: [Place] = []
  @State private var picking: PickTarget?
  @State private var busy = false
  @State private var loaded = false

  struct PickTarget: Identifiable { var id: String; var initial: Place? }

  var body: some View {
    Form {
      Section("Name") { TextField("Nandi Hills sunrise", text: $title).textInputAutocapitalization(.words) }
      Section("When") { DatePicker("Starts", selection: $startsAt) }
      Section("Route") {
        placeRow("M", "#30D158", "Meeting point", meet, id: "meet") { meet = nil }
        ForEach(Array(stops.enumerated()), id: \.offset) { i, s in
          placeRow("\(i + 1)", "#FF9F0A", "Stop \(i + 1)", s, id: "stop:\(i)") { stops.remove(at: i) }
        }
        placeRow("F", "#FF453A", "Destination", dest, id: "dest") { dest = nil }
        if stops.count < 8 { Button { picking = PickTarget(id: "stop:new", initial: nil) } label: { Label("Add a stop", systemImage: "plus") } }
      }
      Section("Notes") { TextField("Fuel up before, bring rain gear… (optional)", text: $notes, axis: .vertical) }
    }
    .navigationTitle(tripId == nil ? "New trip" : "Edit trip")
    .toolbar {
      ToolbarItem(placement: .confirmationAction) {
        Button(tripId == nil ? "Create" : "Save") {
          busy = true
          Task {
            let ok = await rides.saveTrip(group: groupId, id: tripId, title: title.trimmingCharacters(in: .whitespaces),
                                          notes: notes.isEmpty ? nil : notes, startsAt: startsAt, meet: meet, dest: dest, stops: stops)
            busy = false
            if ok { dismiss() }
          }
        }.disabled(title.trimmingCharacters(in: .whitespaces).isEmpty || busy)
      }
    }
    .sheet(item: $picking) { target in
      PlacePicker(initial: target.initial) { place in
        switch target.id {
        case "meet": meet = place
        case "dest": dest = place
        case "stop:new": stops.append(place)
        default: if let i = Int(target.id.dropFirst(5)), stops.indices.contains(i) { stops[i] = place }
        }
      }
    }
    .onAppear {
      guard !loaded, let t = rides.trip(tripId) else { return }
      loaded = true
      title = t.title; notes = t.notes ?? ""; startsAt = t.startsAt; meet = t.meet; dest = t.dest; stops = t.stops
    }
  }

  private func placeRow(_ letter: String, _ hex: String, _ kind: String, _ place: Place?, id: String, clear: @escaping () -> Void) -> some View {
    Button { picking = PickTarget(id: id, initial: place) } label: {
      HStack(spacing: 12) {
        Badge(letter: letter, hex: hex)
        VStack(alignment: .leading) {
          Text(place.map { $0.name.isEmpty ? "Pinned place" : $0.name } ?? "Add a place").foregroundStyle(place == nil ? Accent.color : .primary)
          Text(kind).font(.caption).foregroundStyle(Theme.text2)
        }
        Spacer()
        if place != nil { Button(action: clear) { Image(systemName: "xmark.circle.fill").foregroundStyle(.tertiary) }.buttonStyle(.plain) }
      }
    }.buttonStyle(.plain)
  }
}

/// Pick a place: move the map under the centre pin, name it, Use this place.
struct PlacePicker: View {
  @Environment(\.dismiss) private var dismiss
  var initial: Place?
  var onPick: (Place) -> Void
  @State private var name = ""
  @State private var camera = MapCamera()

  var body: some View {
    NavigationStack {
      // The card sits under the map, not over it, so Google's logo and the centre pin stay true.
      VStack(spacing: 0) {
        ZStack(alignment: .bottomTrailing) {
          RideMapView(pins: [], camera: camera)
          Image(systemName: "mappin").font(.system(size: 40, weight: .bold)).foregroundStyle(Accent.color).offset(y: -20)
            .frame(maxWidth: .infinity, maxHeight: .infinity).allowsHitTesting(false)
          Button { if let l = CLLocationManager().location { camera.center(l.coordinate.latitude, l.coordinate.longitude, span: 1500) } } label: {
            Image(systemName: "location.fill").font(.title3).frame(width: 48, height: 48)
          }.glassCircle().padding(16)
        }
        VStack(spacing: 10) {
          TextField("Name of the place", text: $name).textFieldStyle(.roundedBorder)
          Button {
            let c = camera.centre
            onPick(Place(name: name.trimmingCharacters(in: .whitespaces), lat: c?.latitude, lng: c?.longitude))
            dismiss()
          } label: { Text("Use this place").bold().frame(maxWidth: .infinity).padding(.vertical, 6) }
            .buttonStyle(.borderedProminent).foregroundStyle(Accent.onAccent)
            // Without a map (no key) a named place still works: Google Maps finds it by name.
            .disabled(!GoogleMapsKit.configured && name.trimmingCharacters(in: .whitespaces).isEmpty)
        }
        .padding(16).background(Theme.surface)
      }
      .navigationTitle("Pick a place").navigationBarTitleDisplayMode(.inline)
      .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } } }
      .task {
        name = initial?.name ?? ""
        try? await Task.sleep(for: .milliseconds(300))
        if let lat = initial?.lat, let lng = initial?.lng { camera.center(lat, lng, span: 1500) }
        else if let l = CLLocationManager().location { camera.center(l.coordinate.latitude, l.coordinate.longitude, span: 3000) }
      }
    }
  }
}
