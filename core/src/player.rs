use rquickjs::{Context, Runtime};
use serde_json::{Value, json};
use std::time::{Duration, Instant};

const MUSIC: &str = "https://music.youtube.com";
const WEB_UA: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36";
const AUDIO_UA: &str = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15";
const IOS_PRODUCER_UA: &str =
    "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)";

pub fn valid_id(s: &str) -> bool {
    s.len() == 11
        && s.bytes()
            .all(|c| c.is_ascii_alphanumeric() || c == b'-' || c == b'_')
}

// Only the bundled parser runs. The site is an inert string, never evaluated as code.
// QuickJS is dropped immediately after bootstrap, before the first result list arrives.
pub fn bootstrap(html: &str) -> Option<Value> {
    if html.len() > 3_000_000 {
        return None;
    }
    let rt = Runtime::new().ok()?;
    rt.set_memory_limit(12 << 20);
    rt.set_max_stack_size(384 << 10);
    let deadline = Instant::now() + Duration::from_millis(600);
    rt.set_interrupt_handler(Some(Box::new(move || Instant::now() > deadline)));
    let context = Context::full(&rt).ok()?;
    context.with(|ctx| {
        ctx.globals().set("page", html).ok()?;
        let data: String = ctx.eval(include_str!("bootstrap.js")).ok()?;
        serde_json::from_str(&data).ok()
    })
}

// Guest catalog and direct audio profiles adapted from Aeri's ytmapi.rs and innertube.rs.
pub fn request(arg: &str, settings: &str) -> Option<Value> {
    let (kind, value) = arg.split_once(':')?;
    let cfg: Value = serde_json::from_str(settings).ok()?;
    let region = cfg["region"]
        .as_str()
        .filter(|r| r.len() == 2)
        .unwrap_or("US");
    let language = if cfg["language"] == "id" { "id" } else { "en" };
    let visitor = cfg["visitor"]
        .as_str()
        .filter(|s| safe_header(s))
        .unwrap_or("");
    let (host, endpoint, id, ua, mut client, mut body) = if kind == "play" || kind == "play-ios" {
        if !valid_id(value) {
            return None;
        }
        let (id, ua, client) = if kind == "play-ios" {
            (
                "92",
                IOS_PRODUCER_UA,
                json!({"clientName":"IOS_PRODUCER","clientVersion":"0.147.945","deviceMake":"Apple","deviceModel":"iPhone16,2",
                "userAgent":IOS_PRODUCER_UA,"osName":"iPhone","osVersion":"18.3.2.22D82"}),
            )
        } else {
            (
                "101",
                AUDIO_UA,
                json!({"clientName":"VISIONOS","clientVersion":"1.02","deviceMake":"Apple","deviceModel":"RealityDevice17,1",
                "userAgent":AUDIO_UA,"osName":"visionOS","osVersion":"26.5.23O471"}),
            )
        };
        (
            "https://www.youtube.com",
            "player",
            id,
            ua,
            client,
            json!({"videoId":value,"contentCheckOk":true,"racyCheckOk":true}),
        )
    } else {
        let version = cfg["version"]
            .as_str()
            .filter(|s| safe_header(s) && !s.is_empty())
            .unwrap_or("1.20261006.10.00");
        let (endpoint, body) = match kind {
            "home" => {
                let mut body = json!({"browseId":"FEmusic_home"});
                if !value.is_empty() {
                    body["params"] = value.into();
                }
                ("browse", body)
            }
            "collection" if valid_browse_id(value) => ("browse", json!({"browseId":value})),
            "genre" if !value.is_empty() && value.len() <= 512 => (
                "browse",
                json!({"browseId":"FEmusic_moods_and_genres_category","params":value}),
            ),
            "discography" if valid_browse_id(value) => (
                "browse",
                json!({"browseId":value,"params":"ggMIegYIARoCAQI%3D"}),
            ),
            "more" => ("browse", json!({"continuation":value})),
            "more-search" => ("search", json!({"continuation":value})),
            "suggest" => ("music/get_search_suggestions", json!({"input":value})),
            "lookup" => {
                let (filter, query) = value.split_once(':')?;
                let params = match filter {
                    "all" => "",
                    "songs" => "EgWKAQIIAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D",
                    "albums" => "EgWKAQIYAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D",
                    "artists" => "EgWKAQIgAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D",
                    "playlists" => "EgeKAQQoADgBahIQAxAEEAkQDhAKEAUQERAQEBU%3D",
                    "community" => "EgeKAQQoAEABahIQAxAEEAkQDhAKEAUQERAQEBU%3D",
                    "videos" => "EgWKAQIQAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D",
                    _ => return None,
                };
                let mut body = json!({"query":query.trim()});
                if !params.is_empty() {
                    body["params"] = params.into();
                }
                ("search", body)
            }
            "search" if !value.trim().is_empty() => (
                "search",
                json!({"query":value.trim(),"params":"EgWKAQIIAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D"}),
            ),
            "radio" if valid_id(value) => (
                "next",
                json!({"videoId":value,"playlistId":format!("RDAMVM{value}")}),
            ),
            _ => return None,
        };
        (
            MUSIC,
            endpoint,
            "67",
            WEB_UA,
            json!({"clientName":"WEB_REMIX","clientVersion":version,"platform":"DESKTOP","originalUrl":MUSIC}),
            body,
        )
    };
    let mut headers = json!({"User-Agent":ua,"Origin":host,"X-Origin":host,"Referer":format!("{host}/"),"X-YouTube-Client-Name":id,
        "X-YouTube-Client-Version":client["clientVersion"]});
    client["hl"] = language.into();
    client["gl"] = region.into();
    if !visitor.is_empty() {
        headers["X-Goog-Visitor-Id"] = visitor.into();
        client["visitorData"] = visitor.into();
    }
    body["context"] = json!({"client":client,"request":{"useSsl":true}});
    Some(
        json!({"url":format!("{host}/youtubei/v1/{endpoint}?prettyPrint=false"),"headers":headers,"body":body}),
    )
}

