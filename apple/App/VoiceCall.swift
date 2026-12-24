import AVFoundation
import Foundation
import Observation
import WebRTC

/// Group voice (beta): riders talk over mobile data, phone to phone (WebRTC, up to six); Supabase only
/// passes the connection offers. The same protocol as Android's rides/VoiceCall.kt. There is no relay
/// server, so two phones whose networks refuse direct connections can't hear each other.
@MainActor @Observable final class VoiceCall {
  static let shared = VoiceCall()
  struct Peer: Identifiable, Hashable { var id: String; var name: String; var connected: Bool }

  private(set) var groupId: String?
  private(set) var peers: [Peer] = []
  private(set) var muted = false
  private(set) var error: String?

  @ObservationIgnored private var factory: RTCPeerConnectionFactory?
  @ObservationIgnored private var microphone: RTCAudioTrack?
  @ObservationIgnored private var session = ""
  @ObservationIgnored private var task: Task<Void, Never>?
  @ObservationIgnored private var links: [String: Link] = [:]

  private final class Link: NSObject, RTCPeerConnectionDelegate {
    let name: String
    var connection: RTCPeerConnection!
    var connected = false
    var gathered = false
    var onState: (Link, RTCPeerConnectionState) -> Void = { _, _ in }
    init(name: String) { self.name = name }

