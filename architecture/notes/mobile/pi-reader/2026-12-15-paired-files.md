# Paired computer file exchange

## Status

Local Next59 preview. Device acceptance is pending.

## Context

An Android user needs to send a small photo to a desktop conversation and retrieve generated files without a second daemon or a mobile preview engine. The desktop can have multiple Pi, Claude and Codex sessions.

## Evidence

The [desktop bridge](../../../../mobile/protocol/bridge-policy.json) supports tab snapshots and has no general upload method. The [Pi router](../../../../mobile/pi-reader/router.mjs) already elects one authenticated HTTPS entrance on a paired computer. Its workers route actions by live Pi session and limit request bodies to 48 KiB.

## Decision

The elected entrance serves [files](../../../../mobile/pi-reader/files.mjs) directly after existing bearer authentication. Transfer ownership is per paired computer. A worker never submits an Agent action on behalf of a transfer. Each upload uses a new directory under Inbox and publishes after the size and digest match. Outbox lists supported top-level regular files by revision. The app rechecks the reader target and desktop input permission before placing a received path in the draft. Sending the message is a separate user action.

## Rejected alternatives

Requiring SFTP would add a service requirement on this Windows machine. Exposing paths found in transcripts would let conversation text select arbitrary files. An embedded HTML renderer is outside the requested download workflow.

## Consequences

All clients holding the Pi pairing can exchange files with the shared folders. The user manages retained files and available disk space. The 10 MiB per-file ceiling bounds buffering. Transfers require a running updated Pi and can fail during leader changes. Upload receipts can be lost after publication. The phone does not automatically resubmit.

## Validation

[Endpoint tests](../../../../mobile/pi-reader/files.test.mjs) cover authentication, path and type restrictions, stale versions, content integrity and conflicts. [Android tests](../../../../mobile/android/app/src/test/java/io/github/kuddev/pebrel/mobile/connection/PiReaderConnectionTest.kt) exercise pinned HTTPS with mock responses. Real mobile transfers still need verification.

## Supersedes

None.

## Revisit when

Reassess when desktop file RPCs are available, clients need distinct sharing permissions, or large and resumable transfers become a requirement.
