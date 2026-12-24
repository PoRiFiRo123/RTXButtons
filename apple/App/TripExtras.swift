import SwiftUI

private let rounded = RoundedRectangle(cornerRadius: 22, style: .continuous)

/// Rain at each place when the riders get there, and the fuel stops the ride needs.
struct RouteAhead: View {
  @Environment(Garage.self) private var garage
  var trip: Trip
  @State private var forecast: [RideWeather.Forecast] = []

  var body: some View {
    if trip.status != .done, !trip.route.isEmpty {
      VStack(alignment: .leading, spacing: 14) {
        if !forecast.isEmpty {
          let wet = forecast.filter(\.wet)
          Header("Rain on the way")
          VStack(spacing: 0) {
            if wet.isEmpty { Row(title: "Dry all along the route", subtitle: "Forecast for when you get there.", chevron: false) { GlyphTile(symbol: "sun.max.fill", color: Theme.orange) } }
            ForEach(Array(wet.enumerated()), id: \.offset) { i, f in
              if i > 0 { Divider().padding(.leading, 62) }
              Row(title: f.spot.name.map { $0.isEmpty ? "Pinned place" : $0 } ?? "Halfway to the next stop",
                  subtitle: "\(Fmt.when(f.spot.at)) · \(f.chance)% chance · \(Int(f.temp.rounded()))°", chevron: false) { GlyphTile(symbol: "cloud.rain.fill", color: Color(.systemBlue)) }
            }
          }.background(Theme.surface, in: rounded)
          Text("Weather by Open-Meteo.com").font(.caption).foregroundStyle(Theme.text2).padding(.horizontal, 4)
        }
        if let tank = garage.bike?.num("tank"), let mileage = garage.mileage, trip.route.count > 1 {
          let km = BikeMath.roadKm(trip.route), stops = BikeMath.fuelStops(km, tank: tank, mileage: mileage)
          Row(title: stops == 0 ? "One full tank is enough." : stops == 1 ? "Plan 1 fuel stop on the way." : "Plan \(stops) fuel stops on the way.",
              subtitle: "About \(Int(km)) km there. A full tank takes you about \(Int(tank * mileage)) km.", chevron: false) {
            GlyphTile(symbol: "fuelpump.fill", color: stops == 0 ? Theme.green : Theme.orange)
          }.background(Theme.surface, in: rounded)
        }
      }
      .task(id: "\(trip.startsAt)\(trip.route)") {
        // A live trip counts from when it really started.
        if !Demo.on { forecast = await RideWeather.forecast(RideWeather.spots(trip.route, from: trip.startedAt ?? trip.startsAt)) ?? [] }
      }
    }
  }
}

/// Who rides in front and who last; organisers choose.
struct RolesSection: View {
  @Environment(Rides.self) private var rides
  var trip: Trip
  var members: [Member]
  var canManage: Bool

  var body: some View {
    if trip.status != .done, canManage || trip.leadId != nil || trip.sweepId != nil {
      Header("Lead and sweep")
      VStack(spacing: 0) {
        role("Lead", "Rides in front", "flag.fill", Theme.green, trip.leadId) { id in await rides.setRoles(trip.id, lead: id, sweep: trip.sweepId) }
        Divider().padding(.leading, 62)
        role("Sweep", "Rides last, so nobody is left behind", "motorcycle", Theme.orange, trip.sweepId) { id in await rides.setRoles(trip.id, lead: trip.leadId, sweep: id) }
      }.background(Theme.surface, in: rounded)
    }
  }

  private func role(_ label: String, _ about: String, _ symbol: String, _ color: Color, _ id: String?, pick: @escaping (String?) async -> Void) -> some View {
    Menu {
      ForEach(members.filter { trip.rsvps[$0.userId] != Rsvp.no }) { m in Button(m.name) { Task { await pick(m.userId) } } }
      Button("Not chosen") { Task { await pick(nil) } }
    } label: {
      Row(title: members.first { $0.userId == id }?.name ?? "Not chosen", subtitle: about, chevron: canManage) { GlyphTile(symbol: symbol, color: color) }
        trailing: { Pill(text: label, color: color) }
    }.buttonStyle(.plain).disabled(!canManage)
  }
}

