use std::{collections::HashMap, sync::OnceLock};

static TRANSLATIONS: OnceLock<HashMap<String, String>> = OnceLock::new();
const DICTIONARY: &str = include_str!("../../public/translations.js");

pub fn text<'a>(language: &str, key: &'a str) -> &'a str {
    if language != "ru" {
        return key;
    }
    TRANSLATIONS
        .get_or_init(|| {
            serde_json::from_str(
                DICTIONARY
                    .trim()
                    .strip_prefix("globalThis.flowRussian = ")
                    .and_then(|json| json.strip_suffix(';'))
                    .expect("translation dictionary wrapper"),
            )
            .expect("valid translation dictionary")
        })
        .get(key)
        .map(String::as_str)
        .unwrap_or(key)
}

pub fn system_language() -> &'static str {
    #[cfg(target_os = "macos")]
    if let Ok(result) = std::process::Command::new("/usr/bin/defaults")
        .args(["read", "-g", "AppleLanguages"])
        .output()
    {
        if result.status.success() {
            if let Some(first) = String::from_utf8_lossy(&result.stdout)
                .lines()
                .map(|line| line.trim().trim_matches(|ch| matches!(ch, '"' | ',')))
                .find(|line| !line.is_empty() && *line != "(" && *line != ")")
            {
                return if first.split(['-', '_']).next() == Some("ru") {
                    "ru"
                } else {
                    "en"
                };
            }
        }
    }
    "en"
}

#[cfg(test)]
mod tests {
    #[test]
    fn native_ui_uses_the_shared_dictionary() {
        assert_eq!(super::text("ru", "Settings…"), "Настройки…");
        assert_eq!(super::text("en", "Settings…"), "Settings…");
        assert_eq!(
            super::text("ru", "Flow Notes Reminder"),
            "Напоминание Flow Notes"
        );
    }
}
