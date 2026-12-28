// Cover loading, caching and the artwork colour (port of the desktop's `artcolor.ts` pickAccent:
// 32x32, 3-bit buckets, chroma-weighted winner). Spotify tints the mini player, Now Playing and
// entity headers from that colour, darkened.
import SwiftUI
import UIKit

actor ArtworkCache {
    static let shared = ArtworkCache()
    private let images = NSCache<NSString, UIImage>()
    private var accents: [String: UIColor?] = [:]
    private var inflight: [String: Task<UIImage?, Never>] = [:]
    private let session: URLSession = {
        let c = URLSessionConfiguration.default
        c.urlCache = URLCache(memoryCapacity: 32 << 20, diskCapacity: 256 << 20)
        c.requestCachePolicy = .returnCacheDataElseLoad
        return URLSession(configuration: c)
    }()

    /// Snapshot tests: deterministic covers drawn from the URL instead of the network.
    nonisolated(unsafe) static var stubbed = false

    func image(_ url: String) async -> UIImage? {
        if Self.stubbed && !url.hasPrefix("mfy:") {
            let key = "stub:" + url as NSString
            if let hit = images.object(forKey: key) { return hit }
            let img = await MainActor.run { StubArt.render(url) }
            images.setObject(img, forKey: key)
            return img
        }
        if let hit = images.object(forKey: url as NSString) { return hit }
        if url.hasPrefix("mfy:") {
            let img = await MainActor.run { MfyCoverArt.render(url) }
            if let img { images.setObject(img, forKey: url as NSString) }
            return img
        }

        if let t = inflight[url] { return await t.value }
        let session = self.session
        let t = Task<UIImage?, Never> {
            func saved() -> UIImage? {
                SavedArt.path(url).flatMap { UIImage(contentsOfFile: $0) }?.preparingForDisplay()
            }
            // A picked playlist cover is a local file path (`set_playlist_cover`, stream ios-p2).
            guard let u = url.hasPrefix("/") ? URL(fileURLWithPath: url) : URL(string: url) else { return saved() }
            await SavedArt.ready()
            let net = Task { try? await session.data(from: u).0 }
            // Connected, but nothing answers (a weak signal, a hotel's Wi-Fi): a cover we have isn't
            // held back for the minute a request may take.
            let watch = Task {
                try await Task.sleep(for: .seconds(SavedArt.networkSecs))
                if SavedArt.path(url) != nil { net.cancel() }
            }
            let data = await net.value
            watch.cancel()
            return data.flatMap { UIImage(data: $0)?.preparingForDisplay() } ?? saved()
        }
        inflight[url] = t
        let img = await t.value
        inflight[url] = nil
        if let img { images.setObject(img, forKey: url as NSString) }
        return img
    }

    func cached(_ url: String) -> UIImage? { images.object(forKey: (Self.stubbed && !url.hasPrefix("mfy:") ? "stub:" + url : url) as NSString) }

    /// The cover's raw accent colour, or nil for a greyscale cover.
    func accent(_ url: String) async -> UIColor? {
        if let hit = accents[url] { return hit }
        guard let img = await image(url) else { return nil }
        let c = Self.pickAccent(img)
        accents[url] = c
        return c
    }

    static func pickAccent(_ image: UIImage) -> UIColor? {
        let size = 32
        guard let cg = image.cgImage else { return nil }
        var px = [UInt8](repeating: 0, count: size * size * 4)
        guard let ctx = CGContext(data: &px, width: size, height: size, bitsPerComponent: 8, bytesPerRow: size * 4,
                                  space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { return nil }
        ctx.interpolationQuality = .medium
        ctx.draw(cg, in: CGRect(x: 0, y: 0, width: size, height: size))
        struct B { var n = 0.0, r = 0.0, g = 0.0, b = 0.0, score = 0.0 }
        var buckets: [Int: B] = [:]
        var total = 0, colourful = 0
        for i in stride(from: 0, to: px.count, by: 4) where px[i + 3] >= 128 {
            total += 1
            let r = Double(px[i]), g = Double(px[i + 1]), b = Double(px[i + 2])
            let mx = max(r, g, b) / 255, mn = min(r, g, b) / 255, chroma = mx - mn
            if mx < 0.08 || chroma < 0.05 { continue }
            colourful += 1
            let key = (Int(px[i]) >> 5) << 6 | (Int(px[i + 1]) >> 5) << 3 | (Int(px[i + 2]) >> 5)
            var cur = buckets[key] ?? B()
            cur.n += 1; cur.r += r; cur.g += g; cur.b += b; cur.score += chroma * (1 - abs(mx - 0.45))
            buckets[key] = cur
        }
        guard total > 0, Double(colourful) >= Double(total) * 0.02,
              let best = buckets.values.max(by: { $0.score < $1.score }) else { return Self.average(px) }
        let c = UIColor(red: best.r / best.n / 255, green: best.g / best.n / 255, blue: best.b / best.n / 255, alpha: 1)
        var s: CGFloat = 0
        c.getHue(nil, saturation: &s, brightness: nil, alpha: nil)
        return s < 0.15 ? Self.average(px) : c
    }

    /// Mostly-grey cover: its average colour with a little saturation kept, so surfaces still follow
    /// the artwork (Spotify tints white/grey covers a muted blue-grey or brown, never flat grey).
    static func average(_ px: [UInt8]) -> UIColor? {
        var r = 0.0, g = 0.0, b = 0.0, n = 0.0
        for i in stride(from: 0, to: px.count, by: 4) where px[i + 3] >= 128 {
            r += Double(px[i]); g += Double(px[i + 1]); b += Double(px[i + 2]); n += 1
        }
        guard n > 0 else { return nil }
        let c = UIColor(red: r / n / 255, green: g / n / 255, blue: b / n / 255, alpha: 1)
        var h: CGFloat = 0, s: CGFloat = 0, v: CGFloat = 0
        c.getHue(&h, saturation: &s, brightness: &v, alpha: nil)
        return UIColor(hue: h, saturation: max(s, 0.18), brightness: max(v, 0.5), alpha: 1)
    }
}

extension UIColor {
    /// The accent at a fixed HSV value/saturation band: how Spotify darkens artwork colour for surfaces.
    func surface(value: CGFloat, maxSaturation: CGFloat = 0.75) -> Color {
        var h: CGFloat = 0, s: CGFloat = 0, v: CGFloat = 0
        getHue(&h, saturation: &s, brightness: &v, alpha: nil)
        return Color(hue: h, saturation: min(s, maxSaturation), brightness: min(v, value))
    }
}

/// YouTube artwork URLs carry their size (`=w544-h544` or `=s576`); ask for what the view needs
/// (the desktop's `thumb`).
func sizedArt(_ url: String?, _ px: Int) -> String? {
    guard let url else { return nil }
    if let r = url.range(of: #"=w\d+-h\d+"#, options: .regularExpression) {
        return url.replacingCharacters(in: r, with: "=w\(px)-h\(px)")
    }
    if let r = url.range(of: #"=s\d+"#, options: .regularExpression) {
        return url.replacingCharacters(in: r, with: "=s\(px)")
    }
    return url
}

/// The covers saved with downloads, for when the network has none to give: a downloaded song then
/// keeps its cover in the app, on the lock screen and in the Dynamic Island. Set from the downloads
/// snapshot (`art`), whose URLs come in another size than the views ask for.
enum SavedArt {
    /// How long the network gets for a cover that is saved.
    static let networkSecs = 3.0
    private static let lock = NSLock()
    nonisolated(unsafe) private static var files: [String: String] = [:]
    /// Picture → the song it was shown for (`know`).
    nonisolated(unsafe) private static var songs: [String: String] = [:]
    nonisolated(unsafe) private static var dir = ""
    nonisolated(unsafe) private static var done: Set<String> = []
    nonisolated(unsafe) private static var loaded = false

    static func set(_ art: [String: String], dir: String = "", done: Set<String> = []) {
        let m = Dictionary(art.map { (key($0.key), $0.value) }, uniquingKeysWith: { a, _ in a })
        lock.withLock { files = m; self.dir = dir; self.done = done; loaded = true }
    }
    static func path(_ url: String) -> String? {
        let k = key(url)
        return lock.withLock {
            if let f = files[k] { return f }
            // The core keeps a song's cover under its id (`save_art`).
            guard let id = songs[k], done.contains(id) else { return nil }
            let f = "\(dir)/art/\(id).jpg"
            return FileManager.default.fileExists(atPath: f) ? f : nil
        }
    }

    /// `url` is the cover `videoId` plays under. It can be another picture than the one saved (the
    /// song's own cover now, its video's then): the saved one stands in for it all the same.
    static func know(_ url: String?, _ videoId: String) {
        guard let url else { return }
        let k = key(url)
        lock.withLock {
            // One cover, many songs of an album: the downloaded one stays.
            if let had = songs[k], done.contains(had) { return }
            songs[k] = videoId
        }
    }

    /// A cover asked for before the downloads are known waits for them: at launch, a second at most.
    static func ready() async {
        for _ in 0..<20 {
            if lock.withLock({ loaded }) { return }
            try? await Task.sleep(for: .milliseconds(50))
        }
        lock.withLock { loaded = true }
    }

    /// The picture whatever its size: Google's covers carry it after the last "=", a video's
    /// thumbnail is any of the files under its id.
    static func key(_ url: String) -> String {
        if let r = url.range(of: #"ytimg\.com/vi(_webp)?/[^/]+"#, options: .regularExpression) {
            return "vi/" + url[r].split(separator: "/").last!
        }
        if let r = url.range(of: #"=[wsh]\d+[^/=]*$"#, options: .regularExpression) { return String(url[..<r.lowerBound]) }
        return url
    }
}

/// Square (or circular) cover with a placeholder; loads through `ArtworkCache`.
struct ArtImage: View {
    let url: String?
    var px: Int = 544
    var radius: CGFloat = Radius.s
    var circle = false
    var placeholderIcon = "ph-music-note"
    @State private var image: UIImage?

    var body: some View {
        Rectangle().fill(Color(hex: "#282828")).overlay {
            if let image {
                Image(uiImage: image).resizable().aspectRatio(contentMode: .fill)
            } else {
                Rectangle().fill(Color(hex: "#282828"))
                    .overlay(Image(placeholderIcon).renderingMode(.template).resizable().scaledToFit()
                        .foregroundStyle(Palette.subdued).padding(10).frame(maxWidth: 48, maxHeight: 48))
            }
        }
        .clipped()
        .clipShape(circle ? AnyShape(Circle()) : AnyShape(RoundedRectangle(cornerRadius: radius, style: .continuous)))
        .task(id: url) {
            guard let u = sizedArt(url, px) else { image = nil; return }
            if let hit = await ArtworkCache.shared.cached(u) { image = hit; return }
            let img = await ArtworkCache.shared.image(u)
            withAnimation(.easeOut(duration: 0.15)) { image = img }
        }
    }
}

/// Async artwork accent for a URL, as a SwiftUI value.
struct ArtAccent: ViewModifier {
    let url: String?
    @Binding var color: UIColor?
    func body(content: Content) -> some View {
        content.task(id: url) {
            guard let u = sizedArt(url, 120) else { color = nil; return }
            let c = await ArtworkCache.shared.accent(u)
            withAnimation(.easeInOut(duration: 0.6)) { color = c }
        }
    }
}

extension View {
    func artAccent(_ url: String?, into color: Binding<UIColor?>) -> some View { modifier(ArtAccent(url: url, color: color)) }
}
