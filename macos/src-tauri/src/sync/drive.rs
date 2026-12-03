use std::{collections::HashSet, io::Read, time::Duration};

use reqwest::{
    blocking::{Client, Response},
    header, Url,
};
use serde::Deserialize;

use super::protocol::{random_bytes, valid_id, Result, MAX_DOCUMENT};

const FILES: &str = "https://www.googleapis.com/drive/v3/files";
const MULTIPART_LIMIT: usize = 5_000_000;
const UPLOAD: &str = "https://www.googleapis.com/upload/drive/v3/files";

pub trait Storage {
    fn list(&self, prefix: &str) -> Result<Vec<RemoteFile>>;
    fn download(&self, file: &RemoteFile) -> Result<Vec<u8>>;
    fn upload(&self, name: &str, data: &[u8]) -> Result<String>;
}

#[derive(Deserialize)]
pub struct RemoteFile {
    pub id: String,
    pub name: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct FileList {
    #[serde(default)]
    files: Vec<RemoteFile>,
    next_page_token: Option<String>,
}

pub struct Drive {
    http: Client,
    token: String,
}

pub fn https_client() -> Result<Client> {
    Client::builder()
        .timeout(Duration::from_secs(30))
        .connect_timeout(Duration::from_secs(10))
        .https_only(true)
        .redirect(reqwest::redirect::Policy::none())
        .build()
        .map_err(|_| "Could not initialize HTTPS".into())
}

impl Drive {
    pub fn new(http: Client, token: String) -> Self {
        Self { http, token }
    }

    fn upload_large(&self, metadata: &serde_json::Value, data: &[u8]) -> Result<Response> {
        let start = response(
            self.http
                .post(UPLOAD)
                .bearer_auth(&self.token)
                .query(&[("uploadType", "resumable"), ("fields", "id,name")])
                .header("X-Upload-Content-Type", "application/octet-stream")
                .header("X-Upload-Content-Length", data.len())
                .json(metadata)
                .send(),
            "start upload",
        )?;
        let location = start
            .headers()
            .get(header::LOCATION)
            .and_then(|value| value.to_str().ok())
            .and_then(|value| Url::parse(value).ok())
            .filter(valid_upload_session)
            .ok_or("Invalid Drive upload session")?;
        // If this PUT fails, the journal retains the revision. The next sync
        // checks Drive for an already completed object before attempting another upload.
        response(
            self.http
                .put(location)
                .bearer_auth(&self.token)
                .header(header::CONTENT_TYPE, "application/octet-stream")
                .body(data.to_vec())
                .send(),
            "upload",
        )
    }
}

impl Storage for Drive {
    fn list(&self, prefix: &str) -> Result<Vec<RemoteFile>> {
        let q = format!("name contains '{prefix}' and trashed = false");
        let mut files = Vec::new();
        let mut seen_tokens = HashSet::new();
        let mut token = None;
        loop {
            let mut request = self.http.get(FILES).bearer_auth(&self.token).query(&[
                ("spaces", "appDataFolder"),
                ("q", q.as_str()),
                ("fields", "nextPageToken,files(id,name)"),
                ("pageSize", "1000"),
            ]);
            if let Some(page) = &token {
                request = request.query(&[("pageToken", page)]);
            }
            let response = response(request.send(), "list")?;
            let document: FileList = response.json().map_err(|_| "Invalid Drive file list")?;
            for file in document.files {
                if !valid_file_id(&file.id) || !file.name.strip_prefix(prefix).is_some_and(valid_id)
                {
                    return Err("Unexpected file in sync vault".into());
                }
                files.push(file);
            }
            let Some(next) = document.next_page_token.filter(|s| !s.is_empty()) else {
                return Ok(files);
            };
            if !seen_tokens.insert(next.clone()) {
                return Err("Drive repeated a page token".into());
            }
            token = Some(next);
        }
    }

    fn download(&self, file: &RemoteFile) -> Result<Vec<u8>> {
        if !valid_file_id(&file.id) {
            return Err("Invalid Drive identifier".into());
        }
        let request = self
            .http
            .get(format!("{FILES}/{}", file.id))
            .query(&[("alt", "media")])
            .bearer_auth(&self.token)
            .send();
        let limit = if file.name.starts_with("fnb1-") {
            crate::images::MAX_IMAGE
        } else {
            MAX_DOCUMENT
        };
        let mut data = Vec::new();
        response(request, "download")?
            .take((limit + 30) as u64)
            .read_to_end(&mut data)
            .map_err(|_| "Could not read the encrypted Drive file")?;
        if data.len() > limit + 29 {
            return Err("Encrypted Drive file is too large".into());
        }
        Ok(data)
    }

    fn upload(&self, name: &str, data: &[u8]) -> Result<String> {
        let metadata = serde_json::json!({"name": name, "parents": ["appDataFolder"]});
        let is_image = name.starts_with("fnb1-") || name.starts_with("fni1-");
        let uploaded = if is_image && data.len() > MULTIPART_LIMIT {
            self.upload_large(&metadata, data)?
        } else {
            let boundary = format!("flownotes-{}", uuid::Uuid::from_bytes(random_bytes()?));
            let mut body = format!("--{boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n{metadata}\r\n--{boundary}\r\nContent-Type: application/octet-stream\r\n\r\n").into_bytes();
            body.extend_from_slice(data);
            body.extend_from_slice(format!("\r\n--{boundary}--\r\n").as_bytes());
            response(
                self.http
                    .post(UPLOAD)
                    .bearer_auth(&self.token)
                    .query(&[("uploadType", "multipart"), ("fields", "id,name")])
                    .header(
                        header::CONTENT_TYPE,
                        format!("multipart/related; boundary={boundary}"),
                    )
                    .body(body)
                    .send(),
                "upload",
            )?
        };
        let reply: RemoteFile = uploaded
            .json()
            .map_err(|_| "Invalid Drive upload response")?;
        if reply.name != name || !valid_file_id(&reply.id) {
            return Err("Unexpected Drive upload metadata".into());
        }
        Ok(reply.id)
    }
}

fn valid_upload_session(url: &Url) -> bool {
    url.scheme() == "https"
        && url.host_str() == Some("www.googleapis.com")
        && url.port_or_known_default() == Some(443)
        && url.username().is_empty()
        && url.password().is_none()
        && url.fragment().is_none()
        && url.path() == "/upload/drive/v3/files"
        && url
            .query_pairs()
            .any(|(name, value)| name == "upload_id" && !value.is_empty())
}

fn valid_file_id(id: &str) -> bool {
    !id.is_empty()
        && id.len() <= 256
        && id
            .bytes()
            .all(|c| c.is_ascii_alphanumeric() || c == b'_' || c == b'-')
}

fn response(response: reqwest::Result<Response>, action: &str) -> Result<Response> {
    let response =
        response.map_err(|_| format!("Google Drive {action} could not reach the network"))?;
    if response.status().is_success() {
        Ok(response)
    } else {
        Err(format!(
            "Google Drive {action} failed (HTTP {})",
            response.status().as_u16()
        ))
    }
}
