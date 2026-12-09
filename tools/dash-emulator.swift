// A Mac pretending to be the bike's Gen 3 TFT over real Bluetooth LE, so Helianthus can be
// tested at a desk: same services, same handshake, and it prints what the app shows on the dash.
//
//   swift tools/dash-emulator.swift            act like a healthy dash
//   swift tools/dash-emulator.swift --no-ack   never acknowledge write requests (the 2026-12-09 field fault)
//   swift tools/dash-emulator.swift --forget   drop the saved pairing, so the next phone pairs afresh
//   swift tools/dash-emulator.swift --check    crypto self-test, no Bluetooth
//
// macOS asks once for Bluetooth access for Terminal. In the app: Bike & pairing, scan, pick "KTM-EMU".
// Protocol as in app/src/main/java/dev/ktmdash/ble (BccuCrypto, BccuSession), from KTM-Nav-GEN3 (MIT).

import CommonCrypto
import CoreBluetooth
import Foundation

typealias Bytes = [UInt8]
setvbuf(stdout, nil, _IOLBF, 0) // log lines show up at once, even when piped

func uuid(_ s: String) -> CBUUID { CBUUID(string: "71ced1ac-\(s)-44f5-9454-806ff70b3e02") }
func random(_ n: Int) -> Bytes { (0..<n).map { _ in UInt8.random(in: 0...255) } }
func hex(_ b: Bytes) -> String { b.map { String(format: "%02x", $0) }.joined() }
func log(_ s: String) { print("\(DateFormatter.localizedString(from: Date(), dateStyle: .none, timeStyle: .medium))  \(s)") }

// ---- crypto (mirror of BccuCrypto.kt) ----

/** AES-CBC, no padding. Nil when the input isn't whole blocks. */
func aes(_ input: Bytes, key: Bytes, iv: Bytes, encrypt: Bool) -> Bytes? {
    guard !input.isEmpty, input.count % 16 == 0 else { return nil }
    var out = Bytes(repeating: 0, count: input.count)
    var moved = 0
    let status = CCCrypt(CCOperation(encrypt ? kCCEncrypt : kCCDecrypt), CCAlgorithm(kCCAlgorithmAES), 0,
                         key, key.count, iv, input, input.count, &out, out.count, &moved)
    return status == kCCSuccess ? out : nil
}

func sha512(_ b: Bytes) -> Bytes {
    var d = Bytes(repeating: 0, count: Int(CC_SHA512_DIGEST_LENGTH))
    CC_SHA512(b, CC_LONG(b.count), &d)
    return d
}

/** Data plane: 16 random bytes, payload, random fill, last byte = pad length. */
func unframe(_ d: Bytes) -> Bytes {
    guard d.count > 16, let pad = d.last else { return [] }
    let body = Array(d[16...])
    return Array(body.prefix(max(0, body.count - Int(pad))))
}

func deriveKeys(challenge: Bytes, iv: Bytes, secret: Bytes) -> [Bytes] {
    let tail = Array(challenge[8..<16])
    let mirrored = tail + tail.reversed()
    let base = [challenge, mirrored, iv, secret]
    return (0..<4).flatMap { rot -> [Bytes] in
        let digest = sha512((0..<4).flatMap { base[($0 + rot) % 4] })
        return (0..<4).map { Array(digest[$0 * 16..<$0 * 16 + 16]) }
    }
}

if CommandLine.arguments.contains("--check") {
    // FIPS-197 AES-128 vector (one CBC block with a zero IV equals ECB) and SHA-512("abc").
    let key = Bytes(0...15), plain: Bytes = [0x00, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88, 0x99, 0xaa, 0xbb, 0xcc, 0xdd, 0xee, 0xff]
    let enc = aes(plain, key: key, iv: Bytes(repeating: 0, count: 16), encrypt: true)!
    precondition(hex(enc) == "69c4e0d86a7b0430d8cdb78070b4c55a", "AES")
    precondition(aes(enc, key: key, iv: Bytes(repeating: 0, count: 16), encrypt: false)! == plain, "AES decrypt")
    precondition(hex(sha512(Bytes("abc".utf8))).hasPrefix("ddaf35a193617aba"), "SHA-512")
    precondition(unframe(Bytes(repeating: 9, count: 16) + Bytes("hi".utf8) + Bytes(repeating: 0, count: 13) + [14]) == Bytes("hi".utf8), "unframe")
    precondition(deriveKeys(challenge: random(16), iv: random(16), secret: random(16)).count == 16, "pool")
    print("crypto ok"); exit(0)
}

