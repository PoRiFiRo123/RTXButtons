import Foundation

/// Fixed riders, groups and trips for screenshots (launch with -MotoPlayDemo); nothing is sent anywhere.
enum Demo {
  static var on: Bool { ProcessInfo.processInfo.arguments.contains("-MotoPlayDemo") }

  @MainActor static var page: RideRoute? {
    let args = ProcessInfo.processInfo.arguments
    guard on, let i = args.firstIndex(of: "-MotoPlayTab"), i + 1 < args.count else { return nil }
    return args[i + 1] == "bike" ? .bike : args[i + 1] == "trip" ? .trip("t1") : args[i + 1] == "live" ? .live("g1", nil) : nil
  }

  static let expenses = [Expense(id: "e1", paidBy: "u2", title: "Fuel", paise: 180_000, shares: ["me", "u2", "u3"]),
                         Expense(id: "e2", paidBy: "me", title: "Breakfast", paise: 64_050, shares: ["me", "u2", "u3"])]

  @MainActor static func load(_ rides: Rides) {
    let day: TimeInterval = 86_400
    let now = Date.now
    let me = Profile(id: "me", name: "Nishit Kirani", bike: "TVS Apache RTX")
    let groups = [
      RideGroup(id: "g1", name: "Sunday Riders", description: "Early rides out of Bengaluru", icon: "moto", inviteCode: "K7PX2MQA", role: .owner, members: 4),
      RideGroup(id: "g2", name: "Office Commute", description: nil, icon: "route", inviteCode: "B3NW8RTE", role: .rider, members: 3),
    ]
    let members = ["g1": [
      Member(userId: "me", name: "Nishit Kirani", bike: "TVS Apache RTX", role: .owner),
      Member(userId: "u2", name: "Asha Rao", bike: "Royal Enfield Himalayan", role: .admin),
      Member(userId: "u3", name: "Bala Krishnan", bike: "KTM Duke 390", role: .rider),
      Member(userId: "u4", name: "Chetan S", bike: nil, role: .rider),
    ]]
    let trips = ["g1": [
      Trip(id: "t1", groupId: "g1", title: "Nandi Hills sunrise", notes: "Fuel up the night before.", startsAt: now + day,
           meet: Place(name: "Hebbal flyover", lat: 13.0358, lng: 77.5970), dest: Place(name: "Nandi Hills", lat: 13.3702, lng: 77.6835),
           stops: [Place(name: "Devanahalli tea stop", lat: 13.2437, lng: 77.7172)], status: .planned, startedAt: nil, endedAt: nil,
           createdBy: "me", rsvps: ["me": .going, "u2": .going, "u3": .maybe], leadId: "u2", sweepId: "u3"),
      Trip(id: "t0", groupId: "g1", title: "Skandagiri night trail", notes: nil, startsAt: now - 9 * day, meet: nil, dest: nil, stops: [],
           status: .done, startedAt: now - 9 * day, endedAt: now - 9 * day + 4 * 3600, createdBy: "u2"),
    ]]
    func item(_ id: String, _ kind: String, _ daysAgo: Double, _ data: JSON) -> LogItem { LogItem(id: id, kind: kind, at: now - daysAgo * day, data: data) }
    Garage.shared.preview([
      item("b", "bike", 90, ["name": "TVS Apache RTX", "tank": 12.5, "odo": 4210]),
      item("p", "park", 0.1, ["lat": 12.97, "lng": 77.59]),
      item("f1", "fuel", 2, ["litres": 9.6, "rupees": 998.4, "odo": 4820, "full": true]),
      item("f2", "fuel", 16, ["litres": 10.1, "rupees": 1050, "odo": 4470, "full": true]),
      item("s1", "service", 60, ["title": "Chain lube", "odo": 4400, "everyKm": 500]),
      item("q1", "paper", 170, ["title": "PUC", "expires": Time.format(now + 6 * day - 3600)]),
      item("r1", "ride", 1, ["km": 42.3, "min": 68]),
    ])
    rides.preview(me: me, groups: groups, members: members, trips: trips, positions: ["g1": [
      RiderPosition(userId: "u2", groupId: "g1", name: "Asha Rao", lat: 13.0358, lng: 77.5970, speed: 14, tripId: nil, shareUntil: now + 3600, updatedAt: now),
      RiderPosition(userId: "u3", groupId: "g1", name: "Bala Krishnan", lat: 13.0212, lng: 77.5905, speed: 12, tripId: nil, shareUntil: now + 3600, updatedAt: now),
    ]])
  }
}