pub fn valid_browse_id(s: &str) -> bool {
    (3..=256).contains(&s.len())
        && s.bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}

fn safe_header(s: &str) -> bool {
    s.len() <= 1024 && s.bytes().all(|b| b.is_ascii_graphic())
}

pub fn audio(page: &Value, preference: &str) -> Option<Value> {
    if page["playabilityStatus"]["status"] != "OK" {
        return None;
    }
    let formats = page["streamingData"]["adaptiveFormats"].as_array()?;
    // AAC is supported by both system players. Don't send video or a cipher to either.
    let order = if preference == "saver" {
        [139, 140]
    } else {
        [140, 139]
    };
    for tag in order {
        if let Some(f) = formats
            .iter()
            .filter(|f| f["itag"] == tag && f["url"].as_str().is_some_and(media_url))
            .max_by_key(|f| f["audioTrack"]["audioIsDefault"] == true)
        {
            return Some(json!({"url":f["url"],"ua":AUDIO_UA,"itag":tag}));
        }
    }
    None
}

pub fn android_audio(page: &Value, preference: &str) -> Option<Value> {
    if page["playabilityStatus"]["status"] != "OK" {
        return None;
    }
    let mut choice = audio(page, preference);
    if let Some(manifest) = page["streamingData"]["hlsManifestUrl"]
        .as_str()
        .filter(|s| media_url(s))
    {
        let stream = choice.get_or_insert_with(|| json!({"ua":AUDIO_UA}));
        stream["hls"] = manifest.into();
        if let Some(track) = page["streamingData"]["adaptiveFormats"]
            .as_array()
            .and_then(|items| {
                items.iter().find(|f| {
                    f["itag"] == stream["itag"] && f["audioTrack"]["audioIsDefault"] == true
                })
            })
            .and_then(|f| f["audioTrack"]["id"].as_str())
        {
            stream["track"] = track.into();
        }
    }
    choice
}

/// The same stream, fetched with the iOS Producer client that plays Made for Kids songs.
pub fn android_audio_ios(page: &Value, preference: &str) -> Option<Value> {
    let mut stream = android_audio(page, preference)?;
    stream["ua"] = IOS_PRODUCER_UA.into();
    Some(stream)
}

