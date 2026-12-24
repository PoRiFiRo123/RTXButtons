import CoreLocation
import GoogleMaps
import SwiftUI

/// What the ride map draws for a rider or a place.
struct MapPin: Identifiable, Hashable {
  enum Kind { case rider, me, place }
  var id: String
  var lat: Double
  var lng: Double
  var label: String
  var sub: String?
  var hex: String
  var dim = false
  var kind: Kind = .rider
}

struct MapLine: Hashable { var points: [TrackPoint]; var hex: String }

/// The Google Maps key (Shared/MapsConfig.swift, written by CI). Without one the maps say so.
enum GoogleMapsKit {
  static var configured: Bool { !MapsConfig.key.isEmpty }
  private static let started: Bool = configured && GMSServices.provideAPIKey(MapsConfig.key)
  /// Hands the key to the SDK once, before the first map.
  @discardableResult static func start() -> Bool { started }
}

/// Moves the camera from outside (Follow me, Fit all, the place picker).
@MainActor final class MapCamera {
  weak var map: GMSMapView?
  /// `span` is roughly how many metres of the map to show across.
  func center(_ lat: Double, _ lng: Double, span: Double? = nil) {
    guard let map else { return }
    let c = CLLocationCoordinate2D(latitude: lat, longitude: lng)
    guard let span else { map.animate(toLocation: c); return }
    let zoom = GMSCameraPosition.zoom(at: c, forMeters: span, perPoints: max(map.bounds.width, 200))
    map.animate(to: GMSCameraPosition(target: c, zoom: zoom))
  }
  func fit(_ points: [(Double, Double)]) {
    guard let map, !points.isEmpty else { return }
    if points.count == 1 { center(points[0].0, points[0].1, span: 2500); return }
    var bounds = GMSCoordinateBounds()
    for p in points {
      // About 250 m around every point, so riders standing together don't zoom in to one house.
      bounds = bounds.includingCoordinate(CLLocationCoordinate2D(latitude: p.0 - 0.0025, longitude: p.1 - 0.0025))
        .includingCoordinate(CLLocationCoordinate2D(latitude: p.0 + 0.0025, longitude: p.1 + 0.0025))
    }
    map.animate(with: GMSCameraUpdate.fit(bounds, withPadding: 40))
  }
  var centre: CLLocationCoordinate2D? { map?.camera.target }
}

/// Google Maps with the riders, places and tracks on it, the same map as Android. `insets` keeps
/// Google's logo and the camera clear of panels over the map (Google wants its logo visible).
struct RideMapView: View {
  var pins: [MapPin]
  var lines: [MapLine] = []
  var camera: MapCamera
  var showsMe = true
  var insets = UIEdgeInsets.zero
  var onUserPan: () -> Void = {}

  var body: some View {
    if GoogleMapsKit.start() {
      GoogleMapView(pins: pins, lines: lines, camera: camera, showsMe: showsMe, insets: insets, onUserPan: onUserPan)
    } else {
      Text("Google Maps isn't set up in this build. Add the GOOGLE_MAPS_IOS_KEY secret on GitHub and build again.")
        .font(.subheadline).foregroundStyle(Theme.text2).multilineTextAlignment(.center).padding(24)
        .frame(maxWidth: .infinity, maxHeight: .infinity).background(Theme.fill)
    }
  }
}

private struct GoogleMapView: UIViewRepresentable {
  var pins: [MapPin]
  var lines: [MapLine]
  var camera: MapCamera
  var showsMe: Bool
  var insets: UIEdgeInsets
  var onUserPan: () -> Void
  @Environment(\.colorScheme) private var scheme

  func makeCoordinator() -> Coordinator { Coordinator() }

  func makeUIView(context: Context) -> GMSMapView {
    let options = GMSMapViewOptions()
    // India until there is something to show.
    options.camera = GMSCameraPosition(latitude: 20.5937, longitude: 78.9629, zoom: 4.5)
    let map = GMSMapView(options: options)
    map.delegate = context.coordinator
    map.isMyLocationEnabled = showsMe
    map.isTrafficEnabled = showsMe
    map.settings.rotateGestures = false
    map.settings.tiltGestures = false
    return map
  }

  func updateUIView(_ map: GMSMapView, context: Context) {
    let c = context.coordinator
    camera.map = map
    c.onUserPan = onUserPan
    if map.padding != insets { map.padding = insets }
    let dark = scheme == .dark
    let restyle = c.dark != dark
    if restyle { c.dark = dark; map.overrideUserInterfaceStyle = dark ? .dark : .light }
    if c.lineData != lines {
      c.lineData = lines
      c.lines.forEach { $0.map = nil }
      c.lines = lines.filter { $0.points.count > 1 }.map { line in
        let path = GMSMutablePath()
        for p in line.points { path.add(CLLocationCoordinate2D(latitude: p.lat, longitude: p.lng)) }
        let poly = GMSPolyline(path: path)
        poly.strokeColor = UIColor(Color(hex: line.hex))
        poly.strokeWidth = 4
        poly.map = map
        return poly
      }
    }
    // Pins move in place, so they don't flicker every 5 s.
    let ids = Set(pins.map(\.id))
    for (id, old) in c.markers where !ids.contains(id) { old.marker.map = nil; c.markers[id] = nil }
    for pin in pins {
      let at = CLLocationCoordinate2D(latitude: pin.lat, longitude: pin.lng)
      if let old = c.markers[pin.id] {
        old.marker.position = at
        var moved = old.pin
        moved.lat = pin.lat; moved.lng = pin.lng
        if restyle || moved != pin { old.marker.icon = PinArt.image(pin, dark: dark) }
        c.markers[pin.id] = (pin, old.marker)
      } else {
        let marker = GMSMarker(position: at)
        marker.icon = PinArt.image(pin, dark: dark)
        marker.groundAnchor = CGPoint(x: 0.5, y: pin.kind == .place ? 0.98 : 0.27)
        marker.zIndex = pin.kind == .place ? 0 : 1
        marker.map = map
        c.markers[pin.id] = (pin, marker)
      }
    }
  }

