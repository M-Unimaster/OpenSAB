import CommonCrypto
import Foundation

// Existing SAB validation primitives from #56, Core/Sources/SABSession/Compatibility.swift.
// Only the already-paired path is linked here. No ephemeral exchange or credential generation.
enum PairedCompatibility {
  typealias Bytes = [UInt8]
  enum Failure: Error {
    case invalid
    case rejected(UInt8)
  }
  // CRC-16/ARC is the packet checksum.
  static func crc(_ data: Bytes) -> Bytes {
    var value: UInt16 = 0
    for byte in data {
      value ^= UInt16(byte)
      for _ in 0..<8 { value = (value >> 1) ^ (value & 1 == 1 ? 0xA001 : 0) }
    }
    return [UInt8(truncatingIfNeeded: value), UInt8(value >> 8)]
  }
  static func aes(_ bytes: Bytes, key: Bytes, decrypt: Bool = false, padding: Bool = true) throws
    -> Bytes
  {
    guard key.count == 16, !bytes.isEmpty, !decrypt || bytes.count % 16 == 0 else {
      throw Failure.invalid
    }
    let capacity = bytes.count + 16
    var output = Bytes(repeating: 0, count: capacity)
    var used = 0
    let status = CCCrypt(
      CCOperation(decrypt ? kCCDecrypt : kCCEncrypt), CCAlgorithm(kCCAlgorithmAES),
      CCOptions(kCCOptionECBMode | (padding ? kCCOptionPKCS7Padding : 0)),
      key, key.count, nil, bytes, bytes.count, &output, capacity, &used)
    if decrypt && padding && status == kCCDecodeError {
      return try aes(bytes, key: key, decrypt: true, padding: false)
    }
    guard status == kCCSuccess else { throw Failure.invalid }
    return Array(output.prefix(used))
  }
  static func validation(_ key: Bytes) throws -> Bytes {
    try [1, 0] + aes([3] + crc([3]), key: key)
  }
  static func verify(_ bytes: Bytes, key: Bytes) throws -> UInt32 {
    guard bytes.count > 2 else { throw Failure.invalid }
    let b = try aes(Array(bytes.dropFirst(2)), key: key, decrypt: true)
    guard b.count >= 5 else { throw Failure.invalid }
    guard b[0] == 1 else { throw Failure.rejected(b[0]) }
    return b[1...4].reversed().reduce(UInt32(0)) { ($0 << 8) | UInt32($1) }
  }
}
