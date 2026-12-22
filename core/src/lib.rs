//! Platform code performs the HTTP request and gives us the response body.
mod bridge;
mod catalog;
mod player;
use serde_json::Value;

pub fn run(action: &str, argument: &str, body: &str) -> String {
    match action {
        "bootstrap" => player::bootstrap(body),
        "request" => player::request(argument, body),
        "catalog" => serde_json::from_str(body).ok().map(catalog::tracks),
        "stream" => serde_json::from_str(body)
            .ok()
            .and_then(|v: Value| player::audio(&v, argument)),
        _ => None,
    }
    .unwrap_or(Value::Null)
    .to_string()
}
