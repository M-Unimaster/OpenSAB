import Foundation
import LocalAuthentication
import Security

/// Read the same, device-local item as #56. A separate signing identity may have no
/// access to an existing installation's item. Never create, update or migrate here.
enum PairedCredential {
    enum Failure: Error { case missing, locked, denied, invalid }

    @concurrent static func load(peripheral: UUID) async throws -> Data {
        try Task.checkCancellation()
        let context = LAContext()
        context.interactionNotAllowed = true
        let query: [CFString: Any] = [
            kSecClass: kSecClassGenericPassword,
            kSecAttrService: "com.opensab.ios.diag.session",
            kSecAttrAccount: peripheral.uuidString,
            kSecAttrSynchronizable: false,
            kSecReturnData: true,
            kSecUseAuthenticationContext: context
        ]
        var item: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &item)
        try Task.checkCancellation()
        return try decode(status, item: item as? Data)
    }

    static func decode(_ status: OSStatus, item: Data?) throws -> Data {
        switch status {
        case errSecSuccess:
            guard let item, item.count == 16 else { throw Failure.invalid }
            return item
        case errSecItemNotFound: throw Failure.missing
        case errSecInteractionNotAllowed: throw Failure.locked
        case errSecAuthFailed, errSecMissingEntitlement, errSecUserCanceled: throw Failure.denied
        default: throw Failure.invalid
        }
    }
}
