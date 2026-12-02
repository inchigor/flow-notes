#[cfg(not(feature = "bundled-desktop-oauth"))]
use std::fs::File;
use std::io::{BufRead, BufReader, Read, Write};
use std::net::TcpListener;
#[cfg(not(feature = "bundled-desktop-oauth"))]
use std::os::unix::fs::PermissionsExt;
#[cfg(not(feature = "bundled-desktop-oauth"))]
use std::path::Path;
use std::process::{Command, Stdio};
use std::time::{Duration, Instant};

use base64::{engine::general_purpose::URL_SAFE_NO_PAD, Engine};
use reqwest::blocking::Client;
use serde::Deserialize;
use sha2::{Digest, Sha256};
use url::Url;

use super::protocol::{random_bytes, Result};

const SCOPE: &str = "https://www.googleapis.com/auth/drive.appdata";

#[derive(Deserialize)]
struct DesktopConfig {
    installed: InstalledClient,
}

#[derive(Deserialize)]
struct InstalledClient {
    client_id: String,
    client_secret: String,
}

#[derive(Deserialize)]
struct TokenResponse {
    access_token: String,
    scope: Option<String>,
    refresh_token: Option<String>,
}

pub fn authorize(http: &Client, language: &str) -> Result<(String, String)> {
    let config = read_config()?;
    let verifier = random_value()?;
    let challenge = URL_SAFE_NO_PAD.encode(Sha256::digest(verifier.as_bytes()));
    let state = random_value()?;

    let listener =
        TcpListener::bind(("127.0.0.1", 0)).map_err(|_| "Could not bind OAuth loopback")?;
    let port = listener
        .local_addr()
        .map_err(|_| "Could not get loopback port")?
        .port();
    listener
        .set_nonblocking(true)
        .map_err(|_| "Could not set loopback timeout")?;
    let redirect = format!("http://127.0.0.1:{port}/oauth/callback");

    let mut url = Url::parse("https://accounts.google.com/o/oauth2/v2/auth").unwrap();
    url.query_pairs_mut().extend_pairs([
        ("client_id", config.client_id.as_str()),
        ("redirect_uri", &redirect),
        ("response_type", "code"),
        ("scope", SCOPE),
        ("state", &state),
        ("code_challenge", &challenge),
        ("code_challenge_method", "S256"),
        ("prompt", "consent select_account"),
        ("access_type", "offline"),
    ]);
    let launched = Command::new("/usr/bin/open")
        .arg(url.as_str())
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .status()
        .map_err(|_| "Could not launch the system browser")?;
    if !launched.success() {
        return Err("Could not launch the system browser".into());
    }
    let code = wait_for_code(listener, &state, language)?;

    let response = http
        .post("https://oauth2.googleapis.com/token")
        .form(&[
            ("grant_type", "authorization_code"),
            ("client_id", config.client_id.as_str()),
            ("client_secret", config.client_secret.as_str()),
            ("redirect_uri", &redirect),
            ("code", &code),
            ("code_verifier", &verifier),
        ])
        .send()
        .map_err(|_| "Token exchange network failure")?;
    if !response.status().is_success() {
        return Err(format!(
            "Token exchange HTTP {}",
            response.status().as_u16()
        ));
    }
    let token: TokenResponse = response
        .json()
        .map_err(|_| "Unexpected OAuth token response")?;
    if token.scope.as_deref() != Some(SCOPE) || token.access_token.is_empty() {
        return Err("Google did not return exactly drive.appdata and an access token".into());
    }
    let refresh_token = token
        .refresh_token
        .filter(|token| !token.is_empty())
        .ok_or("Google did not grant offline access")?;
    Ok((token.access_token, refresh_token))
}

pub fn refresh(http: &Client, refresh_token: &str) -> Result<String> {
    let config = read_config()?;
    let response = http
        .post("https://oauth2.googleapis.com/token")
        .form(&[
            ("grant_type", "refresh_token"),
            ("client_id", config.client_id.as_str()),
            ("client_secret", config.client_secret.as_str()),
            ("refresh_token", refresh_token),
        ])
        .send()
        .map_err(|_| "Google authorization could not reach the network")?;
    if !response.status().is_success() {
        return Err(if matches!(response.status().as_u16(), 400 | 401) {
            "Google access expired. Reconnect in Sync settings."
        } else {
            "Google access could not be refreshed"
        }
        .into());
    }
    let token: TokenResponse = response
        .json()
        .map_err(|_| "Unexpected OAuth token response")?;
    if token.scope.as_deref().is_some_and(|scope| scope != SCOPE) || token.access_token.is_empty() {
        return Err("Unexpected Google access scope".into());
    }
    Ok(token.access_token)
}

#[cfg(feature = "bundled-desktop-oauth")]
fn read_config() -> Result<InstalledClient> {
    let data = include_str!(concat!(env!("OUT_DIR"), "/desktop-oauth.json"));
    let config: DesktopConfig =
        serde_json::from_str(data).map_err(|_| "Desktop OAuth client credentials are missing or invalid")?;
    Ok(config.installed)
}

