# Local Agent avatar storage

## Status
Implemented for the local next55 candidate; final verification recorded in delivery notes.

## Context
The user wants distinct AI identity above each reply and editable icons in the home session list.
They chose one avatar per Codex/Claude/Pi type shared by both surfaces, independent of the launcher icon.

## Evidence
Both surfaces already know the Agent kind. Android system visual-media selection can supply a stream
without granting blanket storage permission. Existing project has Compose and Android image decoding;
no new image/network library is required.

## Decision
AgentAvatars owns three normalized PNG files in the application-private noBackupFilesDir directory.
A singleton scoped to application context publishes one StateFlow to the home and reader components.
Import and load use Dispatchers.IO under a mutex. Bounded input bytes and dimensions precede decode;
the image is oriented on API28+, scaled/cropped to 256 pixels, synced, and atomically replaces its
kind's file. Cancellation or failure preserves the old image. Restore removes only that kind.
Temporary files from an interrupted import are removed within the owned avatar directory on load.

System picker cancellation does nothing. Changes remain local, are not uploaded, and are not included
in automatic application data backup. Agent kind labels remain visible; custom pictures do not confer
identity or affect session routing. Status dots are outside the circular image clipping layer.

## Rejected alternatives
- One avatar per session/model provider: conflicts with the explicitly selected per-Agent scope.
- Persist the selected external URI only: provider permissions/files can disappear after restart.
- Decode source images on each recomposition: blocks UI and repeats expensive work.
- Replace the application launcher icon: separate user decision, explicitly deferred.

## Consequences
Changing one type updates both surfaces and survives process restart. Invalid disk data falls back to
the built-in brand. API26/27 uses bounded BitmapFactory decoding without the API28 orientation helper.
No cross-device synchronization or arbitrary filesystem access is introduced.

## Validation
AgentAvatarsTest covers image normalization, per-kind persistence, restore and invalid/null sources.
AgentHome/UI fixtures cover independent session rows, status and navigation. Physical-device picker
and large-font acceptance are separate from JVM/native rendering tests.

## Supersedes
None.

## Revisit when
User requests crop controls, per-session scope or explicit backup/synchronization of avatar settings.
