//! Pi's append-only file is a tree, not a chronological conversation.
//! Only the live extension can identify its active leaf after /tree navigation.

use super::*;
#[cfg(test)]
use std::io::Cursor;
use std::io::{BufRead, BufReader};

// Bound a single record and the transient branch index, not the whole file.
const MAX_RECORD_BYTES: u64 = 8 * 1024 * 1024;
const MAX_ENTRIES: usize = 200_000;

pub(super) fn read(
    source: &Source,
    before: Option<u64>,
    previous: Option<&str>,
) -> Result<Value, ApiError> {
    let cursor = source.pi_reader.as_ref().ok_or_else(|| {
        ApiError::new("pi_reader_unavailable", "restart Pi with the current Pebrel extension")
    })?;
    match &source.location {
        Location::Local(context) if context.wsl_distribution().is_none() => {},
        _ => {
            return Err(ApiError::new(
                "pi_reader_local_only",
                "Pi desktop reading requires a native local pane",
            ));
        },
    }
    let file = File::open(&source.path).map_err(io_failure)?;
    let metadata = file.metadata().map_err(io_failure)?;
    if !metadata.is_file() {
        return Err(io_failure("not a file"));
    }
    let end = before.unwrap_or(metadata.len());
    if end > metadata.len() {
        return Err(changed());
    }
    let mut hash = Sha256::new();
    hash.update(format!("{}:{:?}", metadata.len(), metadata.modified().ok()).as_bytes());
    hash.update(cursor.branch.as_bytes());
    hash.update(serde_json::to_vec(&cursor.leaf).map_err(io_failure)?);
    hash.update(end.to_le_bytes());
    let revision = hash.finalize().iter().map(|byte| format!("{byte:02x}")).collect::<String>();
    if previous == Some(revision.as_str()) {
        return Ok(json!({"revision":revision, "unchanged":true}));
    }
    let mut reader = BufReader::new(file);
    let (messages, next, truncated) =
        project_reader(&mut reader, &source.identity, cursor.leaf.as_deref(), end)?;
    let after = reader.get_ref().metadata().map_err(io_failure)?;
    if after.len() != metadata.len() || after.modified().ok() != metadata.modified().ok() {
        return Err(changed());
    }
    Ok(json!({"revision":revision,"unchanged":false,"messages":messages,
        "before":next,"truncated":truncated,"cwd":source.cwd}))
}

fn record<R: BufRead>(reader: &mut R, buffer: &mut Vec<u8>) -> Result<bool, ApiError> {
    buffer.clear();
    reader.take(MAX_RECORD_BYTES + 1).read_until(b'\n', buffer).map_err(io_failure)?;
    if buffer.len() as u64 > MAX_RECORD_BYTES {
        return Err(ApiError::new("pi_reader_too_large", "Pi record exceeds the reader budget"));
    }
    Ok(buffer.ends_with(b"\n"))
}

#[cfg(test)]
fn project(
    bytes: &[u8],
    identity: &Identity,
    leaf: Option<&str>,
    before: u64,
) -> Result<(Vec<Message>, Option<u64>, bool), ApiError> {
    project_reader(&mut Cursor::new(bytes), identity, leaf, before)
}

fn project_reader<R: BufRead + Seek>(
    reader: &mut R,
    identity: &Identity,
    leaf: Option<&str>,
    before: u64,
) -> Result<(Vec<Message>, Option<u64>, bool), ApiError> {
    let mut buffer = Vec::new();
    let complete = record(reader, &mut buffer)?;
    let header: Value = serde_json::from_slice(&buffer).map_err(io_failure)?;
    if !complete || header["type"] != "session" || header["id"] != identity.session_id {
        return Err(ApiError::new(
            "conversation_identity_changed",
            "the Pi file belongs to another session",
        ));
    }
    let mut entries = HashMap::new();
    let mut offset = buffer.len() as u64;
    while record(reader, &mut buffer)? {
        let entry: Value = serde_json::from_slice(&buffer).map_err(io_failure)?;
        let id = entry["id"]
            .as_str()
            .filter(|id| !id.is_empty() && id.len() <= 128)
            .ok_or_else(|| io_failure("entry identity"))?
            .to_owned();
        let parent = match entry.get("parentId") {
            Some(Value::Null) => None,
            Some(Value::String(id)) if !id.is_empty() && id.len() <= 128 => Some(id.clone()),
            _ => return Err(io_failure("entry parent")),
        };
        if entries.len() >= MAX_ENTRIES {
            return Err(ApiError::new(
                "pi_reader_too_large",
                "Pi branch index exceeds the reader budget",
            ));
        }
        if entries.insert(id, (offset, parent)).is_some() {
            return Err(changed());
        }
        offset += buffer.len() as u64;
    }
    let mut branch = Vec::new();
    let mut next = leaf;
    let mut last = offset;
    let mut page_bytes = 0;
    let mut cursor = None;
    while let Some(id) = next {
        let (offset, parent) = entries.get(id).ok_or_else(changed)?;
        // Parents must precede their children. Also rejects cycles and forward references.
        if *offset >= last {
            return Err(changed());
        }
        last = *offset;
        if *offset < before {
            reader.seek(SeekFrom::Start(*offset)).map_err(io_failure)?;
            if !record(reader, &mut buffer)? {
                return Err(changed());
            }
            let entry: Value = serde_json::from_slice(&buffer).map_err(io_failure)?;
            if entry["id"] != id {
                return Err(changed());
            }
            page_bytes += buffer.len();
            branch.push((*offset, entry));
            if (page_bytes >= PAGE_BYTES || branch.len() >= MESSAGE_COUNT) && parent.is_some() {
                cursor = Some(*offset);
                break;
            }
        }
        next = parent.as_deref();
    }
    let mut messages = Vec::new();
    let mut calls = HashMap::new();
    for (offset, entry) in branch.into_iter().rev() {
        message(&entry, &offset.to_string(), &mut messages, &mut calls);
    }
    Ok(limit_messages(messages, cursor, before, cursor.is_some()))
}

