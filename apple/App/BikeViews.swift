import SwiftUI

private let rounded = RoundedRectangle(cornerRadius: 22, style: .continuous)

/// What a rider typed: "1,200.5" works out.
func typedNumber(_ s: String) -> Double? {
  Double(s.trimmingCharacters(in: .whitespaces).replacingOccurrences(of: ",", with: "")).flatMap { $0 > 0 && $0 < 10_000_000 ? $0 : nil }
}
private func number(_ v: Double) -> String { v.formatted(.number.precision(.fractionLength(0...1))) }

/// Rides' root card: opens My bike, and says when something is due.
struct BikeCard: View {
  @Environment(Garage.self) private var garage
  @Environment(RideRecorder.self) private var recorder
  var body: some View {
    let due = garage.due().first
    NavigationLink(value: RideRoute.bike) {
      Row(title: garage.bike?.text("name") ?? "My bike",
          subtitle: recorder.km != nil ? "Recording your ride" : due?.text ?? "Fuel, service, papers, parking and your rides") {
        GlyphTile(symbol: "motorcycle", color: due == nil ? Theme.orange : Theme.red)
      }
    }.buttonStyle(.plain).background(Theme.surface, in: rounded)
  }
}

/// My bike: mileage and range, what is due, the parked spot, solo rides, and the fuel, service and paper logs.
struct BikeView: View {
  @Environment(Rides.self) private var rides
  @Environment(Garage.self) private var garage
  @Environment(RideRecorder.self) private var recorder
  @Environment(\.openURL) private var openURL
  @State private var sheet: SheetKey?
  @State private var deleting: String?
  @State private var noFix = false

