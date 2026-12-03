use aes_gcm::{
    aead::{Aead, Payload},
    Aes256Gcm, KeyInit, Nonce,
};
use base64::{engine::general_purpose::URL_SAFE_NO_PAD, Engine};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

use crate::images::{self, MAX_IMAGE};

pub const MAX_DOCUMENT: usize = 8 * 1024 * 1024;
const VAULT_DOMAIN: &[u8] = b"Flow Notes sync vault v1:";
const KEY_DOMAIN: &[u8] = b"Flow Notes sync encryption v1:";
const CONFLICT_DOMAIN: &[u8] = b"Flow Notes sync conflict v1:";

pub type Result<T> = std::result::Result<T, String>;

#[derive(Clone, Debug, Deserialize, Eq, PartialEq, Serialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct NoteData {
    pub text: String,
    pub created_ms: i64,
    pub updated_ms: i64,
    pub favorite: bool,
    pub remind_ms: Option<i64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub image: Option<String>,
}

#[derive(Clone, Debug, Deserialize, Eq, PartialEq, Serialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Operation {
    pub version: u8,
    pub id: String,
    pub note_id: String,
    pub parents: Vec<String>,
    pub note: Option<NoteData>,
}

pub struct Vault {
    seed: [u8; 32],
    pub id: String,
}

impl Vault {
    pub fn new() -> Result<Self> {
        Self::from_seed(random_bytes()?)
    }

    pub fn parse(recovery_key: &str) -> Result<Self> {
        let value = recovery_key
            .trim()
            .strip_prefix("fn1-")
            .ok_or("Invalid recovery key")?;
        let seed = URL_SAFE_NO_PAD
            .decode(value)
            .map_err(|_| "Invalid recovery key")?;
        let seed = seed.try_into().map_err(|_| "Invalid recovery key")?;
        Self::from_seed(seed)
    }

    fn from_seed(seed: [u8; 32]) -> Result<Self> {
        Ok(Self {
            id: hex(&hash(VAULT_DOMAIN, &seed)[..16]),
            seed,
        })
    }

    pub fn recovery_key(&self) -> String {
        format!("fn1-{}", URL_SAFE_NO_PAD.encode(self.seed))
    }

    pub fn prefix(&self) -> String {
        format!("fn1-{}-", self.id)
    }

    pub fn image_prefix(&self) -> String {
        format!("fni1-{}-", self.id)
    }

    pub fn blob_prefix(&self) -> String {
        format!("fnb1-{}-", self.id)
    }

    pub fn operation_name(&self, op: &Operation) -> String {
        let prefix = if op.version == 2 { self.image_prefix() } else { self.prefix() };
        format!("{prefix}{}", op.id)
    }

    pub fn blob_name(&self, image: &str) -> String {
        let mut data = self.seed.to_vec();
        data.extend_from_slice(image.as_bytes());
        format!("{}{}", self.blob_prefix(), hex(&hash(b"Flow Notes sync image name v1:", &data)[..16]))
    }

    pub fn encrypt_image(&self, image: &str, data: &[u8]) -> Result<Vec<u8>> {
        if data.is_empty() || data.len() > MAX_IMAGE || images::digest(data) != image {
            return Err("Invalid image data".into());
        }
        self.seal(&self.blob_name(image), data, random_bytes()?)
    }

    pub fn decrypt_image(&self, image: &str, name: &str, document: &[u8]) -> Result<Vec<u8>> {
        if !images::valid_id(image) || name != self.blob_name(image) {
            return Err("Invalid encrypted image filename".into());
        }
        let bytes = self.open(name, document, MAX_IMAGE)?;
        if bytes.is_empty() || images::digest(&bytes) != image {
            return Err("Invalid image data".into());
        }
        Ok(bytes)
    }

    pub fn marker(&self) -> Operation {
        Operation {
            version: 1,
            id: hex(&hash(b"Flow Notes sync marker v1:", self.id.as_bytes())[..16]),
            note_id: format!("sync-vault-marker-{}", self.id),
            parents: Vec::new(),
            note: None,
        }
    }

    pub fn encrypt(&self, op: &Operation) -> Result<Vec<u8>> {
        self.encrypt_with_nonce(op, random_bytes()?)
    }

