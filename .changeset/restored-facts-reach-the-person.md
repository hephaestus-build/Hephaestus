---
"hephaestus": patch
---

After an admin restores Hephaestus from a backup, your choice of less AI and a block still count if you connected an account, or signed in for the first time, after that backup. This does not apply to a first sign-in with Figma.
Your departure from a workspace also counts for a connected account that the backup already knew.
The erasure of a person who connected an account after the backup no longer stops the recovery. This holds if nobody signed in to the restored account and the fact lists all its identities.
The erasure recovery finds the person by their provider user IDs. The privacy journal now records these IDs, and when each one was linked, with these facts.
The `person_data.recovery.completed` record counts the identities that it could not reach as `identities.not_reached`. [Reapply erasures after a restore](https://docs.hephaestus.build/admin/erasure-recovery) says what to do then.
An account that nobody signed in to becomes unclaimed again when an instance admin unblocks it.
The upgrade needs no action. A choice, a block or a departure from an earlier release still replays, but reaches only the account that it names.
