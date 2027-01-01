// Shows a QR code that connects the iPhone app to the backend on this Mac.
// Run from the project folder:  swift scripts/pairing_code.swift [http://address:port]
// The code contains the backend access key. Don't share it or a picture of it.
import CoreImage
import Foundation

func fail(_ text: String) -> Never { FileHandle.standardError.write((text + "\n").data(using: .utf8)!); exit(1) }

func homeAddress() -> String? {
    var list: UnsafeMutablePointer<ifaddrs>?
    guard getifaddrs(&list) == 0 else { return nil }
    defer { freeifaddrs(list) }
    var found: [(String, String)] = []
    for item in sequence(first: list, next: { $0?.pointee.ifa_next }) {
        guard let i = item?.pointee, let a = i.ifa_addr, a.pointee.sa_family == UInt8(AF_INET) else { continue }
        var host = [CChar](repeating: 0, count: Int(NI_MAXHOST))
        getnameinfo(a, socklen_t(a.pointee.sa_len), &host, socklen_t(host.count), nil, 0, NI_NUMERICHOST)
        let ip = String(cString: host), name = String(cString: i.ifa_name)
        let part = ip.split(separator: ".").compactMap { Int($0) }
        let isPrivate = part[0] == 10 || (part[0] == 192 && part[1] == 168) || (part[0] == 172 && (16...31).contains(part[1]))
        if name.hasPrefix("en") && isPrivate { found.append((name, ip)) }
    }
    return found.sorted { $0.0 < $1.0 }.first?.1
}

let env = (try? String(contentsOfFile: ProcessInfo.processInfo.environment["ENV_FILE"] ?? ".env", encoding: .utf8)) ?? ""
let line = env.split(separator: "\n").last { $0.hasPrefix("BACKEND_SECRET_KEY=") }
let key = line.map { $0.dropFirst("BACKEND_SECRET_KEY=".count).trimmingCharacters(in: CharacterSet(charactersIn: "\"' \r")) } ?? ""
if key.count < 32 { fail("No backend key found. Run this from the project folder, where .env is.") }

let address: String
if CommandLine.arguments.count > 1 { address = CommandLine.arguments[1] }
else if let ip = homeAddress() { address = "http://\(ip):8000" }
else { fail("This Mac has no home network address. Connect it to Wi-Fi, or add the address after the command.") }

let plain = CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~")
func escaped(_ s: String) -> String { s.addingPercentEncoding(withAllowedCharacters: plain)! }
let link = "adhilsfitness://connect?url=\(escaped(address))&key=\(escaped(key))"

let filter = CIFilter(name: "CIQRCodeGenerator")!
filter.setValue(link.data(using: .ascii), forKey: "inputMessage")
filter.setValue("L", forKey: "inputCorrectionLevel")
let image = filter.outputImage!
let side = Int(image.extent.width), quiet = 3
var pixels = [UInt8](repeating: 255, count: side * side)
CIContext().render(image, toBitmap: &pixels, rowBytes: side, bounds: image.extent, format: .R8, colorSpace: nil)
func dark(_ x: Int, _ y: Int) -> Bool { (0..<side).contains(x) && (0..<side).contains(y) && pixels[y * side + x] < 128 }

print("\nScan this with the iPhone's Camera app, then tap the link to open Adhil's Fitness.\n")
for y in stride(from: -quiet, to: side + quiet, by: 2) {
    var row = "\u{1B}[38;2;0;0;0;48;2;255;255;255m"
    for x in -quiet..<(side + quiet) {
        switch (dark(x, y), dark(x, y + 1)) {
        case (true, true): row += "█"
        case (true, false): row += "▀"
        case (false, true): row += "▄"
        default: row += " "
        }
    }
    print(row + "\u{1B}[0m")
}
print("\nBackend: \(address)\nThis code contains your access key. Don't share it. Clear the window when you're done.\n")