  @MainActor final class Coordinator: NSObject, GMSMapViewDelegate {
    var dark: Bool?
    var lineData: [MapLine] = []
    var lines: [GMSPolyline] = []
    var markers: [String: (pin: MapPin, marker: GMSMarker)] = [:]
    var onUserPan: () -> Void = {}

    func mapView(_ mapView: GMSMapView, willMove gesture: Bool) { if gesture { onUserPan() } }
    /// The name is already on the pin: no info window, no jump.
    func mapView(_ mapView: GMSMapView, didTap marker: GMSMarker) -> Bool { true }
  }
}

/// Turn-by-turn in Google Maps (two-wheeler), the same links as Android's rides/GoogleMapsApp.kt: the
/// Google Maps app when it is installed, else the browser.
enum GoogleMapsApp {
  static func spot(_ p: Place) -> String? {
    if let lat = p.lat, let lng = p.lng { return "\(lat),\(lng)" }
    let name = p.name.trimmingCharacters(in: .whitespaces)
    return name.isEmpty ? nil : name
  }

  static func routeURL(to place: Place, via: [Place] = []) -> URL? {
    guard let destination = spot(place) else { return nil }
    var c = URLComponents(string: "https://www.google.com/maps/dir/")
    c?.queryItems = [URLQueryItem(name: "api", value: "1"), URLQueryItem(name: "destination", value: destination),
                     URLQueryItem(name: "travelmode", value: "two-wheeler"), URLQueryItem(name: "dir_action", value: "navigate")]
    // Google Maps takes at most nine stops in a link.
    let stops = via.compactMap(spot).prefix(9)
    if !stops.isEmpty { c?.queryItems?.append(URLQueryItem(name: "waypoints", value: stops.joined(separator: "|"))) }
    return c?.url
  }
}

/// A rider: a disc with initials and a white ring, a name tag with speed under it; a place: a lettered pin.
enum PinArt {
  static func image(_ pin: MapPin, dark: Bool) -> UIImage {
    let color = pin.dim ? UIColor.systemGray : UIColor(Color(hex: pin.hex))
    if pin.kind == .place {
      return UIGraphicsImageRenderer(size: CGSize(width: 32, height: 40)).image { _ in
        let path = UIBezierPath(ovalIn: CGRect(x: 2, y: 2, width: 28, height: 28))
        let tail = UIBezierPath()
        tail.move(to: CGPoint(x: 9, y: 25)); tail.addLine(to: CGPoint(x: 16, y: 39)); tail.addLine(to: CGPoint(x: 23, y: 25)); tail.close()
        color.setFill(); path.fill(); tail.fill()
        UIColor.white.setStroke(); path.lineWidth = 2; path.stroke()
        let text = pin.label as NSString
        let attrs: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 13, weight: .bold), .foregroundColor: UIColor.white]
        let s = text.size(withAttributes: attrs)
        text.draw(at: CGPoint(x: 16 - s.width / 2, y: 16 - s.height / 2), withAttributes: attrs)
      }
    }
    let name = String(pin.label.prefix(18)) as NSString
    let nameAttrs: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 12, weight: .semibold), .foregroundColor: dark ? UIColor.white : UIColor.black]
    let subAttrs: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 11, weight: .medium), .foregroundColor: color]
    let nameSize = name.size(withAttributes: nameAttrs)
    let subSize = (pin.sub as NSString?)?.size(withAttributes: subAttrs) ?? .zero
    let tagW = max(nameSize.width, subSize.width) + 16
    let tagH: CGFloat = pin.sub == nil ? 20 : 34
    let width = max(40, tagW)
    return UIGraphicsImageRenderer(size: CGSize(width: width, height: 40 + tagH)).image { _ in
      let cx = width / 2
      let disc = UIBezierPath(ovalIn: CGRect(x: cx - 17, y: 2, width: 34, height: 34))
      color.setFill(); disc.fill()
      UIColor.white.setStroke(); disc.lineWidth = 3; disc.stroke()
      let initials = pin.label.split(separator: " ").prefix(2).compactMap { $0.first.map { String($0).uppercased() } }.joined() as NSString
      let iAttrs: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 13, weight: .bold), .foregroundColor: UIColor.white]
      let iSize = initials.size(withAttributes: iAttrs)
      initials.draw(at: CGPoint(x: cx - iSize.width / 2, y: 19 - iSize.height / 2), withAttributes: iAttrs)
      let tag = UIBezierPath(roundedRect: CGRect(x: cx - tagW / 2, y: 40, width: tagW, height: tagH), cornerRadius: 8)
      (dark ? UIColor(white: 0.11, alpha: 0.92) : UIColor(white: 1, alpha: 0.95)).setFill(); tag.fill()
      name.draw(at: CGPoint(x: cx - nameSize.width / 2, y: 42), withAttributes: nameAttrs)
      if let sub = pin.sub as NSString? { sub.draw(at: CGPoint(x: cx - subSize.width / 2, y: 57), withAttributes: subAttrs) }
    }
  }
}
