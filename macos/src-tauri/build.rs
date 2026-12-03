fn main() {
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("macos") {
        println!("cargo:rerun-if-changed=src/image_native.m");
        for framework in ["AppKit", "CoreFoundation", "CoreGraphics", "ImageIO"] {
            println!("cargo:rustc-link-lib=framework={framework}");
        }
        cc::Build::new().file("src/image_native.m").compile("flow_notes_image");
    }
    #[cfg(feature = "bundled-desktop-oauth")]
    bundle_desktop_oauth().unwrap_or_else(|error| panic!("{error}"));
    tauri_build::build()
}

#[cfg(feature = "bundled-desktop-oauth")]
fn bundle_desktop_oauth() -> Result<(), &'static str> {
    use std::env;
    use std::fs::{self, File};
    use std::io::Read;
    use std::os::unix::fs::PermissionsExt;
    use std::path::PathBuf;

    const INPUT: &str = "FLOW_NOTES_RELEASE_DESKTOP_JSON";
    println!("cargo:rerun-if-env-changed={INPUT}");
    let path = PathBuf::from(env::var_os(INPUT).ok_or("Set FLOW_NOTES_RELEASE_DESKTOP_JSON")?);
    if !path.is_absolute() {
        return Err("Use an absolute release Desktop JSON path");
    }
    let path = path
        .canonicalize()
        .map_err(|_| "Could not locate release Desktop JSON")?;
    if path
        .ancestors()
        .skip(1)
        .any(|dir| dir.join(".git").exists())
    {
        return Err("Store release Desktop JSON outside the repository");
    }
    let tracked_path = path
        .to_str()
        .filter(|name| !name.contains(['\n', '\r']))
        .ok_or("Use a regular UTF-8 path for release Desktop JSON")?;
    println!("cargo:rerun-if-changed={tracked_path}");

    let metadata = fs::metadata(&path).map_err(|_| "Could not inspect release Desktop JSON")?;
    if !metadata.is_file() || metadata.permissions().mode() & 0o077 != 0 {
        return Err("Release Desktop JSON must be a private regular file (chmod 600)");
    }
    let file = File::open(path).map_err(|_| "Could not open release Desktop JSON")?;
    let config: serde_json::Value = serde_json::from_reader(file.take(16_384))
        .map_err(|_| "Expected Google Desktop app JSON for release")?;
    let installed = &config["installed"];
    let client_id = installed["client_id"]
        .as_str()
        .filter(|value| {
            value
                .strip_suffix(".apps.googleusercontent.com")
                .is_some_and(|id| {
                    !id.is_empty()
                        && id
                            .bytes()
                            .all(|byte| byte.is_ascii_alphanumeric() || byte == b'-')
                })
        })
        .ok_or("Missing valid release Desktop client ID")?;
    let client_secret = installed["client_secret"]
        .as_str()
        .filter(|value| {
            !value.is_empty()
                && value
                    .bytes()
                    .all(|byte| byte.is_ascii_alphanumeric() || matches!(byte, b'-' | b'_'))
        })
        .ok_or("Missing valid release Desktop client parameter")?;

    // A Google Desktop client is public. Include only the two installed-client
    // fields needed for Google's token endpoint, never the source file itself.
    let bundled = serde_json::json!({"installed": {
        "client_id": client_id, "client_secret": client_secret,
    }});
    let output = PathBuf::from(env::var_os("OUT_DIR").ok_or("Cargo OUT_DIR unavailable")?)
        .join("desktop-oauth.json");
    fs::write(output, bundled.to_string()).map_err(|_| "Could not bundle release Desktop OAuth")
}