// ---- the dash ----

let MAIN = uuid("0700"), AUTH_REQUEST = uuid("0701"), AUTH_REPLY = uuid("0702")
let RCM = uuid("0100"), RCM_REMOTE = uuid("0103")
let SLOTS: [String: String] = ["0703": "nav state", "0704": "turn icon", "0705": "distance", "0706": "info",
                               "0707": "road", "0708": "ETA", "0709": "remaining", "070a": "banner"]
let poolFile = FileManager.default.homeDirectoryForCurrentUser.appendingPathComponent(".ktm-dash-emulator-pool")

final class Dash: NSObject, CBPeripheralManagerDelegate {
    let noAck = CommandLine.arguments.contains("--no-ack")
    var pm: CBPeripheralManager!
    let authRequest = CBMutableCharacteristic(type: AUTH_REQUEST, properties: .indicate, value: nil, permissions: .readable)
    let remote = CBMutableCharacteristic(type: RCM_REMOTE, properties: .indicate, value: nil, permissions: .readable)
    var servicesAdded = 0
    var outbox: [Bytes] = []

    var m1: Bytes = [], iv: Bytes?, secret: Bytes?, key: Bytes?, selected = 0
    var pool: [Bytes]? = (try? String(contentsOf: poolFile, encoding: .utf8))
        .map { $0.split(separator: ",").map { s in stride(from: 0, to: s.count, by: 2).map { UInt8(s.dropFirst($0).prefix(2), radix: 16)! } } }
    var resend: Timer?

    override init() {
        super.init()
        if CommandLine.arguments.contains("--forget") { try? FileManager.default.removeItem(at: poolFile); pool = nil }
        pm = CBPeripheralManager(delegate: self, queue: nil)
    }

    func peripheralManagerDidUpdateState(_ p: CBPeripheralManager) {
        guard p.state == .poweredOn else { log("Bluetooth state \(p.state.rawValue): turn it on / allow Terminal in Privacy > Bluetooth"); return }
        let writable = (3...10).map { CBMutableCharacteristic(type: uuid(String(format: "07%02x", $0)),
            properties: [.write, .writeWithoutResponse], value: nil, permissions: .writeable) }
        let main = CBMutableService(type: MAIN, primary: true)
        main.characteristics = [authRequest, CBMutableCharacteristic(type: AUTH_REPLY,
            properties: [.write, .writeWithoutResponse], value: nil, permissions: .writeable)] + writable
        let rcm = CBMutableService(type: RCM, primary: true)
        rcm.characteristics = [remote]
        p.add(main); p.add(rcm)
    }

    func peripheralManager(_ p: CBPeripheralManager, didAdd service: CBService, error: Error?) {
        if let error { log("service failed: \(error)"); return }
        servicesAdded += 1
        guard servicesAdded == 2 else { return }
        p.startAdvertising([CBAdvertisementDataLocalNameKey: "KTM-EMU", CBAdvertisementDataServiceUUIDsKey: [MAIN]])
        log("advertising as KTM-EMU\(noAck ? ", never acknowledging writes" : "")\(pool != nil ? ", remembers a phone" : "")")
    }

