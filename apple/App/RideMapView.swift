import MapKit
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

/// Moves the camera from outside (Follow me, Fit all, the place picker).
@MainActor final class MapCamera {
  weak var map: MKMapView?
  func center(_ lat: Double, _ lng: Double, span: Double? = nil) {
    guard let map else { return }
    let c = CLLocationCoordinate2D(latitude: lat, longitude: lng)
    if let span { map.setRegion(MKCoordinateRegion(center: c, latitudinalMeters: span, longitudinalMeters: span), animated: true) }
    else { map.setCenter(c, animated: true) }
  }
  func fit(_ points: [(Double, Double)]) {
    guard let map, !points.isEmpty else { return }
    if points.count == 1 { center(points[0].0, points[0].1, span: 2500); return }
    var rect = MKMapRect.null
    for p in points { rect = rect.union(MKMapRect(origin: MKMapPoint(CLLocationCoordinate2D(latitude: p.0, longitude: p.1)), size: MKMapSize(width: 1, height: 1))) }
    map.setVisibleMapRect(rect, edgePadding: UIEdgeInsets(top: 120, left: 60, bottom: 260, right: 60), animated: true)
  }
  var centre: CLLocationCoordinate2D? { map?.centerCoordinate }
}

/// The ride map: free OpenStreetMap data drawn by CARTO (light or dark, no key) over MapKit, the same
/// basemap as Android, with the attribution OpenStreetMap and CARTO ask for.
struct RideMapView: UIViewRepresentable {
  var pins: [MapPin]
  var lines: [MapLine] = []
  var camera: MapCamera
  var showsMe = true
  var onUserPan: () -> Void = {}
  @Environment(\.colorScheme) private var scheme

  func makeCoordinator() -> Coordinator { Coordinator() }

  func makeUIView(context: Context) -> MKMapView {
    let map = MKMapView()
    map.delegate = context.coordinator
    map.showsUserLocation = showsMe
    map.pointOfInterestFilter = .excludingAll
    map.showsCompass = false
    map.register(MKAnnotationView.self, forAnnotationViewWithReuseIdentifier: "pin")
    camera.map = map
    let pan = UIPanGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.panned(_:)))
    pan.delegate = context.coordinator
    map.addGestureRecognizer(pan)
    let attribution = UILabel()
    attribution.text = "© OpenStreetMap · © CARTO"
    attribution.font = .systemFont(ofSize: 10)
    attribution.textColor = .secondaryLabel
    attribution.translatesAutoresizingMaskIntoConstraints = false
    map.addSubview(attribution)
    NSLayoutConstraint.activate([
      attribution.leadingAnchor.constraint(equalTo: map.safeAreaLayoutGuide.leadingAnchor, constant: 8),
      attribution.bottomAnchor.constraint(equalTo: map.safeAreaLayoutGuide.bottomAnchor, constant: -4),
    ])
    return map
  }

  func updateUIView(_ map: MKMapView, context: Context) {
    let c = context.coordinator
    c.onUserPan = onUserPan
    let dark = scheme == .dark
    if c.dark != dark {
      c.dark = dark
      map.removeOverlays(map.overlays.filter { $0 is MKTileOverlay })
      let tiles = MKTileOverlay(urlTemplate: "https://a.basemaps.cartocdn.com/\(dark ? "dark_all" : "light_all")/{z}/{x}/{y}@2x.png")
      tiles.canReplaceMapContent = true
      tiles.maximumZ = 19
      map.insertOverlay(tiles, at: 0, level: .aboveLabels)
    }
    // Lines are redrawn; pins are moved in place so they don't flicker every 5 s.
    map.removeOverlays(map.overlays.filter { $0 is RideLine })
    for line in lines where line.points.count > 1 {
      let coords = line.points.map { CLLocationCoordinate2D(latitude: $0.lat, longitude: $0.lng) }
      let poly = RideLine(coordinates: coords, count: coords.count)
      poly.hex = line.hex
      map.addOverlay(poly, level: .aboveLabels)
    }
    var existing = Dictionary(uniqueKeysWithValues: map.annotations.compactMap { $0 as? PinAnnotation }.map { ($0.pin.id, $0) })
    for pin in pins {
      if let a = existing.removeValue(forKey: pin.id) {
        let changed = a.pin != pin
        a.coordinate = CLLocationCoordinate2D(latitude: pin.lat, longitude: pin.lng)
        if changed {
          a.pin = pin
          if let v = map.view(for: a) { v.image = PinArt.image(pin, dark: dark) }
        }
      } else {
        map.addAnnotation(PinAnnotation(pin))
      }
    }
    map.removeAnnotations(Array(existing.values))
  }

  final class Coordinator: NSObject, MKMapViewDelegate, UIGestureRecognizerDelegate {
    var dark: Bool?
    var onUserPan: () -> Void = {}

    @objc func panned(_ g: UIPanGestureRecognizer) { if g.state == .began { onUserPan() } }
    func gestureRecognizer(_ g: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool { true }

    func mapView(_ mapView: MKMapView, rendererFor overlay: MKOverlay) -> MKOverlayRenderer {
      if let tiles = overlay as? MKTileOverlay { return MKTileOverlayRenderer(tileOverlay: tiles) }
      if let line = overlay as? RideLine {
        let r = MKPolylineRenderer(polyline: line)
        r.strokeColor = UIColor(Color(hex: line.hex))
        r.lineWidth = 4
        r.lineCap = .round
        return r
      }
      return MKOverlayRenderer(overlay: overlay)
    }

    func mapView(_ mapView: MKMapView, viewFor annotation: MKAnnotation) -> MKAnnotationView? {
      guard let a = annotation as? PinAnnotation else { return nil }
      let v = mapView.dequeueReusableAnnotationView(withIdentifier: "pin", for: a)
      v.image = PinArt.image(a.pin, dark: dark ?? false)
      v.centerOffset = a.pin.kind == .place ? CGPoint(x: 0, y: -18) : CGPoint(x: 0, y: 14)
      v.displayPriority = .required
      v.zPriority = a.pin.kind == .place ? .min : .max
      v.canShowCallout = false
      return v
    }
  }
}

final class RideLine: MKPolyline { var hex = "#0A84FF" }

final class PinAnnotation: NSObject, MKAnnotation {
  var pin: MapPin
  @objc dynamic var coordinate: CLLocationCoordinate2D
  init(_ pin: MapPin) {
    self.pin = pin
    coordinate = CLLocationCoordinate2D(latitude: pin.lat, longitude: pin.lng)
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
