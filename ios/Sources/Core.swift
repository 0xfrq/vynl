import Foundation

enum Core {
    static func call(_ action: String, _ argument: String = "", _ body: String = "") -> Data {
        guard let result = vynl_run(action, argument, body) else { return Data() }
        defer { vynl_free(result) }
        return Data(bytes: result, count: strlen(result))
    }

    private static let strings = (try? JSONDecoder().decode(
        [String: String].self,
        from: call("strings", Locale.current.language.languageCode?.identifier ?? "en")
    )) ?? [:]

    static func tr(_ key: String) -> String { strings[key] ?? key }
}

struct Song: Codable, Identifiable, Equatable {
    let id: String
    let title: String
    let artist: String
    let art: String
}

actor Music {
    static let shared = Music()
    private var config = "{}"
    private var refresh = Date.distantPast
    private let session: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 12
        return URLSession(configuration: config)
    }()

    private struct Request: Decodable {
        let url: URL
        let headers: [String: String]
    }

    private func prepare() async throws {
        guard refresh < Date() else { return }
        let request = try JSONDecoder().decode(Request.self, from: Core.call("request", "home:", "{}"))
        var bootstrap = URLRequest(url: URL(string: "https://music.youtube.com/")!)
        bootstrap.setValue(request.headers["User-Agent"], forHTTPHeaderField: "User-Agent")
        var cfg: [String: String] = [:]
        if let (html, _) = try? await session.data(for: bootstrap), html.count < 3_000_000 {
            let data = Core.call("bootstrap", "", String(decoding: html, as: UTF8.self))
            cfg = (try? JSONDecoder().decode([String: String].self, from: data)) ?? [:]
        }
        cfg["language"] = Locale.current.language.languageCode?.identifier
        cfg["region"] = Locale.current.region?.identifier
        config = String(decoding: try JSONEncoder().encode(cfg), as: UTF8.self)
        refresh = Date().addingTimeInterval(cfg["version"] == nil ? 60 : 21600)
    }

    private func response(_ action: String) async throws -> String {
        try await prepare()
        let data = Core.call("request", action, config)
        let spec = try JSONDecoder().decode(Request.self, from: data)
        let json = try JSONSerialization.jsonObject(with: data) as? [String: Any]
        guard let body = json?["body"] else { throw URLError(.badURL) }
        var request = URLRequest(url: spec.url)
        request.httpMethod = "POST"
        request.allHTTPHeaderFields = spec.headers
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (bytes, status) = try await session.data(for: request)
        guard (status as? HTTPURLResponse)?.statusCode == 200, bytes.count < 4_000_000 else {
            throw URLError(.badServerResponse)
        }
        return String(decoding: bytes, as: UTF8.self)
    }

    func browse(_ action: String) async throws -> [Song] {
        let body = try await response(action)
        return try JSONDecoder().decode([Song].self, from: Core.call("catalog", "", body))
    }

    func stream(_ id: String, saver: Bool) async throws -> URL {
        struct Stream: Decodable { let url: URL }
        let body = try await response("play:" + id)
        let result = Core.call("stream", saver ? "saver" : "auto", body)
        return try JSONDecoder().decode(Stream.self, from: result).url
    }
}
