import XCTest
@testable import MotoPlay

final class LogicTests: XCTestCase {
  func testParsesPostgrestTimestamps() {
    let utc = Date(timeIntervalSince1970: 1_766_400_000)
    XCTAssertEqual(Time.parse("2025-12-22T10:40:00+00:00"), utc)
    XCTAssertEqual(Time.parse("2025-12-22T10:40:00Z"), utc)
    XCTAssertEqual(Time.parse("2025-12-22T16:10:00+05:30"), utc)
    XCTAssertEqual(Time.parse("2025-12-22T10:40:00.5+00:00")!.timeIntervalSince1970, 1_766_400_000.5, accuracy: 0.001)
    XCTAssertNil(Time.parse(nil))
    XCTAssertNil(Time.parse("not a time"))
  }

  func testFormatReadsBack() {
    let d = Date(timeIntervalSince1970: 1_766_400_123.456)
    XCTAssertEqual(Time.parse(Time.format(d))!.timeIntervalSince1970, d.timeIntervalSince1970, accuracy: 0.001)
  }

  func testDistanceToNandiHills() {
    let km = Geo.km(12.9716, 77.5946, 13.3702, 77.6835)
    XCTAssert((44...46).contains(km), "was \(km)")
  }

  private func rider(_ id: String, _ lat: Double, _ lng: Double, age: TimeInterval = 0) -> RiderPosition {
    RiderPosition(userId: id, groupId: "g", name: id, lat: lat, lng: lng, speed: 10, tripId: "t", shareUntil: nil, updatedAt: .now - age)
  }

  func testFellBehind() {
    XCTAssertEqual(Geo.fellBehind([rider("a", 13, 77.6), rider("b", 13.001, 77.601), rider("c", 13.05, 77.6)]).map(\.userId), ["c"])
    XCTAssertTrue(Geo.fellBehind([rider("a", 13, 77.6), rider("b", 13.1, 77.6)]).isEmpty)
    XCTAssertTrue(Geo.fellBehind([rider("a", 13, 77.6), rider("b", 13.001, 77.601), rider("c", 13.05, 77.6, age: 600)]).isEmpty)
  }

  func testGoogleMapsLinks() {
    let point = GoogleMapsApp.routeURL(to: Place(name: "Nandi Hills", lat: 13.3702, lng: 77.6835))
    XCTAssertEqual(point?.absoluteString, "https://www.google.com/maps/dir/?api=1&destination=13.3702,77.6835&travelmode=two-wheeler&dir_action=navigate")
    let via = [Place(name: "Hebbal", lat: 13.0358, lng: 77.597), Place(name: ""), Place(name: "Tea stop")]
    let route = GoogleMapsApp.routeURL(to: Place(name: "Nandi Hills"), via: via)
    XCTAssertTrue(route?.absoluteString.hasSuffix("&waypoints=13.0358,77.597%7CTea%20stop") ?? false, route?.absoluteString ?? "nil")
    XCTAssertNil(GoogleMapsApp.routeURL(to: Place(name: " ")))
  }

  func testInviteLinkAndToken() {
    XCTAssertEqual("K7PX2MQA".chunked(4), "K7PX 2MQA")
    // {"sub":"abc"} as a JWT payload
    XCTAssertEqual(Rides.subject("x.eyJzdWIiOiJhYmMifQ.y"), "abc")
  }

  func testPolylineMatchesAndroid() {
    let points = [(38.5, -120.2), (40.7, -120.95), (43.252, -126.453)]
    XCTAssertEqual(Polyline.encode(points), "_p~iF~ps|U_ulLnnqC_mqNvxq`@")
    XCTAssertEqual(Polyline.decode("_p~iF~ps|U_ulLnnqC_mqNvxq`@").map(\.0), [38.5, 40.7, 43.252])
    XCTAssertEqual(Polyline.thin(Array(1...10), 4), [1, 4, 7, 10])
  }

  func testCostsSettleToThePaisa() {
    let list = [Expense(id: "1", paidBy: "a", title: "Fuel", paise: 10_000, shares: ["a", "b", "c"]), Expense(id: "2", paidBy: "b", title: "Tea", paise: 3_000, shares: ["b", "c"])]
    XCTAssertEqual(Costs.balances(list), ["a": 6666, "b": -1833, "c": -4833])
    XCTAssertEqual(Costs.settle(list), [Costs.Payment(from: "c", to: "a", paise: 4833), Costs.Payment(from: "b", to: "a", paise: 1833)])
    XCTAssertEqual(Costs.upiURL("a@b", name: "Asha", paise: 4805, note: "Trip")?.absoluteString, "upi://pay?pa=a@b&pn=Asha&am=48.05&cu=INR&tn=Trip")
  }

  func testMileageAndFuelStops() {
    let fills = [BikeMath.Fill(odo: 1000, litres: 10, full: true), BikeMath.Fill(odo: 1200, litres: 4, full: false), BikeMath.Fill(odo: 1400, litres: 6, full: true)]
    XCTAssertEqual(BikeMath.mileage(fills) ?? 0, 40, accuracy: 0.001)
    XCTAssertEqual(BikeMath.fuelStops(300, tank: 10, mileage: 40), 0)
    XCTAssertEqual(BikeMath.fuelStops(400, tank: 10, mileage: 40), 1)
  }

  func testReadsOpenMeteo() {
    let json = #"{"hourly":{"time":[0,3600,7200,10800],"precipitation_probability":[0,10,80,null],"precipitation":[0,0,1.4,0],"temperature_2m":[20,21,19.6,18]}}"#
    let spot = RideWeather.Spot(name: "A", lat: 13, lng: 77.6, at: Date(timeIntervalSince1970: 7300))
    let f = RideWeather.read(Data(json.utf8), [spot])
    XCTAssertEqual(f?.first?.chance, 80)
    XCTAssertEqual(f?.first?.wet, true)
  }

  @MainActor func testWaitingPointsSurviveAndLeaveOnlyWhenSent() {
    let file = URL.temporaryDirectory.appending(path: "\(UUID().uuidString).jsonl")
    let a = (1...3).map { OfflineTrack.Point(t: "t1", a: 12.9, o: 77.5, s: $0 == 2 ? nil : 8.5, at: Date(timeIntervalSince1970: Double($0))) }
    let b = OfflineTrack.Point(t: "t2", a: 1, o: 2, s: 3, at: Date(timeIntervalSince1970: 9))
    let queue = OfflineTrack(file: file)
    (a + [b]).forEach(queue.add)
    let again = OfflineTrack(file: file)
    XCTAssertEqual(again.batch(), a)
    again.remove(a)
    XCTAssertEqual(OfflineTrack(file: file).batch(), [b])
  }
}
