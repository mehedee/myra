import CommonCrypto
import CryptoKit
import Foundation
import Security

/// The cryptography of transfer protocol 1.
enum TVPairing {
  struct Keys {
    let k: SymmetricKey
    let macProof: Data
    let tvProof: Data
    /// The key both sides keep.
    let key: Data
  }

  static func keys(shared z: Data, code: String, macPublic: Data, tvPublic: Data) -> Keys {
    let k = HKDF<SHA256>.deriveKey(
      inputKeyMaterial: SymmetricKey(data: z), salt: Data(code.utf8),
      info: Data("myra-tv-pair-1".utf8) + macPublic + tvPublic, outputByteCount: 32)
    return Keys(
      k: k, macProof: hmac("mac", k), tvProof: hmac("tv", k), key: hmac("key", k))
  }

  static func keys(
    private mac: P256.KeyAgreement.PrivateKey, tvPublic: Data, code: String
  ) throws -> Keys {
    let shared = try mac.sharedSecretFromKeyAgreement(
      with: P256.KeyAgreement.PublicKey(x963Representation: tvPublic))
    return keys(
      shared: shared.withUnsafeBytes { Data($0) }, code: code,
      macPublic: mac.publicKey.x963Representation, tvPublic: tvPublic)
  }

  static func signature(
    key: Data, method: String, path: String, nonce: String, sha256: String, build: String,
    size: String
  ) -> String {
    let message = [method, path, nonce, sha256, build, size].joined(separator: "\n")
    return hex(hmac(message, SymmetricKey(data: key)))
  }

  /// `iv || AES-256-CTR`, one part at a time. The request signature covers the result, so a changed
  /// body is refused. The IV is never one the TV chose: a false TV could ask for the same one twice.
  final class Sealer {
    private var cryptor: CCCryptorRef?
    let iv: Data

    init(key: Data, iv: Data = Data((0..<16).map { _ in UInt8.random(in: 0...255) })) throws {
      self.iv = iv
      let secret = hmac("encrypt", SymmetricKey(data: key))
      let status = secret.withUnsafeBytes { secret in
        iv.withUnsafeBytes { iv in
          CCCryptorCreateWithMode(
            CCOperation(kCCEncrypt), CCMode(kCCModeCTR), CCAlgorithm(kCCAlgorithmAES),
            CCPadding(ccNoPadding), iv.baseAddress, secret.baseAddress, secret.count, nil, 0, 0,
            CCModeOptions(kCCModeOptionCTR_BE), &cryptor)
        }
      }
      guard status == kCCSuccess else { throw TVError.encryption }
    }

    deinit { CCCryptorRelease(cryptor) }

    func seal(_ part: Data) throws -> Data {
      var result = Data(count: part.count)
      var moved = 0
      let status = result.withUnsafeMutableBytes { out in
        part.withUnsafeBytes { bytes in
          CCCryptorUpdate(
            cryptor, bytes.baseAddress, bytes.count, out.baseAddress, out.count, &moved)
        }
      }
      guard status == kCCSuccess, moved == part.count else { throw TVError.encryption }
      return result
    }
  }

  static func sealed(_ data: Data, key: Data) throws -> Data {
    let sealer = try Sealer(key: key)
    return try sealer.iv + sealer.seal(data)
  }

  static func seal(file: URL, to target: URL, key: Data) throws {
    let sealer = try Sealer(key: key)
    try sealer.iv.write(to: target)
    let input = try FileHandle(forReadingFrom: file)
    let output = try FileHandle(forWritingTo: target)
    defer {
      try? input.close()
      try? output.close()
    }
    try output.seekToEnd()
    while try autoreleasepool(invoking: {
      guard let part = try input.read(upToCount: 1 << 20), !part.isEmpty else { return false }
      try output.write(contentsOf: sealer.seal(part))
      return true
    }) {}
  }

  static func hex(_ bytes: some Sequence<UInt8>) -> String {
    bytes.map { String(format: "%02x", $0) }.joined()
  }

  static func data(hex: String) -> Data? {
    guard hex.utf8.count % 2 == 0 else { return nil }
    var result = Data()
    var index = hex.startIndex
    while index < hex.endIndex {
      let next = hex.index(index, offsetBy: 2)
      guard let byte = UInt8(hex[index..<next], radix: 16) else { return nil }
      result.append(byte)
      index = next
    }
    return result
  }

  private static func hmac(_ text: String, _ key: SymmetricKey) -> Data {
    Data(HMAC<SHA256>.authenticationCode(for: Data(text.utf8), using: key))
  }
}

/// Where the pairing key of each TV is kept. Tests use an in-memory one.
struct TVKeyStore: Sendable {
  var read: @Sendable (_ tv: String) throws -> Data?
  /// Nil deletes.
  var save: @Sendable (_ key: Data?, _ tv: String) throws -> Void

  static let keychain = TVKeyStore(
    read: { tv in
      var request = query(tv)
      request[kSecReturnData as String] = true
      request[kSecMatchLimit as String] = kSecMatchLimitOne
      var result: CFTypeRef?
      let status = SecItemCopyMatching(request as CFDictionary, &result)
      if status == errSecItemNotFound { return nil }
      guard status == errSecSuccess, let data = result as? Data else { throw TVError.keychain }
      return data
    },
    save: { key, tv in
      guard let key else {
        let status = SecItemDelete(query(tv) as CFDictionary)
        guard status == errSecSuccess || status == errSecItemNotFound else {
          throw TVError.keychain
        }
        return
      }
      let status = SecItemUpdate(
        query(tv) as CFDictionary, [kSecValueData as String: key] as CFDictionary)
      if status == errSecItemNotFound {
        var item = query(tv)
        item[kSecValueData as String] = key
        item[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        guard SecItemAdd(item as CFDictionary, nil) == errSecSuccess else { throw TVError.keychain }
      } else if status != errSecSuccess {
        throw TVError.keychain
      }
    })

  private static func query(_ tv: String) -> [String: Any] {
    [
      kSecClass as String: kSecClassGenericPassword,
      kSecAttrService as String: "com.mehedee.Myra.tv", kSecAttrAccount as String: tv,
    ]
  }
}