fn message(
    entry: &Value,
    id: &str,
    messages: &mut Vec<Message>,
    calls: &mut HashMap<String, usize>,
) {
    if entry["type"] != "message" {
        return;
    }
    let value = &entry["message"];
    match value["role"].as_str() {
        Some("user") => {
            push_message(messages, id.into(), "user", text_content(&value["content"]), false)
        },
        Some("assistant") => {
            if let Some(parts) = value["content"].as_array() {
                for (index, part) in parts.iter().enumerate() {
                    let block = format!("{id}:{index}");
                    match part["type"].as_str() {
                        Some("text") => push_message(
                            messages,
                            block,
                            "assistant",
                            text_content(&part["text"]),
                            false,
                        ),
                        Some("thinking") => push_message(
                            messages,
                            block,
                            "thinking",
                            part["thinking"].as_str().unwrap_or_default().into(),
                            false,
                        ),
                        Some("toolCall") => tool(
                            messages,
                            calls,
                            block,
                            part["id"].as_str().unwrap_or(id),
                            part["name"].as_str().unwrap_or("tool"),
                            serde_json::to_string_pretty(&part["arguments"]).unwrap_or_default(),
                        ),
                        _ => {},
                    }
                }
            }
            if let Some(reason @ ("error" | "aborted" | "length")) = value["stopReason"].as_str() {
                tool(messages, calls, format!("{id}:status"), id, "Pi", reason.into());
                if let Some(status) = messages.last_mut() {
                    status.complete = true;
                    status.error = true;
                }
            }
        },
        Some("toolResult") => {
            let call = value["toolCallId"].as_str().unwrap_or_default();
            let index = calls.get(call).copied().unwrap_or(messages.len());
            result(messages, calls, id.into(), call, text_content(&value["content"]));
            if let Some(message) = messages.get_mut(index) {
                message.error = value["isError"] == true;
                if message.name.is_none() {
                    message.name = value["toolName"].as_str().map(str::to_owned);
                }
            }
        },
        Some("bashExecution") => {
            tool(
                messages,
                calls,
                id.into(),
                id,
                "bash",
                value["command"].as_str().unwrap_or_default().into(),
            );
            result(
                messages,
                calls,
                id.into(),
                id,
                value["output"].as_str().unwrap_or_default().into(),
            );
            if let Some(message) = messages.last_mut() {
                message.error = value["cancelled"] == true
                    || value["exitCode"].as_i64().is_some_and(|code| code != 0);
                message.truncated = value["truncated"] == true;
            }
        },
        _ => {},
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn identity() -> Identity {
        Identity { kind: "pi".into(), session_id: "native-session".into(), epoch: Some(1) }
    }
    fn fixture(entries: &[Value]) -> Vec<u8> {
        let mut bytes =
            b"{\"type\":\"session\",\"version\":3,\"id\":\"native-session\"}\n".to_vec();
        for entry in entries {
            bytes.extend(format!("{entry}\n").bytes());
        }
        bytes
    }
    fn entry(id: &str, parent: Option<&str>, message: Value) -> Value {
        json!({"type":"message","id":id,"parentId":parent,"message":message})
    }

    #[test]
    fn active_branch_keeps_reported_thinking_separate_and_excludes_system_context() {
        let bytes = fixture(&[
            entry("a", None, json!({"role":"user","content":"中文🙂"})),
            entry(
                "b",
                Some("a"),
                json!({"role":"assistant","content":[{"type":"text","text":"abandoned"}]}),
            ),
            entry(
                "c",
                Some("a"),
                json!({"role":"assistant","content":[{"type":"thinking","thinking":"private"},{"type":"text","text":"current"}]}),
            ),
            entry("d", Some("c"), json!({"role":"system","content":"private system"})),
        ]);
        let (messages, _, _) = project(&bytes, &identity(), Some("d"), bytes.len() as u64).unwrap();
        assert_eq!(
            messages.iter().map(|m| m.text.as_str()).collect::<Vec<_>>(),
            ["中文🙂", "private", "current"]
        );
        assert_eq!(messages[1].role, "thinking");
        let (messages, _, _) = project(&bytes, &identity(), Some("b"), bytes.len() as u64).unwrap();
        assert_eq!(messages[1].text, "abandoned");
        assert!(project(&bytes, &identity(), None, bytes.len() as u64).unwrap().0.is_empty());
    }

    #[test]
    fn tools_errors_bash_and_partial_writes_keep_native_meaning() {
        let mut bytes = fixture(&[
            entry(
                "a",
                None,
                json!({"role":"assistant","content":[{"type":"toolCall","id":"call","name":"read","arguments":{"path":"missing"}}]}),
            ),
            entry(
                "b",
                Some("a"),
                json!({"role":"toolResult","toolCallId":"call","isError":true,"content":[{"type":"text","text":"missing file"}]}),
            ),
            entry(
                "c",
                Some("b"),
                json!({"role":"bashExecution","command":"pwd","output":"/project","exitCode":0}),
            ),
            entry("d", Some("c"), json!({"role":"assistant","content":[],"stopReason":"aborted"})),
        ]);
        bytes.extend(b"{\"type\":");
        let (messages, _, _) = project(&bytes, &identity(), Some("d"), bytes.len() as u64).unwrap();
        assert_eq!(messages.len(), 3);
        assert!(messages[0].error && messages[0].complete);
        assert_eq!(messages[0].detail.as_deref(), Some("missing file"));
        assert!(!messages[1].error);
        assert_eq!(messages[1].detail.as_deref(), Some("/project"));
        assert!(messages[2].error);
        assert!(project(&bytes, &identity(), Some("unwritten"), bytes.len() as u64).is_err());
    }

    #[test]
    fn malformed_tree_and_foreign_header_fail_closed() {
        for entries in [
            vec![entry("a", Some("a"), json!({}))],
            vec![entry("a", Some("missing"), json!({}))],
            vec![entry("a", None, json!({})), entry("a", None, json!({}))],
        ] {
            let bytes = fixture(&entries);
            assert!(project(&bytes, &identity(), Some("a"), bytes.len() as u64).is_err());
        }
        let other = Identity { session_id: "other".into(), ..identity() };
        assert!(project(&fixture(&[]), &other, None, u64::MAX).is_err());
    }

    #[test]
    fn pagination_and_utf8_limits_preserve_order_and_repeated_user_messages() {
        let entries: Vec<_> = (0..200)
            .map(|i| {
                entry(
                    &i.to_string(),
                    (i > 0).then(|| (i - 1).to_string()).as_deref(),
                    json!({"role":"user","content":"repeat🙂"}),
                )
            })
            .collect();
        let bytes = fixture(&entries);
        let (latest, before, truncated) =
            project(&bytes, &identity(), Some("199"), bytes.len() as u64).unwrap();
        assert_eq!(latest.len(), MESSAGE_COUNT);
        assert!(truncated);
        let (older, next, _) = project(&bytes, &identity(), Some("199"), before.unwrap()).unwrap();
        assert_eq!(older.len(), 40);
        assert!(next.is_none());
        assert!(older.iter().all(|m| latest.iter().all(|n| m.id != n.id)));
        let bytes = fixture(&[entry(
            "a",
            None,
            json!({"role":"user","content":"🙂中".repeat(MESSAGE_BYTES)}),
        )]);
        let (messages, _, _) = project(&bytes, &identity(), Some("a"), bytes.len() as u64).unwrap();
        assert!(messages[0].truncated && messages[0].text.len() <= MESSAGE_BYTES);
    }

    #[test]
    fn large_file_pages_while_one_oversized_record_fails_bounded() {
        let entries: Vec<_> = (0..12)
            .map(|i| {
                entry(
                    &i.to_string(),
                    (i > 0).then(|| (i - 1).to_string()).as_deref(),
                    json!({"role":"user","content":"x".repeat(800_000)}),
                )
            })
            .collect();
        let bytes = fixture(&entries);
        assert!(bytes.len() as u64 > MAX_RECORD_BYTES);
        let (messages, before, _) =
            project(&bytes, &identity(), Some("11"), bytes.len() as u64).unwrap();
        assert!(!messages.is_empty() && before.is_some());
        let bytes = vec![b'x'; MAX_RECORD_BYTES as usize + 2];
        assert_eq!(
            record(&mut Cursor::new(bytes), &mut Vec::new()).unwrap_err().code,
            "pi_reader_too_large"
        );
    }
}
