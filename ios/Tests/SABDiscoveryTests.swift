import Foundation
import Testing
@testable import OpenSAB

@Suite("Offline Apple service discovery")
struct SABDiscoveryTests {
    private func profile() -> SABProfile {
        SABProfile(
            properties: Dictionary(uniqueKeysWithValues: SABChannel.allCases.map { ($0, $0.required) }),
            withResponse: 129, withoutResponse: 20
        )
    }

    @Test func catalogRejectsInvalidOrAmbiguousIdentifiers() {
        let service = UUID().uuidString
        let key = UUID().uuidString
        #expect(SABGATTCatalog { _ in (service, key) } == nil)
        #expect(SABGATTCatalog { _ in (service, "invalid") } == nil)
        var services: [SABChannel.Group: String] = [:]
        for channel in SABChannel.allCases { services[channel.group] = UUID().uuidString }
        let catalog = SABGATTCatalog { (services[$0.group] ?? "", UUID().uuidString) }
        #expect(catalog != nil)
    }

    @Test func onlyKnownPeersCanBeSelectedOnce() throws {
        var scan = SABSelection()
        let first = UUID()
        let firstOffer = scan.offer(first)
        let token = try #require(firstOffer)
        let otherOffer = scan.offer(UUID())
        let other = try #require(otherOffer)
        #expect(scan.offer(first) == token)
        #expect(scan.select(UUID()) == nil)
        #expect(scan.select(token) == first)
        #expect(scan.select(other) == nil)
        #expect(scan.offer(UUID()) == nil)
        var next = SABSelection()
        #expect(next.offer(first) != token)
        #expect(next.select(token) == nil)
    }

    @Test func missingRequiredFieldsAndFirmware() {
        var capabilities = profile()
        capabilities.properties[.firmware] = nil
        #expect(capabilities.missing == [.firmware])
        capabilities.properties[.firmware] = [.notify]
        #expect(capabilities.missing == [.firmware])
        capabilities.properties[.firmware] = [.read]
        for channel in [SABChannel.vehicleType, .category, .destination] {
            capabilities.properties[channel] = nil
        }
        capabilities.properties[.control] = [.send]
        #expect(Set(capabilities.missing) == [.vehicleType, .category, .destination, .control])
    }
}

@Test func sharedCatalogIncludesOnlySupportedChannels() throws {
    let catalog = try #require(SABGATTCatalog.shared())
    #expect(catalog.services.count == 5)
    #expect(catalog.channels.count == SABChannel.allCases.count)
    let input = try #require(UUID(uuidString: "6c060578-d1d9-460a-b86f-eb97f01b2227"))
    let control = try #require(UUID(uuidString: "d2e23443-f1ad-4293-a70b-a9fd163f7b00"))
    #expect(catalog.channels[input] == .input)
    #expect(catalog.channels[control] == .control)
}
