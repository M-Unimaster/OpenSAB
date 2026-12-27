import OpenSABKit

extension SABGATTCatalog {
    static func shared() -> Self? {
        let catalog = ChannelCatalog()
        return Self { channel in
            (catalog.service(channel: channel.rawValue) ?? "",
             catalog.characteristic(channel: channel.rawValue) ?? "")
        }
    }
}
