use serde_json::{Value, json};
use std::collections::HashSet;

pub fn tracks(page: Value) -> Value {
    let mut seen = HashSet::new();
    let mut rows = Vec::new();
    collect(&page, &mut seen, &mut rows);
    Value::Array(rows)
}

fn collect(v: &Value, seen: &mut HashSet<String>, rows: &mut Vec<Value>) {
    if rows.len() >= 60 {
        return;
    }
    match v {
        Value::Array(list) => {
            for child in list {
                collect(child, seen, rows);
            }
        }
        Value::Object(map) => {
            for (key, child) in map {
                match key.as_str() {
                    "musicResponsiveListItemRenderer"
                    | "musicTwoRowItemRenderer"
                    | "playlistPanelVideoRenderer" => {
                        if let Some(row) = track(child)
                            && seen.insert(row["id"].to_string())
                        {
                            rows.push(row);
                        }
                    }
                    "menu" | "trackingParams" | "navigationEndpoint" | "overlay" => {}
                    _ => collect(child, seen, rows),
                }
            }
        }
        _ => {}
    }
}

fn first(value: &Value) -> Option<&str> {
    value["runs"][0]["text"]
        .as_str()
        .or_else(|| value["simpleText"].as_str())
}

// Aeri's list items and the square cards on Home use different artwork and title paths.
fn track(row: &Value) -> Option<Value> {
    let col =
        |n: usize| &row["flexColumns"][n]["musicResponsiveListItemFlexColumnRenderer"]["text"];
    let id = [
        &row["playlistItemData"]["videoId"],
        &row["videoId"],
        &row["navigationEndpoint"]["watchEndpoint"]["videoId"],
        &col(0)["runs"][0]["navigationEndpoint"]["watchEndpoint"]["videoId"],
    ]
    .into_iter()
    .find_map(Value::as_str)
    .filter(|s| crate::player::valid_id(s))?;
    let title = first(col(0)).or_else(|| first(&row["title"]))?.trim();
    if title.is_empty() {
        return None;
    }
    let meta = [col(1), &row["shortBylineText"], &row["subtitle"]]
        .into_iter()
        .find(|v| v["runs"].is_array())
        .unwrap_or(&Value::Null);
    let artist = meta["runs"]
        .as_array()
        .and_then(|runs| {
            runs.iter().find(|r| {
                r["navigationEndpoint"]["browseEndpoint"]["browseId"]
                    .as_str()
                    .is_some_and(|b| b.starts_with("UC"))
            })
        })
        .and_then(|r| r["text"].as_str())
        .or_else(|| first(meta))
        .unwrap_or("");
    let art = [
        &row["thumbnail"]["musicThumbnailRenderer"]["thumbnail"],
        &row["thumbnailRenderer"]["musicThumbnailRenderer"]["thumbnail"],
        &row["thumbnail"],
    ]
    .into_iter()
    .find_map(|v| v["thumbnails"].as_array())
    .and_then(|images| {
        images
            .iter()
            .filter(|i| i["url"].as_str().is_some_and(|s| s.starts_with("https://")))
            .min_by_key(|i| i["width"].as_u64().unwrap_or(0).abs_diff(320))
    })
    .and_then(|i| i["url"].as_str())
    .unwrap_or("");
    Some(json!({"id":id,"title": title,"artist":artist,"art":art}))
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn keeps_shelf_order_and_skips_albums_duplicates_and_bad_ids() {
        let song = json!({"musicResponsiveListItemRenderer":{
            "playlistItemData":{"videoId":"12345678901"},
            "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"夏"}]}}},
                {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Song"},{"text":"Rae","navigationEndpoint":{"browseEndpoint":{"browseId":"UC1"}}}]}}}],
            "thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"https://example.org/s","width":60},{"url":"https://example.org/m","width":300}]}}}
        }});
        let items = tracks(
            json!({"contents":[song,song,{"musicTwoRowItemRenderer":{"title":{"simpleText":"Album"}}},
            {"playlistPanelVideoRenderer":{"videoId":"bad","title":{"simpleText":"Bad"}}},
            {"musicTwoRowItemRenderer":{"title":{"simpleText":"Two"},"navigationEndpoint":{"watchEndpoint":{"videoId":"a2345678901"}}}}]}),
        );
        assert_eq!(
            items[0],
            json!({"id":"12345678901","title":"夏","artist":"Rae","art":"https://example.org/m"})
        );
        assert_eq!(items[1]["title"], "Two");
        assert_eq!(items.as_array().unwrap().len(), 2);
    }
}
