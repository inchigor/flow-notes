use aes_gcm::{
    aead::{Aead, Payload},
    Aes256Gcm, KeyInit, Nonce,
};
use base64::{engine::general_purpose::URL_SAFE_NO_PAD, Engine};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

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
        let name = format!("{}{}", self.prefix(), op.id);
        let encryption = Aes256Gcm::new((&hash(KEY_DOMAIN, &self.seed)).into());
        let ciphertext = encryption
            .encrypt(
                Nonce::from_slice(&nonce),
                Payload {
                    msg: &plaintext,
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
        let prefix = self.prefix();
        let id = name
            .strip_prefix(&prefix)
            .filter(|id| valid_id(id))
            .ok_or("Invalid encrypted operation filename")?;
        if !(29..=MAX_DOCUMENT + 29).contains(&document.len()) || document[0] != 1 {
            return Err("Unsupported encrypted sync document".into());
        }
        let encryption = Aes256Gcm::new((&hash(KEY_DOMAIN, &self.seed)).into());
        let plaintext = encryption
            .decrypt(
                Nonce::from_slice(&document[1..13]),
                Payload {
                    msg: &document[13..],
                    aad: name.as_bytes(),
                },
            )
            .map_err(|_| "Unable to authenticate a sync document")?;
        let op: Operation = serde_json::from_slice(&plaintext).map_err(|_| "Invalid sync JSON")?;
        op.validate()?;
        if op.id != id {
            return Err("Sync operation ID differs from the filename".into());
        }
        Ok(op)
    }
}

impl Operation {
    pub fn validate(&self) -> Result<()> {
        if self.version != 1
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
                note.text.trim().is_empty()
                    || !valid_time(note.created_ms)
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
            version: 1,
            id: hex(&hash(CONFLICT_DOMAIN, self.id.as_bytes())[..16]),
            note_id: format!("sync-conflict-{}", self.id),
            parents: Vec::new(),
            note: self.note.clone(),
        }
    }
}

pub fn same_content(left: &NoteData, right: &NoteData) -> bool {
    left.text == right.text && left.favorite == right.favorite && left.remind_ms == right.remind_ms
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
