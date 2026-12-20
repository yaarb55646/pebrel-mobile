# Upload lifetime during a reader reconnect

## Status

Implemented for the Next60 local preview. Mobile acceptance is pending.

## Context

The shared Pi HTTPS entrance and the desktop reading connection can use the same private network. A file belongs to the paired computer. Its path may be attached only to the user's original conversation draft.

## Evidence

On 2026-12-15 a Next59 phone selected a 512 KiB test file. The desktop connection reported EOF at 21:40:38 local time. The first reconnection timed out at 21:41:08 and the next subscription succeeded at 21:41:23. The computer received more bytes after the reading UI returned. The file never completed. A 512 KiB download later matched the source digest. These observations do not identify what closed the network connection.

[ConversationScreen](../../../../mobile/android/app/src/main/java/io/github/kuddev/pebrel/mobile/ui/ConversationScreen.kt) previously keyed the panel and its coroutine scope to the replaceable reading client and connection generation. Replacing these canceled the upload. A whole file also shared a single request deadline.

## Decision

Keep the panel for the original desktop, process, pane, agent and session across reading transport reconnects. Pause reader polling while it is open. Check the live permission and same target before attaching a verified receipt. Never replay terminal input.

The [shared entrance](../../../../mobile/pi-reader/files.mjs) advertises 64 KiB blocks. Hold at most two partial uploads for five minutes of inactivity, publish after checking the complete size and SHA-256, and retain up to 64 recent final receipts for five minutes. A manual retry can repeat the last block with matching identity and bytes. The existing whole-file endpoint remains available to older clients.

## Rejected alternatives

Increasing a single timeout leaves uploads vulnerable to panel cancellation. Retrying an entire file under a new ID could duplicate it after a lost final response. A persistent service would add another owner of pairing and file retention.

## Consequences

One acknowledgement per block increases round trips. Partial progress expires on leader change, timeout, or eviction. A closed panel loses its local retry state. A new selection may be required. This does not guarantee network continuity.

## Validation

The [endpoint tests](../../../../mobile/pi-reader/files.test.mjs) check missing, conflicting and repeated blocks and final publication. Android tests cover explicit retries after a lost response and draft ownership. The installed entrance accepted 32 verified blocks for a 2 MiB local upload.

## Supersedes

The single-request upload lifetime in [the initial paired file design](2026-12-15-paired-files.md).

## Revisit when

Measure on slow links before changing block size or adding persistent resumable transfers.
