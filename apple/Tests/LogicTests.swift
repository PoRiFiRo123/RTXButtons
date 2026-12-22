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

  func testInviteLinkAndToken() {
    XCTAssertEqual("K7PX2MQA".chunked(4), "K7PX 2MQA")
    // {"sub":"abc"} as a JWT payload
    XCTAssertEqual(Rides.subject("x.eyJzdWIiOiJhYmMifQ.y"), "abc")
  }
}