/// Shared costs: add, delete, and who owes whom, paid by UPI.
struct CostsSection: View {
  @Environment(Rides.self) private var rides
  @Environment(\.openURL) private var openURL
  var trip: Trip
  var members: [Member]
  @State private var expenses: [Expense]?
  @State private var failed = false
  @State private var adding = false
  @State private var deleting: Expense?
  @State private var note: String?

  private func name(_ id: String) -> String { members.first { $0.userId == id }?.name ?? "?" }
  private func load() async {
    let new = await rides.expenses(trip.id)
    failed = new == nil && expenses == nil
    if let new { expenses = new }
  }

  var body: some View {
    let list = expenses ?? []
    Header("Shared costs")
      .task(id: trip.id) { await load() }
      .sheet(isPresented: $adding) { CostForm(trip: trip, members: members) { await load() } }
      .confirmationDialog("Delete this cost?", isPresented: Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } }), titleVisibility: .visible) {
        Button("Delete", role: .destructive) { if let d = deleting { Task { _ = await rides.deleteExpense(d.id); await load() } } }
      }
      .alert(note ?? "", isPresented: Binding(get: { note != nil }, set: { if !$0 { note = nil } })) { Button("OK") {} }
    if failed || list.isEmpty {
      Text(failed ? "Costs could not load. Check your connection." : "Add fuel, food or tolls and MotoPlay works out who owes whom.")
        .font(.footnote).foregroundStyle(Theme.text2).padding(.horizontal, 4)
    }
    VStack(spacing: 0) {
      ForEach(list) { e in
        let mayDelete = e.paidBy == rides.myId || (rides.group(trip.groupId)?.role.canManage ?? false)
        Button { if mayDelete { deleting = e } } label: {
          Row(title: e.title, subtitle: "\(name(e.paidBy)) paid · split \(e.shares.count) ways", chevron: false) { GlyphTile(symbol: "indianrupeesign", color: .gray) }
            trailing: { Text(Costs.rupees(e.paise)).font(.body.weight(.semibold)).monospacedDigit() }
        }.buttonStyle(.plain)
        Divider().padding(.leading, 62)
      }
      Button { adding = true } label: {
        Row(title: "Add a cost", subtitle: list.isEmpty ? nil : "Total \(Costs.rupees(list.reduce(0) { $0 + $1.paise }))", chevron: false, titleColor: Accent.color) { GlyphTile(symbol: "plus", color: Accent.color) }
      }.buttonStyle(.plain)
    }.background(Theme.surface, in: rounded)
    if !list.isEmpty {
      let payments = Costs.settle(list)
      if payments.isEmpty { Text("Everyone is even.").font(.footnote).foregroundStyle(Theme.text2).padding(.horizontal, 4) }
      else {
        VStack(spacing: 0) {
          ForEach(Array(payments.enumerated()), id: \.offset) { i, p in
            if i > 0 { Divider().padding(.leading, 14) }
            let mine = p.from == rides.myId
            Button { pay(p) } label: {
              HStack {
                VStack(alignment: .leading, spacing: 2) {
                  Text(mine ? "You pay \(name(p.to))" : p.to == rides.myId ? "\(name(p.from)) pays you" : "\(name(p.from)) pays \(name(p.to))").font(.body.weight(.medium))
                  Text(Costs.rupees(p.paise)).font(.subheadline).foregroundStyle(Theme.text2)
                }
                Spacer()
                if mine { Text("Pay").font(.subheadline.weight(.semibold)).foregroundStyle(Accent.color) }
              }.padding(.horizontal, 14).padding(.vertical, 11).contentShape(Rectangle())
            }.buttonStyle(.plain).disabled(!mine)
          }
        }.background(Theme.surface, in: rounded)
      }
    }
  }

  private func pay(_ p: Costs.Payment) {
    guard let to = members.first(where: { $0.userId == p.to }) else { return }
    guard let upi = to.upi, let url = Costs.upiURL(upi, name: to.name, paise: p.paise, note: trip.title) else {
      note = "\(to.name) has not added a UPI ID in their profile."; return
    }
    openURL(url) { ok in if !ok { note = "No UPI app opened. Pay \(Costs.rupees(p.paise)) to \(upi)." } }
  }
}

