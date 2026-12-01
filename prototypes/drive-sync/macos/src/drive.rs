use std::io::Read;

use reqwest::blocking::{Client, Response};
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::ProbeResult;

const FILES_URL: &str = "https://www.googleapis.com/drive/v3/files";
const UPLOAD_URL: &str = "https://www.googleapis.com/upload/drive/v3/files";

#[derive(Clone, Copy, Debug, Deserialize, Eq, PartialEq, Serialize)]
#[serde(rename_all = "lowercase")]
pub enum Writer {
    Macos,
    Android,
}

impl Writer {
    fn name(self) -> &'static str {
        match self {
            Self::Macos => "macos",
            Self::Android => "android",
        }
    }

    fn text(self) -> &'static str {
        match self {
            Self::Macos => "Synthetic message from macOS",
            Self::Android => "Synthetic reply from Android",
        }
    }
}

#[derive(Debug, Deserialize, Eq, PartialEq, Serialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct Payload {
    version: u8,
    run_id: Uuid,
    writer: Writer,
    text: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct FileList {
    files: Vec<FileMeta>,
    next_page_token: Option<String>,
}

#[derive(Deserialize)]
struct FileMeta {
    id: String,
    name: String,
}

pub struct Drive<'a> {
    http: &'a Client,
    token: &'a str,
    run_id: Uuid,
}

impl<'a> Drive<'a> {
    pub fn new(http: &'a Client, token: &'a str, run_id: Uuid) -> Self {
        Self {
            http,
            token,
            run_id,
        }
    }

    pub fn create(&self, writer: Writer) -> ProbeResult<()> {
        let name = self.name(writer);
        let boundary = format!("probe-{}", Uuid::new_v4());
        let body = multipart(&boundary, &name, &payload(self.run_id, writer))?;
        let response = self
            .http
            .post(UPLOAD_URL)
            .query(&[("uploadType", "multipart"), ("fields", "id,name")])
            .header(
                "Content-Type",
                format!("multipart/related; boundary={boundary}"),
            )
            .bearer_auth(self.token)
            .body(body)
            .send()
            .map_err(|_| "Drive upload network failure")?;
        let created: FileMeta = checked(response, "upload")?
            .json()
            .map_err(|_| "Unexpected Drive upload response")?;
        check_file(created, &name)?;
        Ok(())
    }

    pub fn verify(&self, writer: Writer) -> ProbeResult<bool> {
        let Some(id) = self.find(writer)? else {
            return Ok(false);
        };
        self.verify_by_id(&id, writer)?;
        Ok(true)
    }

    pub fn cleanup(&self) -> ProbeResult<()> {
        for writer in [Writer::Macos, Writer::Android] {
            // Validate the synthetic payload before any permanent Drive deletion.
            if let Some(id) = self.find(writer)? {
                self.verify_by_id(&id, writer)?;
                let response = self
                    .http
                    .delete(format!("{FILES_URL}/{id}"))
                    .bearer_auth(self.token)
                    .send()
                    .map_err(|_| "Drive cleanup network failure")?;
                checked(response, "cleanup")?;
            }
        }
        println!("Probe files for {} removed or already absent.", self.run_id);
        Ok(())
    }

    fn verify_by_id(&self, id: &str, writer: Writer) -> ProbeResult<()> {
        let response = self
            .http
            .get(format!("{FILES_URL}/{id}"))
            .query(&[("alt", "media")])
            .bearer_auth(self.token)
            .send()
            .map_err(|_| "Drive download network failure")?;
        let mut bytes = Vec::new();
        checked(response, "download")?
            .take(4097)
            .read_to_end(&mut bytes)
            .map_err(|_| "Could not read Drive media")?;
        let document: Payload =
            serde_json::from_slice(&bytes).map_err(|_| "Unexpected synthetic payload")?;
        if bytes.len() > 4096 || document != payload(self.run_id, writer) {
            return Err("Synthetic payload did not match".into());
        }
        Ok(())
    }

    fn name(&self, writer: Writer) -> String {
        format!("sync-probe-{}-{}.json", self.run_id, writer.name())
    }

    fn find(&self, writer: Writer) -> ProbeResult<Option<String>> {
        let name = self.name(writer);
        let query = format!("name = '{name}' and trashed = false");
        let response = self
            .http
            .get(FILES_URL)
            .query(&[
                ("spaces", "appDataFolder"),
                ("q", query.as_str()),
                ("fields", "nextPageToken,files(id,name)"),
                ("pageSize", "10"),
            ])
            .bearer_auth(self.token)
            .send()
            .map_err(|_| "Drive list network failure")?;
        let list: FileList = checked(response, "list")?
            .json()
            .map_err(|_| "Unexpected Drive list response")?;
        if list.next_page_token.is_some() || list.files.len() > 1 {
            return Err("Probe file name is ambiguous".into());
        }
        list.files
            .into_iter()
            .next()
            .map(|file| check_file(file, &name))
            .transpose()
    }
}

fn payload(run_id: Uuid, writer: Writer) -> Payload {
    Payload {
        version: 1,
        run_id,
        writer,
        text: writer.text().into(),
    }
}

fn multipart(boundary: &str, name: &str, document: &Payload) -> ProbeResult<String> {
    let metadata = serde_json::json!({"name": name, "parents": ["appDataFolder"]});
    let data = serde_json::to_string(document).map_err(|_| "Could not encode synthetic payload")?;
    Ok(format!(
        "--{boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n{metadata}\r\n--{boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n{data}\r\n--{boundary}--\r\n"
    ))
}

fn checked(response: Response, action: &str) -> ProbeResult<Response> {
    if !response.status().is_success() {
        return Err(format!(
            "Drive {action} HTTP {}",
            response.status().as_u16()
        ));
    }
    Ok(response)
}

fn check_file(file: FileMeta, name: &str) -> ProbeResult<String> {
    if file.name != name
        || file.id.is_empty()
        || file.id.len() > 256
        || !file
            .id
            .bytes()
            .all(|byte| byte.is_ascii_alphanumeric() || byte == b'-' || byte == b'_')
    {
        return Err("Unexpected Drive file metadata".into());
    }
    Ok(file.id)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn both_platform_payloads_match_shared_fixtures() {
        for (writer, fixture) in [
            (Writer::Macos, include_str!("../../fixtures/macos.json")),
            (Writer::Android, include_str!("../../fixtures/android.json")),
        ] {
            let expected: Payload = serde_json::from_str(fixture).unwrap();
            assert_eq!(expected, payload(expected.run_id, writer));
            let body = multipart("probe-test", "example.json", &expected).unwrap();
            assert!(body.contains(r#""parents":["appDataFolder"]"#));
            assert!(body.contains(&serde_json::to_string(&expected).unwrap()));
            assert!(body.ends_with("--probe-test--\r\n"));
        }
    }

    #[test]
    fn rejects_other_files_and_path_like_ids() {
        for (id, name) in [
            ("../data", "expected"),
            ("safe-id", "other"),
            ("", "expected"),
        ] {
            assert!(check_file(
                FileMeta {
                    id: id.into(),
                    name: name.into()
                },
                "expected"
            )
            .is_err());
        }
        assert!(check_file(
            FileMeta {
                id: "Ab_-2".into(),
                name: "expected".into()
            },
            "expected"
        )
        .is_ok());
    }
}
