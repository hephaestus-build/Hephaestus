---
"hephaestus": patch
---

A restore no longer waits forever on a Slack channel join that was still running when the backup was taken. Hephaestus reads whether the app is in the channel: a join that already happened ends, one that did not runs again after the restore, and one whose channel, Slack connection or Slack permissions are gone ends with its reason recorded. A restore check that a provider cannot answer now logs `restore.check.unknown`, which the restore barrier alert's runbook names.
