//! Platform code performs the HTTP request and gives us the response body.
mod bridge;
mod catalog;
mod locale;
mod player;
use serde_json::Value;

pub fn run(action: &str, argument: &str, body: &str) -> String {
    match action {
        "strings" => Some(locale::messages(argument)),
        "bootstrap" => player::bootstrap(body),
        "request" => player::request(argument, body),
        "catalog" => serde_json::from_str(body).ok().map(catalog::tracks),
        "sections" => serde_json::from_str(body).ok().map(catalog::sections),
        "stream" => serde_json::from_str(body)
            .ok()
            .and_then(|v: Value| player::audio(&v, argument)),
        "android-stream" => serde_json::from_str(body)
            .ok()
            .and_then(|v: Value| player::android_audio(&v, argument)),
        "android-stream-ios" => serde_json::from_str(body)
            .ok()
            .and_then(|v: Value| player::android_audio_ios(&v, argument)),
        _ => None,
    }
    .unwrap_or(Value::Null)
    .to_string()
}