#[cfg(not(feature = "bundled-desktop-oauth"))]
fn read_config() -> Result<InstalledClient> {
    let path = std::env::var_os("FLOW_NOTES_SYNC_DESKTOP_JSON")
        .map(std::path::PathBuf::from)
        .or_else(|| {
            std::env::var_os("HOME")
                .map(|home| Path::new(&home).join(".config/flow-notes-sync/desktop.json"))
        })
        .ok_or("Configure the local Google Desktop client JSON")?;
    if !path.is_absolute() {
        return Err("Use an absolute Desktop JSON path".into());
    }
    let path = path
        .canonicalize()
        .map_err(|_| "Could not locate Desktop JSON")?;
    if path
        .ancestors()
        .skip(1)
        .any(|directory| directory.join(".git").exists())
    {
        return Err("Store Desktop JSON outside the repository".into());
    }
    let file = File::open(path).map_err(|_| "Could not open Desktop JSON")?;
    let metadata = file
        .metadata()
        .map_err(|_| "Could not inspect Desktop JSON permissions")?;
    if !metadata.is_file() || metadata.permissions().mode() & 0o077 != 0 {
        return Err("Desktop JSON must be a private regular file (chmod 600)".into());
    }
    let config: DesktopConfig = serde_json::from_reader(file.take(16_384))
        .map_err(|_| "Expected Google Desktop app JSON")?;
    if !config
        .installed
        .client_id
        .ends_with(".apps.googleusercontent.com")
        || config.installed.client_secret.is_empty()
    {
        return Err("Desktop OAuth client credentials are missing or invalid".into());
    }
    Ok(config.installed)
}

fn random_value() -> Result<String> {
    Ok(URL_SAFE_NO_PAD.encode(random_bytes::<32>()?))
}

fn wait_for_code(listener: TcpListener, state: &str, language: &str) -> Result<String> {
    let deadline = Instant::now() + Duration::from_secs(180);
    while Instant::now() < deadline {
        let (mut stream, _) = match listener.accept() {
            Ok(connection) => connection,
            Err(error) if error.kind() == std::io::ErrorKind::WouldBlock => {
                std::thread::sleep(Duration::from_millis(100));
                continue;
            }
            Err(_) => return Err("OAuth loopback accept failed".into()),
        };
        let timeout = Some(Duration::from_secs(2));
        if stream.set_read_timeout(timeout).is_err() || stream.set_write_timeout(timeout).is_err() {
            continue;
        }
        let mut request = BufReader::new(&stream).take(8192);
        let mut line = String::new();
        if request.read_line(&mut line).is_err() {
            continue;
        }
        let callback = callback_code(&line, state);
        loop {
            line.clear();
            match request.read_line(&mut line) {
                Ok(0) | Err(_) => break,
                Ok(_) if line == "\r\n" || line == "\n" => break,
                Ok(_) => {}
            }
        }
        let (status, message) = if matches!(callback, Some(Ok(_))) {
            ("200 OK", crate::i18n::text(language, "Authorization received. Return to Flow Notes."))
        } else {
            (
                "400 Bad Request",
                crate::i18n::text(language, "OAuth callback rejected. Check Flow Notes."),
            )
        };
        let _ = write!(
            stream,
            "HTTP/1.1 {status}\r\nContent-Type: text/plain; charset=utf-8\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\nContent-Length: {}\r\n\r\n{message}",
            message.len()
        );
        if let Some(result) = callback {
            return result;
        }
    }
    Err("Timed out waiting for the browser OAuth callback".into())
}

fn callback_code(line: &str, state: &str) -> Option<Result<String>> {
    let mut parts = line.split_whitespace();
    if parts.next()? != "GET" {
        return None;
    }
    let target = parts.next()?.strip_prefix("/oauth/callback?")?;
    let pairs: Vec<_> = url::form_urlencoded::parse(target.as_bytes()).collect();
    let mut states = pairs.iter().filter(|(key, _)| key == "state");
    if states.next().map(|(_, value)| value.as_ref()) != Some(state) || states.next().is_some() {
        return None;
    }
    if pairs.iter().any(|(key, _)| key == "error") {
        return Some(Err("OAuth authorization was declined or blocked".into()));
    }
    let mut codes = pairs.iter().filter(|(key, _)| key == "code");
    let code = codes.next().map(|(_, value)| value.as_ref());
    Some(match code {
        Some(code) if !code.is_empty() && codes.next().is_none() => Ok(code.to_owned()),
        _ => Err("Invalid OAuth callback parameters".into()),
    })
}

#[cfg(all(test, feature = "bundled-desktop-oauth"))]
#[test]
fn release_oauth_uses_bundled_desktop_client() {
    let client = read_config().expect("Release OAuth must work without a runtime JSON");
    assert!(client.client_id.ends_with(".apps.googleusercontent.com"));
    assert!(!client.client_secret.is_empty());
}