  var body: some View {
    let tank = garage.bike?.num("tank"), mileage = garage.mileage
    ScrollView {
      VStack(alignment: .leading, spacing: 14) {
        VStack(alignment: .leading, spacing: 10) {
          HStack(alignment: .top) {
            fact("Mileage", mileage.map { String(format: "%.1f km/l", $0) })
            fact("Full tank", mileage.flatMap { m in tank.map { "\(number(($0 * m).rounded(.down))) km" } })
            fact("Odometer", garage.odometer.map { "\(number($0)) km" })
          }
          if mileage == nil { Text("Log two full tanks and MotoPlay works out your real mileage.").font(.footnote).foregroundStyle(Theme.text2) }
        }.card()

        let due = garage.due()
        if !due.isEmpty {
          Header("Needs doing")
          rows(due) { d in Row(title: d.text, chevron: false) { GlyphTile(symbol: "exclamationmark.triangle.fill", color: d.overdue ? Theme.red : Theme.orange) } }
        }

        VStack(spacing: 0) {
          if let p = garage.parked, let lat = p.num("lat"), let lng = p.num("lng") {
            Button { if let u = URL(string: "https://www.google.com/maps/dir/?api=1&destination=\(lat),\(lng)&travelmode=walking") { openURL(u) } } label: {
              Row(title: "Parked \(Fmt.ago(Date.now.timeIntervalSince(p.at)))", subtitle: "Tap to walk back to it") { GlyphTile(symbol: "parkingsign", color: Accent.color) }
            }.buttonStyle(.plain)
            Divider().padding(.leading, 62)
          }
          Button {
            rides.sharer.watchMe()
            if let l = rides.sharer.lastLocation, l.timestamp.timeIntervalSinceNow > -600 { garage.park(l); noFix = false } else { noFix = true }
          } label: {
            Row(title: "I parked here", subtitle: noFix ? "Finding your position. Tap again in a moment." : "Your bike's Android phone also saves it when the bike switches off", chevron: false) {
              GlyphTile(symbol: "mappin", color: Theme.green)
            }
          }.buttonStyle(.plain)
        }.background(Theme.surface, in: rounded)

        Header("My rides")
        if let km = recorder.km {
          Button { recorder.stop() } label: {
            Row(title: "Recording your ride", subtitle: String(format: "%.1f km so far", km), chevron: false) { GlyphTile(symbol: "record.circle", color: Theme.red) }
              trailing: { Text("Stop").font(.subheadline.weight(.semibold)).foregroundStyle(Theme.red) }
          }.buttonStyle(.plain).background(Theme.surface, in: rounded)
        } else {
          Button { recorder.start() } label: { Label("Record a ride", systemImage: "record.circle").frame(maxWidth: .infinity).padding(.vertical, 6) }
            .buttonStyle(.borderedProminent).foregroundStyle(Accent.onAccent).disabled(rides.sharing?.tripId != nil)
        }
        let mine = garage.of("ride")
        if mine.isEmpty { Text("Distance and route, only for you. It keeps recording with the screen off.").font(.footnote).foregroundStyle(Theme.text2).padding(.horizontal, 4) }
        else {
          rows(Array(mine.prefix(30))) { r in
            NavigationLink(value: RideRoute.ride(r.id)) {
              Row(title: Fmt.when(r.at), subtitle: String(format: "%.1f km · ", r.num("km") ?? 0) + Fmt.minutes(r.num("min") ?? 0)) {
                GlyphTile(symbol: "point.topleft.down.to.point.bottomright.curvepath", color: Theme.green)
              }
            }.buttonStyle(.plain)
          }
        }

        log("Fuel", "Add fuel", "fuel", "fuelpump.fill") { f in
          (f.at.formatted(date: .abbreviated, time: .omitted),
           "\(number(f.num("litres") ?? 0)) l · \(Costs.rupees(Int(((f.num("rupees") ?? 0) * 100).rounded()))) · \(number(f.num("odo") ?? 0)) km")
        }
        log("Service", "Add service", "service", "wrench.and.screwdriver.fill") { s in
          (s.text("title") ?? "", [s.at.formatted(date: .abbreviated, time: .omitted), s.num("odo").map { "\(number($0)) km" }].compactMap { $0 }.joined(separator: " · "))
        }
        log("Papers", "Add paper", "paper", "checkmark.shield.fill") { p in
          (p.text("title") ?? "", "Valid until \((p.date("expires") ?? .now).formatted(date: .abbreviated, time: .omitted))")
        }
        if !rides.signedIn {
          Text("Kept on this phone. Sign in to Rides to have it on your other phones too.").font(.footnote).foregroundStyle(Theme.text2).padding(.horizontal, 4)
        }
      }
      .padding(.horizontal, 16).padding(.bottom, 24)
    }
    .background(Theme.bg)
    .navigationTitle(garage.bike?.text("name") ?? "My bike")
    .toolbar { ToolbarItem(placement: .topBarTrailing) { Button("Edit") { sheet = SheetKey(id: "bike") } } }
    .sheet(item: $sheet) { LogForm(kind: $0.id) }
    .confirmationDialog("Delete this entry?", isPresented: Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } }), titleVisibility: .visible) {
      Button("Delete", role: .destructive) { if let d = deleting { garage.delete(d) } }
    } message: { Text("It is removed from all your phones.") }
  }

  private func fact(_ label: String, _ value: String?) -> some View {
    VStack(alignment: .leading, spacing: 2) {
      Text(label).font(.caption).foregroundStyle(Theme.text2)
      Text(value ?? "Not yet").font(.headline).monospacedDigit().lineLimit(1).minimumScaleFactor(0.7)
    }.frame(maxWidth: .infinity, alignment: .leading)
  }

  private func rows<T, V: View>(_ list: [T], @ViewBuilder row: @escaping (T) -> V) -> some View {
    VStack(spacing: 0) {
      ForEach(Array(list.enumerated()), id: \.offset) { i, item in
        if i > 0 { Divider().padding(.leading, 62) }
        row(item)
      }
    }.background(Theme.surface, in: rounded)
  }

  @ViewBuilder private func log(_ title: String, _ add: String, _ kind: String, _ symbol: String, line: @escaping (LogItem) -> (String, String)) -> some View {
    Header(title)
    VStack(spacing: 0) {
      ForEach(garage.of(kind).prefix(12)) { item in
        let text = line(item)
        Button { deleting = item.id } label: { Row(title: text.0, subtitle: text.1, chevron: false) { GlyphTile(symbol: symbol, color: .gray) } }.buttonStyle(.plain)
        Divider().padding(.leading, 62)
      }
      Button { sheet = SheetKey(id: kind) } label: { Row(title: add, chevron: false, titleColor: Accent.color) { GlyphTile(symbol: "plus", color: Accent.color) } }.buttonStyle(.plain)
    }.background(Theme.surface, in: rounded)
  }
}

/// Bike details, a fuel stop, a service or a paper.
private struct LogForm: View {
  @Environment(Garage.self) private var garage
  @Environment(\.dismiss) private var dismiss
  var kind: String
  @State private var title = ""
  @State private var a = ""
  @State private var b = ""
  @State private var c = ""
  @State private var full = true
  @State private var until = Calendar.current.date(byAdding: .month, value: 6, to: .now) ?? .now

