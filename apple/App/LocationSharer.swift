import CoreLocation
import Foundation

/// This phone's GPS while sharing: keeps running with the screen off (background location, the blue
/// pill in the status bar) until sharing stops. Fixes go to `onFix`; Rides sends them.
final class LocationSharer: NSObject, CLLocationManagerDelegate {
  struct Fix { var lat: Double; var lng: Double; var speed: Double?; var heading: Double?; var accuracy: Double; var at: Date }

  private let manager = CLLocationManager()
  private var session: AnyObject?
  var onFix: ((Fix) -> Void)?
  private(set) var running = false
  /// The newest fix (the map's Follow me).
  private(set) var lastLocation: CLLocation?

  override init() {
    super.init()
    manager.delegate = self
    manager.desiredAccuracy = kCLLocationAccuracyBest
    // Every fix, also standing still: with a distance filter a parked rider is never sent, so nobody
    // sees them until they move (Rides sends at most one every 5 s).
    manager.distanceFilter = kCLDistanceFilterNone
    manager.activityType = .automotiveNavigation
    manager.pausesLocationUpdatesAutomatically = false
  }

  /// Location allowed (or not asked yet, in which case starting asks).
  var allowed: Bool {
    switch manager.authorizationStatus {
    case .authorizedAlways, .authorizedWhenInUse, .notDetermined: return true
    default: return false
    }
  }

  /// Precise Location is off for MotoPlay: iOS only gives a spot kilometres wide.
  var imprecise: Bool { manager.accuracyAuthorization == .reducedAccuracy }

  /// The newest fix again, when it is at most `age` seconds old.
  func recent(_ age: TimeInterval) -> Fix? {
    guard let l = lastLocation, Date.now.timeIntervalSince(l.timestamp) <= age else { return nil }
    return fix(l)
  }

  func start(background: Bool) {
    if manager.authorizationStatus == .notDetermined { manager.requestWhenInUseAuthorization() }
    if background {
      manager.allowsBackgroundLocationUpdates = true
      manager.showsBackgroundLocationIndicator = true
      // Keeps "while using" location alive in the background (iOS 17+).
      if session == nil { session = CLBackgroundActivitySession() }
    }
    manager.startUpdatingLocation()
    running = true
  }

  /// Location while the map is open, without sharing.
  func watchMe() {
    if manager.authorizationStatus == .notDetermined { manager.requestWhenInUseAuthorization() }
    manager.startUpdatingLocation()
  }

  func stop() {
    manager.stopUpdatingLocation()
    manager.allowsBackgroundLocationUpdates = false
    (session as? CLBackgroundActivitySession)?.invalidate()
    session = nil
    running = false
  }

  func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
    guard let l = locations.last, l.horizontalAccuracy >= 0, l.horizontalAccuracy < 500 else { return }
    lastLocation = l
    onFix?(fix(l))
  }

  private func fix(_ l: CLLocation) -> Fix {
    Fix(lat: l.coordinate.latitude, lng: l.coordinate.longitude, speed: l.speed >= 0 ? l.speed : nil,
        heading: l.course >= 0 ? l.course : nil, accuracy: l.horizontalAccuracy, at: l.timestamp)
  }

  func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
    if running, manager.authorizationStatus == .authorizedWhenInUse || manager.authorizationStatus == .authorizedAlways {
      manager.startUpdatingLocation()
    }
  }
}
