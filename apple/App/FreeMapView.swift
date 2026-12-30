import CoreLocation
import MapLibre
import SwiftUI

/// The free map's credit, always visible; opens OpenStreetMap's licence.
struct MapCredit: View {
  @Environment(\.colorScheme) private var scheme
  var body: some View {
    Link(destination: URL(string: "https://www.openstreetmap.org/copyright")!) {
      Text("© OpenStreetMap · OpenMapTiles · OpenFreeMap").font(.system(size: 10)).lineLimit(1)
        .foregroundStyle(scheme == .dark ? Color(white: 0.82) : Color(white: 0.23))
        .padding(.horizontal, 6).padding(.vertical, 2)
        .background(scheme == .dark ? Color.black.opacity(0.7) : Color.white.opacity(0.8), in: RoundedRectangle(cornerRadius: 6))
    }
  }
}

extension MLNMapView: MapMover {
  func center(_ c: CLLocationCoordinate2D, span: Double?) {
    guard let span else { setCenter(c, animated: true); return }
    // MapLibre's tiles are 512 points wide at zoom 0.
    let metres = 40_075_016.7 * cos(c.latitude * .pi / 180)
    setCenter(c, zoomLevel: log2(metres * Double(max(bounds.width, 200)) / (512 * span)), animated: true)
  }
  func fit(south: Double, west: Double, north: Double, east: Double) {
    let b = MLNCoordinateBounds(sw: CLLocationCoordinate2D(latitude: south, longitude: west), ne: CLLocationCoordinate2D(latitude: north, longitude: east))
    setVisibleCoordinateBounds(b, edgePadding: UIEdgeInsets(top: 40, left: 40, bottom: 40, right: 40), animated: true, completionHandler: nil)
  }
  var centre: CLLocationCoordinate2D { centerCoordinate }
}

/// `RideMapView` on the free map: OpenStreetMap data drawn by MapLibre from OpenFreeMap's servers. No key,
/// account or limit, and no uptime promise (Android: FreeRideMap.kt).
struct FreeMapView: UIViewRepresentable {
  var pins: [MapPin]
  var lines: [MapLine]
  var camera: MapCamera
  var showsMe: Bool
  var insets: UIEdgeInsets
  var onUserPan: () -> Void
  @Environment(\.colorScheme) private var scheme

  private static func style(_ dark: Bool) -> URL { URL(string: "https://tiles.openfreemap.org/styles/" + (dark ? "dark" : "liberty"))! }

  func makeCoordinator() -> Coordinator { Coordinator() }

  func makeUIView(context: Context) -> MLNMapView {
    let dark = scheme == .dark
    context.coordinator.dark = dark
    let map = MLNMapView(frame: .zero, styleURL: Self.style(dark))
    map.delegate = context.coordinator
    // India until there is something to show.
    map.setCenter(CLLocationCoordinate2D(latitude: 20.5937, longitude: 78.9629), zoomLevel: 3.5, animated: false)
    map.automaticallyAdjustsContentInset = false
    map.isRotateEnabled = false
    map.isPitchEnabled = false
    // MapCredit replaces the logo and the (i).
    map.logoView.isHidden = true
    map.attributionButton.isHidden = true
    map.compassView.isHidden = true
    map.showsUserLocation = showsMe
    return map
  }

  func updateUIView(_ map: MLNMapView, context: Context) {
    let c = context.coordinator
    camera.map = map
    c.onUserPan = onUserPan
    c.pins = pins
    c.lines = lines
    if map.contentInset != insets { map.contentInset = insets }
    let dark = scheme == .dark
    if c.dark != dark { c.dark = dark; c.ready = false; map.styleURL = Self.style(dark) }
    if c.ready, let style = map.style { c.draw(style) }
  }

  static func dismantleUIView(_ map: MLNMapView, coordinator: Coordinator) { map.delegate = nil }

  @MainActor final class Coordinator: NSObject, @preconcurrency MLNMapViewDelegate {
    var dark = false
    var ready = false
    var pins: [MapPin] = []
    var lines: [MapLine] = []
    var onUserPan: () -> Void = {}
    private var images: Set<String> = []

