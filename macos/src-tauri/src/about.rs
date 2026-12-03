use std::{io::Read, time::Duration};

use serde::Deserialize;

const RELEASES: &str = "https://api.github.com/repos/inchigor/flow-notes/releases";
const PAGE_SIZE: usize = 30;

#[derive(Deserialize)]
struct Release {
    tag_name: String,
    draft: bool,
    prerelease: bool,
}

fn version_parts(value: &str) -> Option<[u32; 3]> {
    let mut result = [0; 3];
    let mut parts = value.split('.');
    for part in &mut result {
        let text = parts.next()?;
        *part = text.parse().ok()?;
        if part.to_string() != text {
            return None;
        }
    }
    parts.next().is_none().then_some(result)
}

fn stable_macos_versions(releases: &[Release]) -> impl Iterator<Item = [u32; 3]> + '_ {
    releases
        .iter()
        .filter(|release| !release.draft && !release.prerelease)
        .filter_map(|release| version_parts(release.tag_name.strip_prefix("macos-v")?))
}

#[tauri::command]
pub fn get_app_version(app: tauri::AppHandle) -> String {
    app.package_info().version.to_string()
}

#[tauri::command]
pub async fn check_for_updates(app: tauri::AppHandle) -> Result<Option<String>, String> {
    let current = get_app_version(app);
    tauri::async_runtime::spawn_blocking(move || {
        let installed = version_parts(&current).ok_or("Unsupported app version")?;
        let client = reqwest::blocking::Client::builder()
            .redirect(reqwest::redirect::Policy::none())
            .timeout(Duration::from_secs(8))
            .user_agent(format!("Flow Notes/{current}"))
            .build()
            .map_err(|error| error.to_string())?;
        let mut latest = installed;
        // The repository publishes independent platform tags in a single release feed.
        for page in 1..=10 {
            let response = client
                .get(RELEASES)
                .query(&[("per_page", PAGE_SIZE), ("page", page)])
                .header("Accept", "application/vnd.github+json")
                .send()
                .map_err(|error| error.to_string())?;
            if !response.status().is_success() {
                return Err("GitHub Releases is unavailable".into());
            }
            let releases: Vec<Release> = serde_json::from_reader(response.take(2 * 1024 * 1024))
                .map_err(|error| error.to_string())?;
            latest = latest.max(stable_macos_versions(&releases).max().unwrap_or(installed));
            if releases.len() < PAGE_SIZE {
                return Ok((latest > installed).then(|| {
                    let [major, minor, patch] = latest;
                    format!("macos-v{major}.{minor}.{patch}")
                }));
            }
        }
        Err("GitHub Releases page limit reached".into())
    })
    .await
    .map_err(|error| error.to_string())?
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn compares_only_stable_versions_for_macos() {
        let releases: Vec<Release> = serde_json::from_value(serde_json::json!([
            {"tag_name":"android-v9.0.0","draft":false,"prerelease":false},
            {"tag_name":"macos-v9.0.0","draft":true,"prerelease":false},
            {"tag_name":"macos-v8.0.0","draft":false,"prerelease":true},
            {"tag_name":"macos-v7.0.0-rc.1","draft":false,"prerelease":false},
            {"tag_name":"macos-v2.10.0","draft":false,"prerelease":false},
            {"tag_name":"macos-v2.9.9","draft":false,"prerelease":false}
        ]))
        .unwrap();
        assert_eq!(stable_macos_versions(&releases).max(), Some([2, 10, 0]));
        assert_eq!(version_parts("2.01.1"), None);
    }
}
