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
        &row["onTap"]["watchEndpoint"]["videoId"],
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
        .or_else(|| {
            items(&meta["runs"])
                .iter()
                .filter_map(|r| r["text"].as_str())
                .find(|s| {
                    !matches!(*s, "Song" | "Video" | "Episode" | " • " | " · ")
                        && !s.trim().is_empty()
                })
        })
        .unwrap_or("");
    let art = artwork(row);
    let kind = [
        &row["onTap"],
        &row["navigationEndpoint"],
        &col(0)["runs"][0]["navigationEndpoint"],
    ]
    .into_iter()
    .find_map(video_kind)
    .unwrap_or("");
    let mut song = json!({"id":id,"title": title,"artist":artist,"art":art});
    if !kind.is_empty() {
        song["kind"] = kind.into();
    }
    Some(song)
}

fn artwork(row: &Value) -> &str {
    [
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
    .unwrap_or("")
}

fn text(v: &Value) -> String {
    match v["runs"].as_array() {
        Some(runs) => runs.iter().filter_map(|r| r["text"].as_str()).collect(),
        None => first(v).unwrap_or("").to_owned(),
    }
}

fn items(v: &Value) -> &[Value] {
    v.as_array().map_or(&[], Vec::as_slice)
}

fn video_kind(endpoint: &Value) -> Option<&str> {
    endpoint["watchEndpoint"]["watchEndpointMusicSupportedConfigs"]["watchEndpointMusicConfig"]["musicVideoType"].as_str()
}

fn page_kind(endpoint: &Value) -> Option<&str> {
    endpoint["browseEndpoint"]["browseEndpointContextSupportedConfigs"]["browseEndpointContextMusicConfig"]["pageType"].as_str()
}

fn search_metadata(row: &Value, item: &mut Value) {
    let col =
        |n: usize| &row["flexColumns"][n]["musicResponsiveListItemFlexColumnRenderer"]["text"];
    let endpoints = [
        &row["onTap"],
        &row["navigationEndpoint"],
        &col(0)["runs"][0]["navigationEndpoint"],
        &row["title"]["runs"][0]["navigationEndpoint"],
        &row["overlay"]["musicItemThumbnailOverlayRenderer"]["content"]["musicPlayButtonRenderer"]
            ["playNavigationEndpoint"],
        &row["thumbnailOverlay"]["musicItemThumbnailOverlayRenderer"]["content"]["musicPlayButtonRenderer"]
            ["playNavigationEndpoint"],
    ];
    let kind = if item["id"].is_string() {
        endpoints.iter().find_map(|e| video_kind(e))
    } else {
        endpoints.iter().find_map(|e| page_kind(e))
    };
    if let Some(kind) = kind {
        item["kind"] = kind.into();
    }
    let meta = [col(1), col(2), &row["subtitle"], &row["shortBylineText"]];
    for run in meta.iter().flat_map(|v| items(&v["runs"])) {
        let endpoint = &run["navigationEndpoint"];
        let id = endpoint["browseEndpoint"]["browseId"]
            .as_str()
            .unwrap_or("");
        if !id.is_empty() && id.starts_with("UC") && item["artistId"].is_null() {
            item["artistId"] = id.into();
            if let Some(kind) = page_kind(endpoint) {
                item["artistKind"] = kind.into();
            }
        }
        if id.starts_with("MPRE") && item["albumId"].is_null() {
            item["albumId"] = id.into();
        }
    }
    let counts = meta.iter().map(|v| text(v)).collect::<Vec<_>>().join(" ");
    if counts.contains("plays") || counts.contains("views") || counts.contains("play") {
        item["popularity"] = counts.into();
    }
}

fn entry(row: &Value) -> Option<Value> {
    if let Some(mut song) = track(row) {
        search_metadata(row, &mut song);
        return Some(song);
    }
    let col =
        |n: usize| &row["flexColumns"][n]["musicResponsiveListItemFlexColumnRenderer"]["text"];
    let mut title = text(&row["title"]);
    if title.is_empty() {
        title = text(col(0));
    }
    if title.trim().is_empty() {
        return None;
    }
    let mut subtitle = text(&row["subtitle"]);
    if subtitle.is_empty() {
        subtitle = text(col(1));
    }
    for nav in [
        &row["navigationEndpoint"],
        &row["onTap"],
        &row["title"]["runs"][0]["navigationEndpoint"],
    ] {
        let id = nav["browseEndpoint"]["browseId"]
            .as_str()
            .map(str::to_owned)
            .or_else(|| {
                nav["watchPlaylistEndpoint"]["playlistId"]
                    .as_str()
                    .map(|p| format!("VL{p}"))
            });
        if let Some(id) = id.filter(|s| crate::player::valid_browse_id(s)) {
            let mut item =
                json!({"browseId":id, "title":title, "artist":subtitle,"art":artwork(row)});
            search_metadata(row, &mut item);
            return Some(item);
        }
    }
    None
}

fn entries(rows: &Value) -> Vec<Value> {
    items(rows)
        .iter()
        .filter_map(|item| {
            [
                "musicResponsiveListItemRenderer",
                "musicTwoRowItemRenderer",
                "playlistPanelVideoRenderer",
            ]
            .into_iter()
            .find_map(|k| item.get(k).and_then(entry))
        })
        .collect()
}

fn continuation(section: &Value) -> Option<&str> {
    section["continuations"][0]["nextContinuationData"]["continuation"]
        .as_str()
        .or_else(|| {
            items(&section["contents"]).last()?["continuationItemRenderer"]["continuationEndpoint"]
                ["continuationCommand"]["token"]
                .as_str()
        })
}

// Preserve the service's ordering and keep browse targets separate from playable IDs.
pub fn sections(page: Value) -> Value {
    let root = &page["contents"];
    let next = &page["continuationContents"];
    let sec = [
        &root["singleColumnBrowseResultsRenderer"]["tabs"][0]["tabRenderer"]["content"]["sectionListRenderer"],
        &root["tabbedSearchResultsRenderer"]["tabs"][0]["tabRenderer"]["content"]["sectionListRenderer"],
        &root["twoColumnBrowseResultsRenderer"]["secondaryContents"]["sectionListRenderer"],
        &next["sectionListContinuation"], &next["musicShelfContinuation"],
        &next["musicPlaylistShelfContinuation"]
    ].into_iter().find(|s| s["contents"].is_array()).unwrap_or(&Value::Null);
    let chips: Vec<_> = items(&sec["header"]["chipCloudRenderer"]["chips"])
        .iter()
        .filter_map(|c| {
            let chip = &c["chipCloudChipRenderer"];
            let selected = chip["isSelected"] == true;
            let endpoint = if selected {
                &chip["onDeselectedCommand"]
            } else {
                &chip["navigationEndpoint"]
            };
            let params = endpoint["browseEndpoint"]["params"].as_str().unwrap_or("");
            let label = text(&chip["text"]);
            (!label.is_empty() && (selected || !params.is_empty()))
                .then(|| json!({"title":label,"params":params,"selected":selected}))
        })
        .collect();
    let mut shelves = Vec::new();
    let mut rows = Vec::new();
    let mut more = continuation(sec);
    for section in items(&sec["contents"]) {
        if let Some(item) = section.get("itemSectionRenderer") {
            rows.extend(entries(&item["contents"]));
            continue;
        }
        let Some(shelf) = [
            "musicCarouselShelfRenderer",
            "musicShelfRenderer",
            "musicPlaylistShelfRenderer",
            "musicCardShelfRenderer",
            "gridRenderer",
        ]
        .iter()
        .find_map(|k| section.get(*k)) else {
            continue;
        };
        let header = &shelf["header"]["musicCarouselShelfBasicHeaderRenderer"];
        let carousel = !header.is_null();
        let mut title = text(if carousel {
            &header["title"]
        } else {
            &shelf["title"]
        });
        let mut list = entries(&shelf["contents"]);
        if section.get("musicCardShelfRenderer").is_some()
            && let Some(mut lead) = entry(shelf)
        {
            // The songs under an artist's top result may only list a type and duration.
            if lead["browseId"]
                .as_str()
                .is_some_and(|id| id.starts_with("UC"))
            {
                for (item, row) in list.iter_mut().zip(items(&shelf["contents"])) {
                    let meta = &row["musicResponsiveListItemRenderer"]["flexColumns"][1]["musicResponsiveListItemFlexColumnRenderer"]
                        ["text"]["runs"];
                    if item["id"].is_string()
                        && items(meta).len() == 3
                        && meta[2]["text"].as_str().is_some_and(|s| s.contains(':'))
                        && meta[0]["navigationEndpoint"].is_null()
                    {
                        item["artist"] = lead["title"].clone();
                    }
                }
            }
            lead["topResult"] = true.into();
            list.insert(0, lead);
            title.clear();
        }
        if list.is_empty() {
            list = entries(&shelf["items"]);
        }
        if !list.is_empty() {
            let columns =
                if carousel && !shelf["contents"][0]["musicResponsiveListItemRenderer"].is_null() {
                    shelf["numItemsPerColumn"]
                        .as_str()
                        .and_then(|s| s.parse::<usize>().ok())
                        .unwrap_or(4)
                        .clamp(1, 5)
                } else {
                    0
                };
            shelves.push(json!({"title":title,"carousel":carousel,"rows":columns,"items":list}));
            if !carousel {
                more = continuation(shelf).or(more);
            }
        }
    }
    rows.extend(entries(&sec["contents"]));
    for action in items(&page["onResponseReceivedActions"]) {
        let list = &action["appendContinuationItemsAction"]["continuationItems"];
        rows.extend(entries(list));
        if let Some(last) = items(list).last() {
            more = last["continuationItemRenderer"]["continuationEndpoint"]["continuationCommand"]
                ["token"]
                .as_str()
                .or(more);
        }
    }
    if !rows.is_empty() {
        shelves.push(json!({"title":"","items":rows}));
    }
    let context = &page["responseContext"];
    let signed = context["mainAppWebResponseContext"]["loggedOut"]
        .as_bool()
        .map(|v| !v)
        .unwrap_or_else(|| {
            items(&context["serviceTrackingParams"])
                .iter()
                .flat_map(|g| items(&g["params"]))
                .any(|p| {
                    p["key"] == "logged_in" && matches!(p["value"].as_str(), Some("1" | "true"))
                })
        });
    let suggestions: Vec<_> = items(root)
        .iter()
        .flat_map(|s| items(&s["searchSuggestionsSectionRenderer"]["contents"]))
        .filter_map(|i| {
            i["searchSuggestionRenderer"]["navigationEndpoint"]["searchEndpoint"]["query"].as_str()
        })
        .take(7)
        .collect();
    let header = [
        &root["twoColumnBrowseResultsRenderer"]["tabs"][0]["tabRenderer"]["content"]["sectionListRenderer"]["contents"][0]["musicResponsiveHeaderRenderer"],
        &root["twoColumnBrowseResultsRenderer"]["tabs"][0]["tabRenderer"]["content"]["sectionListRenderer"]["contents"][0]["musicDetailHeaderRenderer"],
        &root["singleColumnBrowseResultsRenderer"]["tabs"][0]["tabRenderer"]["content"]["sectionListRenderer"]["contents"][0]["musicResponsiveHeaderRenderer"],
        &root["singleColumnBrowseResultsRenderer"]["tabs"][0]["tabRenderer"]["content"]["sectionListRenderer"]["contents"][0]["musicDetailHeaderRenderer"],
    ].into_iter().find(|h| h.is_object());
    let artist = header
        .map(|h| text(&h["straplineTextOne"]))
        .unwrap_or_default();
    json!({"chips":chips,"shelves":shelves,"continuation":more.unwrap_or(""),"signed":signed,"suggestions":suggestions,"artist":artist})
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn search_keeps_the_official_top_song_and_its_catalog_metadata() {
        let lead = json!({
            "title":{"runs":[{"text":"Glimpse of Us"}]},
            "subtitle":{"runs":[{"text":"Song"},{"text":" • "},{"text":"Joji","navigationEndpoint":{"browseEndpoint":{"browseId":"UCartist","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}}}}]},
            "onTap":{"watchEndpoint":{"videoId":"nx6EPle_ZrE","watchEndpointMusicSupportedConfigs":{"watchEndpointMusicConfig":{"musicVideoType":"MUSIC_VIDEO_TYPE_ATV"}}}},
            "contents":[{"musicResponsiveListItemRenderer":{"title":{"simpleText":"Reupload"},"playlistItemData":{"videoId":"12345678901"},"navigationEndpoint":{"watchEndpoint":{"videoId":"12345678901","watchEndpointMusicSupportedConfigs":{"watchEndpointMusicConfig":{"musicVideoType":"MUSIC_VIDEO_TYPE_UGC"}}}}}}]
        });
        let result = sections(
            json!({"contents":{"tabbedSearchResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{"musicCardShelfRenderer":lead}]}}}}]}}}),
        );
        let entries = &result["shelves"][0]["items"];
        assert_eq!(entries[0]["title"], "Glimpse of Us");
        assert_eq!(entries[0]["artist"], "Joji");
        assert_eq!(entries[0]["kind"], "MUSIC_VIDEO_TYPE_ATV");
        assert_eq!(entries[0]["artistId"], "UCartist");
        assert_eq!(entries[0]["topResult"], true);
        assert_eq!(entries[1]["kind"], "MUSIC_VIDEO_TYPE_UGC");
    }
    #[test]
    fn preserves_home_filters_cards_and_session_status() {
        let chip = json!({"chipCloudChipRenderer":{"text":{"simpleText":"Relax"},"navigationEndpoint":{"browseEndpoint":{"params":"abc"}}}});
        let card = json!({"musicTwoRowItemRenderer":{"navigationEndpoint":{"watchPlaylistEndpoint":{"playlistId":"PLmix"}},"title":{"simpleText":"Mix"}}});
        let song = json!({"musicTwoRowItemRenderer":{"title":{"simpleText":"Song"},"navigationEndpoint":{"watchEndpoint":{"videoId":"12345678901"}}}});
        let shelf = json!({"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"For "},{"text":"you"}]}}},"contents":[card,song]}});
        let section = json!({"header":{"chipCloudRenderer":{"chips":[chip]}},"contents":[shelf],"continuations":[{"nextContinuationData":{"continuation":"next"}}]});
        let mut page = json!({"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":section}}}]}}});
        let home = sections(page.clone());
        assert_eq!(home["signed"], false);
        assert_eq!(home["chips"][0]["params"], "abc");
        assert_eq!(home["continuation"], "next");
        assert_eq!(home["shelves"][0]["title"], "For you");
        assert_eq!(home["shelves"][0]["items"][0]["browseId"], "VLPLmix");
        assert_eq!(home["shelves"][0]["items"][1]["id"], "12345678901");
        page["responseContext"] =
            json!({"serviceTrackingParams":[{"params":[{"key":"logged_in","value":"1"}]}]});
        assert_eq!(sections(page)["signed"], true);
    }
    #[test]
    fn preserves_playlist_order_including_repeats() {
        let song = json!({"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"abcdefghijk"},"title":{"simpleText":"Track"}}});
        let page = sections(
            json!({"continuationContents":{"musicPlaylistShelfContinuation":{"contents":[song,song]}}}),
        );
        assert_eq!(items(&page["shelves"][0]["items"]).len(), 2);
        let lookup = crate::player::request("lookup:artists:a:b", "{}").unwrap();
        assert_eq!(lookup["body"]["query"], "a:b");
        assert!(crate::player::request("collection:../path", "{}").is_none());
    }
    #[test]
    fn keeps_the_album_header_artist_and_builds_discography_requests() {
        let page = sections(json!({"contents":{"twoColumnBrowseResultsRenderer":{
            "tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{
                "musicResponsiveHeaderRenderer":{"straplineTextOne":{"runs":[{"text":"Joji"}]}}
            }]}}}}],
            "secondaryContents":{"sectionListRenderer":{"contents":[]}}
        }}}));
        assert_eq!(page["artist"], "Joji");
        let discography = crate::player::request("discography:MPADUCartist", "{}").unwrap();
        assert_eq!(discography["body"]["params"], "ggMIegYIARoCAQI%3D");
    }
    #[test]
    fn keeps_shelf_order_and_skips_albums_duplicates_and_bad_ids() {
        let song = json!({"musicResponsiveListItemRenderer":{
            "playlistItemData":{"videoId":"12345678901"},
            "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"夏"}]}}},
                {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Song"},{"text":"Rae","navigationEndpoint":{"browseEndpoint":{"browseId":"UC1"}}}]}}}],
            "onTap":{"watchEndpoint":{"watchEndpointMusicSupportedConfigs":{"watchEndpointMusicConfig":{"musicVideoType":"MUSIC_VIDEO_TYPE_ATV"}}}},
            "thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"https://example.org/s","width":60},{"url":"https://example.org/m","width":300}]}}}
        }});
        let items = tracks(
            json!({"contents":[song,song,{"musicTwoRowItemRenderer":{"title":{"simpleText":"Album"}}},
            {"playlistPanelVideoRenderer":{"videoId":"bad","title":{"simpleText":"Bad"}}},
            {"musicTwoRowItemRenderer":{"title":{"simpleText":"Two"},"navigationEndpoint":{"watchEndpoint":{"videoId":"a2345678901"}}}}]}),
        );
        assert_eq!(
            items[0],
            json!({"id":"12345678901","title":"夏","artist":"Rae","art":"https://example.org/m","kind":"MUSIC_VIDEO_TYPE_ATV"})
        );
        assert_eq!(items[1]["title"], "Two");
        assert_eq!(items.as_array().unwrap().len(), 2);
    }
}