    /// OpenFreeMap's dark style is near black on black. Same map, lighter roads and names (Android: FreeRideMap.kt).
    private static func brighten(_ style: MLNStyle) {
      func paint(_ hex: UInt32) -> NSExpression {
        NSExpression(forConstantValue: UIColor(red: CGFloat((hex >> 16) & 0xFF) / 255, green: CGFloat((hex >> 8) & 0xFF) / 255,
                                               blue: CGFloat(hex & 0xFF) / 255, alpha: 1))
      }
      for layer in style.layers {
        let id = layer.identifier
        if let background = layer as? MLNBackgroundStyleLayer {
          background.backgroundColor = paint(0x1C1C1E)
        } else if let fill = layer as? MLNFillStyleLayer {
          if id == "water" { fill.fillColor = paint(0x17293B) }
          else if id == "building" { fill.fillColor = paint(0x28282B) }
          else if id == "landcover_wood" || id == "landuse_park" { fill.fillColor = paint(0x1E2A21) }
          else if id == "road_area_pier" { fill.fillColor = paint(0x1C1C1E) }
          else if id.hasPrefix("land") { fill.fillColor = paint(0x202022) }
        } else if let line = layer as? MLNLineStyleLayer {
          if id == "waterway" { line.lineColor = paint(0x17293B) }
          else if id.hasSuffix("_casing") { line.lineColor = paint(0x2A2A2D) }
          else if id.hasPrefix("highway_motorway") { line.lineColor = paint(0x8A6D3B) }
          else if id.hasPrefix("highway_major") { line.lineColor = paint(0x606066) }
          else if id == "highway_minor" { line.lineColor = paint(0x434347) }
          else if id == "highway_path" { line.lineColor = paint(0x38383B) }
        } else if let names = layer as? MLNSymbolStyleLayer {
          let hex: UInt32
          if id == "water_name" { hex = 0x7FA6C9 }
          else if id.hasPrefix("highway_name") { hex = 0xC7C7CC }
          else if id.hasPrefix("place_") { hex = 0xE5E5EA }
          else { continue }
          names.textColor = paint(hex)
          names.textHaloColor = paint(0x1C1C1E)
          names.textHaloWidth = NSExpression(forConstantValue: 1.2)
        }
      }
    }

    /// Tracks under places under riders. A new style starts empty, so this runs for each.
    func mapView(_ mapView: MLNMapView, didFinishLoading style: MLNStyle) {
      images = []
      if dark { Self.brighten(style) }
      let tracks = MLNShapeSource(identifier: "motoplay-lines", shape: nil, options: nil)
      style.addSource(tracks)
      let line = MLNLineStyleLayer(identifier: "motoplay-lines", source: tracks)
      line.lineColor = NSExpression(forKeyPath: "color")
      line.lineWidth = NSExpression(forConstantValue: 4)
      line.lineCap = NSExpression(forConstantValue: "round")
      line.lineJoin = NSExpression(forConstantValue: "round")
      style.addLayer(line)
      // A place's tip, and the middle of a rider's disc (19 points down), are where they are.
      for (id, anchor, down) in [("motoplay-places", "bottom", 0.0), ("motoplay-people", "top", -19.0)] {
        let source = MLNShapeSource(identifier: id, shape: nil, options: nil)
        style.addSource(source)
        let layer = MLNSymbolStyleLayer(identifier: id, source: source)
        layer.iconImageName = NSExpression(forKeyPath: "image")
        layer.iconAnchor = NSExpression(forConstantValue: anchor)
        layer.iconOffset = NSExpression(forConstantValue: NSValue(cgVector: CGVector(dx: 0, dy: down)))
        layer.iconAllowsOverlap = NSExpression(forConstantValue: true)
        layer.iconIgnoresPlacement = NSExpression(forConstantValue: true)
        style.addLayer(layer)
      }
      ready = true
      draw(style)
    }

    func mapView(_ mapView: MLNMapView, regionWillChangeWith reason: MLNCameraChangeReason, animated: Bool) {
      let touches: [MLNCameraChangeReason] = [.gesturePan, .gesturePinch, .gestureZoomIn, .gestureZoomOut, .gestureOneFingerZoom]
      if touches.contains(where: { reason.contains($0) }) { onUserPan() }
    }

    func draw(_ style: MLNStyle) {
      let tracks: [MLNPolylineFeature] = lines.filter { $0.points.count > 1 }.map { l in
        var at = l.points.map { CLLocationCoordinate2D(latitude: $0.lat, longitude: $0.lng) }
        let f = MLNPolylineFeature(coordinates: &at, count: UInt(at.count))
        f.attributes = ["color": UIColor(Color(hex: l.hex))]
        return f
      }
      (style.source(withIdentifier: "motoplay-lines") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: tracks)
      // A picture per look, not per position: a moving rider keeps theirs until the speed shown changes.
      var used: Set<String> = []
      for (id, places) in [("motoplay-places", true), ("motoplay-people", false)] {
        let features: [MLNPointFeature] = pins.filter { ($0.kind == .place) == places }.map { pin in
          let name = "\(pin.kind)|\(pin.label)|\(pin.sub ?? "")|\(pin.hex)|\(pin.dim)|\(dark)"
          used.insert(name)
          if images.insert(name).inserted { style.setImage(PinArt.image(pin, dark: dark), forName: name) }
          let f = MLNPointFeature()
          f.coordinate = CLLocationCoordinate2D(latitude: pin.lat, longitude: pin.lng)
          f.attributes = ["image": name]
          return f
        }
        (style.source(withIdentifier: id) as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: features)
      }
      for old in images.subtracting(used) { style.removeImage(forName: old); images.remove(old) }
    }
  }
}
