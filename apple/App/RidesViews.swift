import CoreImage.CIFilterBuiltins
import SwiftUI

/// Rides' root: sign-in, or the live trip, sharing, the rider's groups and what's coming up.
struct RidesHomeView: View {
  @Environment(Rides.self) private var rides
  @State private var sheet: String?
  /// Screenshots open a page straight away (-MotoPlayTab bike).
  @State private var opened: RideRoute? = Demo.page

  var body: some View {
    NavigationStack {
      ScrollView {
        VStack(alignment: .leading, spacing: 14) {
          if !rides.configured { NotSetUpView() }
          else if !rides.signedIn { SignInView() }
          else if !rides.loadedOnce { ProgressView().frame(maxWidth: .infinity).padding(40) }
          else { content }
          // My bike works without signing in; signed in, it sits right under sharing.
          if !rides.configured || !rides.signedIn { BikeCard() }
        }
        .padding(.horizontal, 16).padding(.bottom, 24)
      }
      .background(Theme.bg)
      .navigationTitle("Rides")
      .toolbar {
        if rides.signedIn {
          ToolbarItem(placement: .topBarTrailing) {
            NavigationLink { ProfileView() } label: { Avatar(name: rides.me?.name ?? "", color: Accent.color, size: 30) }
          }
        }
      }
      .navigationDestination(for: RideRoute.self) { route in
        switch route {
        case .bike: BikeView()
        case .ride(let id): MyRideView(id: id)
        case .group(let id): GroupView(groupId: id)
        case .trip(let id): TripView(tripId: id)
        case .live(let g, let t): LiveMapView(groupId: g, tripId: t)
        case .edit(let g, let t): TripEditor(groupId: g, tripId: t)
        }
      }
      .navigationDestination(item: $opened) { route in
        switch route {
        case .bike: BikeView()
        case .live(let g, let t): LiveMapView(groupId: g, tripId: t)
        default: TripView(tripId: "t1")
        }
      }
      .refreshable { await rides.load(quiet: false) }
    }
    .sheet(item: Binding(get: { sheet.map { SheetKey(id: $0) } }, set: { sheet = $0?.id })) { key in
      switch key.id {
      case "create": GroupEditor(group: nil)
      case "join": JoinSheet(initial: rides.pendingJoin)
      default: ShareSheet()
      }
    }
    .onChange(of: rides.pendingJoin, initial: true) { _, code in if code != nil && rides.signedIn { sheet = "join" } }
  }

