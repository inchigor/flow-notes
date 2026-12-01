mod drive;
mod oauth;

use std::io::{self, Write};
use std::process::ExitCode;
use std::time::Duration;

use reqwest::blocking::Client;
use uuid::Uuid;

use drive::{Drive, Writer};

type ProbeResult<T> = Result<T, String>;
const SCOPE: &str = "https://www.googleapis.com/auth/drive.appdata";

fn run() -> ProbeResult<()> {
    let args: Vec<_> = std::env::args().skip(1).collect();
    let (run_id, cleanup_only) = match args.as_slice() {
        [] => (Uuid::new_v4(), false),
        [command, id] if command == "cleanup" => (
            Uuid::parse_str(id)
                .ok()
                .filter(|uuid| uuid.get_version_num() == 4 && uuid.to_string() == *id)
                .ok_or("Expected the canonical UUID printed by the probe")?,
            true,
        ),
        _ => return Err("Usage: flow-notes-drive-probe [cleanup RUN_UUID]".into()),
    };

    let http = Client::builder()
        .timeout(Duration::from_secs(30))
        .redirect(reqwest::redirect::Policy::none())
        .build()
        .map_err(|_| "Could not initialize HTTPS")?;
    let token = oauth::authorize(&http)?;
    let drive = Drive::new(&http, &token, run_id);

    if cleanup_only {
        return drive.cleanup();
    }
    // Print the ID before any write, so an interrupted upload can still be cleaned up.
    println!("Run UUID for cleanup: {run_id}");
    drive.create(Writer::Macos)?;
    if !drive.verify(Writer::Macos)? {
        return Err("Uploaded macOS file is not visible yet. Retry or clean up this UUID.".into());
    }
    println!("macOS upload and read-back: PASS");
    println!("Use {run_id} on Android. Press Enter to check for its reply or type q to stop.");
    let stdin = io::stdin();
    let mut lines = stdin.lines();
    while let Some(line) = lines
        .next()
        .transpose()
        .map_err(|_| "Could not read input")?
    {
        if line.trim() == "q" {
            return Ok(());
        }
        if drive.verify(Writer::Android)? {
            println!("Android → macOS: PASS (synthetic payload verified)");
            print!("Delete the two files for this UUID? [y/N] ");
            io::stdout().flush().map_err(|_| "Could not flush output")?;
            if lines
                .next()
                .transpose()
                .map_err(|_| "Could not read input")?
                .is_some_and(|answer| answer.trim().eq_ignore_ascii_case("y"))
            {
                drive.cleanup()?;
            }
            return Ok(());
        }
        println!("Android reply is not visible yet. Press Enter to retry.");
    }
    Ok(())
}

fn main() -> ExitCode {
    if let Err(message) = run() {
        eprintln!("{message}");
        ExitCode::FAILURE
    } else {
        ExitCode::SUCCESS
    }
}
