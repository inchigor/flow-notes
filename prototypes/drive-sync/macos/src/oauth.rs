use std::fs::File;
use std::io::{BufRead, BufReader, Read, Write};
use std::net::TcpListener;
use std::os::unix::fs::PermissionsExt;
use std::path::Path;
use std::process::{Command, Stdio};
use std::time::{Duration, Instant};

use base64::{engine::general_purpose::URL_SAFE_NO_PAD, Engine};
use reqwest::blocking::Client;
use serde::Deserialize;
use sha2::{Digest, Sha256};
use url::Url;

use crate::{ProbeResult, SCOPE};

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
    scope: String,
}

pub fn authorize(http: &Client) -> ProbeResult<String> {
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
        ("prompt", "select_account"),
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
    println!("Authorize the dedicated test account in the browser.");
    let code = wait_for_code(listener, &state)?;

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
    if token.scope != SCOPE || token.access_token.is_empty() {
        return Err("Google did not return exactly drive.appdata and an access token".into());
    }
    Ok(token.access_token)
}

fn read_config() -> ProbeResult<InstalledClient> {
    let path = std::env::var_os("FLOW_NOTES_PROBE_DESKTOP_JSON")
        .ok_or("Set FLOW_NOTES_PROBE_DESKTOP_JSON to the private Desktop client JSON path")?;
    let path = Path::new(&path);
    if !path.is_absolute() {
        return Err("Use an absolute Desktop JSON path".into());
    }
    let path = path
        .canonicalize()
        .map_err(|_| "Could not locate Desktop JSON")?;
    let root = Path::new(env!("CARGO_MANIFEST_DIR"))
        .ancestors()
        .nth(3)
        .unwrap()
        .canonicalize()
        .map_err(|_| "Could not locate repository root")?;
    if path.starts_with(root) {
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

fn random_value() -> ProbeResult<String> {
    let mut data = [0u8; 32];
    getrandom::fill(&mut data).map_err(|_| "Could not generate OAuth entropy")?;
    Ok(URL_SAFE_NO_PAD.encode(data))
}

fn wait_for_code(listener: TcpListener, state: &str) -> ProbeResult<String> {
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
            (
                "200 OK",
                "Authorization received. Return to the Flow Notes probe.",
            )
        } else {
            (
                "400 Bad Request",
                "OAuth callback rejected. Check the Flow Notes probe.",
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

fn callback_code(line: &str, state: &str) -> Option<ProbeResult<String>> {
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rejects_wrong_or_duplicate_oauth_state() {
        assert!(callback_code(
            "GET /oauth/callback?state=other&code=fake HTTP/1.1",
            "expected"
        )
        .is_none());
        assert!(callback_code(
            "GET /oauth/callback?state=expected&state=expected&code=fake HTTP/1.1",
            "expected"
        )
        .is_none());
        assert_eq!(
            callback_code(
                "GET /oauth/callback?state=expected&code=sample%2Bcode HTTP/1.1",
                "expected"
            ),
            Some(Ok("sample+code".to_owned()))
        );
    }

    #[test]
    fn rejects_duplicate_codes_and_handles_denial() {
        assert!(matches!(
            callback_code(
                "GET /oauth/callback?state=s&code=first&code=second HTTP/1.1",
                "s"
            ),
            Some(Err(_))
        ));
        assert!(matches!(
            callback_code(
                "GET /oauth/callback?state=s&error=access_denied HTTP/1.1",
                "s"
            ),
            Some(Err(_))
        ));
    }
}