    func peripheralManager(_ p: CBPeripheralManager, central: CBCentral, didSubscribeTo c: CBCharacteristic) {
        guard c.uuid == AUTH_REQUEST else { log("phone listens on \(c.uuid.uuidString.prefix(13))"); return }
        // Like the real dash: open with m1 and repeat it every 5 s until the phone answers.
        m1 = random(16); iv = nil; secret = nil; key = nil
        log("phone connected and listening: sending m1")
        send(m1)
        resend?.invalidate()
        resend = Timer.scheduledTimer(withTimeInterval: 5, repeats: true) { [weak self] _ in
            guard let self, self.iv == nil else { return }
            log("no m2 yet: repeating m1"); self.send(self.m1)
        }
    }

    func peripheralManager(_ p: CBPeripheralManager, central: CBCentral, didUnsubscribeFrom c: CBCharacteristic) {
        if c.uuid == AUTH_REQUEST { resend?.invalidate(); key = nil; log("phone left") }
    }

    func peripheralManager(_ p: CBPeripheralManager, didReceiveWrite requests: [CBATTRequest]) {
        for r in requests { received(r.characteristic.uuid, Bytes(r.value ?? Data())) }
        if noAck { log("(not acknowledging)") } else { p.respond(to: requests[0], withResult: .success) }
    }

    func received(_ id: CBUUID, _ value: Bytes) {
        if id == AUTH_REPLY { return handshake(value) }
        let slot = SLOTS[String(id.uuidString.lowercased().dropFirst(9).prefix(4))] ?? id.uuidString
        guard let key, let iv, let plain = aes(value, key: key, iv: iv, encrypt: false).map(unframe) else {
            return log("\(slot): \(value.count) bytes before pairing finished, ignored")
        }
        let text = String(decoding: plain.filter { (32...126).contains($0) }, as: UTF8.self)
        log("DASH \(slot): \(text.count >= 2 ? "\"\(text)\"  " : "")[\(hex(plain))]")
    }

    func handshake(_ value: Bytes) {
        guard let iv, let secret else {
            guard value.count == 16 else { return log("auth reply of \(value.count) bytes, wanted m2") }
            iv = Array(m1[8..<16] + value[0..<8]); secret = Array(value[8..<16] + m1[0..<8])
            resend?.invalidate()
            log("got m2: saying hello")
            return control(0)
        }
        guard let plain = aes(value, key: secret, iv: iv, encrypt: false), plain[2] == 0xff else {
            return log("auth reply we can't read: \(hex(value))")
        }
        switch Int(plain[4]) {
        case 0:
            log("new phone asks to pair: rider accepts in 2 s")
            DispatchQueue.main.asyncAfter(deadline: .now() + 2) { self.generateKeys() }
        case 1:
            if pool != nil { log("known phone: picking a saved key"); selectKey() }
            else { log("phone says it's known but I don't remember it: pairing afresh"); generateKeys() }
        case 2: log("phone made the keys: picking one"); selectKey()
        case let c where (16...31).contains(c):
            guard let pool, c - 16 == selected else { return log("phone acknowledged the wrong key (\(c - 16))") }
            key = pool[selected]
            try? pool.map(hex).joined(separator: ",").write(to: poolFile, atomically: true, encoding: .utf8)
            log("CONNECTED with key \(selected)")
        default: log("unexpected reply \(plain[4])")
        }
    }

    func control(_ cmd: Int, _ msg: Bytes = random(16)) {
        var m = msg; m[2] = UInt8(cmd)
        send(aes(m, key: secret!, iv: iv!, encrypt: true)!)
    }

    func generateKeys() {
        var challenge = random(16); challenge[2] = 1
        pool = deriveKeys(challenge: challenge, iv: iv!, secret: secret!)
        control(1, challenge)
    }

    func selectKey() { selected = Int.random(in: 0..<16); control(16 + selected) }

    // Indications can back up; keep order and retry when CoreBluetooth has room.
    func send(_ b: Bytes) { outbox.append(b); flush() }
    func flush() {
        while let b = outbox.first, pm.updateValue(Data(b), for: authRequest, onSubscribedCentrals: nil) { outbox.removeFirst() }
    }
    func peripheralManagerIsReady(toUpdateSubscribers p: CBPeripheralManager) { flush() }
}

let dash = Dash()
RunLoop.main.run()
