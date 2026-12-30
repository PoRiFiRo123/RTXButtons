import GoogleMaps
import SwiftUI

/// Appearance (light/dark, accent), your rider profile and account, and what this app is.
struct SettingsView: View {
  @Environment(Rides.self) private var rides
  @AppStorage("motoplay.theme") private var theme = "system"
  @AppStorage("motoplay.accent") private var accent = "orange"
  @AppStorage("motoplay.accentCustom") private var accentCustom = "#FF9F0A"
  @AppStorage(MapChoice.key) private var googleMap = false
  @AppStorage("motoplay.spoken") private var spoken = true
  @State private var custom = Color.orange

  var body: some View {
    NavigationStack {
      Form {
        Section("Appearance") {
          Picker("Theme", selection: $theme) { Text("System").tag("system"); Text("Light").tag("light"); Text("Dark").tag("dark") }
            .pickerStyle(.segmented)
          VStack(alignment: .leading, spacing: 12) {
            Text("Accent colour")
            LazyVGrid(columns: Array(repeating: GridItem(.flexible()), count: 4), spacing: 12) {
              ForEach(Accent.presets, id: \.key) { p in
                Button { accent = p.key } label: {
                  Circle().fill(Color(hex: p.hex)).frame(width: 44, height: 44)
                    .overlay { if accent == p.key { Image(systemName: "checkmark").font(.headline).foregroundStyle(Accent.onColor(p.hex)) } }
                    .overlay(Circle().strokeBorder(accent == p.key ? Color.primary : .clear, lineWidth: 2))
                }.buttonStyle(.plain).accessibilityLabel(p.name)
              }
            }
            ColorPicker("Custom", selection: $custom, supportsOpacity: false)
              .onChange(of: custom) { _, c in
                let hex = Accent.hexString(c)
                if hex != accentCustom { accentCustom = hex; accent = "custom" }
              }
          }
          .padding(.vertical, 4)
        }
        Section {
          if GoogleMapsKit.configured {
            Picker("Map type", selection: $googleMap) { Text("Free map").tag(false); Text("Google Maps").tag(true) }
          } else { LabeledContent("Map type", value: "Free map") }
        } header: { Text("Map") } footer: {
          Text(GoogleMapsKit.configured ? "The free map is OpenStreetMap. Google Maps adds live traffic and more places. Directions always open Google Maps."
               : "OpenStreetMap, no account needed. Google Maps becomes a choice once its key is in the build.")
        }
        Section { Toggle("Spoken alerts", isOn: $spoken) } header: { Text("Riding") } footer: { Text("Says regroup, fuel stop, hazards and rain in your helmet during a trip.") }
        if rides.signedIn {
          Section("Rider") {
            NavigationLink { ProfileView() } label: {
              HStack(spacing: 12) {
                Avatar(name: rides.me?.name ?? "", color: Accent.color, size: 40)
                VStack(alignment: .leading) {
                  Text(rides.me?.name ?? "").font(.headline)
                  if let bike = rides.me?.bike { Text(bike).font(.subheadline).foregroundStyle(Theme.text2) }
                }
              }
            }
          }
        }
        Section {
          LabeledContent("Version", value: Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "")
          LabeledContent("Build", value: Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "")
          NavigationLink("Google Maps licences") {
            ScrollView { Text(GMSServices.openSourceLicenseInfo()).font(.caption2.monospaced()).padding(16).textSelection(.enabled) }
              .navigationTitle("Google Maps").navigationBarTitleDisplayMode(.inline)
          }
        } header: { Text("About") } footer: {
          Text("MotoPlay for iPhone carries Rides: riding groups, trips and the live map. CarPlay and Android Auto on the bike screen are the Android app.")
        }
      }
      .navigationTitle("Settings")
      .onAppear { custom = Color(hex: accentCustom) }
    }
  }
}