    pub(super) fn encrypt_with_nonce(&self, op: &Operation, nonce: [u8; 12]) -> Result<Vec<u8>> {
        op.validate()?;
        let plaintext = serde_json::to_vec(op).map_err(|_| "Could not encode a sync operation")?;
        if plaintext.len() > MAX_DOCUMENT {
            return Err("A note is too large to synchronize".into());
        }
        self.seal(&self.operation_name(op), &plaintext, nonce)
    }

    fn seal(&self, name: &str, plaintext: &[u8], nonce: [u8; 12]) -> Result<Vec<u8>> {
        let encryption = Aes256Gcm::new((&hash(KEY_DOMAIN, &self.seed)).into());
        let ciphertext = encryption
            .encrypt(
                Nonce::from_slice(&nonce),
                Payload {
                    msg: plaintext,
                    aad: name.as_bytes(),
                },
            )
            .map_err(|_| "Could not encrypt sync operation")?;
        let mut document = vec![1];
        document.extend(nonce);
        document.extend(ciphertext);
        Ok(document)
    }

    pub fn decrypt(&self, name: &str, document: &[u8]) -> Result<Operation> {
        let plaintext = self.open(name, document, MAX_DOCUMENT)?;
        let op: Operation = serde_json::from_slice(&plaintext).map_err(|_| "Invalid sync JSON")?;
        op.validate()?;
        if self.operation_name(&op) != name {
            return Err("Sync operation ID or version differs from the filename".into());
        }
        Ok(op)
    }

    fn open(&self, name: &str, document: &[u8], limit: usize) -> Result<Vec<u8>> {
        if !(29..=limit + 29).contains(&document.len()) || document[0] != 1 {
            return Err("Unsupported encrypted sync document".into());
        }
        let encryption = Aes256Gcm::new((&hash(KEY_DOMAIN, &self.seed)).into());
        encryption
            .decrypt(
                Nonce::from_slice(&document[1..13]),
                Payload {
                    msg: &document[13..],
                    aad: name.as_bytes(),
                },
            )
            .map_err(|_| "Unable to authenticate a sync document".into())
    }
}

impl Operation {
    pub fn validate(&self) -> Result<()> {
        if !matches!(self.version, 1 | 2)
            || !valid_id(&self.id)
            || self.note_id.is_empty()
            || self.note_id.len() > 1024
            || self.note_id.contains('\0')
            || self
                .parents
                .iter()
                .any(|id| !valid_id(id) || id == &self.id)
            || self.parents.windows(2).any(|pair| pair[0] >= pair[1])
            || self.note.as_ref().is_some_and(|note| {
                (match (&note.image, self.version) {
                    (None, 1) => note.text.trim().is_empty(),
                    (Some(image), 2) => !images::valid_id(image),
                    _ => true,
                }) || !valid_time(note.created_ms)
                    || !valid_time(note.updated_ms)
                    || note.remind_ms.is_some_and(|at| !valid_time(at))
            })
        {
            return Err("Invalid sync operation".into());
        }
        Ok(())
    }

    pub fn conflict_copy(&self) -> Self {
        Self {
            version: self.version,
            id: hex(&hash(CONFLICT_DOMAIN, self.id.as_bytes())[..16]),
            note_id: format!("sync-conflict-{}", self.id),
            parents: Vec::new(),
            note: self.note.clone(),
        }
    }
}

pub fn same_content(left: &NoteData, right: &NoteData) -> bool {
    left.image == right.image && left.text == right.text && left.favorite == right.favorite && left.remind_ms == right.remind_ms
}

pub fn valid_id(value: &str) -> bool {
    value.len() == 32
        && value
            .bytes()
            .all(|c| c.is_ascii_digit() || (b'a'..=b'f').contains(&c))
}

fn valid_time(time: i64) -> bool {
    (-62_135_596_800_000..=253_402_300_799_999).contains(&time)
}

pub fn random_bytes<const N: usize>() -> Result<[u8; N]> {
    let mut buffer = [0; N];
    getrandom::fill(&mut buffer).map_err(|_| "Could not generate cryptographic randomness")?;
    Ok(buffer)
}

fn hash(domain: &[u8], data: &[u8]) -> [u8; 32] {
    let mut hash = Sha256::new();
    hash.update(domain);
    hash.update(data);
    hash.finalize().into()
}

fn hex(data: &[u8]) -> String {
    use std::fmt::Write as _;
    let mut output = String::with_capacity(data.len() * 2);
    for byte in data {
        let _ = write!(output, "{byte:02x}");
    }
    output
}
