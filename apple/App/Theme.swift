import SwiftUI

/// The look shared with Android MotoPlay and the user's other apps (Room Lights, Paisa Pulse): light and
/// dark follow the system (Settings can force one), content on solid grouped surfaces, Liquid Glass only
/// on floating controls, one accent colour the rider picks.
enum Theme {
  static var bg: Color { Color(.systemGroupedBackground) }
  static var surface: Color { Color(.secondarySystemGroupedBackground) }
  static var text2: Color { Color(.secondaryLabel) }
  static var fill: Color { Color(.tertiarySystemFill) }
  static let green = Color(.systemGreen)
  static let red = Color(.systemRed)
  static let orange = Color(.systemOrange)
}

/// Accent presets (the same as Android's ui/theme/CarLinkColors.kt Accent), plus a custom colour.
enum Accent {
  static let presets: [(key: String, name: String, hex: String)] = [
    ("orange", "Orange", "#FF9F0A"), ("yellow", "Yellow", "#FFD60A"), ("pink", "Pink", "#FF375F"), ("purple", "Purple", "#BF5AF2"),
    ("indigo", "Indigo", "#7D7AFF"), ("blue", "Blue", "#0A84FF"), ("teal", "Teal", "#40C8E0"), ("green", "Green", "#30D158"),
  ]
  static var key: String { UserDefaults.standard.string(forKey: "motoplay.accent") ?? "orange" }
  static var customHex: String { UserDefaults.standard.string(forKey: "motoplay.accentCustom") ?? "#FF9F0A" }
  static var hex: String { key == "custom" ? customHex : (presets.first { $0.key == key } ?? presets[0]).hex }
  static var color: Color { Color(hex: hex) }
  static var name: String { key == "custom" ? "Custom" : (presets.first { $0.key == key } ?? presets[0]).name }
  /// Dark text on bright accents (yellow, orange, green, teal), white on deep ones.
  static var onAccent: Color { onColor(hex) }
  static func onColor(_ hex: String) -> Color { luminance(hex) > 0.38 ? Color(white: 0.07) : .white }
  static func luminance(_ hex: String) -> Double {
    let c = rgb(hex)
    func f(_ v: Double) -> Double { v <= 0.03928 ? v / 12.92 : pow((v + 0.055) / 1.055, 2.4) }
    return 0.2126 * f(c.0) + 0.7152 * f(c.1) + 0.0722 * f(c.2)
  }
  static func rgb(_ hex: String) -> (Double, Double, Double) {
    var v: UInt64 = 0
    Scanner(string: hex.replacingOccurrences(of: "#", with: "")).scanHexInt64(&v)
    return (Double((v >> 16) & 0xFF) / 255, Double((v >> 8) & 0xFF) / 255, Double(v & 0xFF) / 255)
  }
  static func hexString(_ c: Color) -> String {
    var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
    UIColor(c).getRed(&r, green: &g, blue: &b, alpha: &a)
    return String(format: "#%02X%02X%02X", Int(max(0, min(1, r)) * 255), Int(max(0, min(1, g)) * 255), Int(max(0, min(1, b)) * 255))
  }

  /// Each rider keeps one colour everywhere, from their id.
  static func rider(_ id: String) -> Color {
    let hexes = ["#0A84FF", "#FF9F0A", "#30D158", "#FF375F", "#BF5AF2", "#40C8E0", "#7D7AFF", "#FFD60A"]
    var h: UInt32 = 0
    for b in id.utf8 { h = h &* 31 &+ UInt32(b) }
    return Color(hex: hexes[Int(h % UInt32(hexes.count))])
  }
}

extension Color {
  init(hex: String) { let c = Accent.rgb(hex); self.init(red: c.0, green: c.1, blue: c.2) }
}

// MARK: - Liquid Glass (iOS 26) with a material fallback on iOS 18

extension View {
  @ViewBuilder
  func glass(_ radius: CGFloat = 22, interactive: Bool = false) -> some View {
    if #available(iOS 26.0, *) {
      self.glassEffect(interactive ? Glass.regular.interactive() : .regular, in: .rect(cornerRadius: radius))
    } else {
      self.background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: radius, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: radius, style: .continuous).strokeBorder(.white.opacity(0.14)))
    }
  }

  @ViewBuilder
  func glassCircle() -> some View {
    if #available(iOS 26.0, *) {
      self.glassEffect(Glass.regular.interactive(), in: .circle)
    } else {
      self.background(.ultraThinMaterial, in: Circle()).overlay(Circle().strokeBorder(.white.opacity(0.14)))
    }
  }

  /// A solid content card (22 pt corners).
  func card(padding: CGFloat = 16) -> some View {
    self.padding(padding).frame(maxWidth: .infinity, alignment: .leading)
      .background(Theme.surface, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
  }
}

/// A rounded square with a symbol on a colour (iOS Settings icon style).
struct GlyphTile: View {
  var symbol: String
  var color: Color
  var size: CGFloat = 32
  var body: some View {
    Image(systemName: symbol).font(.system(size: size * 0.48, weight: .semibold))
      .foregroundStyle(.white).frame(width: size, height: size)
      .background(color, in: RoundedRectangle(cornerRadius: size * 0.26, style: .continuous))
  }
}

/// A rider's initials on their colour.
struct Avatar: View {
  var name: String
  var color: Color
  var size: CGFloat = 34
  var body: some View {
    let initials = name.split(separator: " ").prefix(2).compactMap { $0.first.map { String($0).uppercased() } }.joined()
    Text(initials.isEmpty ? "?" : initials).font(.system(size: size * 0.38, weight: .bold))
      .foregroundStyle(.white).frame(width: size, height: size).background(color, in: Circle())
  }
}

struct Pill: View {
  var text: String
  var color: Color
  var filled = false
  var body: some View {
    Text(text).font(.caption.weight(.semibold)).padding(.horizontal, 9).padding(.vertical, 3)
      .foregroundStyle(filled ? .white : color).background(filled ? color : color.opacity(0.16), in: Capsule())
  }
}

/// The group icons a rider can pick, as SF Symbols (Android uses Material Symbols with the same keys).
enum GroupIcon {
  static let all: [(key: String, symbol: String)] = [
    ("moto", "motorcycle"), ("route", "point.topleft.down.to.point.bottomright.curvepath"), ("flag", "flag.checkered"),
    ("speed", "gauge.with.dots.needle.67percent"), ("groups", "person.3.fill"), ("pin", "mappin.and.ellipse"),
  ]
  static func symbol(_ key: String) -> String { all.first { $0.key == key }?.symbol ?? "motorcycle" }
}

enum Fmt {
  static func when(_ d: Date) -> String {
    let cal = Calendar.current
    let time = d.formatted(date: .omitted, time: .shortened)
    if cal.isDateInToday(d) { return "Today, \(time)" }
    if cal.isDateInTomorrow(d) { return "Tomorrow, \(time)" }
    return d.formatted(.dateTime.weekday(.abbreviated).day().month(.abbreviated)) + ", " + time
  }
  static func minutes(_ m: Double) -> String { m < 60 ? "\(Int(m)) min" : "\(Int(m) / 60) h \(Int(m) % 60) min" }
  static func ago(_ s: TimeInterval) -> String { s < 60 ? "just now" : s < 3600 ? "\(Int(s / 60)) min ago" : "\(Int(s / 3600)) h ago" }
  static func riders(_ n: Int) -> String { n == 1 ? "1 rider" : "\(n) riders" }
}
