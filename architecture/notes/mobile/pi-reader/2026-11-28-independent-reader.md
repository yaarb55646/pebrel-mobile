# Independent Pi reader, official Windows host

## Status

User authorized the independent extension/Android route after rejecting ongoing
maintenance of a Windows Pebrel fork. Local implementation, device acceptance pending.

## Context

Official Pebrel 2.6.1 accepts only Claude/Codex conversation RPC. Its mobile bridge
does not expose generic plugin execution or arbitrary file reads. A Pi reader must
therefore use a separate transport if the desktop executable remains official.

## Evidence

Pi 1.6.1's public extension API supplies the active branch, session ID and lifecycle.
An isolated real Pi probe confirmed in-process HTTP serving, branch isolation and
session shutdown/reload. Android already separates ConversationSource from rendering
and has pinned HTTPS plus Keystore-backed credential storage.

## Decision

Provide an independent Pi extension named pebrel-mobile-reader. Do not edit or
replace the Pebrel-managed Pi hook. Serve authenticated, read-only HTTPS inside Pi;
bind only a configured host IP. A one-time invitation carries address, certificate
public-key pin and bearer token; Android retains normal certificate dates and SAN
checks and disables redirects. The setup helper creates local certificate/key files
without installing a system trust root. Current-user/SYSTEM ACLs protect credentials.

Require pane and session identity from the official desktop; reject mismatches and
old branch generations. Reuse Android conversation rendering and terminal fallback.
No reader write endpoints, daemon, WSL, generic filesystem API or model invocation.

First version has one fixed port and one active Pi reader per computer. Same-host
pairing survives Pi restart, but re-entering the reading page is required after a
session/branch replacement. Multi-instance automatic discovery is outside this slice.
Pairing is encrypted with the existing credential store; raw secrets stay out of
saved UI state and error messages. Reads are canceled when the owning view exits.

## Rejected alternatives

- Maintaining desktop patches for every upstream update: user rejected its cost.
- Tunneling arbitrary exec through mobile bridge: not an existing allowed method.
- Anonymous HTTP or disabling hostname verification: weakens the existing client.
- Patching Pi's transcript to look like Codex: breaks native ownership and recovery.
- Introducing a registry daemon for multi-Pi discovery: unnecessary for first read.

## Consequences

User installs the independent Pi extension and modified Android APK, keeps official
Windows Pebrel and existing terminal connection. Tailscale provides reachability;
new HTTPS endpoint still needs working host firewall rules. Setup does not change
the firewall. Future maintenance is scoped to Pi's API and Android adapters.
The old Windows experiment remains uncommitted separately and is not a dependency.

## Validation

Node tests execute production projection and TLS server; an offline real-Pi test
loads the production extension and replaces a session. Android tests cover real
pinned HTTPS, wrong certificates, pane/session/generation checks, bounded responses,
pagination and default folding. Report actual results separately. These do not
establish real-phone Tailscale acceptance.

## Supersedes

The delivery route of the local 2026-11-27 Pi desktop reader experiment. Rendering
and behavior fixtures may be reused; the modified Windows binary is not required.

## Revisit when

More than one simultaneous Pi reader is needed, direct reading gains input controls,
or official Pebrel adds a compatible provider extension transport.
