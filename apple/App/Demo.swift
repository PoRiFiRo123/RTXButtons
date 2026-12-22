import Foundation

/// Fixed riders, groups and trips for screenshots (launch with -MotoPlayDemo); nothing is sent anywhere.
enum Demo {
  static var on: Bool { ProcessInfo.processInfo.arguments.contains("-MotoPlayDemo") }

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
           createdBy: "me", rsvps: ["me": .going, "u2": .going, "u3": .maybe]),
      Trip(id: "t0", groupId: "g1", title: "Skandagiri night trail", notes: nil, startsAt: now - 9 * day, meet: nil, dest: nil, stops: [],
           status: .done, startedAt: now - 9 * day, endedAt: now - 9 * day + 4 * 3600, createdBy: "u2"),
    ]]
    rides.preview(me: me, groups: groups, members: members, trips: trips)
  }
}