fn media_url(url: &str) -> bool {
    url.strip_prefix("https://")
        .and_then(|rest| rest.split_once('/'))
        .is_some_and(|(host, _)| {
            host.ends_with(".googlevideo.com")
                && host
                    .bytes()
                    .all(|b| b.is_ascii_alphanumeric() || b == b'.' || b == b'-')
        })
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn manifests_are_limited_to_playable_media() {
        let url = "https://manifest.googlevideo.com/live/index.m3u8";
        let mut page =
            json!({"playabilityStatus":{"status":"OK"},"streamingData":{"hlsManifestUrl":url}});
        assert_eq!(android_audio(&page, "auto").unwrap()["hls"], url);
        assert_eq!(
            android_audio_ios(&page, "auto").unwrap()["ua"],
            IOS_PRODUCER_UA
        );
        assert!(audio(&page, "auto").is_none());
        page["playabilityStatus"]["status"] = "LOGIN_REQUIRED".into();
        assert!(android_audio(&page, "auto").is_none());
        page["playabilityStatus"]["status"] = "OK".into();
        page["streamingData"]["hlsManifestUrl"] = "https://example.org/a".into();
        assert!(android_audio(&page, "auto").is_none());
    }
    #[test]
    fn playback_requests_name_their_client() {
        let cfg = r#"{"visitor":"visitor","language":"id","region":"ID"}"#;
        let vision = request("play:dQw4w9WgXcQ", cfg).unwrap();
        assert_eq!(
            vision["body"]["context"]["client"]["clientName"],
            "VISIONOS"
        );
        assert_eq!(vision["headers"]["X-YouTube-Client-Name"], "101");
        assert_eq!(vision["body"]["contentCheckOk"], true);
        assert_eq!(vision["body"]["racyCheckOk"], true);

        let ios = request("play-ios:dQw4w9WgXcQ", cfg).unwrap();
        assert_eq!(
            ios["body"]["context"]["client"]["clientName"],
            "IOS_PRODUCER"
        );
        assert_eq!(ios["headers"]["X-YouTube-Client-Name"], "92");
        assert_eq!(ios["headers"]["X-YouTube-Client-Version"], "0.147.945");
        assert_eq!(ios["headers"]["X-Goog-Visitor-Id"], "visitor");
        assert_eq!(ios["headers"]["User-Agent"].as_str(), Some(IOS_PRODUCER_UA));
    }
    #[test]
    fn bootstrap_decodes_literals_and_never_runs_page_scripts() {
        let html = r#"throw Error(); ytcfg.set({"VISITOR_DATA":"abc\u003d","INNERTUBE_CLIENT_VERSION":"1.2"})"#;
        assert_eq!(
            bootstrap(html),
            Some(json!({"version":"1.2","visitor":"abc="}))
        );
        assert_eq!(bootstrap(""), Some(json!({})));
    }
    #[test]
    fn audio_respects_quality_and_access() {
        let mut page = json!({"playabilityStatus":{"status":"OK"},"streamingData":{"adaptiveFormats":[
            {"itag":140,"url":"https://example.org/x"},{"itag":139,"url":"https://a.googlevideo.com/low"},
            {"itag":140,"url":"https://a.googlevideo.com/high"},{"itag":18,"url":"https://a.googlevideo.com/video"}]}});
        assert_eq!(audio(&page, "saver").unwrap()["itag"], 139);
        assert_eq!(
            audio(&page, "auto").unwrap()["url"],
            "https://a.googlevideo.com/high"
        );
        page["playabilityStatus"]["status"] = "LOGIN_REQUIRED".into();
        assert!(audio(&page, "auto").is_none());
    }
    #[test]
    fn bounds_and_escapes_input() {
        assert!(request("play:bad", "{}").is_none());
        let req = request(
            "search:summer: rain",
            r#"{"visitor":"foo\r\nbar","language":"id"}"#,
        )
        .unwrap();
        assert_eq!(req["body"]["query"], "summer: rain");
        assert_eq!(req["body"]["context"]["client"]["hl"], "id");
        assert!(req["headers"]["X-Goog-Visitor-Id"].is_null());
    }
}