  var body: some View {
    NavigationStack {
      Form {
        switch kind {
        case "bike":
          Section("Bike") { TextField("TVS Apache RTX", text: $title).textInputAutocapitalization(.words) }
          Section { field("Fuel tank in litres", $a); field("Odometer now, in km", $b) }
        case "fuel":
          Section { field("Litres", $a); field("Amount paid in rupees", $b); field("Odometer, in km", $c) }
          Section { Toggle("Filled to the top", isOn: $full) } footer: { Text("Needed to work out mileage.") }
        case "service":
          Section("What was done") { TextField("Chain lube, engine oil…", text: $title) }
          Section { field("Odometer, in km", $a); field("Again after how many km (optional)", $b); field("Again after how many months (optional)", $c) }
        default:
          Section("Paper") { TextField("PUC, insurance, RC…", text: $title) }
          Section { DatePicker("Valid until", selection: $until, displayedComponents: .date) }
        }
      }
      .navigationTitle(kind == "bike" ? "Bike details" : kind == "fuel" ? "Add fuel" : kind == "service" ? "Add service" : "Add paper")
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
        ToolbarItem(placement: .confirmationAction) { Button("Save") { save(); dismiss() }.disabled(!ready) }
      }
      .onAppear {
        if kind == "bike" {
          title = garage.bike?.text("name") ?? "TVS Apache RTX"
          a = garage.bike?.num("tank").map { "\($0.formatted(.number.grouping(.never)))" } ?? ""
          b = garage.odometer.map { "\(Int($0))" } ?? ""
        } else if kind == "service" { a = garage.odometer.map { "\(Int($0))" } ?? "" }
      }
    }
  }

  private func field(_ label: String, _ text: Binding<String>) -> some View { TextField(label, text: text).keyboardType(.decimalPad) }
  private var ready: Bool { kind == "fuel" ? typedNumber(a) != nil && typedNumber(c) != nil : !title.trimmingCharacters(in: .whitespaces).isEmpty }

  private func save() {
    let name = title.trimmingCharacters(in: .whitespaces)
    switch kind {
    case "bike": garage.save("bike", ["name": name, "tank": nul(typedNumber(a)), "odo": nul(typedNumber(b))], id: garage.bike?.id ?? UUID().uuidString.lowercased())
    case "fuel": garage.save("fuel", ["litres": nul(typedNumber(a)), "rupees": typedNumber(b) ?? 0, "odo": nul(typedNumber(c)), "full": full])
    case "service": garage.save("service", ["title": name, "odo": nul(typedNumber(a)), "everyKm": nul(typedNumber(b)), "everyMonths": nul(typedNumber(c).map { Int($0) })])
    default:
      // Valid through the end of that day.
      let end = Calendar.current.date(bySettingHour: 23, minute: 59, second: 0, of: until) ?? until
      garage.save("paper", ["title": name, "expires": Time.format(end)])
    }
  }
}

/// One of the rider's own rides: the route, distance and time, a card to share, delete.
struct MyRideView: View {
  @Environment(Garage.self) private var garage
  @Environment(\.dismiss) private var dismiss
  var id: String
  @State private var camera = MapCamera()
  @State private var confirm = false

  var body: some View {
    if let r = garage.items.first(where: { $0.id == id }) {
      let path = r.path, km = r.num("km") ?? 0, minutes = r.num("min") ?? 0
      ScrollView {
        VStack(alignment: .leading, spacing: 14) {
          if !path.isEmpty {
            RideMapView(pins: [], lines: [MapLine(points: path.map { TrackPoint(userId: "me", lat: $0.0, lng: $0.1) }, hex: Accent.hex)], camera: camera, showsMe: false)
              .frame(height: 280).clipShape(rounded)
              .task { try? await Task.sleep(for: .milliseconds(300)); camera.fit(path) }
          }
          VStack(alignment: .leading, spacing: 4) {
            Text(Fmt.when(r.at)).font(.headline)
            Text(String(format: "%.1f km · ", km) + Fmt.minutes(minutes)).font(.title3.bold())
          }.card()
          RideCard.ShareButton(title: "My ride", at: r.at, km: km, minutes: minutes, riders: nil, path: path)
          Button(role: .destructive) { confirm = true } label: { Label("Delete ride", systemImage: "trash").frame(maxWidth: .infinity) }.buttonStyle(.bordered)
        }.padding(.horizontal, 16).padding(.bottom, 24)
      }
      .background(Theme.bg).navigationTitle("My ride")
      .confirmationDialog("Delete this ride?", isPresented: $confirm, titleVisibility: .visible) {
        Button("Delete", role: .destructive) { garage.delete(id); dismiss() }
      }
    } else { ContentUnavailableView("Ride not found", systemImage: "motorcycle") }
  }
}