    func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCIceGatheringState) {
      if newState == .complete { DispatchQueue.main.async { self.gathered = true } }
    }
    func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCPeerConnectionState) {
      DispatchQueue.main.async { self.onState(self, newState) }
    }
    func peerConnection(_ peerConnection: RTCPeerConnection, didChange stateChanged: RTCSignalingState) {}
    func peerConnection(_ peerConnection: RTCPeerConnection, didAdd stream: RTCMediaStream) {}
    func peerConnection(_ peerConnection: RTCPeerConnection, didRemove stream: RTCMediaStream) {}
    func peerConnectionShouldNegotiate(_ peerConnection: RTCPeerConnection) {}
    func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCIceConnectionState) {}
    func peerConnection(_ peerConnection: RTCPeerConnection, didGenerate candidate: RTCIceCandidate) {}
    func peerConnection(_ peerConnection: RTCPeerConnection, didRemove candidates: [RTCIceCandidate]) {}
    func peerConnection(_ peerConnection: RTCPeerConnection, didOpen dataChannel: RTCDataChannel) {}
  }

  func join(_ group: String) async {
    guard groupId == nil else { return }
    guard await AVAudioApplication.requestRecordPermission() else { error = "MotoPlay needs the microphone. Allow it in iPhone Settings."; return }
    error = nil; muted = false; peers = []
    session = UUID().uuidString.lowercased()
    groupId = group
    let audio = RTCAudioSessionConfiguration.webRTC()
    audio.category = AVAudioSession.Category.playAndRecord.rawValue
    audio.mode = AVAudioSession.Mode.voiceChat.rawValue
    audio.categoryOptions = [.allowBluetooth, .defaultToSpeaker, .mixWithOthers]
    RTCAudioSessionConfiguration.setWebRTC(audio)
    let made = RTCPeerConnectionFactory()
    factory = made
    microphone = made.audioTrack(with: made.audioSource(with: nil), trackId: "mic")
    task = Task {
      while !Task.isCancelled {
        await poll(group)
        try? await Task.sleep(for: .seconds(2))
      }
    }
  }

  func setMuted(_ on: Bool) { muted = on; microphone?.isEnabled = !on }

  func leave() {
    guard let group = groupId else { return }
    groupId = nil
    task?.cancel(); task = nil
    links.values.forEach { $0.connection.close() }
    links = [:]; peers = []
    microphone = nil; factory = nil
    Task { _ = try? await Rides.shared.rpc("voice_leave", ["p_group": group]) }
  }

  private func drop(_ peer: String) { links.removeValue(forKey: peer)?.connection.close() }

  private func publish() {
    peers = links.map { Peer(id: $0.key, name: $0.value.name, connected: $0.value.connected) }.sorted { $0.name < $1.name }
  }

  private func poll(_ group: String) async {
    let answer: JSON
    do { answer = try await Rides.shared.rpc("voice_poll", ["p_group": group, "p_session": session]) as? JSON ?? [:] }
    catch let e as Rides.Failure where (400..<500).contains(e.status) && e.status != 429 { error = e.message; leave(); return }
    catch { return }
    guard groupId == group else { return }
    var present: [String: String] = [:]
    for p in answer["peers"] as? [JSON] ?? [] { if let s = p["session"] as? String { present[s] = p["name"] as? String ?? "Rider" } }
    for id in links.keys where present[id] == nil { drop(id) }
    for s in answer["signals"] as? [JSON] ?? [] {
      guard let from = s["from"] as? String, let name = present[from], let sdp = s["sdp"] as? String else { continue }
      do {
        if s["kind"] as? String == "offer" {
          let l = try link(from, name)
          try await set(l) { l.connection.setRemoteDescription(RTCSessionDescription(type: .offer, sdp: sdp), completionHandler: $0) }
          try await describe(group, from, "answer", l) { l.connection.answer(for: Self.plain, completionHandler: $0) }
        } else if let l = links[from] {
          try await set(l) { l.connection.setRemoteDescription(RTCSessionDescription(type: .answer, sdp: sdp), completionHandler: $0) }
        }
      } catch { drop(from) }
    }
    // The lower session makes the offer, so two phones never offer to each other at once.
    for (peer, name) in present where links[peer] == nil && session < peer {
      do {
        let l = try link(peer, name)
        try await describe(group, peer, "offer", l) { l.connection.offer(for: Self.plain, completionHandler: $0) }
      } catch { drop(peer) }
    }
    publish()
  }

  private static let plain = RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil)

  private func link(_ peer: String, _ name: String) throws -> Link {
    drop(peer)
    let l = Link(name: name)
    let config = RTCConfiguration()
    config.iceServers = [RTCIceServer(urlStrings: ["stun:stun.l.google.com:19302"])]
    config.sdpSemantics = .unifiedPlan
    guard let mic = microphone, let c = factory?.peerConnection(with: config, constraints: Self.plain, delegate: l) else {
      throw Rides.Failure(message: "Voice could not start.")
    }
    l.connection = c
    c.add(mic, streamIds: ["voice"])
    l.onState = { [weak self] link, state in
      MainActor.assumeIsolated {
        guard let self, self.links[peer] === link else { return }
        link.connected = state == .connected
        // Gone: the next poll builds it again while both are still in the call.
        if state == .failed { self.drop(peer) }
        self.publish()
      }
    }
    links[peer] = l
    return l
  }

  private func set(_ l: Link, _ call: (@escaping (Error?) -> Void) -> Void) async throws {
    try await withCheckedThrowingContinuation { (done: CheckedContinuation<Void, Error>) in
      call { e in if let e { done.resume(throwing: e) } else { done.resume() } }
    }
  }

  /// Makes the offer or answer, waits for its network routes (3 s at most) and sends it in one message.
  private func describe(_ group: String, _ peer: String, _ kind: String, _ l: Link,
                        _ make: (@escaping (RTCSessionDescription?, Error?) -> Void) -> Void) async throws {
    let sdp: RTCSessionDescription = try await withCheckedThrowingContinuation { done in
      make { sdp, e in if let sdp { done.resume(returning: sdp) } else { done.resume(throwing: e ?? Rides.Failure(message: "failed")) } }
    }
    try await set(l) { l.connection.setLocalDescription(sdp, completionHandler: $0) }
    for _ in 0..<30 where !l.gathered { try? await Task.sleep(for: .milliseconds(100)) }
    try await Rides.shared.rpc("voice_signal", ["p_group": group, "p_session": session, "p_to": peer, "p_kind": kind,
                                                "p_sdp": l.connection.localDescription?.sdp ?? sdp.sdp])
  }
}