private struct CostForm: View {
  @Environment(Rides.self) private var rides
  @Environment(\.dismiss) private var dismiss
  var trip: Trip
  var members: [Member]
  var saved: () async -> Void
  @State private var title = ""
  @State private var amount = ""
  @State private var shares: Set<String> = []
  @State private var busy = false

  var body: some View {
    let paise = typedNumber(amount).map { Int(($0 * 100).rounded()) }
    NavigationStack {
      Form {
        Section { TextField("What for (fuel, breakfast, toll…)", text: $title); TextField("Amount in rupees", text: $amount).keyboardType(.decimalPad) }
        Section("Split between") {
          ForEach(members) { m in
            Button { if !shares.insert(m.userId).inserted { shares.remove(m.userId) } } label: {
              HStack { Text(m.name).foregroundStyle(Color.primary); Spacer(); if shares.contains(m.userId) { Image(systemName: "checkmark").foregroundStyle(Accent.color) } }
            }
          }
        }
      }
      .navigationTitle("Add a cost").navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
        ToolbarItem(placement: .confirmationAction) {
          Button("Save") {
            busy = true
            Task {
              let ok = await rides.addExpense(trip.id, title: String(title.trimmingCharacters(in: .whitespaces).prefix(60)), paise: paise ?? 0, shares: Array(shares))
              busy = false
              if ok { await saved(); dismiss() }
            }
          }.disabled(title.trimmingCharacters(in: .whitespaces).isEmpty || (paise ?? 0) < 1 || shares.isEmpty || busy)
        }
      }
      // Those who said they're going, and always the one paying.
      .onAppear { shares = Set(members.map(\.userId).filter { trip.rsvps[$0] == Rsvp.going || $0 == rides.myId }) }
    }
  }
}

/// Group voice on the live map: join, who is connected, mute, leave.
struct VoiceRow: View {
  @Environment(VoiceCall.self) private var call
  var groupId: String

  var body: some View {
    let inCall = call.groupId == groupId
    let talking = call.peers.filter(\.connected).map(\.name), waiting = call.peers.filter { !$0.connected }.map(\.name)
    HStack {
      VStack(alignment: .leading, spacing: 2) {
        Text(!inCall ? "Voice" : !talking.isEmpty ? "Talking with \(talking.joined(separator: ", "))"
             : !waiting.isEmpty ? "Connecting to \(waiting.joined(separator: ", "))" : "Waiting for others").font(.headline).lineLimit(1)
        Text(call.error ?? "Beta. Some mobile networks block direct calls between phones.").font(.caption)
          .foregroundStyle(call.error == nil ? Theme.text2 : Theme.red)
      }
      Spacer()
      if inCall {
        Button { call.setMuted(!call.muted) } label: { Image(systemName: call.muted ? "mic.slash.fill" : "mic.fill").frame(width: 24, height: 24) }
          .buttonStyle(.bordered).accessibilityLabel(call.muted ? "Unmute" : "Mute")
        Button("Leave", role: .destructive) { call.leave() }.buttonStyle(.bordered)
      } else {
        Button { Task { await call.join(groupId) } } label: { Label("Join", systemImage: "mic.fill") }.buttonStyle(.bordered).disabled(call.groupId != nil)
      }
    }
  }
}