/// A picture of a ride to share: the route's shape, distance and time. No map underneath and no place
/// names, so it doesn't show where the rider lives; no top speed either.
struct RideCard: View {
  var title: String; var at: Date; var km: Double; var minutes: Double; var riders: Int?; var path: [(Double, Double)]

  var body: some View {
    VStack(alignment: .leading, spacing: 4) {
      Text(title).font(.system(size: 28, weight: .bold)).lineLimit(1)
      Text(at.formatted(.dateTime.weekday(.abbreviated).day().month(.abbreviated).year())).font(.system(size: 15)).foregroundStyle(.white.opacity(0.7))
      Canvas { g, size in
        let pts: [CGPoint] = Self.fit(path, into: size)
        guard let first = pts.first, let last = pts.last, pts.count > 1 else { return }
        var line = Path()
        line.addLines(pts)
        g.stroke(line, with: .color(Color(hex: "#FF9F0A")), style: StrokeStyle(lineWidth: 5, lineCap: .round, lineJoin: .round))
        Self.dot(&g, first, Color(hex: "#30D158"))
        Self.dot(&g, last, .white)
      }.frame(height: 260).padding(.vertical, 16)
      HStack {
        fact(String(format: "%.1f km", km), "Distance"); fact(Fmt.minutes(minutes), "Time riding")
        if let riders { fact("\(riders)", "Riders") }
      }
      Text("MotoPlay").font(.system(size: 14, weight: .bold)).foregroundStyle(Color(hex: "#FF9F0A")).padding(.top, 16)
    }
    .foregroundStyle(.white).padding(28).frame(width: 360).background(.black)
  }

  private static func dot(_ g: inout GraphicsContext, _ p: CGPoint, _ color: Color) {
    g.fill(Path(ellipseIn: CGRect(x: p.x - 7, y: p.y - 7, width: 14, height: 14)), with: .color(color))
  }

  /// The route fitted into a box, true to shape (a degree of longitude is shorter away from the equator).
  private static func fit(_ path: [(Double, Double)], into size: CGSize) -> [CGPoint] {
    guard !path.isEmpty else { return [] }
    let middle: Double = path.reduce(0.0) { $0 + $1.0 } / Double(path.count)
    let squeeze: Double = cos(middle * .pi / 180)
    let xs: [Double] = path.map { $0.1 * squeeze }
    let ys: [Double] = path.map { -$0.0 }
    let left: Double = xs.min() ?? 0, top: Double = ys.min() ?? 0
    let w: Double = max((xs.max() ?? 0) - left, 1e-6), h: Double = max((ys.max() ?? 0) - top, 1e-6)
    let k: Double = min((Double(size.width) - 16) / w, (Double(size.height) - 16) / h)
    let dx: Double = (Double(size.width) - w * k) / 2, dy: Double = (Double(size.height) - h * k) / 2
    return xs.indices.map { i in
      let x: Double = (xs[i] - left) * k + dx
      let y: Double = (ys[i] - top) * k + dy
      return CGPoint(x: x, y: y)
    }
  }

  private func fact(_ value: String, _ label: String) -> some View {
    VStack(alignment: .leading, spacing: 2) {
      Text(value).font(.system(size: 22, weight: .bold)).lineLimit(1).minimumScaleFactor(0.7)
      Text(label).font(.system(size: 13)).foregroundStyle(.white.opacity(0.7))
    }.frame(maxWidth: .infinity, alignment: .leading)
  }

  struct ShareButton: View {
    var title: String; var at: Date; var km: Double; var minutes: Double; var riders: Int?; var path: [(Double, Double)]
    @State private var image: Image?
    var body: some View {
      Group {
        if let image {
          ShareLink(item: image, preview: SharePreview(title, image: image)) {
            Label("Share ride card", systemImage: "square.and.arrow.up").frame(maxWidth: .infinity).padding(.vertical, 6)
          }.buttonStyle(.bordered)
        }
      }.task(id: path.count) {
        let r = ImageRenderer(content: RideCard(title: title, at: at, km: km, minutes: minutes, riders: riders, path: path))
        r.scale = 3
        image = r.uiImage.map(Image.init(uiImage:))
      }
    }
  }
}
