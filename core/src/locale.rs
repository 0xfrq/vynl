use serde_json::{Map, Value};

macro_rules! tr {
    ($language:literal) => {
        include_str!(concat!("../../locales/", $language, "/mobile.ftl"))
    };
}

// Mobile uses flat, single-line messages. Missing translations fall back to en-US.
pub fn messages(language: &str) -> Value {
    let mut text = Map::new();
    let extra = if language == "id" { tr!("id") } else { "" };
    for line in tr!("en-US").lines().chain(extra.lines()) {
        if let Some((id, value)) = line.split_once(" = ") {
            text.insert(id.into(), value.into());
        }
    }
    Value::Object(text)
}

#[test]
fn both_locales_have_the_same_unique_keys() {
    let keys = |ftl: &str| {
        let mut ids = std::collections::BTreeSet::new();
        for line in ftl.lines().filter(|s| !s.is_empty()) {
            let (key, text) = line.split_once(" = ").unwrap();
            assert!(ids.insert(key.to_owned()) && !text.trim().is_empty());
        }
        ids
    };
    assert_eq!(keys(tr!("en-US")), keys(tr!("id")));
    assert_eq!(messages("es")["home"], "Home");
}
