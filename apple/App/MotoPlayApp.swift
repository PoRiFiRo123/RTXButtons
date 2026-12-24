import AuthenticationServices
import SwiftUI

@main
struct MotoPlayApp: App {
  @State private var rides = Rides.shared
  var body: some Scene {
    WindowGroup {
      RootView()
        .environment(rides).environment(Garage.shared).environment(RideRecorder.shared).environment(VoiceCall.shared)
        .task { if Demo.on { Demo.load(rides) } else { rides.start() } }
        .onOpenURL { rides.handle($0) }
    }
  }
}

enum AppTab: String { case rides, map, settings }

struct RootView: View {
  @Environment(Rides.self) private var rides
  @State private var tab: AppTab = {
    let args = ProcessInfo.processInfo.arguments
    if let i = args.firstIndex(of: "-MotoPlayTab"), i + 1 < args.count, let t = AppTab(rawValue: args[i + 1]) { return t }
    return .rides
  }()
  @AppStorage("motoplay.theme") private var theme = "system"
  @AppStorage("motoplay.accent") private var accent = "orange"
  @AppStorage("motoplay.accentCustom") private var accentCustom = "#FF9F0A"

  var body: some View {
    TabView(selection: $tab) {
      Tab("Rides", systemImage: "person.3.fill", value: AppTab.rides) { RidesHomeView() }
      Tab("Map", systemImage: "location.fill", value: AppTab.map) { MapTabView() }
      Tab("Settings", systemImage: "gearshape.fill", value: AppTab.settings) { SettingsView() }
    }
    // A new accent redraws every screen.
    .id(accent + accentCustom)
    .tint(Accent.color)
    .preferredColorScheme(theme == "light" ? .light : theme == "dark" ? .dark : nil)
    .overlay(alignment: .top) {
      if let e = rides.error {
        Text(e).font(.footnote.weight(.semibold)).padding(.horizontal, 14).padding(.vertical, 8)
          .glass(18).padding(.top, 4).onTapGesture { rides.error = nil }
          .transition(.move(edge: .top).combined(with: .opacity))
      }
    }
    .animation(.snappy, value: rides.error)
    .onChange(of: rides.pendingJoin) { _, code in if code != nil { tab = .rides } }
  }
}

/// Signed out: what Rides is, and Continue with Google.
struct SignInView: View {
  @Environment(Rides.self) private var rides
  @Environment(\.webAuthenticationSession) private var web
  @State private var busy = false

  var body: some View {
    VStack(alignment: .leading, spacing: 14) {
      GlyphTile(symbol: "motorcycle", color: Accent.color, size: 56)
      Text("Ride together").font(.title.bold())
      Text("Make riding groups, plan trips and see everyone on one live map.").foregroundStyle(Theme.text2)
      Label("Groups with invite links and QR codes", systemImage: "person.3")
      Label("Trips with a meeting point, stops and RSVPs", systemImage: "calendar")
      Label("A live map of your riders, even with the screen off", systemImage: "location")
      Button {
        guard let url = rides.signInURL else { return }
        busy = true
        Task {
          defer { busy = false }
          if let back = try? await web.authenticate(using: url, callbackURLScheme: "motoplay", preferredBrowserSession: .shared) {
            rides.handle(back)
          }
        }
      } label: {
        HStack { if busy { ProgressView() }; Text("Continue with Google").bold() }.frame(maxWidth: .infinity).padding(.vertical, 6)
      }
      .buttonStyle(.borderedProminent).foregroundStyle(Accent.onAccent).disabled(busy)
    }
    .card(padding: 20)
  }
}

struct NotSetUpView: View {
  var body: some View {
    VStack(alignment: .leading, spacing: 10) {
      GlyphTile(symbol: "exclamationmark.triangle.fill", color: Theme.orange, size: 44)
      Text("Rides isn't set up in this build").font(.title3.bold())
      Text("This MotoPlay was built without its Rides server. Add the Supabase settings to the build and install the new version.")
        .foregroundStyle(Theme.text2)
    }
    .card(padding: 20)
  }
}