  @ViewBuilder private var content: some View {
    if let live = rides.liveTrip {
      NavigationLink(value: RideRoute.live(live.groupId, live.id)) { LiveTripCard(trip: live) }.buttonStyle(.plain)
    }
    SharingCard(onShare: { sheet = "share" })
    BikeCard()
    Section {
      if rides.groups.isEmpty {
        VStack(alignment: .leading, spacing: 8) {
          GlyphTile(symbol: "person.3.fill", color: Accent.color, size: 40)
          Text("No groups yet").font(.headline)
          Text("Create a group for your riding crew, or join one with an invite code.").font(.subheadline).foregroundStyle(Theme.text2)
        }.card()
      } else {
        VStack(spacing: 0) {
          ForEach(Array(rides.groups.enumerated()), id: \.element.id) { i, g in
            if i > 0 { Divider().padding(.leading, 62) }
            NavigationLink(value: RideRoute.group(g.id)) {
              Row(title: g.name, subtitle: groupLine(g)) { GlyphTile(symbol: GroupIcon.symbol(g.icon), color: Accent.color) } trailing: {
                if g.role.canManage { Pill(text: g.role.label, color: Accent.color) }
              }
            }.buttonStyle(.plain)
          }
        }.background(Theme.surface, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
      }
    } header: { Header("Your groups") }
    HStack(spacing: 12) {
      Button { sheet = "create" } label: { Label("Create group", systemImage: "plus").frame(maxWidth: .infinity).padding(.vertical, 6) }
        .buttonStyle(.borderedProminent).foregroundStyle(Accent.onAccent)
      Button { sheet = "join" } label: { Label("Join group", systemImage: "person.badge.plus").frame(maxWidth: .infinity).padding(.vertical, 6) }
        .buttonStyle(.bordered)
    }
    let upcoming = rides.allTrips.filter { $0.status == .planned && $0.startsAt > .now.addingTimeInterval(-6 * 3600) }.sorted { $0.startsAt < $1.startsAt }.prefix(5)
    if !upcoming.isEmpty {
      Section {
        VStack(spacing: 0) {
          ForEach(Array(upcoming.enumerated()), id: \.element.id) { i, t in
            if i > 0 { Divider().padding(.leading, 62) }
            NavigationLink(value: RideRoute.trip(t.id)) {
              Row(title: t.title, subtitle: "\(rides.group(t.groupId)?.name ?? "") · \(Fmt.when(t.startsAt))") {
                GlyphTile(symbol: "calendar", color: Theme.orange)
              }
            }.buttonStyle(.plain)
          }
        }.background(Theme.surface, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
      } header: { Header("Coming up") }
    }
  }

  private func groupLine(_ g: RideGroup) -> String {
    var s = Fmt.riders(g.members)
    if let next = rides.trips[g.id]?.filter({ $0.status != .done }).min(by: { $0.startsAt < $1.startsAt }) {
      s += " · " + (next.status == .live ? "Live now" : Fmt.when(next.startsAt))
    }
    return s
  }
}

enum RideRoute: Hashable { case bike, ride(String), group(String), trip(String), live(String, String?), edit(String, String?) }
struct SheetKey: Identifiable { var id: String }

/// A section heading above a card.
struct Header: View {
  var text: String
  init(_ text: String) { self.text = text }
  var body: some View {
    Text(text.uppercased()).font(.footnote.weight(.semibold)).foregroundStyle(Theme.text2).padding(.leading, 4).padding(.top, 8)
  }
}

/// A list row: leading tile, title and subtitle, a trailing slot and a chevron.
struct Row<Leading: View, Trailing: View>: View {
  var title: String
  var subtitle: String?
  var chevron = true
  var titleColor: Color = .primary
  var leading: Leading
  var trailing: Trailing

  init(title: String, subtitle: String? = nil, chevron: Bool = true, titleColor: Color = .primary,
       @ViewBuilder leading: () -> Leading, @ViewBuilder trailing: () -> Trailing = { EmptyView() }) {
    self.title = title; self.subtitle = subtitle; self.chevron = chevron; self.titleColor = titleColor
    self.leading = leading(); self.trailing = trailing()
  }

  var body: some View {
    HStack(spacing: 12) {
      leading
      VStack(alignment: .leading, spacing: 2) {
        Text(title).font(.body.weight(.medium)).foregroundStyle(titleColor).lineLimit(2)
        if let subtitle { Text(subtitle).font(.subheadline).foregroundStyle(Theme.text2).lineLimit(2) }
      }
      Spacer(minLength: 0)
      trailing
      if chevron { Image(systemName: "chevron.right").font(.footnote.weight(.semibold)).foregroundStyle(.tertiary) }
    }
    .padding(.horizontal, 14).padding(.vertical, 11).contentShape(Rectangle())
  }
}

/// The running trip: one tap to the riders map.
struct LiveTripCard: View {
  @Environment(Rides.self) private var rides
  var trip: Trip
  var body: some View {
    HStack(spacing: 12) {
      GlyphTile(symbol: "location.fill", color: Theme.green, size: 44)
      VStack(alignment: .leading, spacing: 2) {
        HStack { Pill(text: "LIVE", color: Theme.green, filled: true); Text(rides.group(trip.groupId)?.name ?? "").font(.footnote).foregroundStyle(Theme.text2) }
        Text(trip.title).font(.headline)
        Text([trip.dest.map { "To \($0.name)" }, "\(trip.going) going"].compactMap { $0 }.joined(separator: " · "))
          .font(.subheadline).foregroundStyle(Theme.text2)
      }
      Spacer()
      Text("Open map").font(.subheadline.weight(.semibold)).foregroundStyle(Accent.color)
    }
    .card()
  }
}

/// Sharing my position now (trip or manual) with Stop, or Share my position.
struct SharingCard: View {
  @Environment(Rides.self) private var rides
  var onShare: () -> Void
  var body: some View {
    if let s = rides.sharing {
      let group = rides.group(s.groupId)?.name ?? ""
      Button { rides.stopSharing() } label: {
        Row(title: "Sharing your position", subtitle: s.tripId != nil ? "With \(group) during the trip"
            : "With \(group) until \((s.until ?? .now).formatted(date: .omitted, time: .shortened))", chevron: false) {
          GlyphTile(symbol: "location.fill", color: Theme.green)
        } trailing: { Text("Stop").font(.subheadline.weight(.semibold)).foregroundStyle(Theme.red) }
      }
      .buttonStyle(.plain).background(Theme.surface, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
    } else if !rides.groups.isEmpty {
      Button(action: onShare) {
        Row(title: "Share my position", subtitle: "Let a group see you on its map for a while") {
          GlyphTile(symbol: "location", color: Accent.color)
        }
      }
      .buttonStyle(.plain).background(Theme.surface, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
    }
  }
}

// MARK: - Group

struct GroupView: View {
  @Environment(Rides.self) private var rides
  @Environment(\.dismiss) private var dismiss
  var groupId: String
  @State private var sheet: String?
  @State private var member: Member?
  @State private var confirm: String?

  var body: some View {
    if let g = rides.group(groupId) {
      let trips = rides.trips[groupId] ?? []
      let members = rides.members[groupId] ?? []
      ScrollView {
        VStack(alignment: .leading, spacing: 14) {
          HStack(spacing: 14) {
            GlyphTile(symbol: GroupIcon.symbol(g.icon), color: Accent.color, size: 52)
            VStack(alignment: .leading) {
              Text(Fmt.riders(g.members)).font(.headline)
              if let d = g.description { Text(d).font(.subheadline).foregroundStyle(Theme.text2) }
            }
            Spacer()
            Pill(text: g.role.label, color: Accent.color)
          }.card()
          HStack(spacing: 12) {
            NavigationLink(value: RideRoute.edit(groupId, nil)) { Label("New trip", systemImage: "plus").frame(maxWidth: .infinity).padding(.vertical, 6) }
              .buttonStyle(.borderedProminent).foregroundStyle(Accent.onAccent)
            Button { sheet = "invite" } label: { Label("Invite", systemImage: "square.and.arrow.up").frame(maxWidth: .infinity).padding(.vertical, 6) }
              .buttonStyle(.bordered)
          }
          NavigationLink(value: RideRoute.live(groupId, trips.first { $0.status == .live }?.id)) {
            Row(title: "Group map", subtitle: "See who is sharing their position right now") { GlyphTile(symbol: "location", color: Theme.green) }
          }.buttonStyle(.plain).background(Theme.surface, in: RoundedRectangle(cornerRadius: 22, style: .continuous))

          let open = trips.filter { $0.status != .done }.sorted { ($0.status == .live ? 0 : 1, $0.startsAt) < ($1.status == .live ? 0 : 1, $1.startsAt) }
          Header("Trips")
          if open.isEmpty {
            Text("No trips planned. Plan one with New trip.").font(.subheadline).foregroundStyle(Theme.text2).card()
          } else {
            list(open) { t in
              Row(title: t.title, subtitle: t.status == .live ? "Live now" : "\(Fmt.when(t.startsAt)) · \(t.going) going") {
                GlyphTile(symbol: t.status == .live ? "location.fill" : "calendar", color: t.status == .live ? Theme.green : Theme.orange)
              }
            }
          }
          let done = trips.filter { $0.status == .done }.sorted { ($0.endedAt ?? $0.startsAt) > ($1.endedAt ?? $1.startsAt) }
          if !done.isEmpty {
            Header("Past rides")
            list(Array(done.prefix(20))) { t in
              Row(title: t.title, subtitle: Fmt.when(t.startedAt ?? t.startsAt)) { GlyphTile(symbol: "clock.arrow.circlepath", color: .gray) }
            }
          }

          Header("Riders")
          VStack(spacing: 0) {
            ForEach(Array(members.enumerated()), id: \.element.id) { i, m in
              if i > 0 { Divider().padding(.leading, 62) }
              let canAct = m.userId != rides.myId && (g.role == .owner || (g.role == .admin && m.role == .rider))
              Button { if canAct { member = m } } label: {
                Row(title: m.userId == rides.myId ? "\(m.name) (you)" : m.name, subtitle: m.bike, chevron: canAct) {
                  Avatar(name: m.name, color: Accent.rider(m.userId))
                } trailing: { if m.role != .rider { Pill(text: m.role.label, color: Accent.color) } }
              }.buttonStyle(.plain)
            }
          }.background(Theme.surface, in: RoundedRectangle(cornerRadius: 22, style: .continuous))

          Header("Group")
          VStack(spacing: 0) {
            if g.role.canManage {
              Button { sheet = "edit" } label: { Row(title: "Edit group") { GlyphTile(symbol: "pencil", color: .gray) } }.buttonStyle(.plain)
              Divider().padding(.leading, 62)
            }
            Button { confirm = g.role == .owner ? "delete" : "leave" } label: {
              Row(title: g.role == .owner ? "Delete group" : "Leave group", chevron: false, titleColor: Theme.red) {
                GlyphTile(symbol: g.role == .owner ? "trash" : "rectangle.portrait.and.arrow.right", color: Theme.red)
              }
            }.buttonStyle(.plain)
          }.background(Theme.surface, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
          if g.role == .owner {
            Text("To leave a group you own, hand it over to another rider first.").font(.footnote).foregroundStyle(Theme.text2).padding(.horizontal, 4)
          }
        }
        .padding(.horizontal, 16).padding(.bottom, 24)
      }
      .background(Theme.bg)
      .navigationTitle(g.name)
      .sheet(item: Binding(get: { sheet.map { SheetKey(id: $0) } }, set: { sheet = $0?.id })) { key in
        if key.id == "invite" { InviteSheet(group: g) } else { GroupEditor(group: g) }
      }
      .sheet(item: $member) { m in MemberSheet(group: g, member: m) }
      .confirmationDialog(confirm == "delete" ? "Delete \(g.name)?" : "Leave \(g.name)?",
                          isPresented: Binding(get: { confirm != nil }, set: { if !$0 { confirm = nil } }), titleVisibility: .visible) {
        Button(confirm == "delete" ? "Delete" : "Leave", role: .destructive) {
          let deleting = confirm == "delete"
          Task {
            let ok = await (deleting ? rides.deleteGroup(g.id) : rides.leaveGroup(g.id))
            if ok { dismiss() }
          }
        }
      } message: {
        Text(confirm == "delete" ? "The group, its trips and their history are deleted for everyone." : "You can join again with an invite code.")
      }
    } else {
      ContentUnavailableView("Group not found", systemImage: "person.3")
    }
  }

  private func list<V: View>(_ trips: [Trip], @ViewBuilder row: @escaping (Trip) -> V) -> some View {
    VStack(spacing: 0) {
      ForEach(Array(trips.enumerated()), id: \.element.id) { i, t in
        if i > 0 { Divider().padding(.leading, 62) }
        NavigationLink(value: RideRoute.trip(t.id)) { row(t) }.buttonStyle(.plain)
      }
    }.background(Theme.surface, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
  }
}

/// Create or edit a group.
struct GroupEditor: View {
  @Environment(Rides.self) private var rides
  @Environment(\.dismiss) private var dismiss
  var group: RideGroup?
  @State private var name = ""
  @State private var about = ""
  @State private var icon = "moto"
  @State private var busy = false

  var body: some View {
    NavigationStack {
      Form {
        Section("Name") { TextField("Sunday Riders", text: $name).textInputAutocapitalization(.words) }
        Section("Description") { TextField("Who rides, where, how often (optional)", text: $about, axis: .vertical) }
        Section("Icon") {
          HStack {
            ForEach(GroupIcon.all, id: \.key) { item in
              Button { icon = item.key } label: {
                Image(systemName: item.symbol).frame(width: 40, height: 40)
                  .foregroundStyle(icon == item.key ? Accent.onAccent : .primary)
                  .background(icon == item.key ? Accent.color : Theme.fill, in: RoundedRectangle(cornerRadius: 10))
              }.buttonStyle(.plain)
            }
          }
        }
      }
      .navigationTitle(group == nil ? "Create group" : "Edit group").navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
        ToolbarItem(placement: .confirmationAction) {
          Button(group == nil ? "Create" : "Save") {
            busy = true
            Task {
              let n = name.trimmingCharacters(in: .whitespaces), d = about.trimmingCharacters(in: .whitespaces)
              var ok: Bool
              if let group { ok = await rides.updateGroup(group.id, name: n, description: d.isEmpty ? nil : d, icon: icon) }
              else { ok = await rides.createGroup(name: n, description: d.isEmpty ? nil : d, icon: icon) }
              busy = false
              if ok { dismiss() }
            }
          }.disabled(name.trimmingCharacters(in: .whitespaces).isEmpty || busy)
        }
      }
      .onAppear { if let group { name = group.name; about = group.description ?? ""; icon = group.icon } }
    }
  }
}

/// Invite: the code, a QR code that opens MotoPlay, Share and Copy, and (admins) a new code.
struct InviteSheet: View {
  @Environment(Rides.self) private var rides
  var group: RideGroup
  var body: some View {
    let code = rides.group(group.id)?.inviteCode ?? group.inviteCode
    // An https page, so chat apps make it tappable; it opens motoplay://join/CODE (web/invite).
    let link = "https://motoplay-ride.vercel.app/#\(code)"
    NavigationStack {
      VStack(spacing: 16) {
        Text("Riders scan the code with their camera or type it in MotoPlay › Rides › Join group.")
          .font(.subheadline).foregroundStyle(Theme.text2).multilineTextAlignment(.center)
        if let qr = QR.image(link) {
          Image(uiImage: qr).interpolation(.none).resizable().frame(width: 200, height: 200).padding(12)
            .background(.white, in: RoundedRectangle(cornerRadius: 20))
        }
        Text(code.chunked(4)).font(.system(size: 30, weight: .bold, design: .monospaced)).tracking(4)
        HStack(spacing: 12) {
          ShareLink(item: "Join my riding group \"\(group.name)\" on MotoPlay: \(link) (code \(code))") {
            Label("Share", systemImage: "square.and.arrow.up").frame(maxWidth: .infinity).padding(.vertical, 6)
          }.buttonStyle(.borderedProminent).foregroundStyle(Accent.onAccent)
          Button { UIPasteboard.general.string = code } label: {
            Label("Copy", systemImage: "doc.on.doc").frame(maxWidth: .infinity).padding(.vertical, 6)
          }.buttonStyle(.bordered)
        }
        if group.role.canManage {
          Button("Make a new code (the old one stops working)") { Task { _ = await rides.newCode(group.id) } }.font(.subheadline)
        }
        Spacer()
      }
      .padding(20)
      .navigationTitle("Invite to \(group.name)").navigationBarTitleDisplayMode(.inline)
    }
    .presentationDetents([.large])
  }
}

enum QR {
  static func image(_ text: String) -> UIImage? {
    let f = CIFilter.qrCodeGenerator()
    f.message = Data(text.utf8)
    f.correctionLevel = "M"
    guard let out = f.outputImage?.transformed(by: CGAffineTransform(scaleX: 10, y: 10)),
          let cg = CIContext().createCGImage(out, from: out.extent) else { return nil }
    return UIImage(cgImage: cg)
  }
}

extension String {
  func chunked(_ n: Int) -> String {
    stride(from: 0, to: count, by: n).map { i -> String in
      let s = index(startIndex, offsetBy: i), e = index(s, offsetBy: n, limitedBy: endIndex) ?? endIndex
      return String(self[s..<e])
    }.joined(separator: " ")
  }
}

/// Join by code (typed or from a link): shows the group first.
struct JoinSheet: View {
  @Environment(Rides.self) private var rides
  @Environment(\.dismiss) private var dismiss
  var initial: String?
  @State private var code = ""
  @State private var peek: InvitePeek?
  @State private var looked = false
  @State private var busy = false

  var body: some View {
    NavigationStack {
      Form {
        Section {
          TextField("ABCD 2345", text: $code).textInputAutocapitalization(.characters).autocorrectionDisabled()
            .font(.system(.title3, design: .monospaced))
        } header: { Text("Invite code") } footer: { Text("Enter the 8-character code from an invite.") }
        if let p = peek {
          Section {
            HStack(spacing: 12) {
              GlyphTile(symbol: GroupIcon.symbol(p.icon), color: Accent.color)
              VStack(alignment: .leading) { Text(p.name).font(.headline); Text(Fmt.riders(p.members)).foregroundStyle(Theme.text2) }
            }
          }
        } else if looked {
          Text("No group has this code. Check it with the person who invited you.").foregroundStyle(Theme.red)
        }
      }
      .navigationTitle("Join group").navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .cancellationAction) { Button("Cancel") { rides.pendingJoin = nil; dismiss() } }
        ToolbarItem(placement: .confirmationAction) {
          Button("Join") {
            busy = true
            Task { let ok = await rides.join(clean); busy = false; if ok { rides.pendingJoin = nil; dismiss() } }
          }.disabled(peek == nil || busy)
        }
      }
      .onAppear { if let initial { code = initial } }
      .task(id: clean) {
        peek = nil; looked = false
        if clean.count == 8 { peek = await rides.peek(clean); looked = true }
      }
    }
  }

  private var clean: String { String(code.uppercased().filter { $0.isLetter || $0.isNumber }.prefix(8)) }
}

/// The owner's or an admin's actions for a rider.
struct MemberSheet: View {
  @Environment(Rides.self) private var rides
  @Environment(\.dismiss) private var dismiss
  var group: RideGroup
  var member: Member
  @State private var confirm: String?

  var body: some View {
    NavigationStack {
      List {
        Section {
          HStack(spacing: 14) {
            Avatar(name: member.name, color: Accent.rider(member.userId), size: 48)
            VStack(alignment: .leading) {
              Text(member.name).font(.title3.bold())
              Text([member.role.label, member.bike].compactMap { $0 }.joined(separator: " · ")).foregroundStyle(Theme.text2)
            }
          }
        }
        Section {
          if group.role == .owner {
            Button(member.role == .rider ? "Make admin" : "Make rider") {
              Task {
                let ok = await rides.setRole(group.id, member.userId, member.role == .rider ? .admin : .rider)
                if ok { dismiss() }
              }
            }
            Button("Hand over the group") { confirm = "transfer" }
          }
          Button("Remove from the group", role: .destructive) { confirm = "remove" }
        }
      }
      .navigationTitle(member.name).navigationBarTitleDisplayMode(.inline)
      .confirmationDialog(confirm == "transfer" ? "Hand the group over to \(member.name)?" : "Remove \(member.name)?",
                          isPresented: Binding(get: { confirm != nil }, set: { if !$0 { confirm = nil } }), titleVisibility: .visible) {
        Button(confirm == "transfer" ? "Hand over" : "Remove", role: confirm == "transfer" ? nil : .destructive) {
          Task {
            let transfer = confirm == "transfer"
            let ok = await (transfer ? rides.transfer(group.id, to: member.userId) : rides.remove(group.id, member.userId))
            if ok { dismiss() }
          }
        }
      } message: {
        Text(confirm == "transfer" ? "They become the owner and you become an admin." : "They leave the group and stop seeing its trips and map.")
      }
    }
    .presentationDetents([.medium])
  }
}

/// Share my position with a group for 30 min, 1 h or 2 h.
struct ShareSheet: View {
  @Environment(Rides.self) private var rides
  @Environment(\.dismiss) private var dismiss
  /// Picked at first: the group whose map this was opened from.
  var from: String?
  @State private var group: String?
  @State private var minutes = 60

  var body: some View {
    NavigationStack {
      Form {
        // Always, also with one group: who will see me is the point of this sheet.
        Picker("Share with", selection: $group) { ForEach(rides.groups) { Text($0.name).tag(Optional($0.id)) } }
        Picker("For", selection: $minutes) { Text("30 min").tag(30); Text("1 hour").tag(60); Text("2 hours").tag(120) }.pickerStyle(.segmented)
        Section { } footer: { Text("Your group sees you on its map until the timer ends. It keeps working with the screen off.") }
      }
      .navigationTitle("Share my position").navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
        ToolbarItem(placement: .confirmationAction) {
          Button("Start") {
            if let g = group { rides.startSharing(group: g, trip: nil, until: .now.addingTimeInterval(Double(minutes) * 60)) }
            dismiss()
          }.disabled(group == nil)
        }
      }
      .onAppear { group = from ?? rides.groups.first?.id }
    }
    .presentationDetents([.medium])
  }
}

/// My profile: name and bike as others see them, sign out, delete account.
struct ProfileView: View {
  @Environment(Rides.self) private var rides
  @Environment(\.dismiss) private var dismiss
  @State private var name = ""
  @State private var bike = ""
  @State private var upi = ""
  @State private var saved = false
  @State private var confirm: String?

  private var upiOk: Bool { upi.isEmpty || upi.wholeMatch(of: /[A-Za-z0-9._\-]{2,}@[A-Za-z0-9.\-]{2,}/) != nil }

  var body: some View {
    Form {
      Section { HStack { Spacer(); Avatar(name: name, color: Accent.color, size: 76); Spacer() } }.listRowBackground(Color.clear)
      Section {
        TextField("Your name", text: $name).textInputAutocapitalization(.words)
        TextField("Your bike (TVS Apache RTX)", text: $bike).textInputAutocapitalization(.words)
        TextField("UPI ID, name@bank (optional)", text: $upi).textInputAutocapitalization(.never).autocorrectionDisabled().keyboardType(.emailAddress)
        Button(saved ? "Saved" : "Save") {
          Task { saved = await rides.updateProfile(name: name.trimmingCharacters(in: .whitespaces), bike: bike.isEmpty ? nil : bike, upi: upi.isEmpty ? nil : upi) }
        }.disabled(name.trimmingCharacters(in: .whitespaces).isEmpty || !upiOk || saved)
      } footer: { Text(upiOk ? "Riders in your groups see your name, bike and UPI ID, so they can pay you back." : "That does not look like a UPI ID.") }
      Section {
        Button("Sign out") { confirm = "out" }
        Button("Delete account", role: .destructive) { confirm = "delete" }
      }
    }
    .navigationTitle("Profile")
    .onAppear { name = rides.me?.name ?? ""; bike = rides.me?.bike ?? ""; upi = rides.me?.upi ?? "" }
    .onChange(of: name) { saved = false }
    .onChange(of: bike) { saved = false }
    .onChange(of: upi) { _, new in saved = false; let t = new.trimmingCharacters(in: .whitespaces); if t != new { upi = t } }
    .confirmationDialog(confirm == "out" ? "Sign out?" : "Delete your account?",
                        isPresented: Binding(get: { confirm != nil }, set: { if !$0 { confirm = nil } }), titleVisibility: .visible) {
      Button(confirm == "out" ? "Sign out" : "Delete", role: .destructive) {
        Task {
          if confirm == "out" { await rides.signOut() } else { _ = await rides.deleteAccount() }
          dismiss()
        }
      }
    } message: {
      Text(confirm == "out" ? "You stop sharing your position. Your groups and trips stay."
           : "Your profile, positions and RSVPs are deleted. Groups you own pass to another rider, or are deleted if you are the only one.")
    }
  }
}
